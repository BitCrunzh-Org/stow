package app.stow.ui.helpers

import app.stow.api.helper.HelperAlertDto
import app.stow.api.helper.SentAlertDto
import app.stow.domain.helper.AlertEnd
import app.stow.domain.helper.AlertKind
import app.stow.ui.helper.words
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_alert_done
import app.stow.ui.resources.helper_alert_done_by_at_risk
import app.stow.ui.resources.helper_alert_done_day
import app.stow.ui.resources.helper_alert_late
import app.stow.ui.resources.helper_alert_late_day
import app.stow.ui.resources.helper_alert_not_done
import app.stow.ui.resources.helper_alert_sliding
import app.stow.ui.resources.helper_alert_waiting
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * Slice 005 T-19, second part (AC-40, AC-43, AC-44): what Alerts sent says, opened as in [HelperListsScreenTest]. The
 * sentences are those of the helper's Attention (`helper_alert_*`, tested in `HelperAttentionScreenTest`), so the code
 * that writes them is shared and not written again.
 *
 * Danish strings: `helpers_list_by` and the headings are as on `HelperActivityScreenTest`; `helpers_list_at` ("Kl.
 * %1$s") is for an older alert without a name.
 *
 * Readings:
 * - A sentence reads as it did on the day it was sent, which is the heading it stands under. So a Late alert from
 *   yesterday about yesterday names no day, and it never changes.
 * - A task that was marked done has a line that says when, with the day when that is not the day of the alert. No other
 *   end is told, as the helper was not told either, and nor is it when the helper marked the alert Handled.
 */
class SentAlertsScreenTest : HelperListsPage() {
    private val friday = LocalDate(2026, 12, 11)
    private val sunday = LocalDate(2026, 12, 13)

    /** Sent to Bo on Sunday 13 December at 09:00. */
    private fun sent(
        id: Long,
        kind: AlertKind,
        title: String,
        about: HelperAlertDto.() -> HelperAlertDto = { this },
    ): SentAlertDto {
        val madeAt = Instant.parse("2026-12-13T08:00:00Z")
        val alert = HelperAlertDto(id, kind, "task-$id", sunday, title = title, madeAt = madeAt)
        return SentAlertDto(alert.about(), nickname = "Bo")
    }

    private fun late(
        id: Long,
        about: HelperAlertDto.() -> HelperAlertDto = { this },
    ) = sent(id, AlertKind.LATE, "Medicin") { copy(date = sunday, time = LocalTime(8, 0)).about() }

    private fun HelperAlertDto.ended(
        end: AlertEnd,
        at: String,
    ) = copy(end = end, closedAt = Instant.parse(at))

    private fun assertSays(vararg expected: Pair<SentAlertDto, String>) {
        server.lists.alerts = expected.map { it.first }
        val ids = expected.map { it.first.alert.id }
        page(bo()) {
            openList(HelpersTags.SENT_ALERTS, HelpersTags.sentAlert(ids.first()))
            assertEquals(expected.map { it.second }, ids.map { entry(HelpersTags.sentAlert(it)) })
        }
    }

    @Test
    fun `AC-40 every kind of alert has the sentence the helper saw with who got it and when`() {
        val riskDay = LocalDate(2026, 12, 18)
        val late = words(Res.string.helper_alert_late, "Medicin", "08:00")
        assertEquals("Medicin kl. 08:00 er ikke markeret som udført endnu.", late)
        val lateFriday = words(Res.string.helper_alert_late_day, "Medicin", "fredag 11/12", "08:00")
        val notDone = words(Res.string.helper_alert_not_done, "Tandlæge", "fredag 11/12")
        val atRisk =
            words(Res.string.helper_alert_done_by_at_risk, "Boligskema", "fredag 18/12", "fredag 18/12")

        assertSays(
            late(9) to "$late Bo kl. 09:00",
            late(8) { copy(date = friday) } to "$lateFriday Bo kl. 09:00",
            sent(7, AlertKind.NOT_DONE, "Tandlæge") { copy(date = friday) } to "$notDone Bo kl. 09:00",
            sent(6, AlertKind.WAITING, "Fotos") to
                "${words(Res.string.helper_alert_waiting, "Fotos")} Bo kl. 09:00",
            sent(5, AlertKind.DONE_BY_AT_RISK, "Boligskema") { copy(date = riskDay, doneBy = riskDay) } to
                "$atRisk Bo kl. 09:00",
            sent(4, AlertKind.KEEPS_SLIDING, "Rengøring") to
                "${words(Res.string.helper_alert_sliding, "Rengøring")} Bo kl. 09:00",
        )
    }

    @Test
    fun `AC-40 AC-43 a task marked done later says when and nothing else about how the alert went is said`() {
        val sentence = words(Res.string.helper_alert_late, "Medicin", "08:00")
        val sameDay = words(Res.string.helper_alert_done, "10:35")
        val dayAfter = words(Res.string.helper_alert_done_day, "mandag 14/12", "00:05")

        assertSays(
            late(9) { ended(AlertEnd.DONE, "2026-12-13T09:35:00Z") } to "$sentence $sameDay Bo kl. 09:00",
            late(8) { ended(AlertEnd.DONE, "2026-12-13T23:05:00Z") } to "$sentence $dayAfter Bo kl. 09:00",
            late(7) { ended(AlertEnd.MOVED, "2026-12-13T09:35:00Z") } to "$sentence Bo kl. 09:00",
            late(6).copy(handledAt = Instant.parse("2026-12-13T09:35:00Z")) to "$sentence Bo kl. 09:00",
            late(5).copy(nickname = null) to "$sentence Kl. 09:00",
        )
    }

    @Test
    fun `AC-40 AC-44 the alerts are under the day they were sent`() {
        val friday = sent(3, AlertKind.WAITING, "Fotos") { copy(madeAt = Instant.parse("2026-12-10T23:30:00Z")) }
        server.lists.alerts = listOf(told(9), late(8), friday)
        page(bo()) {
            openList(HelpersTags.SENT_ALERTS, HelpersTags.sentAlert(3))

            assertEquals(listOf("Sendte beskeder", "I dag", "I går", "Fredag 11/12"), headings())
        }
    }
}
