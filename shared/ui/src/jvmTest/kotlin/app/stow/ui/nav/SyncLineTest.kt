package app.stow.ui.nav

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import app.stow.client.sync.SyncStatus
import app.stow.ui.shownText
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * T-16 quiet sync line (AC-17): "Not synced since 14:05 · 3 changes waiting"
 * in Danish words from resources, or nothing at all.
 *
 * API (plan 003 `shared/ui` `nav`; names chosen by these tests):
 * `@Composable fun SyncLine(status: SyncStatus, zone: TimeZone)`, its line tagged
 * `ShellTags.SYNC_LINE`; the time is the last pull's wall clock time in [zone]
 * (the plan settings' zone, AC-19) as `HH:mm`.
 *
 * Decision (spec gives only the one example): a phone that has never pulled
 * shows the line without a time.
 */
@OptIn(ExperimentalTestApi::class)
class SyncLineTest {
    private val copenhagen = TimeZone.of("Europe/Copenhagen")

    // 13:05 UTC is 14:05 in Copenhagen in December.
    private val lastPull = Instant.parse("2026-12-16T13:05:00Z")

    private fun ComposeUiTest.showLine(
        status: SyncStatus,
        zone: TimeZone = copenhagen,
    ) = setContent { SyncLine(status, zone) }

    @Test
    fun `AC-17 nothing about sync is shown while sync is quiet`() =
        runComposeUiTest {
            showLine(SyncStatus.Quiet)

            onNodeWithTag(ShellTags.SYNC_LINE).assertDoesNotExist()
        }

    @Test
    fun `AC-17 the line says since when the phone has not synced in the plan zone`() =
        runComposeUiTest {
            showLine(SyncStatus.Behind(lastPull, 3))

            val line = onNodeWithTag(ShellTags.SYNC_LINE).shownText()
            assertTrue("14:05" in line, "the sync line does not show 14:05: $line")
        }

    @Test
    fun `AC-17 the time follows the plan zone not UTC`() =
        runComposeUiTest {
            showLine(SyncStatus.Behind(lastPull, 3), TimeZone.UTC)

            val line = onNodeWithTag(ShellTags.SYNC_LINE).shownText()
            assertTrue("13:05" in line, "the sync line does not show 13:05 in UTC: $line")
        }

    @Test
    fun `AC-17 the line says how many changes are waiting`() =
        runComposeUiTest {
            showLine(SyncStatus.Behind(lastPull, 7))

            val line = onNodeWithTag(ShellTags.SYNC_LINE).shownText()
            assertTrue("7" in line, "the sync line does not show 7 changes waiting: $line")
        }

    @Test
    fun `AC-17 a phone that never synced still shows the line without a time`() =
        runComposeUiTest {
            showLine(SyncStatus.Behind(null, 2))

            val line = onNodeWithTag(ShellTags.SYNC_LINE).shownText()
            assertTrue(line.isNotBlank(), "the sync line is empty")
            assertFalse(":" in line, "the sync line shows a time although the phone never synced: $line")
            assertFalse("null" in line, "the sync line shows null: $line")
        }
}
