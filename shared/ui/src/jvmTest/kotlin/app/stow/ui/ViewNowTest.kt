package app.stow.ui

import app.stow.client.sync.LocalApply
import app.stow.client.sync.ShownPlan
import app.stow.domain.Now
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.copyOf
import app.stow.ui.next.NextFixtures.openTask
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * T-20 carry-over from the PR 112 review (AC-19, AC-22): Next read the time zone once, so a change of the
 * phone's zone showed only after a restart. Views work out "now" in the plan settings' zone (AC-19), and the
 * zone is read again every time "now" is asked for, so the view follows the plan once `TimeZoneWatch` has
 * sent the phone's new zone.
 *
 * API expected (package `app.stow.ui`): `internal fun viewNow(clock: Clock, plan: StateFlow<ShownPlan?>,
 * phoneZone: () -> TimeZone = { TimeZone.currentSystemDefault() }): () -> Now`, giving
 * `planNow(clock.now(), plan.value?.settings, phoneZone())` on each call; `NextRoot` builds `NextFlow` with it.
 */
class ViewNowTest {
    /** 14:00 UTC: 15:00 in Copenhagen, 09:00 in New York. */
    private val clock =
        object : Clock {
            override fun now(): Instant = Instant.parse("2026-12-15T14:00:00Z")
        }

    private val copenhagenPlan: ShownPlan =
        LocalApply.shownPlan(copyOf(openTask("dishes", "Opvask")), emptyList(), at(15))

    private fun ShownPlan.inZone(id: String): ShownPlan = copy(settings = settings?.copy(timeZone = id))

    @Test
    fun `AC-19 Next's now follows a change of the plan settings' zone without a restart`() {
        val plan = MutableStateFlow<ShownPlan?>(copenhagenPlan)
        val now = viewNow(clock, plan) { TimeZone.of("Europe/Copenhagen") }
        assertEquals(Now(TODAY, LocalTime(15, 0)), now())

        plan.value = copenhagenPlan.inZone("America/New_York")

        assertEquals(Now(TODAY, LocalTime(9, 0)), now())
    }

    @Test
    fun `AC-19 before there are plan settings now follows the phone's current zone`() {
        var phone = TimeZone.of("Europe/Copenhagen")
        val now = viewNow(clock, MutableStateFlow(null)) { phone }
        assertEquals(Now(TODAY, LocalTime(15, 0)), now())

        phone = TimeZone.of("America/New_York")

        assertEquals(Now(TODAY, LocalTime(9, 0)), now())
    }

    @Test
    fun `AC-19 the Next view is built with the now that follows the zone`() {
        val start = File(System.getProperty("user.dir")).absoluteFile
        val root = generateSequence(start) { it.parentFile }.first { File(it, "shared/ui").isDirectory }
        val app = File(root, "shared/ui/src/commonMain/kotlin/app/stow/ui/App.kt").readText()
        val nextRoot = app.substringAfter("private fun NextRoot(").substringBefore("\n}\n")

        assertTrue("viewNow(" in nextRoot, "NextRoot does not build its now with viewNow")
    }
}
