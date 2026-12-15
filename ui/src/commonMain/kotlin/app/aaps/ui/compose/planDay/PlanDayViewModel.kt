package app.aaps.ui.compose.planDay

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.model.PT
import app.aaps.core.interfaces.clientcontrol.ActionProgress
import app.aaps.core.interfaces.clientcontrol.ClientControlActionDispatcher
import app.aaps.core.interfaces.clientcontrol.FailureReason
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.clientcontrol.failText
import app.aaps.ui.UiStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
@OptIn(ExperimentalCoroutinesApi::class)
class PlanDayViewModel(
    private val persistenceLayer: PersistenceLayer,
    private val constraintsChecker: ConstraintsChecker,
    private val activePlugin: ActivePlugin,
    private val dispatcher: ClientControlActionDispatcher,
    private val dateUtil: DateUtil,
    private val logger: AAPSLogger,
    private val textResolver: TextResolver
) : ViewModel() {

    private val validator = PlannedTreatmentValidator(constraintsChecker, logger)
    private val timeZone = TimeZone.currentSystemDefault()
    private val now = dateUtil.now()
    private val _uiState = MutableStateFlow(
        PlanDayUiState(
            selectedDay = dayStart(now),
            mealTimestamp = minOf(now - now.mod(MINUTE_MS) + DEFAULT_MEAL_LEAD_MS, nextDay(now) - MINUTE_MS),
            maxCarbs = constraintsChecker.getMaxCarbsAllowed().value().coerceAtLeast(0),
            maxInsulin = constraintsChecker.getMaxBolusAllowed().value().coerceAtLeast(0.0)
        )
    )
    val uiState: StateFlow<PlanDayUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            merge(
                persistenceLayer.observeChanges(PT::class).map { uiState.value.selectedDay },
                uiState.map { it.selectedDay }.distinctUntilChanged()
            )
                .mapLatest { day -> day to persistenceLayer.getPlannedTreatments(day, nextDay(day)) }
                .collect { (day, plans) ->
                    _uiState.update { state ->
                        if (state.selectedDay == day) state.copy(savedPlans = plans.filter(PT::isValid).sortedBy(PT::mealTimestamp))
                        else state
                    }
                }
        }
    }

    val bolusStep: Double
        get() = activePlugin.activePump.bolusStepSize(uiState.value.plannedInsulin).takeIf { it.isFinite() && it > 0.0 } ?: 0.1

    fun dateString(timestamp: Long): String = dateUtil.dateString(timestamp)

    fun timeString(timestamp: Long): String = dateUtil.timeString(timestamp)

    fun updateCarbs(value: Int) = _uiState.update {
        it.copy(plannedCarbs = value.coerceIn(0, it.maxCarbs), validationError = null, notice = null)
    }

    fun updateInsulin(value: Double) = _uiState.update {
        it.copy(plannedInsulin = if (value.isFinite()) value.coerceIn(0.0, it.maxInsulin) else 0.0, validationError = null, notice = null)
    }

    fun updateMealTime(timestamp: Long) = _uiState.update {
        it.withMealTime(timestamp).copy(validationError = null, notice = null)
    }

    fun updateInsulinMinutesBefore(minutes: Int) = _uiState.update {
        it.copy(insulinMinutesBefore = minutes.coerceIn(0, MAX_INSULIN_MINUTES_BEFORE), validationError = null, notice = null)
    }

    fun updateMealAlarm(enabled: Boolean) = _uiState.update { it.copy(mealAlarm = enabled, notice = null) }

    fun addOrUpdateDraft() {
        val state = uiState.value
        if (state.saving || state.pendingConfirmation != null) return
        if (state.plannedCarbs == 0 && state.plannedInsulin == 0.0) {
            _uiState.update { it.copy(validationError = PlannedTreatmentValidator.Error.EMPTY_PLAN, notice = null) }
            return
        }
        val candidate = state.editingDraftId?.let { id ->
            state.draftPlans.firstOrNull { it.planId == id }?.withForm(state)
        } ?: state.editingSavedPlan?.withForm(state) ?: state.toPlan()
        val error = validator.validate(candidate, dateUtil.now())
        if (error != null) {
            _uiState.update { it.copy(validationError = error, notice = null) }
            return
        }
        if (state.editingSavedPlan != null) {
            _uiState.update {
                it.copy(pendingConfirmation = PlanDayUiState.Confirmation.Edit(candidate), validationError = null, notice = null)
            }
            return
        }
        _uiState.update {
            val drafts = if (it.editingDraftId == null) it.draftPlans + candidate
            else it.draftPlans.map { plan -> if (plan.planId == candidate.planId) candidate else plan }
            it.resetEditor().copy(
                draftPlans = drafts.sortedBy(PT::mealTimestamp),
                notice = null
            )
        }
    }

    fun editDraft(planId: String) {
        val plan = uiState.value.draftPlans.firstOrNull { it.planId == planId } ?: return
        _uiState.update { it.withPlanForm(plan).copy(editingDraftId = planId, editingSavedPlan = null, validationError = null, notice = null) }
    }

    fun removeDraft(planId: String) = _uiState.update {
        val state = if (it.editingDraftId == planId) it.resetEditor() else it
        state.copy(
            draftPlans = it.draftPlans.filterNot { plan -> plan.planId == planId },
            validationError = null,
            notice = null
        )
    }

    fun editSavedPlan(planId: String) {
        val plan = uiState.value.savedPlans.firstOrNull { it.planId == planId } ?: return
        if (!plan.isValid || plan.status != PT.Status.PLANNED) return
        _uiState.update { it.withPlanForm(plan).copy(editingSavedPlan = plan, editingDraftId = null, validationError = null, notice = null) }
    }

    fun requestDeleteSavedPlan(planId: String) {
        val state = uiState.value
        if (state.saving || state.pendingConfirmation != null) return
        val plan = state.savedPlans.firstOrNull { it.planId == planId } ?: return
        if (!plan.isValid || plan.status != PT.Status.PLANNED) return
        _uiState.update { it.copy(pendingConfirmation = PlanDayUiState.Confirmation.Delete(plan), notice = null) }
    }

    fun requestCreateConfirmation() {
        val state = uiState.value
        val plans = state.draftPlans
        if (plans.isEmpty() || state.isEditing || state.saving || state.pendingConfirmation != null) return
        val now = dateUtil.now()
        val invalid = plans.firstNotNullOfOrNull { validator.validate(it, now) }
        if (invalid != null) {
            _uiState.update { it.copy(validationError = invalid, notice = null) }
            return
        }
        _uiState.update { it.copy(pendingConfirmation = PlanDayUiState.Confirmation.Create(plans), validationError = null, notice = null) }
    }

    fun cancelConfirmation() = _uiState.update { if (it.saving) it else it.copy(pendingConfirmation = null) }

    fun confirmPendingChange() {
        val state = uiState.value
        val confirmation = state.pendingConfirmation ?: return
        if (state.saving || !_uiState.compareAndSet(state, state.copy(saving = true, notice = null))) return
        viewModelScope.launch {
            try {
                val now = dateUtil.now()
                val error = when (confirmation) {
                    is PlanDayUiState.Confirmation.Create -> confirmation.plans.firstNotNullOfOrNull { validator.validate(it, now) }
                    is PlanDayUiState.Confirmation.Edit   -> validator.validate(confirmation.plan, now)
                    is PlanDayUiState.Confirmation.Delete -> null
                }
                if (error != null) {
                    _uiState.update { it.copy(validationError = error) }
                    return@launch
                }

                val label = textResolver.gs(CoreUiStrings.plan_your_day)
                val result = when (confirmation) {
                    is PlanDayUiState.Confirmation.Create -> dispatcher.execute(ClientControlActionDispatcher.Command.CreatePlans(confirmation.plans), label) {
                        if (persistenceLayer.insertNewPlannedTreatments(confirmation.plans)) ActionProgress.Applied
                        else ActionProgress.Rejected(FailureReason.PlanChanged)
                    }

                    is PlanDayUiState.Confirmation.Edit -> dispatcher.execute(ClientControlActionDispatcher.Command.EditPlan(confirmation.plan), label) {
                        if (persistenceLayer.updatePlannedTreatment(confirmation.plan)) ActionProgress.Applied
                        else rejectSavedChange(confirmation.plan.planId)
                    }

                    is PlanDayUiState.Confirmation.Delete -> dispatcher.execute(
                        ClientControlActionDispatcher.Command.DeletePlan(confirmation.plan.planId, confirmation.plan.revision),
                        label
                    ) {
                        if (persistenceLayer.invalidatePlannedTreatment(confirmation.plan.planId, confirmation.plan.revision)) ActionProgress.Applied
                        else rejectSavedChange(confirmation.plan.planId)
                    }
                }
                when (result) {
                    ActionProgress.Applied -> completeConfirmation(confirmation)
                    is ActionProgress.Rejected -> showNotice(result.reason.failText())
                    is ActionProgress.Unconfirmed -> showNotice(result.reason.failText())
                    else -> showNotice(FailureReason.Internal.failText())
                }
            } catch (e: CancellationException) {
                showNotice(UiStrings.plan_save_unconfirmed)
                throw e
            } finally {
                _uiState.update { it.copy(saving = false, pendingConfirmation = null) }
            }
        }
    }

    fun cancelEditor() = _uiState.update { it.resetEditor().copy(notice = null) }

    private fun completeConfirmation(confirmation: PlanDayUiState.Confirmation) {
        _uiState.update { state ->
            when (confirmation) {
                is PlanDayUiState.Confirmation.Create -> {
                    val savedIds = confirmation.plans.map(PT::planId).toSet()
                    state.copy(draftPlans = state.draftPlans.filterNot { it.planId in savedIds })
                }
                is PlanDayUiState.Confirmation.Edit -> state.resetEditor()
                is PlanDayUiState.Confirmation.Delete ->
                    if (state.editingSavedPlan?.planId == confirmation.plan.planId) state.resetEditor() else state
            }
        }
    }

    private suspend fun rejectSavedChange(planId: String): ActionProgress.Rejected {
        val current = persistenceLayer.getPlannedTreatment(planId)
        return ActionProgress.Rejected(
            if (current != null && current.isValid && current.status != PT.Status.PLANNED) FailureReason.PlanAlreadyStarted
            else FailureReason.PlanChanged
        )
    }

    private fun showNotice(message: TextRef) {
        val text = textResolver.gs(message)
        _uiState.update { it.copy(notice = text) }
    }

    private fun dayStart(timestamp: Long): Long {
        val date = Instant.fromEpochMilliseconds(timestamp).toLocalDateTime(timeZone).date
        return date.atStartOfDayIn(timeZone).toEpochMilliseconds()
    }

    private fun nextDay(timestamp: Long): Long {
        val date = Instant.fromEpochMilliseconds(timestamp).toLocalDateTime(timeZone).date
        return date.plus(DatePeriod(days = 1)).atStartOfDayIn(timeZone).toEpochMilliseconds()
    }

    private fun PlanDayUiState.withMealTime(timestamp: Long): PlanDayUiState {
        val day = dayStart(timestamp)
        return copy(mealTimestamp = timestamp, selectedDay = day, savedPlans = if (day == selectedDay) savedPlans else emptyList())
    }

    private fun PlanDayUiState.withPlanForm(plan: PT) = withMealTime(plan.mealTimestamp).copy(
        plannedCarbs = plan.plannedCarbs,
        plannedInsulin = plan.plannedInsulin,
        insulinMinutesBefore = plan.insulinMinutesBefore,
        mealAlarm = plan.mealAlarm
    )

    private fun PlanDayUiState.resetEditor() = copy(
        editingDraftId = null,
        editingSavedPlan = null,
        plannedCarbs = 0,
        plannedInsulin = 0.0,
        insulinMinutesBefore = PlanDayUiState.DEFAULT_INSULIN_MINUTES_BEFORE,
        mealAlarm = false,
        validationError = null
    )

    private fun PT.withForm(state: PlanDayUiState) = copy(
        mealTimestamp = state.mealTimestamp,
        utcOffset = dateUtil.getTimeZoneOffsetMinutes(state.mealTimestamp) * 60_000L,
        plannedCarbs = state.plannedCarbs,
        plannedInsulin = state.plannedInsulin,
        insulinMinutesBefore = state.insulinMinutesBefore,
        mealAlarm = state.mealAlarm
    )

    private fun PlanDayUiState.toPlan(): PT = PT(
        mealTimestamp = mealTimestamp,
        plannedCarbs = plannedCarbs,
        plannedInsulin = plannedInsulin,
        insulinMinutesBefore = insulinMinutesBefore,
        mealAlarm = mealAlarm,
        utcOffset = dateUtil.getTimeZoneOffsetMinutes(mealTimestamp) * 60_000L
    )

    companion object {

        private const val MINUTE_MS = 60_000L
        private const val DEFAULT_MEAL_LEAD_MS = 60 * MINUTE_MS
        const val MAX_INSULIN_MINUTES_BEFORE = 180
    }
}
