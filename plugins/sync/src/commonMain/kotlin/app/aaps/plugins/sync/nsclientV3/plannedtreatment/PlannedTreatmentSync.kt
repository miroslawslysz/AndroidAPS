package app.aaps.plugins.sync.nsclientV3.plannedtreatment

import app.aaps.core.data.model.IDs
import app.aaps.core.data.model.PT
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.treatment.NSPlannedTreatment
import app.aaps.core.nssdk.localmodel.treatment.NSTreatment
import app.aaps.core.nssdk.utils.MasterDocSigning
import app.aaps.plugins.sync.nsclientV3.clientcontrol.MasterDocVerifier
import app.aaps.plugins.sync.nsclientV3.clientcontrol.MasterSigningKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

@SingleIn(AppScope::class)
@Inject
class PlannedTreatmentSync(
    private val persistenceLayer: PersistenceLayer,
    private val config: Config,
    private val signer: MasterSigningKey,
    private val masterDocVerifier: MasterDocVerifier,
    private val logger: AAPSLogger
) {

    private val uploadMutex = Mutex()
    private val downloadMutex = Mutex()
    private var loadedWithKey: String? = null

    suspend fun upload(client: NSAndroidClient, paused: () -> Boolean) = uploadMutex.withLock {
        if (!config.APS || config.AAPSCLIENT || paused()) return@withLock
        val plans = persistenceLayer.getPlannedTreatmentsForUpload(PAGE_SIZE)
        for (plan in plans) {
            if (paused()) break
            val stored = client.getPlannedTreatmentByPlanId(plan.planId)
            // Nightscout does not let us edit date or utcOffset. The editable meal fields are signed separately.
            val snapshot = plan.toSnapshot(stored)
            val signature = signer.sign(snapshot.signatureId()) { snapshot.signedText() }.signature
            checkNotNull(signature) { "Could not sign planned treatment for upload" }
            client.putPlannedTreatment(snapshot.copy(signature = signature))
            persistenceLayer.markPlannedTreatmentPublished(plan.planId, plan.revision)
        }
    }

    suspend fun resetUpload() {
        if (config.APS && !config.AAPSCLIENT) uploadMutex.withLock { persistenceLayer.resetPlannedTreatmentPublication() }
    }

    /** A separate search keeps future meal times out of the first ordinary treatment cursor. */
    suspend fun loadInitial(client: NSAndroidClient, fullSync: Boolean) = downloadMutex.withLock {
        if (!config.AAPSCLIENT) return@withLock
        val key = masterDocVerifier.keyForThisNightscout() ?: return@withLock
        if (!fullSync && loadedWithKey == key) return@withLock
        var after: String? = null
        while (true) {
            val response = client.getPlannedTreatments(after, PAGE_SIZE)
            for (error in response.unreadable)
                logger.warn(LTag.NSCLIENT, "Could not read a planned treatment: $error")
            val plans = response.values.filterIsInstance<NSPlannedTreatment>()
            if (plans.size != response.values.size)
                error("Nightscout plan search returned ordinary treatments")
            for (plan in plans) store(plan, key)
            if (plans.size + response.unreadable.size < PAGE_SIZE) break
            val next = plans.maxOfOrNull { it.planId }
            check(next != null && (after == null || next > after)) { "Nightscout plan search did not advance" }
            after = next
        }
        loadedWithKey = key
    }

    suspend fun receive(treatments: List<NSTreatment>) {
        if (!config.AAPSCLIENT) return
        val plans = treatments.filterIsInstance<NSPlannedTreatment>()
        if (plans.isEmpty()) return
        val key = masterDocVerifier.keyForThisNightscout()
        if (key == null) {
            logger.warn(LTag.NSCLIENT, "Ignoring planned treatments until the master signing key is known")
            return
        }
        for (plan in plans) store(plan, key)
    }

    private suspend fun store(plan: NSPlannedTreatment, key: String) {
        val signature = plan.signature
        if (signature == null || plan.identifier != plan.planId || plan.mealTimestamp == null || plan.mealUtcOffset == null ||
            !MasterDocSigning.verify(key, plan.signatureId(), plan.signedText(), signature)
        ) {
            logger.warn(LTag.NSCLIENT, "Ignoring a planned treatment without a valid master signature")
            return
        }
        persistenceLayer.storePlannedTreatmentSnapshot(plan.toDomain())
    }

    private fun PT.toSnapshot(stored: NSPlannedTreatment?) = NSPlannedTreatment(
        date = stored?.date ?: mealTimestamp,
        identifier = planId,
        utcOffset = stored?.utcOffset ?: utcOffset / 60_000L,
        isValid = isValid,
        planId = planId,
        plannedCarbs = plannedCarbs,
        plannedInsulin = plannedInsulin,
        insulinMinutesBefore = insulinMinutesBefore,
        mealAlarm = mealAlarm,
        status = NSPlannedTreatment.Status.valueOf(status.name),
        revision = revision,
        executedBolusId = executedBolusId?.nightscoutId,
        executedCarbsId = executedCarbsId?.nightscoutId,
        statusReason = statusReason,
        executedAt = executedAt,
        mealTimestamp = mealTimestamp,
        mealUtcOffset = utcOffset
    )

    private fun NSPlannedTreatment.toDomain() = PT(
        mealTimestamp = requireNotNull(mealTimestamp),
        utcOffset = requireNotNull(mealUtcOffset),
        plannedCarbs = plannedCarbs,
        plannedInsulin = plannedInsulin,
        insulinMinutesBefore = insulinMinutesBefore,
        mealAlarm = mealAlarm,
        planId = planId,
        status = PT.Status.valueOf(status.name),
        executedBolusId = executedBolusId?.let { PT.TreatmentLink(nightscoutId = it) },
        executedCarbsId = executedCarbsId?.let { PT.TreatmentLink(nightscoutId = it) },
        statusReason = statusReason,
        executedAt = executedAt,
        revision = revision,
        isValid = isValid,
        ids = IDs(nightscoutId = identifier)
    )

    private companion object {

        const val PAGE_SIZE = 100
        val json = Json { encodeDefaults = true }

        fun NSPlannedTreatment.signatureId() = "planned-treatment-v1:$planId"

        fun NSPlannedTreatment.signedText(): String = json.encodeToString(
            NSPlannedTreatment.serializer(),
            copy(date = null, identifier = null, utcOffset = null, srvCreated = null, srvModified = null, subject = null, app = null, signature = null, isReadOnly = false)
        )
    }
}
