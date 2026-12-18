# Implementation Plan: Plan Your Day

## 1. Goal and Workflow

The patient or caregiver plans meals in advance. Each entry contains the meal date and time, grams of carbohydrates, and an editable insulin amount. An entry with insulin also has a lead time. After the list is confirmed:

1. Each entry is saved locally and in Nightscout as a `planned_treatment` event.
2. Stage 4 will test scheduling and outcomes with a fake executor on the Android master. It will not connect an alarm to real pump delivery or write simulated carbs to live treatment history.
3. A plan with a verified outcome links to the records created by that execution. History and the graph distinguish completed, partial, skipped, and unresolved plans from regular treatment.
4. An entry is marked **Planned** until execution starts or it moves to review. The patient and an authorized caregiver (AAPS Client) can edit or delete it while it is still planned.

The confirmation lists the exact amount, meal time, and bolus time for each entry. Stage 3 confirmations explicitly say they do not authorize delivery. The requirement for a new confirmation before any live scheduling, and the open safety decisions, are in section 5.

## 2. Menu and Screen

- Add **Plan your day** as the third item in the treatment group in [TreatmentBottomSheet.kt](ui/src/commonMain/kotlin/app/aaps/ui/compose/treatmentsSheet/TreatmentBottomSheet.kt): below **Insulin** and **Carbs**, before the calculator. Use the same visibility rules as for **Insulin**: on the client, the caregiver role must allow boluses.
- Navigation: add a new route in [ElementNavigation.kt](appshell/src/commonMain/kotlin/app/aaps/appshell/navigation/ElementNavigation.kt) and [AppNavGraph.kt](appshell/src/commonMain/kotlin/app/aaps/appshell/navigation/AppNavGraph.kt). These are the only changes to existing menu and navigation UI files.
- The screen has a date picker at the top (today by default). Below it are a list sorted by meal time and a form for adding an entry:
  - **Meal time**: the entry date is the meal date.
  - **Carbs [g]**.
  - **Insulin [U]** (`planned_insulin`), using the pump's bolus step. Prefill an **Estimated meal dose** from the entered carbs and the active profile's carb ratio for the planned meal time. Do not use current BG, BG trend, COB, or IOB to estimate a future meal dose. The user can edit the amount or choose **Use estimate** again. Update an untouched estimate when carbs or meal time change, but never overwrite an amount entered by the user. If there is no valid profile for the estimate, explain why and block saving; do not prefill zero.
  - **Insulin X min before the meal**, default **10**, with `−`/`+` buttons like `TimeOffsetRow` in [CarbsDialogScreen.kt](ui/src/commonMain/kotlin/app/aaps/ui/compose/carbsDialog/CarbsDialogScreen.kt). Below the field, show the calculated bolus time and, if it falls on the previous day, its date.
  - Hide the insulin lead-time field for an explicit carbs-only plan. Its scheduled time is the meal time. An insulin-only plan remains supported.
  - **Time to eat alarm**: a switch like the one in the Carbs dialog, **off by default**. Unlike in the Carbs dialog, the switch does not turn on automatically for future carbs (`alarmAfterOffsetChange` from `CarbsDialogViewModel` is not used). Only the user can change it, separately for each entry. This is separate from the five-minute **Skip** reminder.
- **Add to list** adds an entry to the draft on the screen. Each entry can be edited or deleted. The date picker filters saved plans, but the draft list shows all dates so users can see every entry that will be saved. **Confirm plan** opens a dialog with the full batch. When the user accepts it, check the times and limits again before saving the batch in one transaction. In Stage 3, saving syncs the plans but does not schedule insulin delivery. The screen and the confirmation both say so.
- Validation: the scheduled time must be in the future. Insulin and carbs follow the same limits as in the Insulin and Carbs dialogs (`ConstraintsChecker.applyBolusConstraints` / `applyCarbsConstraints`). Reject a save if two insulin plans have the same scheduled bolus time, including a conflict with an existing plan. Show both entries and do not merge them. Test nearby, nonidentical times in simulation; there is no agreed live spacing rule yet.
- Add new files in the `app.aaps.ui.compose.planDay` package (`:ui/commonMain`): `PlanDayScreen`, `PlanDayViewModel`, `PlanDayUiState`, and `PlannedTreatmentValidator`. Add strings only to the English `values/strings.xml` and use them through `stringResource`. Use colors from `AapsTheme`. Reuse `clearFocusOnTap` and `DateTimeSection`.

## 3. Model and Local Storage

| Field | Meaning |
| --- | --- |
| `planId` | Fixed UUID assigned when the entry is created. It links the local entry, the Nightscout document, and the task. |
| `mealTimestamp`, `utcOffset` | Meal date and time, following the same convention as other AAPS records. |
| `plannedCarbs` | Grams of carbohydrates. |
| `plannedInsulin` | Exact amount confirmed by the user (`planned_insulin`). A later profile change does not recalculate it. Safety limits can still reduce or block it. |
| `insulinMinutesBefore` | Lead time for insulin plans. Bolus time = `mealTimestamp − X min`. For a carbs-only plan the lead time is not used. |
| `mealAlarm` | Whether the "Time to eat" alarm should sound at meal time. Defaults to `false`. Synced so the caregiver can see and change it. |
| `status` | `PLANNED`, `EXECUTING`, `NEEDS_REVIEW`, `EXECUTED`, `PARTIAL`, `FAILED`, `SKIPPED`, `CANCELLED`. In `NEEDS_REVIEW`, the reason must distinguish **not sent** from **delivery unknown**. Only a hold with a known unsent command can be confirmed. |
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
4. **Who controls the status:** only the master changes `status` and links to actual treatment records. The client can edit or delete an entry only while it is `PLANNED`. If a client change arrives after the plan is no longer editable, the master rejects it, keeps its state, and sends that state again. The client explains why the change was rejected. A caregiver with bolus permission can request **Skip** or confirm a manual-bolus hold, but the master checks the plan state, revision, deadline, and permission. A request is pending until the master confirms it; a late or rejected request is not shown as successful.
5. Permissions: changing a plan on the client requires a caregiver role that allows boluses (`ClientRole`/`requiredRole`). The master checks this when it receives the change; hiding the button is not enough. Ignore and log changes from users without permission.

   **Stage 2 design:** A paired client sends signed create, edit, and delete requests through client control. The master checks the bolus role, limits, and revision before saving. Only the master publishes plan records. Clients verify the master's signature and reject older revisions.

   The master uses `plan_id` as the Nightscout v3 `PUT` identifier, so a retry uses the same document. Nightscout does not let an update change `date` or `utcOffset`: a plan keeps those original values for the server and sends the current meal time and offset in signed plan fields. A deleted plan is a signed `plan_deleted` record, so it remains visible to a client that was offline. The separate first plan search includes future meals without moving the regular treatment cursor. Database version 38 adds the saved upload revision for retries after a restart.

   Test the app against the local Nightscout server before using this feature on devices. The mock API tests do not replace that check.

## 5. Android Scheduling and Simulated Execution

Scheduling is Android-only. Put scheduling code in `androidMain` and its tests in `androidHostTest`. Do not implement or test scheduling on iOS or desktop. The existing shared Stage 3 screens and records are for planning only; they do not enable scheduling on any platform.

Stage 4 uses a controlled clock, a fake executor with no pump access, and isolated treatment records. Do not enable live delivery or write simulated records to a user's treatment history. Simulation results do not settle the live safety decisions in section 7.

### 5.1 Scheduling

- The `PlannedTreatmentScheduler` and `PlannedTreatmentCoordinator` run on the Android master only. AAPS Client does not schedule execution. The intended Android timer is an exact alarm; the [KeepAliveWorker.kt](implementation/src/androidMain/kotlin/app/aaps/implementation/receivers/KeepAliveWorker.kt) and startup checks are backups, not a guarantee of timing. Stage 4 must not connect these entry points to a real pump.
- Set, reschedule, or cancel timers when the plan changes. After restart, restore eligible plans, but do not replay work whose command may already have been sent. A time zone change keeps the same confirmed moment and updates the local time shown on screen.
- Block scheduled saving if the Android master cannot set exact alarms and explain how to restore permission. If permission is lost after saving, make the problem visible. Do not use the backup to execute while permission is missing. When permission returns, restore future plans only; do not catch up on entries missed during the gap.
- Keep Stage 3 entries valid in the emulator for testing. If a live version is ever enabled, a previously saved entry whose confirmation said **no automatic delivery** needs fresh consent before it can schedule a dose.

### 5.2 Timing, Holds, and Skip

- Read the current plan and reject a stale revision, a deleted entry, or a plan that is not eligible. Claim it with an atomic revision check. Duplicate timers, duplicate confirmations, restarts, and a race with **Skip** must not send a second command.
- The original deadline is **15 minutes after the scheduled bolus time**. Apply it when a new command would be sent, not just when the alarm fires. After the deadline, expire the plan and notify the user. A deadline crossing does not cancel an already sent command or justify sending it again.
- Offer **Skip** five minutes ahead on the Android master and on a connected Android client. A missed reminder or offline client does not by itself block the plan in simulation. The confirmation must say the reminder is not guaranteed. A Skip request does not take effect until the master accepts it while the plan is still eligible. Tell the client if it was too late.
- Hold a plan for review if a manual bolus is queued or running, or if the pump confirms that manual insulin was delivered in the **10 minutes before** the scheduled time. Do not replace the manual bolus. This hold means the scheduled command was **not sent**. The master or an authorized client can confirm that same plan once, subject to current safety checks and the original deadline. Show the planned amount, hold reason, known manual dose, and time remaining. Do not send from a notification tap. If the hold expires unconfirmed, record **neither insulin nor carbs**.
- In the simulator, an SMB does not cancel a plan or put it into review. Do not interrupt the SMB or overlap pump commands. Model waiting for the pump to become free, then apply the checks and the original deadline. Test a plan that becomes eligible after the meal time but within the deadline. These are simulation cases, not approved live rules.

### 5.3 Safety Checks and Outcomes in Simulation

- For an insulin plan, use the existing APS freshness check and require a trend based on real readings with valid timestamps. A gap-filled sample or a default zero trend is not proof of a usable trend. Test a skip for missing, stale, invalid, or insufficient BG data. Test the configured low BG limit as well as the proposed simulator cases: BG below 65 mg/dL, or BG below 100 mg/dL and falling at least 5 mg/dL per minute. Respect the trend's units. These are simulator test cases, not live dosing rules.
- If a BG check blocks the plan, or a safety limit reduces intended insulin to zero, record neither part and explain why. If a limit lowers the dose but the approved reduced amount is confirmed delivered, show both amounts. A profile change after saving does not silently alter the confirmed amount.
- Record only verified outcomes and exact record IDs from the write path. [MasterActionExecutor](core/interfaces/src/commonMain/kotlin/app/aaps/core/interfaces/bolus/MasterActionExecutor.kt) reports a bolus stop request as a cancellation, not a success or proof of zero delivery. Its callback still does not carry the treatment IDs or distinguish all partial outcomes. Do not match by nearby timestamps. Any future live work must preserve the existing treatment path and its safety checks rather than invent a separate path to the pump.
- Use `EXECUTED` when all approved parts are confirmed, `PARTIAL` when only part is confirmed, and `FAILED` when a failure is known and neither part was recorded. If a command may have been sent but the delivery result is unknown, use `NEEDS_REVIEW` and notify the user. Never retry that command. Only exact evidence can resolve the unknown outcome.
- Use the planned **meal timestamp** for simulated carb records, including for a carbs-only plan. In simulation, test one carb record even if a command sent to the fake pump delivers a partial dose, delivers no insulin, or loses its reply. Keep the confirmed insulin amount or the unknown outcome visible separately. Do not log carbs when the plan was skipped by a safety check or its unconfirmed hold expired.
- If the user already logged the carbs, allow an explicit link to that record instead of creating another. Flag a possible duplicate for review; do not silently merge records based on time or amount. Pass the optional meal alarm flag unchanged; a false flag must not schedule an eat reminder.
- Surface skips, holds, and failures with a reason on the master and in synced plan status. Keep a log of decisions and outcomes. Keep simulator records separate from live treatment history and sync.

## 6. Treatment History and Graph

- **Treatment history** (Insulin/Carbs): add plans to [BolusCarbsViewModel.kt](ui/src/commonMain/kotlin/app/aaps/ui/compose/treatments/viewmodels/BolusCarbsViewModel.kt) and [BolusCarbsScreen.kt](ui/src/commonMain/kotlin/app/aaps/ui/compose/treatments/BolusCarbsScreen.kt). Use a separate component in a new `PlannedTreatmentRow` file for the plan row.
  - `PLANNED`: a gray background or border using a theme color (new `plannedTreatment` color in `AapsTheme`), a **Planned** label, meal time, bolus time, grams, units, and X minutes. Provide **Edit** (opens the same form as the plan screen) and **Delete** on the master and on clients with permission.
  - `EXECUTED`/`PARTIAL`: show the actual `BS` and `CA` records in their usual colors, grouped with the plan as in `MealLink`. Give the group a "from plan" icon or outline and a **Plan completed** note. Show any differences between planned and delivered amounts, for example after a dose reduction. The plan can no longer be edited, but the actual records can still be edited as usual.
  - `NEEDS_REVIEW`: show whether the scheduled dose was not sent or delivery is unknown. Show a confirmation action only for a confirmable hold that is still in time.
  - `FAILED`/`SKIPPED`/`CANCELLED`: a gray row with the reason.
  - Deleting a plan does not delete the actual treatment records.
- **Graph**: add a layer for plan markers in [BgGraphCompose.kt](ui/src/commonMain/kotlin/app/aaps/ui/compose/overview/graphs/BgGraphCompose.kt) and [TreatmentBeltGraphCompose.kt](ui/src/commonMain/kotlin/app/aaps/ui/compose/overview/graphs/TreatmentBeltGraphCompose.kt). Put the drawing code in a new file and add only the call in the existing files.
  - `PLANNED`: show gray (semitransparent) markers for the bolus at the bolus time and carbs at the meal time, with labels showing their values.
  - After execution, remove the gray marker and add a "from plan" outline or icon in the `plannedTreatmentExecuted` color to the regular marker for the actual `BS` or `CA` record. Do not draw two markers for one actual record.
  - Do not rely on color alone. Use a different shape and label too.
- The same history and graph views work in AAPS Client, which gets the plan and links through Nightscout.

## 7. Scope Before Live Delivery

The decisions in section 5 are enough to write the Android simulator tests. They do not authorize unattended delivery on a real pump. Before live delivery can be considered, review:

- The BG and trend rules, the interaction between a fixed planned dose and insulin delivered by an SMB or recent correction, and safe spacing between nearby plans.
- Delivery after meal time, when the app cannot tell whether the user already ate or took insulin for that meal.
- When a planned meal may become an actual carb record. Logging carbs after partial, zero, or unknown delivery can affect COB and the loop and does not prove that the meal was eaten.
- Consent and recovery when the master could not post the Skip reminder, exact scheduling permission was lost, or an older confirmation did not authorize delivery.
- Verified outcomes from the existing treatment path, including exact record links, interruption or restart after the command was sent, and a clear way to review an unknown result without retrying it.

Nightscout support remains API v3 only. Editing or confirming on a client requires a caregiver role that allows boluses. The master is the only authority for execution and results.

## 8. Implementation Order and Tests

| Stage | Scope | Tests / Exit Criteria |
| --- | --- | --- |
| 0 | Check Nightscout | **Done 2026-12-14 (Nightscout 15.0.9, API v3 3.0.5):** create, read, update, incremental read and soft delete of `planned_treatment` work; standard `carbs`/`insulin` stay empty. Open points are listed in section 4, point 1. |
| 1 | `PT` model, database, migration, `PersistenceLayer` | `commonTest`: validator (midnight, clock changes, X greater than the minutes since midnight at meal time, and boundary values) and entity mapping. Test that migration from the previous version keeps existing records. |
| 2 | Nightscout sync | Mapper tests: round trip, invalid data, and no mapping to `carbs`/`insulin`. Processor tests: create, edit, and delete in both directions; duplicates; rejection of a client edit after `EXECUTING`; and missing permissions. |
| 3 | Plan screen and menu | `PlanDayViewModel`: add, edit, and delete multiple entries; default of 10 min; `+`/`−`; alarm off by default and stays off when the user changes the time unless enabled manually; validation; and confirmation in one transaction. Test the order of the menu items. |
| 4 | Android scheduler and simulated execution | Use a fake executor and a controlled clock. Test estimate updates and manual edits, missing profile, same-time conflicts, timer set/change/cancel/restore, permission loss and return, time zone changes, client without a scheduler, stale plans, duplicate alarms and confirmations, late Skip, holds and expiry, SMB and adjacent plans, BG and zero-dose guards, carb timestamp and de-duplication, alarm flag, and exact links for known, partial, and unknown outcomes. Verify the simulator cannot send real pump commands or write to live treatment history. Avoid `advanceUntilIdle()` for tasks that reschedule themselves. |
| 5 | History and graph | ViewModel tests: grouping plans with actual records, status display, no duplicate markers, no plan editing after execution, and keeping actual records when a plan is deleted. |
| 6 | Manual acceptance testing | Use two phones (AAPS + AAPS Client), a test Nightscout instance, and a **virtual pump**. Test a day with several meals, a plan changed from the client, loss of network, and a phone restart before a bolus. Do not test on a pump used for treatment. |

Keep scheduling tests in `androidHostTest`, including the simulator tests. Do not add scheduling tests to `commonTest`, run them on iOS, or require an iOS build for Stage 4. For changes to the shared planning or sync code in other stages, use the normal module and CI checks from [unit-tests.yml](.github/workflows/unit-tests.yml). Update `GraphScopeStabilityTest` and `prefs-schema.txt` if new bindings or settings are added.

The [Stage 4 Android host tests](implementation/src/androidHostTest/kotlin/app/aaps/implementation/plannedtreatment/PlannedTreatmentSimulatorTest.kt) use test-only timers, storage, and results. They exercise schedule changes, restart, Skip, duplicate alarms, the deadline, hold confirmation or expiry, and how known, partial, failed, and unknown outcomes appear. They do not test Android alarm delivery, a real database restart, pump outcomes, or live treatment writes.

## 9. Fork Maintenance Rules

- Put new code in new files and new `...planDay` / `...plannedtreatment` packages in existing modules. Do not create a new Gradle module, since that would require new dependencies between modules.
- Change only the integration points in upstream files: menu, navigation, `Sources`, `AppDatabase`, migration, `PersistenceLayer`, Nightscout mappers, the graph layer call, the history row, and `KeepAliveWorker`. This document lists those points so conflicts are easy to check during a merge.
- Do not copy existing screens or bolus logic. All pump delivery goes through `MasterActionExecutor`.
