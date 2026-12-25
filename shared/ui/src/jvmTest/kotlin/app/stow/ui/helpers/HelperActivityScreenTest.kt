package app.stow.ui.helpers

import app.stow.api.helper.HelperActivityDto
import app.stow.api.helper.HelperActivityKind
import app.stow.api.helper.HelperActivityKind.ADDED
import app.stow.api.helper.HelperActivityKind.BUSY_TIME_CHANGED
import app.stow.api.helper.HelperActivityKind.CAPACITY_CHANGED
import app.stow.api.helper.HelperActivityKind.DAY_PUSHED
import app.stow.api.helper.HelperActivityKind.DELETED
import app.stow.api.helper.HelperActivityKind.DONE
import app.stow.api.helper.HelperActivityKind.EDITED
import app.stow.api.helper.HelperActivityKind.EDITED_ONCE
import app.stow.api.helper.HelperActivityKind.MOVED
import app.stow.api.helper.HelperActivityKind.MOVED_CANCELLED
import app.stow.api.helper.HelperActivityKind.MOVED_EXPIRED
import app.stow.api.helper.HelperActivityKind.MOVED_TO_WAITING
import app.stow.api.helper.HelperActivityKind.MOVE_UNDONE
import app.stow.api.helper.HelperActivityKind.PLAN_SETTINGS_CHANGED
import app.stow.api.helper.HelperActivityKind.PUSH_UNDONE
import app.stow.api.helper.HelperActivityKind.REMINDER_SETTINGS_CHANGED
import app.stow.api.helper.HelperActivityKind.REPLANNED
import app.stow.api.helper.HelperActivityKind.SKIPPED
import app.stow.api.helper.HelperActivityKind.SLIDING_DISMISSED
import app.stow.api.helper.HelperActivityKind.SLIDING_KEEP
import app.stow.api.helper.HelperActivityKind.SLIDING_LET_GO
import app.stow.api.helper.HelperActivityKind.SLIDING_SMALLER
import app.stow.api.helper.HelperActivityKind.SUBTASK_TICKED
import app.stow.api.helper.HelperActivityKind.SUBTASK_UNTICKED
import app.stow.api.helper.HelperActivityKind.UNKNOWN
import app.stow.api.helper.HelperActivityKind.UNMARKED
import app.stow.api.helper.HelperActivityKind.VIEW_SETTINGS_CHANGED
import app.stow.api.helper.HelperActivityKind.WAKING_HOURS_CHANGED
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * Slice 005 T-19, second part (AC-40, AC-43, AC-44): what Activity says, opened as in [HelperListsScreenTest].
 *
 * Danish strings for the owner to read; %1$s is the task's title as the user wrote it, days are as "torsdag 17/12":
 * - `helpers_did_added` ("Tilføjede %1$s"), `helpers_did_edited` ("Ændrede %1$s"), `helpers_did_edited_day` ("Ændrede
 *   %1$s, som nu ligger %2$s"), `helpers_did_edited_once` ("Ændrede %1$s %2$s, kun den ene gang"),
 *   `helpers_did_deleted` ("Slettede %1$s")
 * - `helpers_did_moved` ("Flyttede %1$s til %2$s"), `helpers_did_moved_only` ("Flyttede %1$s"),
 *   `helpers_did_moved_waiting` ("Flyttede %1$s til ventelisten"), `helpers_did_moved_cancelled` ("Flyttede %1$s.
 *   Den blev aflyst, fordi næste gang er tæt på."), `helpers_did_moved_expired` ("Flyttede %1$s. Den er udløbet, fordi
 *   senest-datoen er passeret."), `helpers_did_replanned` ("Satte %1$s tilbage i planen"), `helpers_did_undone`
 *   ("Flyttede %1$s tilbage til %2$s"), `helpers_did_undone_only` ("Fortrød en flytning af %1$s")
 * - `helpers_did_done` ("Markerede %1$s som udført"), `helpers_did_unmarked` ("Fjernede markeringen af %1$s som
 *   udført"), `helpers_did_skipped` ("Sprang %1$s over"), `helpers_did_ticked` ("Satte flueben ved %2$s i %1$s"),
 *   `helpers_did_unticked` ("Fjernede fluebenet ved %2$s i %1$s"; %2$s is the subtask)
 * - `helpers_did_keep` ("Valgte at beholde %1$s, som den er"), `helpers_did_smaller` ("Valgte at gøre %1$s mindre"),
 *   `helpers_did_let_go` ("Valgte at lade %1$s gå"), `helpers_did_dismissed` ("Sprang spørgsmålet om %1$s over")
 * - the plurals `helpers_did_pushed` ("Skubbede resten af dagen (%1$d opgave)", "… opgaver)") and
 *   `helpers_did_push_undone` ("Fortrød at skubbe dagen (%1$d opgave)", "… opgaver)"), and without a count
 *   `helpers_did_pushed_only` ("Skubbede resten af dagen") and `helpers_did_push_undone_only` ("Fortrød at skubbe
 *   dagen")
 * - `helpers_did_capacity` ("Ændrede, hvor meget du har plads til på en dag"), `helpers_did_waking` ("Ændrede dine
 *   vågne timer"), `helpers_did_busy` ("Ændrede din optagede tid"), `helpers_did_planning` ("Ændrede dine
 *   indstillinger for planlægning"), `helpers_did_views` ("Ændrede dine visninger"), `helpers_did_reminders` ("Ændrede
 *   dine påmindelser eller din opfølgning")
 * - `helpers_did_unknown` ("Ændrede noget")
 * - below each: `helpers_list_by` ("%1$s kl. %2$s", the helper's name and the time)
 * - the days are headings: `next_due_today` ("I dag", there already), `helpers_yesterday` ("I går"), else as "Fredag
 *   11/12"
 *
 * Readings:
 * - The name is on every entry, as it was then, so there is no rule for when it is left out.
 * - An added or marked task is said without its day, as in the spec's examples. The day the change was made is the
 *   heading. An entry that lacks what its sentence names says less.
 * - The four answers to "keeps sliding" have the words of the question's own buttons.
 * - The number of a push also counts private tasks: it is the user's own page.
 */
class HelperActivityScreenTest : HelperListsPage() {
    private val thursday = LocalDate(2026, 12, 17)

    private fun sentences() =
        listOf(
            did(1, ADDED, day = thursday) to "Tilføjede Vasketøj",
            did(2, EDITED) to "Ændrede Vasketøj",
            did(3, EDITED, day = thursday) to "Ændrede Vasketøj, som nu ligger torsdag 17/12",
            did(4, EDITED_ONCE, day = thursday) to "Ændrede Vasketøj torsdag 17/12, kun den ene gang",
            did(5, EDITED_ONCE) to "Ændrede Vasketøj",
            did(6, DELETED) to "Slettede Vasketøj",
            did(7, MOVED, day = thursday) to "Flyttede Vasketøj til torsdag 17/12",
            did(8, MOVED) to "Flyttede Vasketøj",
            did(9, MOVED_TO_WAITING) to "Flyttede Vasketøj til ventelisten",
            did(10, MOVED_CANCELLED) to "Flyttede Vasketøj. Den blev aflyst, fordi næste gang er tæt på.",
            did(11, MOVED_EXPIRED) to "Flyttede Vasketøj. Den er udløbet, fordi senest-datoen er passeret.",
            did(12, REPLANNED) to "Satte Vasketøj tilbage i planen",
            did(13, MOVE_UNDONE, day = thursday) to "Flyttede Vasketøj tilbage til torsdag 17/12",
            did(14, MOVE_UNDONE) to "Fortrød en flytning af Vasketøj",
            did(15, DONE, "Medicin", MONDAY) to "Markerede Medicin som udført",
            did(16, SKIPPED, day = MONDAY) to "Sprang Vasketøj over",
            did(17, SUBTASK_TICKED, day = MONDAY).copy(subtask = "Sortér") to "Satte flueben ved Sortér i Vasketøj",
            did(18, SUBTASK_UNTICKED, day = MONDAY).copy(subtask = "Sortér") to
                "Fjernede fluebenet ved Sortér i Vasketøj",
            did(19, SLIDING_KEEP) to "Valgte at beholde Vasketøj, som den er",
            did(20, SLIDING_SMALLER) to "Valgte at gøre Vasketøj mindre",
            did(21, SLIDING_LET_GO) to "Valgte at lade Vasketøj gå",
            did(22, SLIDING_DISMISSED) to "Sprang spørgsmålet om Vasketøj over",
            did(23, DAY_PUSHED, null, MONDAY).copy(count = 1) to "Skubbede resten af dagen (1 opgave)",
            did(24, DAY_PUSHED, null, MONDAY).copy(count = 3) to "Skubbede resten af dagen (3 opgaver)",
            did(25, DAY_PUSHED, null, MONDAY) to "Skubbede resten af dagen",
            did(26, PUSH_UNDONE, null, MONDAY).copy(count = 1) to "Fortrød at skubbe dagen (1 opgave)",
            did(27, PUSH_UNDONE, null, MONDAY).copy(count = 3) to "Fortrød at skubbe dagen (3 opgaver)",
            did(28, PUSH_UNDONE, null, MONDAY) to "Fortrød at skubbe dagen",
            did(29, CAPACITY_CHANGED, null) to "Ændrede, hvor meget du har plads til på en dag",
            did(30, WAKING_HOURS_CHANGED, null) to "Ændrede dine vågne timer",
            did(31, BUSY_TIME_CHANGED, null) to "Ændrede din optagede tid",
            did(32, PLAN_SETTINGS_CHANGED, null) to "Ændrede dine indstillinger for planlægning",
            did(33, VIEW_SETTINGS_CHANGED, null) to "Ændrede dine visninger",
            did(34, REMINDER_SETTINGS_CHANGED, null) to "Ændrede dine påmindelser eller din opfølgning",
            did(35, UNKNOWN, null) to "Ændrede noget",
            // Slice 003 T-42 (AC-39a; spec 005 AC-49).
            did(36, UNMARKED, "Medicin", MONDAY) to "Fjernede markeringen af Medicin som udført",
        )

    @Test
    fun `AC-40 AC-43 every kind of change is said in plain Danish with who made it and when`() {
        val sentences = sentences()
        assertEquals(HelperActivityKind.entries.toSet(), sentences.map { it.first.kind }.toSet())
        server.lists.activity = sentences.map { it.first }.reversed()
        page(bo()) {
            openList(HelpersTags.ACTIVITY, HelpersTags.activityEntry(1))

            val said = sentences.map { (did, _) -> entry(HelpersTags.activityEntry(did.id)) }

            assertEquals(sentences.map { (_, words) -> "$words Bo kl. 00:10" }, said)
        }
    }

    @Test
    fun `AC-40 AC-44 the changes are under the day they were made and have the name of who made them`() {
        fun HelperActivityDto.at(time: String) = copy(madeAt = Instant.parse(time))
        server.lists.activity =
            listOf(
                did(9, ADDED),
                did(8, DONE).at("2026-12-13T20:35:00Z"),
                did(7, SKIPPED).at("2026-12-12T23:00:00Z"),
                did(6, ADDED).at("2026-12-11T08:05:00Z").copy(nickname = "Eva"),
            )
        page(bo()) {
            openList(HelpersTags.ACTIVITY, HelpersTags.activityEntry(6))

            assertEquals(listOf("Aktivitet", "I dag", "I går", "Fredag 11/12"), headings())
            assertEquals(
                listOf(
                    "Tilføjede Vasketøj Bo kl. 00:10",
                    "Markerede Vasketøj som udført Bo kl. 21:35",
                    "Sprang Vasketøj over Bo kl. 00:00",
                    "Tilføjede Vasketøj Eva kl. 09:05",
                ),
                listOf<Long>(9, 8, 7, 6).map { entry(HelpersTags.activityEntry(it)) },
            )
        }
    }
}
