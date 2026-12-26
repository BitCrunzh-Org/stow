package app.stow.server.db

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.datetime.date
import org.jetbrains.exposed.v1.datetime.datetime
import org.jetbrains.exposed.v1.datetime.time
import kotlin.time.Instant

/*
 * Exposed table objects for the schema in `db/migration/` (V1 and later)
 * (AC-3, ADR-0005). They describe that schema exactly; Flyway, not Exposed,
 * creates and changes it. Column comments live in the migration.
 */

/** All Stow tables, in the order the migrations create them. */
object Tables {
    val all: List<Table> =
        listOf(
            Accounts,
            Sessions,
            SignInTokens,
            Tasks,
            Occurrences,
            PlanSettings,
            Moves,
            Signals,
            AppliedActions,
            ChangeLog,
            ViewSettings,
            ReminderSettings,
            CheckIns,
            Subtasks,
            SubtaskDone,
            SubtaskHistory,
            HelperInvitationsTable,
            HelperConnectionsTable,
            HelperRequestsTable,
            HelperEndNotesTable,
            HelperActivityTable,
            HelperAlertsTable,
            HelperHandledTable,
            HelperProposalsTable,
        )
}

private const val BIN = "utf8mb4_bin"
private const val EMAIL_LENGTH = 254
private const val NICKNAME_LENGTH = 100
private const val HASH_LENGTH = 32
private const val ID_LENGTH = 64
private const val TIME_ZONE_LENGTH = 64
private const val REPEAT_WEEKDAYS_LENGTH = 80
private const val LENGTH_8 = 8
private const val LENGTH_16 = 16
private const val LENGTH_20 = 20
private const val LENGTH_24 = 24
private const val LENGTH_32 = 32
private const val LENGTH_40 = 40
private const val SUBTASK_TITLE_LENGTH = 80
private const val PERMISSIONS_LENGTH = 255

/**
 * A point in time in a UTC `DATETIME(6)` column. Stored as its UTC wall time,
 * whatever the JVM default time zone; every point-in-time column uses this.
 */
internal fun Table.utcInstant(name: String): Column<Instant> =
    datetime(name).transform(
        wrap = { it.toInstant(TimeZone.UTC) },
        unwrap = { it.toLocalDateTime(TimeZone.UTC) },
    )

private fun Table.binId(name: String): Column<String> = varchar(name, ID_LENGTH, BIN)

private fun Table.code(
    name: String,
    length: Int,
): Column<String> = varchar(name, length, BIN)

object Accounts : Table("accounts") {
    val id = long("id").autoIncrement()
    val email = varchar("email", EMAIL_LENGTH, BIN)
    val nickname = varchar("nickname", NICKNAME_LENGTH)
    val createdAt = utcInstant("created_at")
    override val primaryKey = PrimaryKey(id)
}

object Sessions : Table("sessions") {
    val id = long("id").autoIncrement()
    val tokenHash = binary("token_hash", HASH_LENGTH)
    val accountId = long("account_id")
    val createdAt = utcInstant("created_at")
    val lastUsedAt = utcInstant("last_used_at")
    override val primaryKey = PrimaryKey(id)
}

object SignInTokens : Table("sign_in_tokens") {
    val id = long("id").autoIncrement()
    val tokenHash = binary("token_hash", HASH_LENGTH)
    val email = varchar("email", EMAIL_LENGTH, BIN)
    val createdAt = utcInstant("created_at")
    val expiresAt = utcInstant("expires_at")
    val usedAt = utcInstant("used_at").nullable()
    override val primaryKey = PrimaryKey(id)
}

object Tasks : Table("tasks") {
    val accountId = long("account_id")
    val id = binId("id")
    val title = text("title")
    val note = text("note").nullable()
    val startDate = date("start_date")
    val taskType = code("task_type", LENGTH_16)
    val timeMode = code("time_mode", LENGTH_16)
    val fixedTime = time("fixed_time").nullable()
    val preferredTime = code("preferred_time", LENGTH_16)
    val durationMinutes = integer("duration_minutes")
    val anchored = bool("anchored")
    val priority = code("priority", LENGTH_8)
    val energy = byte("energy")
    val restAfterMinutes = integer("rest_after_minutes")
    val repeatKind = code("repeat_kind", LENGTH_20)
    val repeatN = short("repeat_n").nullable()
    val repeatWeekdays = code("repeat_weekdays", REPEAT_WEEKDAYS_LENGTH).nullable()
    val cancelNearKind = code("cancel_near_kind", LENGTH_16)
    val cancelNearDays = integer("cancel_near_days").nullable()
    val doneBy = date("done_by").nullable()
    val autoMoveOff = bool("auto_move_off")
    val alertHelperAfterMinutes = integer("alert_helper_after_minutes").nullable()
    val ifNotDone = code("if_not_done", LENGTH_24)
    val isPrivate = bool("is_private")

    /** The account id of the helper who added the task, null for the user (V15, spec 005 AC-30). */
    val addedByHelper = long("added_by_helper").nullable()

    /** That helper's nickname when they added it, which stays (V22, spec 005 AC-41). */
    val addedByName = varchar("added_by_name", NICKNAME_LENGTH).nullable()

    /** When a fixed-time task reminds (V6, spec 004 AC-1); the own reminder is for open tasks only. */
    val remindBefore = code("remind_before", LENGTH_8).default("AT_TIME")
    val ownReminder = time("own_reminder").nullable()

    /** The task's Mulberry pictogram name (V10, spec 003 AC-52); task content, never logged. */
    val pictogram = code("pictogram", ID_LENGTH).nullable()
    val createdAt = utcInstant("created_at")
    val updatedAt = utcInstant("updated_at")
    override val primaryKey = PrimaryKey(accountId, id)
}

object Occurrences : Table("occurrences") {
    val accountId = long("account_id")
    val id = binId("id")
    val taskId = binId("task_id")
    val repeatDate = date("repeat_date")
    val plannedDate = date("planned_date")
    val plannedTime = time("planned_time").nullable()
    val status = code("status", LENGTH_16)
    val moveCount = integer("move_count")
    val handPlaced = bool("hand_placed")

    /** Wall-clock time in the user's time zone, not UTC (see the migration). */
    val waitingSince = datetime("waiting_since").nullable()
    val notMoved = bool("not_moved")
    val postponedTo = time("postponed_to").nullable()

    /** Re-planned by hand after it expired: ignores its task's Done by date (V3, AC-15). */
    val ignoresDoneBy = bool("ignores_done_by").default(false)

    /** The values changed for this one time (V4, spec 003 AC-48); null is "same as the series". Task text. */
    val overrideTitle = text("override_title").nullable()
    val overrideEnergy = byte("override_energy").nullable()
    val overrideDurationMinutes = integer("override_duration_minutes").nullable()
    val overrideNote = text("override_note").nullable()

    /** The own reminder changed for this one time (V6, spec 004 AC-2). */
    val overrideOwnReminder = time("override_own_reminder").nullable()

    /** What a Done occurrence was before its mark, and when a mark was taken back (V24, spec 003 AC-39a). */
    val beforeDoneStatus = code("before_done_status", LENGTH_16).nullable()
    val beforeDoneWaitingSince = datetime("before_done_waiting_since").nullable()
    val takenBackAt = datetime("taken_back_at").nullable()
    val updatedAt = utcInstant("updated_at")
    override val primaryKey = PrimaryKey(accountId, id)
}

object PlanSettings : Table("plan_settings") {
    val accountId = long("account_id")
    val timeZone = code("time_zone", TIME_ZONE_LENGTH)
    val gracePeriodMinutes = integer("grace_period_minutes")
    val lookAheadDays = integer("look_ahead_days")
    val autoMove = bool("auto_move")
    val cancelNearNextRepeatDays = integer("cancel_near_next_repeat_days").nullable()
    val askAfterMoves = integer("ask_after_moves")
    val lateMarkingDays = integer("late_marking_days")
    val timesOfDay = text("times_of_day", BIN)
    val wakingHours = text("waking_hours", BIN)
    val dayLimits = text("day_limits", BIN)
    val busyBlocks = text("busy_blocks", BIN)

    /** When missed tasks are re-planned (V25, spec 003 AC-41a). */
    val missedTasks = code("missed_tasks", LENGTH_32)
    val updatedAt = utcInstant("updated_at")
    override val primaryKey = PrimaryKey(accountId)
}

object Moves : Table("moves") {
    val accountId = long("account_id")
    val id = long("id").autoIncrement()
    val taskId = binId("task_id")
    val fromDate = date("from_date")
    val fromTime = time("from_time").nullable()
    val toKind = code("to_kind", LENGTH_16)
    val toDate = date("to_date").nullable()
    val toTime = time("to_time").nullable()
    val reason = code("reason", LENGTH_24)
    val reasonDate = date("reason_date").nullable()
    val reasonTaskId = binId("reason_task_id").nullable()
    val actor = code("actor", LENGTH_16)

    /** The nickname of the helper who made the move, as it was then (V22, spec 005 AC-41). */
    val movedByName = varchar("moved_by_name", NICKNAME_LENGTH).nullable()
    val madeAt = utcInstant("made_at")

    /** The account and client action id of the push that made the move (V17, spec 005 AC-34). */
    val pushedBy = long("pushed_by").nullable()
    val pushActionId = binId("push_action_id").nullable()
    override val primaryKey = PrimaryKey(id)
}

object Signals : Table("signals") {
    val accountId = long("account_id")
    val id = long("id").autoIncrement()
    val taskId = binId("task_id")
    val kind = code("kind", LENGTH_32)
    val signalDate = date("signal_date")
    val repeatDate = date("repeat_date").nullable()
    val createdAt = utcInstant("created_at")
    override val primaryKey = PrimaryKey(id)
}

object AppliedActions : Table("applied_actions") {
    val accountId = long("account_id")
    val clientActionId = binId("client_action_id")
    val outcome = code("outcome", LENGTH_16)
    val rejectReason = code("reject_reason", LENGTH_40).nullable()
    val appliedAt = utcInstant("applied_at")
    override val primaryKey = PrimaryKey(accountId, clientActionId)
}

object ChangeLog : Table("change_log") {
    val accountId = long("account_id")
    val seq = long("seq")
    val entityKind = code("entity_kind", LENGTH_16)
    val entityId = binId("entity_id")
    val deleted = bool("deleted")
    val changedAt = utcInstant("changed_at")
    override val primaryKey = PrimaryKey(accountId, seq)
}

/** One row of view settings per account, as `ViewSettingsDto` JSON (V5, spec 003 AC-49). */
object ViewSettings : Table("view_settings") {
    val accountId = long("account_id")
    val settings = text("settings", BIN)
    val updatedAt = utcInstant("updated_at")
    override val primaryKey = PrimaryKey(accountId)
}

/** One row of reminder settings per account, as `ReminderSettingsDto` JSON (V7, spec 004 AC-3). */
object ReminderSettings : Table("reminder_settings") {
    val accountId = long("account_id")
    val settings = text("settings", BIN)
    val updatedAt = utcInstant("updated_at")
    override val primaryKey = PrimaryKey(accountId)
}

/** One answered or dismissed check-in per account, kind, task ('' for none) and day (V8, spec 004 AC-17 to AC-20). */
object CheckIns : Table("check_ins") {
    val accountId = long("account_id")
    val id = long("id").autoIncrement()
    val kind = code("kind", LENGTH_16)
    val taskId = binId("task_id")
    val checkDate = date("check_date")
    val answer = code("answer", LENGTH_16).nullable()
    val createdAt = utcInstant("created_at")
    override val primaryKey = PrimaryKey(id)
}

/** The ordered subtask list of a task, position 0 first (V11, spec 006 AC-1, AC-2). Titles are task content. */
object Subtasks : Table("subtasks") {
    val accountId = long("account_id")
    val taskId = binId("task_id")
    val id = binId("id")
    val title = varchar("title", SUBTASK_TITLE_LENGTH)
    val position = short("position")
    override val primaryKey = PrimaryKey(accountId, taskId, id)
}

/** One ticked subtask of the occurrence of a task on a repeat date (V11, spec 006 AC-3, AC-4). */
object SubtaskDone : Table("subtask_done") {
    val accountId = long("account_id")
    val taskId = binId("task_id")
    val repeatDate = date("repeat_date")
    val subtaskId = binId("subtask_id")
    override val primaryKey = PrimaryKey(accountId, taskId, repeatDate, subtaskId)
}

/** One subtask change and who made it (V11, spec 006 AC-6); ids, names and dates only. */
object SubtaskHistory : Table("subtask_history") {
    val accountId = long("account_id")
    val id = long("id").autoIncrement()
    val taskId = binId("task_id")
    val subtaskId = binId("subtask_id")
    val changeKind = code("change_kind", LENGTH_16)
    val actor = code("actor", LENGTH_16)
    val repeatDate = date("repeat_date").nullable()
    val madeAt = utcInstant("made_at")
    override val primaryKey = PrimaryKey(id)
}

/** The one invitation of a user that can still be used (V12, spec 005 AC-6, AC-7); hashes only. */
object HelperInvitationsTable : Table("helper_invitations") {
    val id = long("id").autoIncrement()
    val accountId = long("account_id")
    val tokenHash = binary("token_hash", HASH_LENGTH)
    val codeHash = binary("code_hash", HASH_LENGTH)
    val permissions = code("permissions", PERMISSIONS_LENGTH)
    val wrongCodes = integer("wrong_codes")

    /** The helper who typed the right code; the invitation is then for them only. */
    val helperId = long("helper_id").nullable()
    val createdAt = utcInstant("created_at")
    val expiresAt = utcInstant("expires_at")
    override val primaryKey = PrimaryKey(id)
}

/** The connection between a user and their helper, at most one for each of them (V12, spec 005 AC-9). */
object HelperConnectionsTable : Table("helper_connections") {
    val id = long("id").autoIncrement()
    val accountId = long("account_id")
    val helperId = long("helper_id")

    /** While [waiting], only what was offered: it gives no access yet. */
    val permissions = code("permissions", PERMISSIONS_LENGTH)

    /** The permissions last shown to the helper; the difference is what they are told has changed (V13, AC-11). */
    val shownPermissions = code("shown_permissions", PERMISSIONS_LENGTH)
    val waiting = bool("waiting")

    /** When the temporary setup rights end (V14, AC-14). */
    val setupUntil = utcInstant("setup_until").nullable()

    /** The day a pause ends, when it starts in the user's time zone at that time (V14, AC-15). */
    val pausedUntil = date("paused_until").nullable()

    /** When the server last looked for new alerts, at first when the two were connected (V18, AC-35). */
    val alertsLookedAt = utcInstant("alerts_looked_at")

    /** The helper's alert settings (V20, AC-37). */
    val alertMail = bool("alert_mail")
    val alertBrowser = bool("alert_browser")
    val alertDaily = bool("alert_daily")
    val quietStart = time("quiet_start")
    val quietEnd = time("quiet_end")

    /** The user approves each task the helper adds (V21, AC-13). */
    val askFirst = bool("ask_first")

    /** The day the helper last used the plan, where the user is; null before the first time (V22, AC-12). */
    val lastActive = date("last_active").nullable()
    val createdAt = utcInstant("created_at")
    override val primaryKey = PrimaryKey(id)
}

/** The permissions a helper has asked for and the user has not answered (V12, spec 005 AC-8). */
object HelperRequestsTable : Table("helper_requests") {
    val id = long("id").autoIncrement()
    val connectionId = long("connection_id")
    val permissions = code("permissions", PERMISSIONS_LENGTH)
    val createdAt = utcInstant("created_at")
    override val primaryKey = PrimaryKey(id)
}

/** "Your connection with ... has ended", until [accountId] has been shown it (V14, spec 005 AC-16). */
object HelperEndNotesTable : Table("helper_end_notes") {
    val id = long("id").autoIncrement()
    val accountId = long("account_id")

    /** Whether [accountId] was the helper of that connection, not the user. */
    val forHelper = bool("for_helper")

    /** The other side's nickname when it ended. */
    val nickname = varchar("nickname", NICKNAME_LENGTH)
    override val primaryKey = PrimaryKey(id)
}

/** One change a helper made, with the texts and names of then (V16, spec 005 AC-40). Task content, never logged. */
object HelperActivityTable : Table("helper_activity") {
    val id = long("id").autoIncrement()

    /** The user whose plan it was. */
    val accountId = long("account_id")
    val kind = code("kind", LENGTH_32)
    val title = text("title").nullable()
    val subtask = varchar("subtask", SUBTASK_TITLE_LENGTH).nullable()
    val day = date("day").nullable()

    /** How many tasks a push moved or its undo put back (V17, spec 005 AC-34). */
    val taskCount = integer("task_count").nullable()
    val nickname = varchar("nickname", NICKNAME_LENGTH)
    val madeAt = utcInstant("made_at")
    override val primaryKey = PrimaryKey(id)
}

/** One alert made for a helper, with the title of then (V18, spec 005 AC-35, AC-36). Task content, never logged. */
object HelperAlertsTable : Table("helper_alerts") {
    val id = long("id").autoIncrement()

    /** The user whose plan it is about. */
    val accountId = long("account_id")

    /** The connection it was made for, null when that has ended. */
    val connectionId = long("connection_id").nullable()
    val kind = code("kind", LENGTH_32)
    val taskId = binId("task_id")
    val repeatDate = date("repeat_date")
    val alertDate = date("alert_date").nullable()
    val alertTime = time("alert_time").nullable()
    val doneBy = date("done_by").nullable()
    val title = text("title")

    /** The helper's when it was made; null when that was not known any more (V22, spec 005 AC-40). */
    val nickname = varchar("nickname", NICKNAME_LENGTH).nullable()
    val madeAt = utcInstant("made_at")

    /** Both null while the alert is open. */
    val closedAt = utcInstant("closed_at").nullable()
    val endReason = code("end_reason", LENGTH_32).nullable()

    /** When the helper marked it Handled (V19, spec 005 AC-36). */
    val handledAt = utcInstant("handled_at").nullable()

    /** When the email about it was sent; also set for those open before there were emails (V20, spec 005 AC-38). */
    val mailedAt = utcInstant("mailed_at").nullable()
    override val primaryKey = PrimaryKey(id)
}

/** The times of waiting and sliding tasks that a helper has marked Handled (V19, spec 005 AC-23). */
object HelperHandledTable : Table("helper_handled") {
    val connectionId = long("connection_id")
    val kind = code("kind", LENGTH_32)
    val taskId = binId("task_id")
    val repeatDate = date("repeat_date")
    override val primaryKey = PrimaryKey(connectionId, kind, taskId, repeatDate)
}

/** One task the helper wants to add, until the user has answered (V21, spec 005 AC-13). Task content, never logged. */
object HelperProposalsTable : Table("helper_proposals") {
    val id = long("id").autoIncrement()
    val connectionId = long("connection_id")
    val taskId = binId("task_id")
    val title = text("title")
    val note = text("note").nullable()

    /** The rest of the task, as `TaskDto` JSON. */
    val task = text("task", BIN)
    val madeAt = utcInstant("made_at")
    override val primaryKey = PrimaryKey(id)
}
