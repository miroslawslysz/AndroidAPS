package app.aaps.ui.compose.planDay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.data.format.NumberFormat
import app.aaps.core.data.model.PT
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTopAppBar
import app.aaps.core.ui.compose.DateTimeSection
import app.aaps.core.ui.compose.LabeledSwitch
import app.aaps.core.ui.compose.MasterOfflineBanner
import app.aaps.core.ui.compose.NumberInputRow
import app.aaps.core.ui.compose.bottomBarSafeArea
import app.aaps.core.ui.compose.clearFocusOnTap
import app.aaps.core.ui.compose.consumeOverscroll
import app.aaps.core.ui.compose.masterEditingEnabled
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.EventDatePicker
import app.aaps.ui.compose.EventTimePicker

// A 0.025 pump step is 0.0025 U with U10 insulin.
internal val plannedInsulinFormat = NumberFormat(minFractionDigits = 2, maxFractionDigits = 4)

@Composable
fun PlanDayScreen(
    viewModel: PlanDayViewModel = metroViewModel(),
    onNavigateBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val masterReachable = masterEditingEnabled()
    val canSave = masterEditingEnabled(ElementType.PLAN_DAY.role)
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var showMealTimePicker by rememberSaveable { mutableStateOf(false) }

    if (showDatePicker) {
        EventDatePicker(
            eventTimeMillis = state.mealTimestamp,
            onEventTimeChanged = viewModel::updateMealTime,
            onDismiss = { showDatePicker = false }
        )
    }
    if (showMealTimePicker) {
        EventTimePicker(
            eventTimeMillis = state.mealTimestamp,
            onEventTimeChanged = viewModel::updateMealTime,
            onDismiss = { showMealTimePicker = false }
        )
    }

    state.pendingConfirmation?.let { confirmation ->
        val plans = when (confirmation) {
            is PlanDayUiState.Confirmation.Create -> confirmation.plans
            is PlanDayUiState.Confirmation.Edit -> listOf(confirmation.plan)
            is PlanDayUiState.Confirmation.Delete -> listOf(confirmation.plan)
        }
        AlertDialog(
            onDismissRequest = viewModel::cancelConfirmation,
            title = {
                Text(
                    stringResource(
                        when (confirmation) {
                            is PlanDayUiState.Confirmation.Create -> UiStrings.plan_confirm_title
                            is PlanDayUiState.Confirmation.Edit -> UiStrings.plan_edit_confirm_title
                            is PlanDayUiState.Confirmation.Delete -> UiStrings.plan_delete_confirm_title
                        }
                    )
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium)
                ) {
                    MasterOfflineBanner(editingEnabled = masterReachable)
                    if (confirmation !is PlanDayUiState.Confirmation.Delete) PlanNotScheduledNotice()
                    plans.forEach { PlanSummary(plan = it, viewModel = viewModel) }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = viewModel::confirmPendingChange,
                    enabled = !state.saving && canSave
                ) { Text(stringResource(CoreUiStrings.confirm)) }
            },
            dismissButton = {
                TextButton(
                    onClick = viewModel::cancelConfirmation,
                    enabled = !state.saving
                ) { Text(stringResource(CoreUiStrings.cancel)) }
            }
        )
    }

    val focusManager = LocalFocusManager.current
    Scaffold(
        topBar = {
            AapsTopAppBar(
                title = { Text(stringResource(CoreUiStrings.plan_your_day)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack, enabled = !state.saving) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(CoreUiStrings.close)
                        )
                    }
                }
            )
        },
        bottomBar = {
            Button(
                onClick = {
                    focusManager.clearFocus()
                    viewModel.requestCreateConfirmation()
                },
                enabled = state.draftPlans.isNotEmpty() && !state.isEditing && !state.saving && canSave,
                modifier = Modifier
                    .fillMaxWidth()
                    .bottomBarSafeArea()
                    .padding(horizontal = AapsSpacing.extraLarge, vertical = AapsSpacing.medium)
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(AapsSpacing.extraLarge))
                Spacer(Modifier.size(AapsSpacing.small))
                Text(stringResource(UiStrings.plan_confirm_button))
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeOverscroll()
                .verticalScroll(rememberScrollState())
                .clearFocusOnTap(focusManager)
                .padding(horizontal = AapsSpacing.extraLarge, vertical = AapsSpacing.medium),
            verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium)
        ) {
            TextButton(onClick = { showDatePicker = true }) {
                Text(stringResource(UiStrings.plan_selected_day, viewModel.dateString(state.selectedDay)))
            }
            MasterOfflineBanner(editingEnabled = masterReachable)
            PlanNotScheduledNotice()

            key(state.editingDraftId, state.editingSavedPlan?.planId) {
                PlanEntryForm(
                    state = state,
                    viewModel = viewModel,
                    canSave = canSave,
                    onDateClick = { showDatePicker = true },
                    onTimeClick = { showMealTimePicker = true }
                )
            }

            state.validationError?.let { error ->
                Text(
                    text = stringResource(error.message()),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            state.notice?.let {
                Text(text = it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }

            if (state.draftPlans.isNotEmpty()) {
                Text(stringResource(UiStrings.plan_drafts), style = MaterialTheme.typography.titleMedium)
                state.draftPlans.forEach { plan ->
                    key(plan.planId) {
                        PlanItem(
                            plan = plan,
                            viewModel = viewModel,
                            actionsEnabled = true,
                            onEdit = { viewModel.editDraft(plan.planId) },
                            onDelete = { viewModel.removeDraft(plan.planId) }
                        )
                    }
                }
            }

            Text(stringResource(UiStrings.plan_saved), style = MaterialTheme.typography.titleMedium)
            if (state.savedPlans.isEmpty()) {
                Text(
                    text = stringResource(UiStrings.plan_no_saved_items),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                state.savedPlans.forEach { plan ->
                    key(plan.planId) {
                        PlanItem(
                            plan = plan,
                            viewModel = viewModel,
                            actionsEnabled = canSave && plan.status == PT.Status.PLANNED,
                            onEdit = { viewModel.editSavedPlan(plan.planId) },
                            onDelete = { viewModel.requestDeleteSavedPlan(plan.planId) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanNotScheduledNotice() {
    Text(
        text = stringResource(UiStrings.plan_not_scheduled_notice),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium
    )
}

@Composable
private fun PlanEntryForm(
    state: PlanDayUiState,
    viewModel: PlanDayViewModel,
    canSave: Boolean,
    onDateClick: () -> Unit,
    onTimeClick: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    var carbsInputError by remember { mutableStateOf(false) }
    var insulinInputError by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(
            modifier = Modifier.padding(AapsSpacing.extraLarge),
            verticalArrangement = Arrangement.spacedBy(AapsSpacing.small)
        ) {
            DateTimeSection(
                dateString = viewModel.dateString(state.mealTimestamp),
                timeString = viewModel.timeString(state.mealTimestamp),
                eventTimeChanged = false,
                onDateClick = onDateClick,
                onTimeClick = onTimeClick
            )
            NumberInputRow(
                labelRef = InterfacesStrings.carbs,
                value = state.plannedCarbs.toDouble(),
                onValueChange = { viewModel.updateCarbs(it.toInt()) },
                valueRange = 0.0..state.maxCarbs.toDouble(),
                step = 1.0,
                valueFormat = NumberFormat.INTEGER,
                unitLabel = CoreUiStrings.shortgramm,
                onInputErrorChange = { carbsInputError = it }
            )
            NumberInputRow(
                labelRef = CoreUiStrings.overview_insulin_label,
                value = state.plannedInsulin,
                onValueChange = viewModel::updateInsulin,
                valueRange = 0.0..state.maxInsulin,
                step = viewModel.bolusStep,
                valueFormat = plannedInsulinFormat,
                unitLabel = CoreUiStrings.insulin_unit_shortname,
                onInputErrorChange = { insulinInputError = it }
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)
            ) {
                Text(
                    text = stringResource(UiStrings.plan_insulin_before_meal),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge
                )
                IconButton(
                    onClick = { viewModel.updateInsulinMinutesBefore(state.insulinMinutesBefore - 1) },
                    enabled = state.insulinMinutesBefore > 0
                ) {
                    Icon(Icons.Default.Remove, contentDescription = stringResource(UiStrings.plan_decrease_lead_time))
                }
                Text(stringResource(UiStrings.plan_lead_time_value, state.insulinMinutesBefore))
                IconButton(
                    onClick = { viewModel.updateInsulinMinutesBefore(state.insulinMinutesBefore + 1) },
                    enabled = state.insulinMinutesBefore < PlanDayViewModel.MAX_INSULIN_MINUTES_BEFORE
                ) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(UiStrings.plan_increase_lead_time))
                }
            }

            val bolusTimestamp = state.mealTimestamp - state.insulinMinutesBefore * 60_000L
            val bolusDate = viewModel.dateString(bolusTimestamp)
            val mealDate = viewModel.dateString(state.mealTimestamp)
            Text(
                text = if (bolusDate == mealDate) {
                    stringResource(UiStrings.plan_bolus_time, viewModel.timeString(bolusTimestamp))
                } else {
                    stringResource(UiStrings.plan_bolus_date_time, bolusDate, viewModel.timeString(bolusTimestamp))
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LabeledSwitch(
                label = stringResource(UiStrings.plan_meal_alarm),
                checked = state.mealAlarm,
                onCheckedChange = viewModel::updateMealAlarm
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)
            ) {
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        viewModel.addOrUpdateDraft()
                    },
                    enabled = !carbsInputError && !insulinInputError && (state.editingSavedPlan == null || canSave)
                ) {
                    Text(
                        stringResource(
                            if (state.editingSavedPlan != null) UiStrings.plan_save_edit
                            else if (state.editingDraftId != null) UiStrings.plan_update_entry
                            else UiStrings.plan_add_entry
                        )
                    )
                }
                if (state.isEditing) {
                    TextButton(onClick = viewModel::cancelEditor) {
                        Text(stringResource(CoreUiStrings.cancel))
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanItem(
    plan: PT,
    viewModel: PlanDayViewModel,
    actionsEnabled: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AapsSpacing.medium),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = AapsSpacing.extraLarge, end = AapsSpacing.small, top = AapsSpacing.small, bottom = AapsSpacing.small),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AapsSpacing.extraSmall)) {
                Text(
                    text = stringResource(UiStrings.plan_meal_date_time, viewModel.dateString(plan.mealTimestamp), viewModel.timeString(plan.mealTimestamp)),
                    style = MaterialTheme.typography.titleSmall
                )
                if (plan.plannedCarbs > 0) Text(stringResource(InterfacesStrings.format_carbs, plan.plannedCarbs))
                if (plan.plannedInsulin > 0.0) PlannedInsulinAmount(plan.plannedInsulin)
                Text(
                    text = stringResource(
                        UiStrings.plan_item_bolus_time,
                        viewModel.dateString(plan.bolusTimestamp),
                        viewModel.timeString(plan.bolusTimestamp)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (plan.mealAlarm) {
                    Text(stringResource(UiStrings.plan_alarm_enabled), style = MaterialTheme.typography.bodySmall)
                }
                if (plan.status != PT.Status.PLANNED) {
                    Text(
                        stringResource(UiStrings.plan_not_editable),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            IconButton(onClick = onEdit, enabled = actionsEnabled) {
                Icon(Icons.Default.Edit, contentDescription = stringResource(UiStrings.plan_edit))
            }
            IconButton(onClick = onDelete, enabled = actionsEnabled) {
                Icon(Icons.Default.Delete, contentDescription = stringResource(CoreUiStrings.delete))
            }
        }
    }
}

@Composable
private fun PlanSummary(plan: PT, viewModel: PlanDayViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(AapsSpacing.extraSmall)) {
        Text(stringResource(UiStrings.plan_meal_date_time, viewModel.dateString(plan.mealTimestamp), viewModel.timeString(plan.mealTimestamp)))
        if (plan.plannedCarbs > 0) Text(stringResource(InterfacesStrings.format_carbs, plan.plannedCarbs))
        if (plan.plannedInsulin > 0.0) PlannedInsulinAmount(plan.plannedInsulin)
        Text(
            stringResource(
                UiStrings.plan_item_bolus_time,
                viewModel.dateString(plan.bolusTimestamp),
                viewModel.timeString(plan.bolusTimestamp)
            )
        )
        if (plan.mealAlarm) Text(stringResource(UiStrings.plan_alarm_enabled))
    }
}

@Composable
private fun PlannedInsulinAmount(insulin: Double) {
    Text(stringResource(CoreUiStrings.value_with_unit, plannedInsulinFormat.format(insulin), stringResource(CoreUiStrings.insulin_unit_shortname)))
}

private fun PlannedTreatmentValidator.Error.message(): TextRef = when (this) {
    PlannedTreatmentValidator.Error.EMPTY_PLAN            -> UiStrings.plan_empty_entry
    PlannedTreatmentValidator.Error.BOLUS_TIME_NOT_FUTURE -> UiStrings.plan_bolus_time_not_future
    PlannedTreatmentValidator.Error.INSULIN_NOT_ALLOWED   -> UiStrings.plan_insulin_limit
    PlannedTreatmentValidator.Error.CARBS_NOT_ALLOWED     -> UiStrings.plan_carbs_limit
}
