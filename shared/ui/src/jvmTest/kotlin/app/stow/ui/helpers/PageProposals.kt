package app.stow.ui.helpers

import app.stow.api.AppViewDto
import app.stow.api.ChangeFeed
import app.stow.api.ReminderSettingsDto
import app.stow.api.ResultResponse
import app.stow.api.StowJson
import app.stow.api.TaskDto
import app.stow.api.ViewSettingsDto
import app.stow.api.helper.AnswerProposalRequest
import app.stow.api.helper.HelperProposalsResponse
import app.stow.api.helper.ProposalDto
import app.stow.ui.next.NextFixtures
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.openTask
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.time.Instant

/** Monday 14 December 2026, as on [HelpersPagePhone]. */
internal val MONDAY = LocalDate(2026, 12, 14)

/** For Thursday at 10, with a note. */
internal val CHOIR =
    fixedTask("choir", "Korprøve", LocalTime(10, 0))
        .copy(date = LocalDate(2026, 12, 17), energy = 3, note = "Tag noder med")

/** For today at any time. */
internal val STAMPS = openTask("stamps", "Køb frimærker").copy(date = MONDAY)

/** [this] as Bo proposed it; a higher [id] is a later one. */
internal fun TaskDto.proposed(id: Long) = ProposalDto(id, "Bo", Instant.fromEpochSeconds(id), this)

/** The occurrence of [task] on its day, under the id `occ-<name>`. */
private fun plannedOf(task: TaskDto) = NextFixtures.occurrenceOf(task).copy(date = task.date, repeatDate = task.date)

/** The tasks that wait for Kim on [HelpersPageServer], and Kim's plan. An approved task is in the plan at once. */
internal class PageProposals {
    /** Oldest first. */
    @Volatile var waiting = emptyList<ProposalDto>()

    /** Those whose task cannot be added: they stay after a yes. */
    @Volatile var cannotBeAdded = emptySet<Long>()

    /** The ids answered, with whether it was a yes. */
    @Volatile var answers = emptyList<Pair<Long, Boolean>>()

    /** An answer is carried out at once and told when the gate opens. */
    @Volatile var gate: CompletableDeferred<Unit>? = null

    /** Null for a phone that has no plan yet, as when only the settings are open. */
    @Volatile var plan: ChangeFeed? = null

    /** Gives Kim a plan with [tasks], opened in Today's list. */
    fun planWith(vararg tasks: TaskDto) {
        plan =
            ChangeFeed(
                cursor = 1,
                tasks = tasks.toList(),
                occurrences = tasks.map(::plannedOf),
                moves = emptyList(),
                settings = NextFixtures.copyOf().settings,
                tombstones = emptyList(),
                viewSettings = ViewSettingsDto(startView = AppViewDto.TODAY, calendarOn = false),
                reminderSettings = ReminderSettingsDto(),
            )
    }

    fun changes(): Pair<HttpStatusCode, String> =
        plan?.let { HttpStatusCode.OK to StowJson.encodeToString(it) } ?: (HttpStatusCode.ServiceUnavailable to "")

    /** `GET /api/helpers/proposals`, or the answer to the one that [path] ends with. */
    suspend fun answer(
        path: String,
        body: ByteArray,
    ): Pair<HttpStatusCode, String> {
        val id = path.substringAfterLast('/').toLongOrNull()
        val proposal = waiting.firstOrNull { it.id == id }
        return when {
            id == null -> {
                HttpStatusCode.OK to list()
            }

            proposal == null -> {
                HttpStatusCode.NotFound to """{"result":"${ResultResponse.NOT_FOUND}"}"""
            }

            else -> {
                settle(proposal, StowJson.decodeFromString<AnswerProposalRequest>(body.decodeToString()).approve)
                gate?.await()
                HttpStatusCode.OK to list()
            }
        }
    }

    private fun settle(
        proposal: ProposalDto,
        approve: Boolean,
    ) {
        if (approve && proposal.id in cannotBeAdded) return
        waiting = waiting - proposal
        answers = answers + (proposal.id to approve)
        if (approve) plan = plan?.with(proposal.task)
    }

    private fun ChangeFeed.with(task: TaskDto) =
        copy(cursor = cursor + 1, tasks = tasks + task, occurrences = occurrences + plannedOf(task))

    private fun list() = StowJson.encodeToString(HelperProposalsResponse(waiting))
}
