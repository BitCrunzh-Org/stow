package app.stow.server.store

import app.stow.api.ActorDto
import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.EntityKind
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.domain.IfNotDone
import app.stow.domain.PreferredTime
import app.stow.domain.Priority
import app.stow.domain.RemindBefore
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.server.db.Tasks
import kotlinx.datetime.DayOfWeek
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import kotlin.time.Instant

/**
 * The tasks of one account (AC-13, AC-15). Every query is scoped by the
 * account id of the session; task ids are only unique within an account.
 *
 * The `...InTransaction` functions must run inside a transaction the caller
 * opened, so an action and its stored result are written together (AC-14).
 * Every write is recorded in [ChangeLogRows] (AC-19). Task text is never logged.
 * A task's subtask list (spec 006) is stored with it in [SubtaskRows]; the
 * `actor` of a write is who made its subtask changes (AC-6).
 */
class TaskStore(
    private val database: Database,
) {
    /** The task [taskId] of [accountId], exactly as it was sent, or null when the account has none. */
    fun get(
        accountId: Long,
        taskId: String,
    ): TaskDto? = transaction(database) { getInTransaction(accountId, taskId) }

    fun getInTransaction(
        accountId: Long,
        taskId: String,
    ): TaskDto? =
        Tasks
            .selectAll()
            .where { (Tasks.accountId eq accountId) and (Tasks.id eq taskId) }
            .singleOrNull()
            ?.toTaskDto()
            ?.copy(subtasks = SubtaskRows.ofTask(accountId, taskId))

    /** Every task of [accountId], in no particular order. */
    fun allInTransaction(accountId: Long): List<TaskDto> {
        val rows = Tasks.selectAll().where { Tasks.accountId eq accountId }
        val subtasks = SubtaskRows.ofAccount(accountId)
        return rows.map { it.toTaskDto() }.map { it.copy(subtasks = subtasks[it.id].orEmpty()) }
    }

    /** The subtask changes of [taskId] of [accountId], oldest first (spec 006 AC-6); empty without the task. */
    fun subtaskHistory(
        accountId: Long,
        taskId: String,
    ): List<SubtaskHistoryEntry> = transaction(database) { SubtaskHistoryRows.ofTask(accountId, taskId) }

    fun existsInTransaction(
        accountId: Long,
        taskId: String,
    ): Boolean =
        !Tasks
            .selectAll()
            .where { (Tasks.accountId eq accountId) and (Tasks.id eq taskId) }
            .empty()

    /**
     * Stores [task] as a new task of [accountId]; its id must not be in use
     * for that account. [addedByHelper] is the account id of the helper who
     * adds it, if one does; no later write changes that, nor the nickname
     * stored with it. [TaskDto.addedBy] is never read or given here (spec 005
     * AC-41): [TaskHelperRows.withNames] fills it in for the user.
     */
    fun addInTransaction(
        accountId: Long,
        task: TaskDto,
        now: Instant,
        actor: ActorDto = ActorDto.USER,
        addedByHelper: Long? = null,
    ) {
        Tasks.insert {
            it[Tasks.accountId] = accountId
            it[id] = task.id
            it.setFields(task)
            it[Tasks.addedByHelper] = addedByHelper
            it[addedByName] = addedByHelper?.let(::storedNickname)
            it[createdAt] = now
            it[updatedAt] = now
        }
        SubtaskRows.add(accountId, task.id, task.subtasks, actor, now)
        ChangeLogRows.record(accountId, EntityKind.TASK, listOf(task.id), deleted = false, now)
    }

    /**
     * Replaces every field of the task with [task]'s id, its subtask list
     * too; false when [accountId] has no such task. The occurrences that lose
     * a done mark with a dropped subtask are logged as changed (spec 006 AC-5).
     */
    fun replaceInTransaction(
        accountId: Long,
        task: TaskDto,
        now: Instant,
        actor: ActorDto = ActorDto.USER,
    ): Boolean {
        val updated =
            Tasks.update({ (Tasks.accountId eq accountId) and (Tasks.id eq task.id) }) {
                it.setFields(task)
                it[updatedAt] = now
            }
        if (updated == 0) return false
        val unticked = SubtaskRows.replace(accountId, task.id, task.subtasks, actor, now)
        val occurrences = OccurrenceRows.byIds(accountId, unticked.map { OccurrenceRows.idOf(task.id, it) })
        ChangeLogRows.record(accountId, EntityKind.TASK, listOf(task.id), deleted = false, now)
        ChangeLogRows.record(accountId, EntityKind.OCCURRENCE, occurrences.map { it.id }.sorted(), deleted = false, now)
        return true
    }

    /**
     * Deletes the task and, by the schema's cascade, its occurrences, moves,
     * signals, subtasks, done marks and subtask history; false when there was none. The task, its occurrences and
     * its moves are logged as deleted.
     */
    fun deleteInTransaction(
        accountId: Long,
        taskId: String,
        now: Instant,
    ): Boolean {
        val occurrenceIds = OccurrenceRows.idsOfTask(accountId, taskId)
        val moveIds = MoveRows.idsOfTask(accountId, taskId).map(Long::toString)
        if (Tasks.deleteWhere { (Tasks.accountId eq accountId) and (Tasks.id eq taskId) } == 0) return false
        ChangeLogRows.record(accountId, EntityKind.TASK, listOf(taskId), deleted = true, now)
        ChangeLogRows.record(accountId, EntityKind.OCCURRENCE, occurrenceIds, deleted = true, now)
        ChangeLogRows.record(accountId, EntityKind.MOVE, moveIds, deleted = true, now)
        return true
    }

    private fun UpdateBuilder<*>.setFields(task: TaskDto) {
        this[Tasks.title] = task.title
        this[Tasks.note] = task.note
        this[Tasks.startDate] = task.date
        this[Tasks.taskType] = task.type.name
        this[Tasks.timeMode] = task.timeMode.name
        this[Tasks.fixedTime] = task.time
        this[Tasks.preferredTime] = task.preferredTime.name
        this[Tasks.durationMinutes] = task.durationMinutes
        this[Tasks.anchored] = task.anchored
        this[Tasks.priority] = task.priority.name
        this[Tasks.energy] = task.energy.toByte()
        this[Tasks.restAfterMinutes] = task.restAfterMinutes
        this[Tasks.repeatKind] = repeatKind(task.repeat)
        this[Tasks.repeatN] = repeatN(task.repeat)?.toShort()
        this[Tasks.repeatWeekdays] = (task.repeat as? RepeatRuleDto.Weekdays)?.days?.joinToString(",") { it.name }
        this[Tasks.cancelNearKind] = cancelNearKind(task.cancelNearNextRepeat)
        this[Tasks.cancelNearDays] = (task.cancelNearNextRepeat as? CancelNearNextRepeatDto.Days)?.n
        this[Tasks.doneBy] = task.doneBy
        this[Tasks.autoMoveOff] = task.autoMoveOff
        this[Tasks.alertHelperAfterMinutes] = task.alertHelperAfterMinutes
        this[Tasks.ifNotDone] = task.ifNotDone.name
        this[Tasks.isPrivate] = task.private
        this[Tasks.remindBefore] = task.remindBefore.name
        this[Tasks.ownReminder] = task.ownReminder
        this[Tasks.pictogram] = task.pictogram
    }

    private fun ResultRow.toTaskDto(): TaskDto =
        TaskDto(
            id = this[Tasks.id],
            title = this[Tasks.title],
            date = this[Tasks.startDate],
            type = TaskType.valueOf(this[Tasks.taskType]),
            timeMode = TimeMode.valueOf(this[Tasks.timeMode]),
            time = this[Tasks.fixedTime],
            preferredTime = PreferredTime.valueOf(this[Tasks.preferredTime]),
            durationMinutes = this[Tasks.durationMinutes],
            anchored = this[Tasks.anchored],
            priority = Priority.valueOf(this[Tasks.priority]),
            energy = this[Tasks.energy].toInt(),
            restAfterMinutes = this[Tasks.restAfterMinutes],
            repeat = repeatRule(this[Tasks.repeatKind], this[Tasks.repeatN]?.toInt(), this[Tasks.repeatWeekdays]),
            cancelNearNextRepeat = cancelNear(this[Tasks.cancelNearKind], this[Tasks.cancelNearDays]),
            doneBy = this[Tasks.doneBy],
            autoMoveOff = this[Tasks.autoMoveOff],
            alertHelperAfterMinutes = this[Tasks.alertHelperAfterMinutes],
            ifNotDone = IfNotDone.valueOf(this[Tasks.ifNotDone]),
            private = this[Tasks.isPrivate],
            note = this[Tasks.note],
            remindBefore = RemindBefore.valueOf(this[Tasks.remindBefore]),
            ownReminder = this[Tasks.ownReminder],
            pictogram = this[Tasks.pictogram],
        )

    private companion object {
        const val NONE = "NONE"
        const val DAILY = "DAILY"
        const val WEEKDAYS = "WEEKDAYS"
        const val EVERY_N_DAYS = "EVERY_N_DAYS"
        const val MONTHLY_ON_DAY = "MONTHLY_ON_DAY"
        const val MONTHLY_LAST_DAY = "MONTHLY_LAST_DAY"
        const val YEARLY = "YEARLY"
        const val FOLLOW_USER = "FOLLOW_USER"
        const val OFF = "OFF"
        const val DAYS = "DAYS"

        fun repeatKind(repeat: RepeatRuleDto): String =
            when (repeat) {
                RepeatRuleDto.None -> NONE
                RepeatRuleDto.Daily -> DAILY
                is RepeatRuleDto.Weekdays -> WEEKDAYS
                is RepeatRuleDto.EveryNDays -> EVERY_N_DAYS
                is RepeatRuleDto.MonthlyOnDay -> MONTHLY_ON_DAY
                RepeatRuleDto.MonthlyLastDay -> MONTHLY_LAST_DAY
                RepeatRuleDto.Yearly -> YEARLY
            }

        fun repeatN(repeat: RepeatRuleDto): Int? =
            when (repeat) {
                is RepeatRuleDto.EveryNDays -> repeat.n
                is RepeatRuleDto.MonthlyOnDay -> repeat.day
                else -> null
            }

        fun repeatRule(
            kind: String,
            n: Int?,
            weekdays: String?,
        ): RepeatRuleDto =
            when (kind) {
                NONE -> RepeatRuleDto.None
                DAILY -> RepeatRuleDto.Daily
                WEEKDAYS -> RepeatRuleDto.Weekdays(checkNotNull(weekdays).split(",").map(DayOfWeek::valueOf))
                EVERY_N_DAYS -> RepeatRuleDto.EveryNDays(checkNotNull(n))
                MONTHLY_ON_DAY -> RepeatRuleDto.MonthlyOnDay(checkNotNull(n))
                MONTHLY_LAST_DAY -> RepeatRuleDto.MonthlyLastDay
                YEARLY -> RepeatRuleDto.Yearly
                else -> error("Unknown repeat kind $kind")
            }

        fun cancelNearKind(cancel: CancelNearNextRepeatDto): String =
            when (cancel) {
                CancelNearNextRepeatDto.FollowUser -> FOLLOW_USER
                CancelNearNextRepeatDto.Off -> OFF
                is CancelNearNextRepeatDto.Days -> DAYS
            }

        fun cancelNear(
            kind: String,
            days: Int?,
        ): CancelNearNextRepeatDto =
            when (kind) {
                FOLLOW_USER -> CancelNearNextRepeatDto.FollowUser
                OFF -> CancelNearNextRepeatDto.Off
                DAYS -> CancelNearNextRepeatDto.Days(checkNotNull(days))
                else -> error("Unknown cancel-near kind $kind")
            }
    }
}
