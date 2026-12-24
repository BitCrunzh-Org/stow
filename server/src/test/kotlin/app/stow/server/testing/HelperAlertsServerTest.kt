package app.stow.server.testing

import app.stow.api.Action
import app.stow.api.PlanSettingsDto
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.api.helper.HelperAlertDto
import app.stow.domain.helper.AlertEnd
import app.stow.domain.helper.AlertKind
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.kotlinInstant
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpMethod
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * Base for the tests of storing alerts (spec 005 T-20, second part; AC-35,
 * AC-36, with AC-15 to AC-19 and AC-45). Which alerts there are is decided by
 * `AlertRules` in `shared/domain` and tested there.
 *
 * Alma is the user and Bo the helper. The day starts at 09:00 on D, Tuesday 15
 * December 2026, in Copenhagen, where Alma is.
 *
 * Contract assumed here (for the implementer), as the plan names the alerts but
 * not their fields. In `app.stow.api.helper`, `@Serializable`:
 *
 *     data class HelperAlertDto(
 *         val id: Long,
 *         val kind: AlertKind,            // this and AlertEnd are those of app.stow.domain.helper
 *         val taskId: String,
 *         val repeatDate: LocalDate,
 *         val date: LocalDate? = null,    // these three as in AlertFacts
 *         val time: LocalTime? = null,
 *         val doneBy: LocalDate? = null,
 *         val title: String,              // that time of the task as shown when the alert was made
 *         val madeAt: Instant,
 *         val closedAt: Instant? = null,  // both null while the alert is open
 *         val end: AlertEnd? = null,
 *     )
 *     // HelperPlan, last: val alerts: List<HelperAlertDto>? = null   // null without GET_ALERTS now; newest first
 *
 * The server looks, with `AlertRules`, in the transaction of
 * - every applied action, also those that do not touch the plan, and every re-plan, scheduled ones too, so what
 *   happened and its alert are stored together or not at all;
 * - a pause, a resume, and a change or approval of permissions, with the access as it was until then;
 * - a job per connection, kept in the database like those of `ReplanJobs`, when the next wait ends. It runs with
 *   the `jobsPollingInterval` of `Application.module`, follows every change to the plan and the connection, and is
 *   tried again when it fails.
 *
 * When the job runs next is counted from the moment of the look itself (`AlertResult.nextLook`). Counted from the
 * clock some time after it, a wait that ended in between is passed over and its alert is lost or much too late.
 *
 * A look gets every stored occurrence of the user, however old. `AlertRules` takes one it is not given for deleted
 * and closes its alert.
 *
 * Migration V18 adds the table [ALERTS_TABLE] and `helper_connections.alerts_looked_at`: when the last look was, at
 * first when the two were connected. A connection from before V18 gets the moment of the migration.
 *
 * Readings (where the spec leaves it open, the smallest one):
 * 1. The answer has the title and the facts, not the sentence: user-facing text is in the app's Compose resources.
 *    So "the text as shown" is kept as the title and the days and times it names.
 * 2. Closed alerts are in the answer on the day they closed and the next one, in the user's time zone, so a helper
 *    who looks once a day sees how it went. Open ones stay for as long as they are open.
 * 3. An alert belongs to its connection: a later one, also with the same helper, shows none of it. The row stays for
 *    the user's "Alerts sent" (AC-40, T-19), also when the task or the helper's account is deleted, and goes with
 *    the user's account.
 * 4. An alert of a deleted task is not in the answer, as the helper gets nothing about a task they cannot see.
 * 5. Alerts from before the permission was taken away, or from before a pause, are in the answer again after it.
 *    They have closed meanwhile if they no longer held.
 * 6. What the helper does themselves can give an alert too, as AC-35 has no exception for it.
 */
abstract class HelperAlertsServerTest : HelperConnectingServerTest() {
    companion object {
        const val ALERTS_TABLE = "helper_alerts"
        const val RESUME = """{"until": null}"""

        /** It has both "Get alerts" and "Answer keeps sliding". */
        val SUPPORT = PermissionPreset.SUPPORT.permissions

        fun until(day: LocalDate) = """{"until": "$day"}"""
    }

    /** A task at [time] with Alert helper if late after two hours; Anchored, so the planner leaves it. */
    @Suppress("LongParameterList")
    protected fun medicine(
        id: String = "m",
        date: LocalDate = D,
        time: LocalTime = time(8),
        repeat: RepeatRuleDto = RepeatRuleDto.None,
        anchored: Boolean = true,
        waitMinutes: Int = 120,
        title: String = "Task $id",
    ): TaskDto =
        planTask(id, date, time, anchored = anchored, repeat = repeat, title = title)
            .copy(alertHelperAfterMinutes = waitMinutes)

    protected suspend fun ApplicationTestBuilder.almaWith(
        settings: PlanSettingsDto,
        vararg tasks: TaskDto,
    ): User {
        val alma = signUp("Alma")
        val adds = tasks.map { add("add-${it.id}", it) }
        shouldApply(alma.token, Action.UpdatePlanSettings("settings", settings), *adds.toTypedArray())
        return alma
    }

    /** Bo, or [nickname], connected to [user] through the routes. */
    protected suspend fun ApplicationTestBuilder.helperFor(
        user: User,
        permissions: Set<Permission> = SUPPORT,
        nickname: String = "Bo",
    ): User = signUp(nickname).also { join(user, it, permissions) }

    protected suspend fun ApplicationTestBuilder.alertsOf(helper: User): List<HelperAlertDto> =
        helperPlan(helper.token).alerts.shouldNotBeNull()

    protected suspend fun ApplicationTestBuilder.remove(
        path: String,
        by: User,
    ): HttpResponse = HelperWebTestSupport.run { send(HttpMethod.Delete, path, bearer = by.token) }

    /** The alert that medicine() is late on [date], made two hours after its time unless [madeAt] says otherwise. */
    protected fun lateAlert(
        id: String = "m",
        date: LocalDate = D,
        time: LocalTime = time(8),
        madeAt: java.time.Instant = at(date, LocalTime(time.hour + 2, time.minute)),
    ) = alert(AlertKind.LATE, id, date, madeAt).copy(date = date, time = time)

    protected fun alert(
        kind: AlertKind,
        taskId: String,
        repeatDate: LocalDate,
        madeAt: java.time.Instant,
    ) = HelperAlertDto(
        id = 0,
        kind = kind,
        taskId = taskId,
        repeatDate = repeatDate,
        title = "Task $taskId",
        madeAt = kotlinInstant(madeAt),
    )

    protected fun HelperAlertDto.closed(
        end: AlertEnd,
        at: java.time.Instant,
    ) = copy(end = end, closedAt = kotlinInstant(at))

    /** These alerts, in this order, whatever ids they have. */
    protected fun List<HelperAlertDto>.shouldBeAlerts(vararg expected: HelperAlertDto) {
        map { it.copy(id = 0) } shouldBe expected.toList()
    }
}
