package app.stow.server.actions

import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceDto
import app.stow.api.PlanSettingsDto
import app.stow.api.RejectReason
import app.stow.api.SignalDto
import app.stow.api.SignalKindDto
import app.stow.api.toBusyBlocks
import app.stow.api.toDayLimits
import app.stow.api.toDomain
import app.stow.api.toDto
import app.stow.api.toUserSettings
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.RepeatRule
import app.stow.domain.TaskId
import app.stow.domain.occurrencesBetween
import app.stow.planner.Actor
import app.stow.planner.Move
import app.stow.planner.MoveReason
import app.stow.planner.MoveTarget
import app.stow.planner.PlanInput
import app.stow.planner.PlanResult
import app.stow.planner.Planner
import app.stow.planner.Slot
import app.stow.server.store.MoveRows
import app.stow.server.store.OccurrenceRows
import app.stow.server.store.PlanSettingsRows
import app.stow.server.store.SignalRows
import app.stow.server.store.TaskStore
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.datetime.toKotlinLocalTime
import java.time.ZoneId
import kotlin.time.Instant

/** The stored plan of an account at "now", ready for the planner: [occurrences] in the order of [input]. */
internal class LoadedPlan(
    val occurrences: List<OccurrenceDto>,
    val input: PlanInput,
) {
    /** The tasks that are Anchored now. */
    val anchored: Set<TaskId> =
        input.tasks
            .filter { it.anchored }
            .map { it.id }
            .toSet()

    /**
     * Each of [after] (in the order of [input]) that differs from the stored
     * occurrence, as it is to be stored. The Anchored guard (AC-18): an
     * occurrence of an Anchored task keeps its day and time whatever it is given.
     */
    fun changes(after: List<Occurrence>): List<OccurrenceDto> =
        after.mapIndexedNotNull { index, given ->
            val before = input.occurrences[index]
            val kept = if (given.taskId in anchored) given.copy(date = before.date, time = before.time) else given
            if (kept == before) null else kept.toDto(occurrences[index].id, occurrences[index].repeatDate)
        }
}

/** What pushing the rest of today would do (AC-20); see [PlanRuns.previewPush]. */
internal class PushPreview(
    val moves: List<MoveDto>,
    val occurrences: List<OccurrenceDto>,
    val staying: List<OccurrenceDto>,
)

/** "Now" in the user's own time zone, a plan setting (AC-17, #44). */
internal fun nowIn(
    settings: PlanSettingsDto,
    at: Instant,
): Now {
    val local =
        java.time.Instant
            .ofEpochSecond(at.epochSeconds, at.nanosecondsOfSecond.toLong())
            .atZone(ZoneId.of(settings.timeZone))
            .toLocalDateTime()
    return Now(local.toLocalDate().toKotlinLocalDate(), local.toLocalTime().toKotlinLocalTime())
}

/**
 * Runs the shared planner on an account's stored plan and stores what it
 * returns (AC-15, AC-17, AC-18). Every function must run inside the caller's
 * transaction, after the account row is locked.
 *
 * Nothing is planned before the phone has sent the plan settings, as "now"
 * needs the user's time zone: until then a task has no occurrences.
 */
internal class PlanRuns(
    private val tasks: TaskStore,
) {
    /**
     * Stores the missing occurrences of the look-ahead window (see [window])
     * and returns every stored occurrence.
     */
    fun fillWindow(
        accountId: Long,
        at: Instant,
    ): List<OccurrenceDto> {
        val stored = OccurrenceRows.all(accountId)
        val fresh = window(accountId, at, stored)
        OccurrenceRows.insert(accountId, fresh, at)
        return stored + fresh
    }

    /**
     * The missing occurrences of the look-ahead window, not stored: each
     * repeat date from today to today + look-ahead that has none in [stored]
     * yet, and a one-off task's single occurrence (also when its day has
     * passed) if it has none at all.
     */
    private fun window(
        accountId: Long,
        at: Instant,
        stored: List<OccurrenceDto>,
    ): List<OccurrenceDto> {
        val settings = PlanSettingsRows.get(accountId) ?: return emptyList()
        val today = nowIn(settings, at).date
        val last = today.plus(settings.lookAheadDays, DateTimeUnit.DAY)
        val have = stored.map { it.taskId to it.repeatDate }.toSet()
        val withAny = stored.map { it.taskId }.toSet()
        return tasks
            .allInTransaction(accountId)
            .flatMap { dto ->
                val task = dto.toDomain()
                val oneOff = task.repeat == RepeatRule.None
                when {
                    oneOff && dto.id in withAny -> emptyList()
                    oneOff -> occurrencesBetween(task, minOf(task.date, today), last)
                    else -> occurrencesBetween(task, today, last).filter { (dto.id to it.date) !in have }
                }
            }.map { it.toDto(OccurrenceRows.idOf(it.taskId.value, it.date), it.date) }
    }

    /**
     * After an edit of [taskId]: occurrences from today on that nothing has
     * touched yet (still Planned on their own day, never moved, postponed or
     * marked or changed for that one time) are made again from the edited
     * task; all others stay as they are, so the values changed for one time
     * are kept (spec 003 AC-48). One the edit leaves exactly as it was is not
     * written again, so the change feed carries only what changed.
     */
    fun refreshAfterEdit(
        accountId: Long,
        taskId: String,
        at: Instant,
    ) {
        val settings = PlanSettingsRows.get(accountId) ?: return
        val today = nowIn(settings, at).date
        val stored = OccurrenceRows.all(accountId)
        val untouched =
            stored.filter {
                it.taskId == taskId && it.repeatDate >= today &&
                    it == fresh(it.id, it.taskId, it.repeatDate, it.time)
            }
        val remade = window(accountId, at, stored - untouched.toSet()).toSet()
        OccurrenceRows.delete(accountId, untouched.filter { it !in remade }.map { it.id }, at)
        fillWindow(accountId, at)
    }

    /**
     * The stored plan at [at], or null before the phone has sent plan
     * settings. The missing occurrences of the window are stored first, or
     * without [save] only added in memory, so nothing is written.
     */
    fun load(
        accountId: Long,
        at: Instant,
        save: Boolean = true,
    ): LoadedPlan? {
        val settings = PlanSettingsRows.get(accountId) ?: return null
        val all =
            if (save) {
                fillWindow(accountId, at)
            } else {
                OccurrenceRows.all(accountId).let { it + window(accountId, at, it) }
            }
        val stored = all.sortedWith(compareBy({ it.taskId }, { it.repeatDate }))
        val byId = tasks.allInTransaction(accountId).associateBy { it.id }
        val user = settings.toUserSettings()
        val asked = SignalRows.all(accountId).filter { it.kind == SignalKindDto.KEEPS_SLIDING }
        val input =
            PlanInput(
                now = nowIn(settings, at),
                tasks = stored.map { it.taskId }.distinct().map { byId.getValue(it).toDomain() },
                occurrences = stored.map { it.toDomain() },
                limits = settings.toDayLimits(),
                waking = user.wakingHours,
                busy = settings.toBusyBlocks(),
                settings = user,
                keepsSlidingAsked = asked.map { TaskId(it.taskId) }.toSet(),
            )
        return LoadedPlan(stored, input)
    }

    /** Re-plans what is due at [at] (AC-17) and stores the result. */
    fun replan(
        accountId: Long,
        at: Instant,
    ) {
        val plan = load(accountId, at) ?: return
        store(accountId, plan, Planner.replan(plan.input), at)
    }

    /**
     * Pushes the rest of today (AC-15), or the reason it does not apply: only
     * for the user's today, so a late resend pushes nothing of another day.
     */
    fun push(
        accountId: Long,
        date: LocalDate,
        at: Instant,
    ): RejectReason? {
        val plan = load(accountId, at)
        if (plan == null || plan.input.now.date != date) return RejectReason.NOT_APPLICABLE
        store(accountId, plan, Planner.pushRestOfDay(plan.input), at)
        return null
    }

    /**
     * What [push] at [at] would do, without writing anything (AC-20): the
     * moves and changed occurrences it would store, and the Anchored
     * occurrences still Planned today, which stay. Null before plan settings.
     * Being read-only, it may run in a read-only transaction without the lock.
     */
    fun previewPush(
        accountId: Long,
        at: Instant,
    ): PushPreview? {
        val plan = load(accountId, at, save = false) ?: return null
        val today = plan.input.now.date
        val anchored = plan.anchored.map { it.value }.toSet()
        val result = Planner.pushRestOfDay(plan.input)
        return PushPreview(
            moves = plannerMoves(plan, result, at),
            occurrences = plan.changes(result.occurrences),
            staying =
                plan.occurrences.filter {
                    it.taskId in anchored && it.date == today && it.status == OccurrenceStatus.PLANNED
                },
        )
    }

    /**
     * Undoes the moves with [moveIds] (AC-15) as `Planner.undoMoves` does, last
     * first, and stores one move per undone move with reason Undo by [actor].
     * Rejected if a move is not the account's, if its task is Anchored now
     * (AC-18), or if none of them can be undone any more.
     */
    fun undo(
        accountId: Long,
        actor: ActorDto,
        moveIds: List<Long>,
        at: Instant,
    ): RejectReason? {
        val ids = moveIds.distinct()
        val moves = MoveRows.byIds(accountId, ids)
        val anchored =
            tasks
                .allInTransaction(accountId)
                .filter { it.anchored }
                .map { it.id }
                .toSet()
        val plan = load(accountId, at)
        val (occurrences, undone) =
            plan?.let { undoEach(it, moves, actor, at) } ?: (emptyList<Occurrence>() to emptyList())
        return when {
            moves.size != ids.size || plan == null -> {
                RejectReason.TASK_NOT_FOUND
            }

            moves.any { it.taskId in anchored } -> {
                RejectReason.ANCHORED
            }

            undone.isEmpty() -> {
                RejectReason.NOT_APPLICABLE
            }

            else -> {
                plan.changes(occurrences).forEach { OccurrenceRows.update(accountId, it, at) }
                MoveRows.insert(accountId, undone)
                null
            }
        }
    }

    /** The occurrences after undoing [moves] one at a time, last first, and an Undo move for each one undone. */
    private fun undoEach(
        plan: LoadedPlan,
        moves: List<MoveDto>,
        actor: ActorDto,
        at: Instant,
    ): Pair<List<Occurrence>, List<MoveDto>> {
        var current = plan.input.occurrences
        val undone = mutableListOf<MoveDto>()
        moves.asReversed().forEach { move ->
            val input = plan.input.copy(occurrences = current)
            val after = Planner.undoMoves(input, listOf(move.toPlannerMove())).occurrences
            val index = after.indices.firstOrNull { after[it] != current[it] } ?: return@forEach
            undone += moveBy(actor, current[index], after[index], MoveReasonDto.Undo, at)
            current = after
        }
        return current to undone
    }

    /**
     * Stores the planner's [result] for [plan]: changed occurrences, its moves
     * (actor PLANNER, or [askedBy] for a postpone to another day) and signals.
     */
    fun store(
        accountId: Long,
        plan: LoadedPlan,
        result: PlanResult,
        at: Instant,
        askedBy: ActorDto = ActorDto.USER,
    ) {
        plan.changes(result.occurrences).forEach { OccurrenceRows.update(accountId, it, at) }
        MoveRows.insert(accountId, plannerMoves(plan, result, at, askedBy))
        SignalRows.insert(accountId, result.signals.map { SignalDto(it.kind.toDto(), it.taskId.value, it.date) }, at)
    }
}

/** The planner's moves in [result] as stored (see [actorDto]); none of an Anchored task (AC-18). */
private fun plannerMoves(
    plan: LoadedPlan,
    result: PlanResult,
    at: Instant,
    askedBy: ActorDto = ActorDto.USER,
): List<MoveDto> = result.moves.filter { it.taskId !in plan.anchored }.map { it.toDto(at, askedBy) }

/** Who a stored move is by: a postpone to another day is by [askedBy], who asked for it (spec 003 AC-47). */
private fun Move.actorDto(askedBy: ActorDto): ActorDto =
    when {
        reason == MoveReason.Postponed -> {
            askedBy
        }

        else -> {
            when (actor) {
                Actor.PLANNER -> ActorDto.PLANNER
            }
        }
    }

/** A fresh occurrence as the repeat rule makes it, to tell whether a stored one was ever touched. */
private fun fresh(
    id: String,
    taskId: String,
    repeatDate: LocalDate,
    time: kotlinx.datetime.LocalTime?,
): OccurrenceDto = Occurrence(TaskId(taskId), repeatDate, time).toDto(id, repeatDate)

/** A move [actor] made of [before] to the slot of [after]. */
internal fun moveBy(
    actor: ActorDto,
    before: Occurrence,
    after: Occurrence,
    reason: MoveReasonDto,
    at: Instant,
): MoveDto =
    MoveDto(
        id = 0,
        taskId = before.taskId.value,
        fromDate = before.date,
        fromTime = before.time,
        to = MoveTargetDto.Slot(after.date, after.time),
        reason = reason,
        actor = actor,
        madeAt = at,
    )

/**
 * The stored move as the planner's [Move], for `Planner.undoMoves`, which
 * looks only at its task, old slot and target; its reason is not used there.
 */
private fun MoveDto.toPlannerMove(): Move {
    val target =
        when (val to = to) {
            is MoveTargetDto.Slot -> Slot(to.date, to.time)
            MoveTargetDto.Waiting -> MoveTarget.Waiting
            MoveTargetDto.Cancelled -> MoveTarget.Cancelled
            MoveTargetDto.Expired -> MoveTarget.Expired
        }
    return Move(TaskId(taskId), Slot(fromDate, fromTime), target, MoveReason.Automatic, Actor.PLANNER)
}

private fun Move.toDto(
    at: Instant,
    askedBy: ActorDto,
): MoveDto =
    MoveDto(
        id = 0,
        taskId = taskId.value,
        fromDate = from.date,
        fromTime = from.time,
        to =
            when (val to = to) {
                is Slot -> MoveTargetDto.Slot(to.date, to.time)
                MoveTarget.Waiting -> MoveTargetDto.Waiting
                MoveTarget.Cancelled -> MoveTargetDto.Cancelled
                MoveTarget.Expired -> MoveTargetDto.Expired
            },
        reason =
            when (val reason = reason) {
                MoveReason.Automatic -> MoveReasonDto.Automatic
                MoveReason.Push -> MoveReasonDto.Push
                MoveReason.NextRepeatArrived -> MoveReasonDto.NextRepeatArrived
                MoveReason.DoneByPassed -> MoveReasonDto.DoneByPassed
                is MoveReason.NearNextRepeat -> MoveReasonDto.NearNextRepeat(reason.nextDate)
                is MoveReason.MadeRoomFor -> MoveReasonDto.MadeRoomFor(reason.taskId.value)
                MoveReason.Postponed -> MoveReasonDto.Postponed
            },
        actor = actorDto(askedBy),
        madeAt = at,
    )

private fun app.stow.planner.SignalKind.toDto(): SignalKindDto = SignalKindDto.valueOf(name)
