package app.stow.ui

import app.stow.api.Action
import app.stow.api.NextDetailsDto
import app.stow.api.PauseDto
import app.stow.api.TodayDetailsDto
import app.stow.api.WeekDetailsDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.AnotherDayChoice
import app.stow.client.views.DayPlace
import app.stow.client.views.MoveReasonKey
import app.stow.client.views.MoveWhy
import app.stow.client.views.MovedMark
import app.stow.client.views.Next
import app.stow.client.views.PostponeChoices
import app.stow.client.views.TaskForm
import app.stow.client.views.TaskForms
import app.stow.client.views.Today
import app.stow.client.views.TodayRow
import app.stow.client.views.WaitingEntry
import app.stow.client.views.Week
import app.stow.client.views.WeekDay
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.planner.LoadLevel
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextState
import app.stow.ui.next.PostponeSheet
import app.stow.ui.next.UndoOffer
import app.stow.ui.settings.BusyDraft
import app.stow.ui.settings.PlanSettingsFixtures.SCHOOL
import app.stow.ui.task.SheetQuestion
import app.stow.ui.task.TaskSheet
import app.stow.ui.task.TaskSheetState
import app.stow.ui.today.TodayState
import app.stow.ui.week.WeekState
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.day
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import java.lang.reflect.Proxy

/**
 * Screens with as much on them as they can show, for the T-29 accessibility checks (AC-43): every detail
 * switch on, a moved mark, an Anchored High task with a note, done and earlier groups unfolded, the waiting
 * list, and so on. Today is Tuesday 15 December 2026 (as in [app.stow.ui.next.NextFixtures]).
 */
object A11yFixtures {
    /** An implementation of the actions interface [T] that does nothing (these checks tap nothing). */
    inline fun <reified T : Any> noActions(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { proxy, method, args ->
            when (method.name) {
                "toString" -> "noActions<${T::class.simpleName}>"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> defaultFor(method.returnType)
            }
        } as T

    fun defaultFor(type: Class<*>): Any? =
        when (type) {
            java.lang.Boolean.TYPE -> false
            java.lang.Integer.TYPE -> 0
            java.lang.Long.TYPE -> 0L
            else -> null
        }

    private fun row(
        name: String,
        title: String,
        date: LocalDate = TODAY,
        time: LocalTime? = null,
    ) = TodayRow("occ-$name", "task-$name", date, date, time, title, 2, 30, null, Priority.NORMAL, false)

    val dentist = row("dentist", "Tandlæge", time = LocalTime(15, 20))

    /** Anchored, High priority, with a note: every mark a row can carry. */
    val medicine =
        row("medicine", "Medicin", time = LocalTime(20, 0))
            .copy(energy = 3, note = "Tag den med vand", priority = Priority.HIGH, anchored = true)
    val laundry = row("laundry", "Vasketøj")
    val car = row("car", "Vaske bil i hallen ved siden af genbrugsstationen", date = THURSDAY)
    private val doneRows = (1..2).map { row("done$it", "Færdig $it") }
    private val yesterday = TODAY.minus(1, DateTimeUnit.DAY)
    private val gym = row("gym", "Træning", time = LocalTime(9, 0))

    fun markFor(moveId: Long) =
        MovedMark(
            moveId = moveId,
            fromDate = yesterday,
            fromTime = null,
            why = MoveWhy(MoveReasonKey.AUTOMATIC),
            undo = Action.UndoMoves("", listOf(moveId)),
        )

    /** Moved marks on the medicine and the laundry. */
    val marks = mapOf(medicine.occurrenceId to markFor(7), laundry.occurrenceId to markFor(8))

    val allNextDetails = NextDetailsDto(true, true, true, true, true, true, true, true)
    val allTodayDetails = TodayDetailsDto(true, true, true, true, true, true, true, true, true)
    val allWeekDetails = WeekDetailsDto(true, true, true, true, true, true, true, true, true)

    val postponeChoices =
        PostponeChoices(listOf(15, 30, 60), pickATime = true, anotherDay = AnotherDayChoice.ANOTHER_DAY)

    fun next(): NextState = NextState(next = Next(medicine, laundry, 4, allNextDetails), marks = marks)

    fun nextWithPostpone(): NextState = next().copy(postpone = PostponeSheet(medicine, postponeChoices))

    fun nextWithUndo(): NextState = next().copy(undo = UndoOffer("action-1"))

    fun today(): TodayState =
        TodayState(
            today =
                Today(
                    withTime = listOf(dentist, medicine),
                    anyTime = listOf(laundry),
                    done = doneRows,
                    earlierNotMarked = listOf(gym),
                    calendarOn = true,
                    calendar = null,
                    load = LoadLevel.OVER,
                    showPush = true,
                    day = TODAY,
                    details = allTodayDetails,
                    dayBefore = yesterday,
                    dayAfter = day(1),
                ),
            doneOpen = true,
            earlierOpen = true,
            marks = marks,
        )

    /** Yesterday, gone back to from Today (AC-40), or with [tasks] false a day with nothing. */
    fun yesterday(tasks: Boolean = true): TodayState {
        val shown = checkNotNull(today().today)
        val gym = row("gym", "Træning", yesterday, LocalTime(9, 0))
        return TodayState(
            today =
                shown.copy(
                    withTime = emptyList(),
                    anyTime = emptyList(),
                    done = if (tasks) listOf(row("vacuum", "Støvsuge", yesterday)) else emptyList(),
                    earlierNotMarked = if (tasks) listOf(gym) else emptyList(),
                    load = null,
                    showPush = false,
                    day = yesterday,
                    dayBefore = day(-2),
                    dayAfter = TODAY,
                    place = DayPlace.EARLIER,
                    canUntick = setOf("occ-vacuum"),
                ),
        )
    }

    private val mowing =
        WaitingEntry("occ-mowing", "task-mowing", TODAY, "Slå græs", LocalDateTime(2026, 12, 12, 9, 0))

    fun week(): WeekState {
        val days =
            (0 until 7).map { offset ->
                val date = day(offset)
                val rows =
                    when (date) {
                        TODAY -> listOf(medicine, laundry)
                        THURSDAY -> listOf(car)
                        else -> emptyList()
                    }
                val load = if (date == THURSDAY) LoadLevel.FULL else LoadLevel.ROOM_LEFT
                val birthdays = if (date == THURSDAY) listOf("Mormor") else emptyList()
                WeekDay(date, date.dayOfWeek, rows.size, load, birthdays, rows)
            }
        return WeekState(
            week = Week(days, waitingCount = 1, expiredCount = 1, details = allWeekDetails),
            waiting = listOf(mowing),
            marks = marks,
        )
    }

    fun weekWithWaitingList(): WeekState = week().copy(waitingOpen = true)

    fun weekWithMarkOpen(): WeekState = week().copy(openMark = marks.getValue(laundry.occurrenceId))

    /** A helper added the task, and the user has made it private since (slice 005 AC-41). */
    fun taskSheet(): TaskSheetState {
        val sheet = TaskSheet(medicine, anchored = true, private = true, addedBy = "Anne-Margrethe fra bostøtten")
        return TaskSheetState(sheet)
    }

    /** [question] about a repeating task with a long title, so all it can say shows (AC-37a). */
    fun taskSheetAsking(question: SheetQuestion): TaskSheetState {
        val sheet = TaskSheet(car, anchored = false, private = false, repeats = true)
        return TaskSheetState(sheet, question = question)
    }

    /** An appointment about medicine, so both helper fields and the suggestion show (slice 005 AC-42). */
    fun formForHelper(): TaskForm =
        TaskForms
            .add(ShownPlan(emptyList(), emptyList(), emptyList(), null), at(15, 0), "task-new-1")
            .withType(TaskType.APPOINTMENT)
            .copy(title = "Hent medicin", time = LocalTime(10, 0))

    /** School with one pause, so the editor shows a remove-pause control. */
    fun busyDraft(): BusyDraft {
        val christmas = PauseDto(LocalDate(2026, 12, 21), LocalDate(2027, 1, 3))
        return BusyDraft(0, SCHOOL.copy(pauses = listOf(christmas)))
    }
}
