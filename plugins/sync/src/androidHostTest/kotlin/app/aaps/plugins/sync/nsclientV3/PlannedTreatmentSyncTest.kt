package app.aaps.plugins.sync.nsclientV3

import app.aaps.core.data.model.PT
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.treatment.NSPlannedTreatment
import app.aaps.core.nssdk.utils.MasterDocSigning
import app.aaps.plugins.sync.nsclientV3.clientcontrol.MasterDocVerifier
import app.aaps.plugins.sync.nsclientV3.clientcontrol.MasterSigningKey
import app.aaps.plugins.sync.nsclientV3.plannedtreatment.PlannedTreatmentSync
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

class PlannedTreatmentSyncTest {

    @Test
    fun `master publishes signed create edit and delete revisions at one ID and client rejects tampering`() = runTest {
        val masterDb = mock<PersistenceLayer>()
        val clientDb = mock<PersistenceLayer>()
        val masterConfig = mock<Config>()
        val clientConfig = mock<Config>()
        val nsClient = mock<NSAndroidClient>()
        val signer = mock<MasterSigningKey>()
        val verifier = mock<MasterDocVerifier>()
        val key = MasterDocSigning.newKeyPair()
        val mealTime = 4_102_444_800_000L
        val created = PT(mealTime, 40, 2.0, utcOffset = 0)
        val edited = created.copy(mealTimestamp = mealTime + 300_000L, utcOffset = 3_600_000L, revision = 2)
        val deleted = edited.copy(isValid = false, revision = 3)
        var stored: NSPlannedTreatment? = null
        whenever(masterConfig.APS).thenReturn(true)
        whenever(clientConfig.AAPSCLIENT).thenReturn(true)
        whenever(masterDb.getPlannedTreatmentsForUpload(any())).thenReturn(listOf(created), listOf(edited), listOf(deleted))
        whenever(nsClient.getPlannedTreatmentByPlanId(created.planId)).thenAnswer { stored }
        whenever(nsClient.putPlannedTreatment(any())).thenAnswer {
            stored = it.getArgument<NSPlannedTreatment>(0)
            Unit
        }
        whenever(verifier.keyForThisNightscout()).thenReturn(key.publicKey)
        whenever(signer.sign(any(), any())).thenAnswer {
            val id = it.getArgument<String>(0)
            val text = it.getArgument<(Long) -> String>(1)(1L)
            MasterSigningKey.Signed(text, MasterDocSigning.sign(key.privateKey, id, text))
        }
        val master = PlannedTreatmentSync(masterDb, masterConfig, signer, verifier, mock())
        val client = PlannedTreatmentSync(clientDb, clientConfig, signer, verifier, mock())

        for (plan in listOf(created, edited, deleted)) {
            master.upload(nsClient) { false }
            val sent = requireNotNull(stored)
            assertEquals(created.planId, sent.identifier)
            assertEquals(mealTime, sent.date)
            assertEquals(0L, sent.utcOffset)
            assertEquals(plan.mealTimestamp, sent.mealTimestamp)
            assertEquals(plan.utcOffset, sent.mealUtcOffset)
            verify(masterDb).markPlannedTreatmentPublished(plan.planId, plan.revision)

            if (plan == created) {
                client.receive(listOf(sent.copy(revision = 3), sent.copy(signature = null)))
                verifyNoInteractions(clientDb)
            }
            client.receive(listOf(sent.copy(srvModified = 500L, subject = "server-token")))
            verify(clientDb).storePlannedTreatmentSnapshot(plan.copy(ids = plan.ids.copy(nightscoutId = plan.planId)))
        }
        assertFalse(requireNotNull(stored).isValid)
        client.upload(nsClient) { false }
        verify(clientDb, never()).getPlannedTreatmentsForUpload(any())
    }
}
