package app.aaps.ui.compose.planDay

import androidx.compose.runtime.Immutable
import app.aaps.core.data.model.PT

@Immutable
data class PlanDayUiState(
    val selectedDay: Long = 0L,
    val mealTimestamp: Long = 0L,
    val plannedCarbs: Int = 0,
    val plannedInsulin: Double = 0.0,
    val insulinMinutesBefore: Int = DEFAULT_INSULIN_MINUTES_BEFORE,
    val mealAlarm: Boolean = false,
    val draftPlans: List<PT> = emptyList(),
    val savedPlans: List<PT> = emptyList(),
    val editingDraftId: String? = null,
    val editingSavedPlan: PT? = null,
    val pendingConfirmation: Confirmation? = null,
    val validationError: PlannedTreatmentValidator.Error? = null,
    val notice: String? = null,
    val saving: Boolean = false,
    val maxCarbs: Int = 0,
    val maxInsulin: Double = 0.0
) {

    val isEditing: Boolean get() = editingDraftId != null || editingSavedPlan != null

    sealed interface Confirmation {

        data class Create(val plans: List<PT>) : Confirmation
        data class Edit(val plan: PT) : Confirmation
        data class Delete(val plan: PT) : Confirmation
    }

    companion object {

        const val DEFAULT_INSULIN_MINUTES_BEFORE = 10
    }
}
