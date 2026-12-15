package app.aaps.ui.compose.planDay

import app.aaps.core.data.model.PT
import app.aaps.core.interfaces.clientcontrol.ActionProgress
import app.aaps.core.interfaces.clientcontrol.ClientControlActionDispatcher
import app.aaps.core.interfaces.clientcontrol.PendingAction
import app.aaps.core.interfaces.constraints.Constraint
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.ui.UiStrings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toInstant
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class PlanDayViewModelTest {

    private val persistenceLayer: PersistenceLayer = mock()
    private val constraintsChecker: ConstraintsChecker = mock()
    private val activePlugin: ActivePlugin = mock()
    private val pump: PumpWithConcentration = mock()
    private val dispatcher = RecordingDispatcher()
    private val dateUtil: DateUtil = mock()
    private val logger: AAPSLogger = mock()
    private val textResolver: TextResolver = mock()
    private val planChanges = MutableSharedFlow<List<PT>>(extraBufferCapacity = 1)
    private val maxCarbs: Constraint<Int> = mock { on { value() } doReturn 100 }
    private val maxInsulin: Constraint<Double> = mock { on { value() } doReturn 10.0 }
    private val main = StandardTestDispatcher()
    private val now = 1_800_000_000_000L

    private lateinit var viewModel: PlanDayViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
        whenever(dateUtil.now()).thenReturn(now)
        whenever(dateUtil.getTimeZoneOffsetMinutes(any())).thenReturn(0)
        whenever(constraintsChecker.getMaxCarbsAllowed()).thenReturn(maxCarbs)
        whenever(constraintsChecker.getMaxBolusAllowed()).thenReturn(maxInsulin)
        whenever(constraintsChecker.applyCarbsConstraints(any())).thenAnswer { it.getArgument(0) }
        whenever(constraintsChecker.applyBolusConstraints(any())).thenAnswer { it.getArgument(0) }
        whenever(activePlugin.activePump).thenReturn(pump)
        whenever(persistenceLayer.observeChanges(PT::class)).thenReturn(planChanges)
        runBlocking { whenever(persistenceLayer.getPlannedTreatments(any(), any(), anyOrNull())).thenReturn(emptyList()) }
        viewModel = createViewModel()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun defaultsToTenMinutesAndAlarmStaysOffWhenTheMealTimeChanges() {
        assertThat(viewModel.uiState.value.insulinMinutesBefore).isEqualTo(10)
        assertThat(viewModel.uiState.value.mealAlarm).isFalse()

        viewModel.updateMealTime(viewModel.uiState.value.mealTimestamp + 60_000L)
        assertThat(viewModel.uiState.value.mealAlarm).isFalse()

        viewModel.updateMealAlarm(true)
        viewModel.updateMealTime(viewModel.uiState.value.mealTimestamp + 60_000L)
        assertThat(viewModel.uiState.value.mealAlarm).isTrue()
    }

    @Test
    fun startsOnTodayNearMidnightAndLeadButtonsChangeTheBolusTimeByOneMinute() {
        val zone = TimeZone.currentSystemDefault()
        val late = LocalDateTime(2026, 3, 20, 23, 30)
        whenever(dateUtil.now()).thenReturn(late.toInstant(zone).toEpochMilliseconds())
        val viewModel = createViewModel()
        val today = late.date.atStartOfDayIn(zone).toEpochMilliseconds()
        assertThat(viewModel.uiState.value.selectedDay).isEqualTo(today)

        viewModel.updateMealTime(LocalDateTime(2026, 3, 21, 0, 5).toInstant(zone).toEpochMilliseconds())
        viewModel.updateInsulinMinutesBefore(viewModel.uiState.value.insulinMinutesBefore + 1)
        viewModel.updateCarbs(20)
        viewModel.addOrUpdateDraft()
        val plan = viewModel.uiState.value.draftPlans.single()
        assertThat(plan.bolusTimestamp).isEqualTo(LocalDateTime(2026, 3, 20, 23, 54).toInstant(zone).toEpochMilliseconds())

        viewModel.editDraft(plan.planId)
        viewModel.updateInsulinMinutesBefore(viewModel.uiState.value.insulinMinutesBefore - 1)
        viewModel.addOrUpdateDraft()
        assertThat(viewModel.uiState.value.draftPlans.single().bolusTimestamp).isEqualTo(plan.bolusTimestamp + 60_000L)
    }

    @Test
    fun canAddEditAndDeleteSeveralDraftPlans() {
        val firstMeal = viewModel.uiState.value.mealTimestamp
        viewModel.updateCarbs(20)
        viewModel.addOrUpdateDraft()
        viewModel.updateMealTime(firstMeal + 30 * 60_000L)
        viewModel.updateInsulin(1.5)
        viewModel.addOrUpdateDraft()
        assertThat(viewModel.uiState.value.draftPlans).hasSize(2)
        val first = viewModel.uiState.value.draftPlans.first()
        val secondId = viewModel.uiState.value.draftPlans.last().planId

        viewModel.editDraft(first.planId)
        viewModel.updateCarbs(25)
        viewModel.addOrUpdateDraft()

        assertThat(viewModel.uiState.value.draftPlans).hasSize(2)
        assertThat(viewModel.uiState.value.draftPlans.first().plannedCarbs).isEqualTo(25)
        viewModel.removeDraft(secondId)
        assertThat(viewModel.uiState.value.draftPlans.map { it.planId }).containsExactly(first.planId)
    }

    @Test
    fun rejectsEmptyEntriesAndBolusTimesThatAreNotInTheFuture() {
        viewModel.addOrUpdateDraft()
        assertThat(viewModel.uiState.value.validationError).isEqualTo(PlannedTreatmentValidator.Error.EMPTY_PLAN)

        viewModel.updateCarbs(15)
        viewModel.updateMealTime(now + 5 * 60_000L)
        viewModel.addOrUpdateDraft()
        assertThat(viewModel.uiState.value.validationError).isEqualTo(PlannedTreatmentValidator.Error.BOLUS_TIME_NOT_FUTURE)
        assertThat(viewModel.uiState.value.draftPlans).isEmpty()
    }

    @Test
    fun confirmsAllDraftsWithOneAtomicBatchInsert() = runTest {
        whenever(persistenceLayer.insertNewPlannedTreatments(any())).thenReturn(true)
        viewModel.updateCarbs(20)
        viewModel.addOrUpdateDraft()
        viewModel.updateMealTime(viewModel.uiState.value.mealTimestamp + 24 * 60 * 60_000L)
        viewModel.updateInsulin(0.025)
        viewModel.addOrUpdateDraft()

        viewModel.requestCreateConfirmation()
        val confirmation = viewModel.uiState.value.pendingConfirmation as PlanDayUiState.Confirmation.Create
        viewModel.confirmPendingChange()
        viewModel.confirmPendingChange()
        viewModel.cancelConfirmation()
        main.scheduler.advanceUntilIdle()

        assertThat(confirmation.plans).hasSize(2)
        assertThat(confirmation.plans.last().plannedInsulin).isEqualTo(0.025)
        assertThat(dispatcher.commands).containsExactly(ClientControlActionDispatcher.Command.CreatePlans(confirmation.plans))
        verify(persistenceLayer).insertNewPlannedTreatments(confirmation.plans)
        assertThat(viewModel.uiState.value.draftPlans).isEmpty()
        assertThat(viewModel.uiState.value.pendingConfirmation).isNull()
    }

    @Test
    fun refusesTheEntireBatchWhenOneBolusTimePassesDuringConfirmation() = runTest {
        viewModel.updateMealTime(now + 11 * 60_000L)
        viewModel.updateCarbs(20)
        viewModel.addOrUpdateDraft()
        viewModel.updateMealTime(now + 30 * 60_000L)
        viewModel.updateCarbs(30)
        viewModel.addOrUpdateDraft()
        viewModel.requestCreateConfirmation()

        whenever(dateUtil.now()).thenReturn(now + 60_000L)
        viewModel.confirmPendingChange()
        main.scheduler.advanceUntilIdle()

        assertThat(viewModel.uiState.value.validationError).isEqualTo(PlannedTreatmentValidator.Error.BOLUS_TIME_NOT_FUTURE)
        assertThat(viewModel.uiState.value.draftPlans).hasSize(2)
        assertThat(dispatcher.commands).isEmpty()
        verify(persistenceLayer, never()).insertNewPlannedTreatments(any())
    }

    @Test
    fun refusesAnEditIfCurrentLimitsChangedAfterItWasReviewed() = runTest {
        val plan = PT(now + 60 * 60_000L, 20, 0.0)
        whenever(persistenceLayer.getPlannedTreatments(any(), any(), anyOrNull())).thenReturn(listOf(plan))
        val viewModel = createViewModel()
        main.scheduler.advanceUntilIdle()
        viewModel.editSavedPlan(plan.planId)
        viewModel.updateCarbs(25)
        viewModel.addOrUpdateDraft()

        whenever(constraintsChecker.applyCarbsConstraints(any())).thenReturn(maxCarbs)
        whenever(maxCarbs.value()).thenReturn(22)
        viewModel.confirmPendingChange()
        main.scheduler.advanceUntilIdle()

        assertThat(viewModel.uiState.value.validationError).isEqualTo(PlannedTreatmentValidator.Error.CARBS_NOT_ALLOWED)
        assertThat(viewModel.uiState.value.editingSavedPlan).isEqualTo(plan)
        assertThat(dispatcher.commands).isEmpty()
        verify(persistenceLayer, never()).updatePlannedTreatment(any())
    }

    @Test
    fun stoppingTheWaitKeepsTheDraftAndUnlocksTheScreen() = runTest {
        whenever(textResolver.gs(UiStrings.plan_save_unconfirmed)).thenReturn("Save result is unknown")
        lateinit var waitJob: Job
        dispatcher.executeAction = {
            coroutineScope {
                waitJob = checkNotNull(coroutineContext[Job])
                awaitCancellation()
            }
        }
        viewModel.updateCarbs(20)
        viewModel.addOrUpdateDraft()
        val draft = viewModel.uiState.value.draftPlans.single()
        viewModel.requestCreateConfirmation()
        viewModel.confirmPendingChange()
        main.scheduler.runCurrent()
        assertThat(viewModel.uiState.value.saving).isTrue()

        waitJob.cancel()
        main.scheduler.runCurrent()

        assertThat(viewModel.uiState.value.saving).isFalse()
        assertThat(viewModel.uiState.value.pendingConfirmation).isNull()
        assertThat(viewModel.uiState.value.draftPlans).containsExactly(draft)
        assertThat(viewModel.uiState.value.notice).isEqualTo("Save result is unknown")
    }

    @Test
    fun editingASavedPlanUsesItsExpectedRevision() = runTest {
        val plan = PT(viewModel.uiState.value.mealTimestamp, 20, 0.0, planId = PLAN_ID, utcOffset = 0)
        runBlocking {
            whenever(persistenceLayer.getPlannedTreatments(any(), any(), anyOrNull())).thenReturn(listOf(plan))
        }
        val viewModel = createViewModel()
        main.scheduler.advanceUntilIdle()

        viewModel.editSavedPlan(PLAN_ID)
        viewModel.updateCarbs(25)
        viewModel.addOrUpdateDraft()
        val edited = (viewModel.uiState.value.pendingConfirmation as PlanDayUiState.Confirmation.Edit).plan
        whenever(persistenceLayer.updatePlannedTreatment(edited)).thenReturn(true)
        viewModel.confirmPendingChange()
        main.scheduler.advanceUntilIdle()

        assertThat(dispatcher.commands.last()).isEqualTo(ClientControlActionDispatcher.Command.EditPlan(edited))
        verify(persistenceLayer).updatePlannedTreatment(edited)
    }

    @Test
    fun keepsTheCanonicalRevisionWhenSyncArrivesBeforeTheEditReply() = runTest {
        val plan = PT(viewModel.uiState.value.mealTimestamp, 20, 0.0, revision = 4)
        whenever(persistenceLayer.getPlannedTreatments(any(), any(), anyOrNull())).thenReturn(listOf(plan))
        val viewModel = createViewModel()
        main.scheduler.runCurrent()
        val reply = CompletableDeferred<ActionProgress>()
        dispatcher.executeAction = { reply.await() }

        viewModel.editSavedPlan(plan.planId)
        viewModel.updateCarbs(25)
        viewModel.addOrUpdateDraft()
        viewModel.confirmPendingChange()
        main.scheduler.runCurrent()

        val updated = plan.copy(plannedCarbs = 25, revision = 5)
        whenever(persistenceLayer.getPlannedTreatments(any(), any(), anyOrNull())).thenReturn(listOf(updated))
        assertThat(planChanges.tryEmit(listOf(updated))).isTrue()
        main.scheduler.runCurrent()
        assertThat(viewModel.uiState.value.savedPlans).containsExactly(updated)

        reply.complete(ActionProgress.Applied)
        main.scheduler.runCurrent()
        viewModel.requestDeleteSavedPlan(plan.planId)
        assertThat(viewModel.uiState.value.pendingConfirmation).isEqualTo(PlanDayUiState.Confirmation.Delete(updated))
    }

    @Test
    fun deletingASavedPlanUsesItsExpectedRevision() = runTest {
        val plan = PT(viewModel.uiState.value.mealTimestamp, 20, 0.0, planId = PLAN_ID, utcOffset = 0, revision = 4)
        runBlocking {
            whenever(persistenceLayer.getPlannedTreatments(any(), any(), anyOrNull())).thenReturn(listOf(plan))
        }
        val viewModel = createViewModel()
        main.scheduler.advanceUntilIdle()
        whenever(persistenceLayer.invalidatePlannedTreatment(PLAN_ID, 4)).thenReturn(true)

        viewModel.requestDeleteSavedPlan(PLAN_ID)
        viewModel.confirmPendingChange()
        main.scheduler.advanceUntilIdle()

        assertThat(dispatcher.commands.last()).isEqualTo(ClientControlActionDispatcher.Command.DeletePlan(PLAN_ID, 4))
        verify(persistenceLayer).invalidatePlannedTreatment(PLAN_ID, 4)
    }

    private fun createViewModel() = PlanDayViewModel(
        persistenceLayer = persistenceLayer,
        constraintsChecker = constraintsChecker,
        activePlugin = activePlugin,
        dispatcher = dispatcher,
        dateUtil = dateUtil,
        logger = logger,
        textResolver = textResolver
    )

    private companion object {

        const val PLAN_ID = "00000000-0000-4000-8000-000000000001"
    }

    private class RecordingDispatcher : ClientControlActionDispatcher {

        val commands = mutableListOf<ClientControlActionDispatcher.Command>()
        var executeAction: suspend (suspend () -> ActionProgress) -> ActionProgress = { it() }
        override val pendingAction = MutableStateFlow<PendingAction?>(null)

        override fun dispatch(command: ClientControlActionDispatcher.Command): Flow<ActionProgress> {
            commands += command
            return flowOf(ActionProgress.Applied)
        }

        override suspend fun run(command: ClientControlActionDispatcher.Command, label: String): ActionProgress {
            commands += command
            return ActionProgress.Applied
        }

        override suspend fun execute(
            command: ClientControlActionDispatcher.Command,
            label: String,
            localExecute: suspend () -> ActionProgress
        ): ActionProgress {
            commands += command
            return executeAction(localExecute)
        }
    }
}
