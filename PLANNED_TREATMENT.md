# Implementation Plan: Plan Your Day

## 1. Goal and Workflow

In the morning, the patient or caregiver plans several meals for the school day. Each entry contains the meal date and time, grams of carbohydrates, planned insulin, and how many minutes before the meal to deliver the insulin. After the list is confirmed:

1. Each entry is saved locally and in Nightscout as a `planned_treatment` event.
2. The patient's AAPS (master) creates a **scheduled task** for each entry. At `meal time − X min`, the task delivers a bolus through the pump. It also records the actual carbohydrates with the meal time. Both records go to Nightscout through the normal sync process.
3. The plan is then linked to the actual bolus and carbohydrate records. In the history and on the graph, it appears as **Completed from plan**: no longer gray, but still distinct from a regular entry.
4. Until it runs, the entry is marked **Planned**: gray on the graph and marked in the history. The patient and caregiver (AAPS Client) can edit or delete it.

Confirming the list opens one confirmation dialog with all times and doses. Accepting this dialog gives consent to automatic insulin delivery at the listed times. For this reason, each scheduled bolus repeats all the safety checks used for a regular bolus, as described in section 5.

## 2. Menu and Screen

- Add **Plan your day** as the third item in the treatment group in [TreatmentBottomSheet.kt](ui/src/commonMain/kotlin/app/aaps/ui/compose/treatmentsSheet/TreatmentBottomSheet.kt): below **Insulin** and **Carbs**, before the calculator. Use the same visibility rules as for **Insulin**: on the client, the caregiver role must allow boluses.
- Navigation: add a new route in [ElementNavigation.kt](appshell/src/commonMain/kotlin/app/aaps/appshell/navigation/ElementNavigation.kt) and [AppNavGraph.kt](appshell/src/commonMain/kotlin/app/aaps/appshell/navigation/AppNavGraph.kt). These are the only changes to existing menu and navigation UI files.
- The screen has a date picker at the top (today by default). Below it are a list sorted by meal time and a form for adding an entry:
  - **Meal time**: the entry date is the meal date.
  - **Carbs [g]**.
  - **Insulin [U]** (`planned_insulin`), using the pump's bolus step.
  - **Insulin X min before the meal**, default **10**, with `−`/`+` buttons like `TimeOffsetRow` in [CarbsDialogScreen.kt](ui/src/commonMain/kotlin/app/aaps/ui/compose/carbsDialog/CarbsDialogScreen.kt). Below the field, show the calculated bolus time and, if it falls on the previous day, its date.
  - **Time to eat alarm**: a switch like the one in the Carbs dialog, **off by default**. Unlike in the Carbs dialog, the switch does not turn on automatically for future carbs (`alarmAfterOffsetChange` from `CarbsDialogViewModel` is not used). Only the user can change it, separately for each entry.
- **Add to list** adds an entry to the draft on the screen. Each entry can be edited or deleted. The date picker filters saved plans, but the draft list shows all dates so users can see every entry that will be saved. **Confirm plan** opens a dialog with the full batch. When the user accepts it, check the times and limits again before saving the batch in one transaction. In Stage 3, saving syncs the plans but does not schedule insulin delivery. The screen and the confirmation both say so.
- Validation: the bolus time must be in the future. Insulin and carbs follow the same limits as in the Insulin and Carbs dialogs (`ConstraintsChecker.applyBolusConstraints` / `applyCarbsConstraints`). A warning for close bolus times is deferred until a spacing interval is defined.
- Add new files in the `app.aaps.ui.compose.planDay` package (`:ui/commonMain`): `PlanDayScreen`, `PlanDayViewModel`, `PlanDayUiState`, and `PlannedTreatmentValidator`. Add strings only to the English `values/strings.xml` and use them through `stringResource`. Use colors from `AapsTheme`. Reuse `clearFocusOnTap` and `DateTimeSection`.

## 3. Model and Local Storage

| Field | Meaning |
| --- | --- |
| `planId` | Fixed UUID assigned when the entry is created. It links the local entry, the Nightscout document, and the task. |
| `mealTimestamp`, `utcOffset` | Meal date and time, following the same convention as other AAPS records. |
| `plannedCarbs` | Grams of carbohydrates. |
| `plannedInsulin` | Planned insulin (`planned_insulin`). |
| `insulinMinutesBefore` | How many minutes before the meal to deliver insulin. Bolus time = `mealTimestamp − X min` (calculated, not stored separately). |
| `mealAlarm` | Whether the "Time to eat" alarm should sound at meal time. Defaults to `false`. Synced so the caregiver can see and change it. |
| `status` | `PLANNED`, `EXECUTING`, `EXECUTED`, `PARTIAL` (for example, carbs were recorded but the bolus was not delivered), `FAILED`, `SKIPPED`, `CANCELLED`. |
| `executedBolusId`, `executedCarbsId` | Links to the actual `BS` and `CA` records: local IDs and Nightscout IDs, so the client can also see the links. |
| `statusReason`, `executedAt` | Reason for a skip or failure and the time the plan ran. Used for notes in the history. |
| `revision`, `isValid`, `ids` (NS) | Version for sync and conflict handling, with soft deletion as in other tables. |

- Add a new `PT` domain model in `core:data`, a new entity and DAO in `database:impl`, and mapping in `database:persistence`, where domain and database models meet. Integration points: entity registration in [AppDatabase.kt](database/impl/src/commonMain/kotlin/app/aaps/database/AppDatabase.kt), migration in [DatabaseMigrations.kt](database/impl/src/commonMain/kotlin/app/aaps/database/di/DatabaseMigrations.kt), and new methods in `PersistenceLayer` (batch insert, update, invalidate, lookup by plan ID, and queries by meal time range and status). Use `observeChanges(PT::class)` for changes. Pending edits and deletes check and advance the revision in the same transaction. Lookup by plan ID includes soft-deleted entries.
- Database version 37 adds the plan table. Android, iOS, and desktop use the shared migration list.
- The plan **does not** affect IOB, COB, predictions, or the loop. A `PT` record is only a plan. Only `BS` and `CA` records created when the plan runs count as actual treatment.
- **Fork rule:** limit changes in upstream files (`AppDatabase`, `PersistenceLayer`, `Sources`, and Nightscout mappers) to a few lines for registration. Check the database version and migration at every upstream merge, since version numbers are the most likely source of conflicts here.

## 4. Nightscout and Roles

1. **Stage 0 — check on a test Nightscout instance:** use API v3 to save a document in `treatments` with `eventType: "planned_treatment"` and the fields `planned_carbs`, `planned_insulin`, `insulin_minutes_before`, `meal_alarm`, `plan_id`, `status`, `executed_bolus_id`, `executed_carbs_id`, and `revision`. Planned values **must not** go into the standard `carbs` or `insulin` fields, because Nightscout, other apps, and reports would count them as actual treatment. Check updates, deletions, incremental reads, and the initial download of documents dated in the future.

   **Stage 0 result (2026-12-14, local Docker: Nightscout 15.0.9, API v3 3.0.5, MongoDB 6.0.28) — passed on the server side:**
   - Create (`POST /api/v3/treatments`) returns 201. Read returns every custom field unchanged: `planned_carbs`, `planned_insulin`, `insulin_minutes_before`, `meal_alarm`, `plan_id`, `status`, `revision`.
   - A document dated 3 hours in the future is stored and read back without change.
   - Update (`PATCH`) works: `planned_insulin` 3.5 → 4, `revision` 1 → 2.
   - Incremental read (`/api/v3/treatments/history/{since}`) returns the changed document.
   - The standard `carbs` and `insulin` fields stay empty, also through API v1. Nightscout does not count the plan as real treatment.
   - Delete is a soft delete: `history` returns the document with `isValid: false`, so offline clients learn about the delete.
   - **Still open:** `executed_bolus_id` / `executed_carbs_id` were not sent in the test (expected to behave like the other custom fields); the first download of future documents by the AAPS client (`LoadTreatmentsRunner`) is checked in stage 2; there is no conditional write (no protection against two writers on the server), so conflicts are handled by the rule "only the master changes `status`" from point 4; how the document looks in the Nightscout web view was not checked.
   - Local setup for tests: Nightscout and MongoDB in Docker Compose outside the repository, phone connected through `adb reverse tcp:1337 tcp:1337`, URL `http://127.0.0.1:1337` (already allowed by `network_security_config.xml`, no code change needed). Keep the access token and API secret out of the repository.
2. `:core:nssdk`: add a `RemotePlannedTreatment` model and mapper (new files), with small changes in [RemoteTreatment.kt](core/nssdk/src/commonMain/kotlin/app/aaps/core/nssdk/remotemodel/RemoteTreatment.kt) and [TreatmentMapper.kt](core/nssdk/src/commonMain/kotlin/app/aaps/core/nssdk/mapper/TreatmentMapper.kt). Recognize `planned_treatment` **before** mapping bolus and carb records.
3. `:plugins:sync`: receive plans in [NsIncomingDataProcessor.kt](plugins/sync/src/commonMain/kotlin/app/aaps/plugins/sync/nsclientV3/NsIncomingDataProcessor.kt), send them in [DataSyncSelectorV3.kt](plugins/sync/src/commonMain/kotlin/app/aaps/plugins/sync/nsclientV3/DataSyncSelectorV3.kt), and check how [LoadTreatmentsRunner.kt](plugins/sync/src/commonMain/kotlin/app/aaps/plugins/sync/nsclientV3/workers/LoadTreatmentsRunner.kt) handles future dates. Match records by `planId` so retries do not create duplicates.
4. **Who controls the status:** only the master changes `status` and links to actual treatment records. The client can edit or delete an entry only while it is `PLANNED`. If a client change arrives after execution has started (`EXECUTING`/`EXECUTED`), the master rejects it, keeps its own state, and sends that state again. The client shows a message that the plan has already run.
5. Permissions: changing a plan on the client requires a caregiver role that allows boluses (`ClientRole`/`requiredRole`). The master checks this when it receives the change; hiding the button is not enough. Ignore and log changes from users without permission.

   **Stage 2 design:** A paired client sends signed create, edit, and delete requests through client control. The master checks the bolus role, limits, and revision before saving. Only the master publishes plan records. Clients verify the master's signature and reject older revisions.

   The master uses `plan_id` as the Nightscout v3 `PUT` identifier, so a retry uses the same document. Nightscout does not let an update change `date` or `utcOffset`: a plan keeps those original values for the server and sends the current meal time and offset in signed plan fields. A deleted plan is a signed `plan_deleted` record, so it remains visible to a client that was offline. The separate first plan search includes future meals without moving the regular treatment cursor. Database version 38 adds the saved upload revision for retries after a restart.

   Test the app against the local Nightscout server before using this feature on devices. The mock API tests do not replace that check.

## 5. Scheduled Execution on the Patient's AAPS

### 5.1 Scheduling

- Add a `PlannedTreatmentScheduler` interface in `core:interfaces/commonMain`. The Android implementation goes in `androidMain` (new files): use `AlarmManager.setExactAndAllowWhileIdle` (as in `EatReminderWatch`) with a receiver that starts execution in `appScope`. As a backup, check for overdue plans on each run of [KeepAliveWorker.kt](implementation/src/androidMain/kotlin/app/aaps/implementation/receivers/KeepAliveWorker.kt) and at app startup. Add a one-line call in the existing file.
- Add a `PlannedTreatmentCoordinator` class (`:implementation/commonMain`). It listens for `PT` changes in the database: set an alarm when a plan is added, reschedule it when a plan changes, and cancel it when a plan is deleted. Restore all alarms from the database after a restart or time zone change.
- Run the scheduler only on the master (`config.APS`). AAPS Client does not schedule alarms. On iOS, until there is an equally reliable implementation, make it **clear that execution is unavailable** rather than letting it do nothing without notice (the project's KMP rule). Planning and viewing can still be available.

### 5.2 Execution (`PlannedTreatmentExecutor`, New File in `:implementation`)

At `meal time − X min`:

1. Read the **current** version of the entry from the database. If it is deleted, has a different revision from the one used to set the alarm, or is no longer `PLANNED`, stop without taking action.
2. Set `EXECUTING` in a transaction (compare and update by `revision`). If the app restarts during execution or the alarm fires twice, the second run does nothing, so the bolus is not delivered twice.
3. Check the time window. If the scheduled bolus time was more than the allowed delay ago (proposed: 15 min, for example after the phone was off), **do not deliver** the overdue bolus. Set the status to `SKIPPED` and show a notification.
4. Use the existing, audited [MasterActionExecutor](core/interfaces/src/commonMain/kotlin/app/aaps/core/interfaces/bolus/MasterActionExecutor.kt) path: `prepareBatch(listOf(BatchAction.Bolus(insulin = plannedInsulin, carbs = plannedCarbs, carbsTimeOffsetMinutes = minutes from now to mealTimestamp, recordOnly = false, timestamp = now, alarm = mealAlarm, ...)))`, then `confirm(...)` with a new source, `Sources.PlannedTreatment` (one line in `Sources.kt`). This path checks the operating mode (loop suspended, pump disconnected), applies bolus and carb limits, pauses SMB, uses the pump queue and `UserEntryLogger`, and raises an alarm on a pump error. Do not create a separate path to the pump.
5. If `prepareBatch` returns `Error`/`NoAction` or `confirm` returns `NotAllowed`/`Cancelled`, set the status to `FAILED` with a reason and show a notification on the master. Sync the plan and its status to Nightscout so the caregiver can see it too. If the limits reduce the dose, deliver the reduced dose and note the change.
6. After `onSuccess`, save `executedBolusId`/`executedCarbsId` (the `BS` and `CA` records created by the executor), `executedAt`, and `EXECUTED`. If carbs were recorded but the bolus failed, or vice versa, set `PARTIAL`. The actual `BS` and `CA` records sync to Nightscout as usual, and the plan sends an update with the links.
7. Record carbs with the bolus, but use the future **meal time** as their timestamp, as with a positive time offset in the Carbs dialog. This lets COB and predictions account for the meal from the correct time.

### 5.3 Extra Safety Checks (To Be Confirmed in Section 7)

- Show a notification on the master and client X minutes before the bolus, with a **Skip** button. It sets the status to `CANCELLED`, but only while the entry is still `PLANNED`.
- Skip the bolus if BG is below the low threshold or is dropping fast. Do not record carbs automatically in this case. Show a notification asking the user to decide.
- Log each execution, skip, and error through `UserEntryLogger` with `Sources.PlannedTreatment`.

## 6. Treatment History and Graph

- **Treatment history** (Insulin/Carbs): add plans to [BolusCarbsViewModel.kt](ui/src/commonMain/kotlin/app/aaps/ui/compose/treatments/viewmodels/BolusCarbsViewModel.kt) and [BolusCarbsScreen.kt](ui/src/commonMain/kotlin/app/aaps/ui/compose/treatments/BolusCarbsScreen.kt). Use a separate component in a new `PlannedTreatmentRow` file for the plan row.
  - `PLANNED`: a gray background or border using a theme color (new `plannedTreatment` color in `AapsTheme`), a **Planned** label, meal time, bolus time, grams, units, and X minutes. Provide **Edit** (opens the same form as the plan screen) and **Delete** on the master and on clients with permission.
  - `EXECUTED`/`PARTIAL`: show the actual `BS` and `CA` records in their usual colors, grouped with the plan as in `MealLink`. Give the group a "from plan" icon or outline and a **Plan completed** note. Show any differences between planned and delivered amounts, for example after a dose reduction. The plan can no longer be edited, but the actual records can still be edited as usual.
  - `FAILED`/`SKIPPED`/`CANCELLED`: a gray row with the reason.
  - Deleting a plan does not delete the actual treatment records.
- **Graph**: add a layer for plan markers in [BgGraphCompose.kt](ui/src/commonMain/kotlin/app/aaps/ui/compose/overview/graphs/BgGraphCompose.kt) and [TreatmentBeltGraphCompose.kt](ui/src/commonMain/kotlin/app/aaps/ui/compose/overview/graphs/TreatmentBeltGraphCompose.kt). Put the drawing code in a new file and add only the call in the existing files.
  - `PLANNED`: show gray (semitransparent) markers for the bolus at the bolus time and carbs at the meal time, with labels showing their values.
  - After execution, remove the gray marker and add a "from plan" outline or icon in the `plannedTreatmentExecuted` color to the regular marker for the actual `BS` or `CA` record. Do not draw two markers for one actual record.
  - Do not rely on color alone. Use a different shape and label too.
- The same history and graph views work in AAPS Client, which gets the plan and links through Nightscout.

## 7. Decisions to Confirm Before Starting

| Question | Decision | Status |
| --- | --- | --- |
| Can an entry have only carbs or only insulin? | Yes. Set the missing part to 0 and skip that part when the plan runs. | Confirmed |
| Should carbs be recorded at bolus time with a meal timestamp, or only at meal time? | At bolus time with the meal timestamp (as in the Carbs dialog with a time offset). This uses one operation and makes the meal visible to predictions right away. | Confirmed |
| How late can a plan run? | 15 min. After that, set `SKIPPED` and show a notification without delivering insulin. | Confirmed |
| Should the pre-bolus notification let the user skip the bolus? | Yes, 5 min before the bolus, on both the master and client. | Confirmed |
| Should the bolus be skipped if BG is low? | Yes. If BG is below the low threshold in settings, do not deliver the bolus and show an urgent notification. | Confirmed |
| Who can edit on the client? | A caregiver role that can request a bolus. | Confirmed |
| Which Nightscout support is needed? | API v3 only, with no separate view in the Nightscout web dashboard. | Confirmed |

## 8. Implementation Order and Tests

| Stage | Scope | Tests / Exit Criteria |
| --- | --- | --- |
| 0 | Check Nightscout | **Done 2026-12-14 (Nightscout 15.0.9, API v3 3.0.5):** create, read, update, incremental read and soft delete of `planned_treatment` work; standard `carbs`/`insulin` stay empty. Open points are listed in section 4, point 1. |
| 1 | `PT` model, database, migration, `PersistenceLayer` | `commonTest`: validator (midnight, clock changes, X greater than the minutes since midnight at meal time, and boundary values) and entity mapping. Test that migration from the previous version keeps existing records. |
| 2 | Nightscout sync | Mapper tests: round trip, invalid data, and no mapping to `carbs`/`insulin`. Processor tests: create, edit, and delete in both directions; duplicates; rejection of a client edit after `EXECUTING`; and missing permissions. |
| 3 | Plan screen and menu | `PlanDayViewModel`: add, edit, and delete multiple entries; default of 10 min; `+`/`−`; alarm off by default and stays off when the user changes the time unless enabled manually; validation; and confirmation in one transaction. Test the order of the menu items. |
| 4 | Scheduling and execution | `PlannedTreatmentExecutor` with a mock `MasterActionExecutor` and a controlled clock: success → `EXECUTED` with links; `mealAlarm` passed unchanged to `BatchAction.Bolus.alarm` (`false` → no alarm); deleted or changed plan → no bolus; duplicate alarm → **one** `confirm`; overdue beyond the allowed delay → `SKIPPED` without a bolus; `Error`/`NotAllowed`/`Cancelled` → `FAILED`; partial success → `PARTIAL`; low BG → no bolus; client → no scheduler. `PlannedTreatmentCoordinator`: set, reschedule, cancel, and restore alarms after a restart. Avoid `advanceUntilIdle()` for tasks that reschedule themselves. |
| 5 | History and graph | ViewModel tests: grouping plans with actual records, status display, no duplicate markers, no plan editing after execution, and keeping actual records when a plan is deleted. |
| 6 | Manual acceptance testing | Use two phones (AAPS + AAPS Client), a test Nightscout instance, and a **virtual pump**. Test a day with several meals, a plan changed from the client, loss of network, and a phone restart before a bolus. Do not test on a pump used for treatment. |

Put logic tests in `commonTest` and Android-specific tests in the existing `androidHostTest` source sets. After each stage, run the tests for the changed modules. Before submitting, run the full CI suite from [unit-tests.yml](.github/workflows/unit-tests.yml) with `--continue`. Update `GraphScopeStabilityTest` and `prefs-schema.txt` if new bindings or settings are added. Run `compileKotlinIosArm64` for the changed KMP modules.

## 9. Fork Maintenance Rules

- Put new code in new files and new `...planDay` / `...plannedtreatment` packages in existing modules. Do not create a new Gradle module, since that would require new dependencies between modules.
- Change only the integration points in upstream files: menu, navigation, `Sources`, `AppDatabase`, migration, `PersistenceLayer`, Nightscout mappers, the graph layer call, the history row, and `KeepAliveWorker`. This document lists those points so conflicts are easy to check during a merge.
- Do not copy existing screens or bolus logic. All pump delivery goes through `MasterActionExecutor`.
