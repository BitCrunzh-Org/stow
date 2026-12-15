package app.stow.domain

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * T-37 busy time title and Private (spec 003 AC-50; plan 003 "Busy time title
 * and Private"; design §8 rule 2; OQ-12 (b) #81): busy time has an optional
 * title and a Private switch. A private busy block's title is private content:
 * a helper sees only that the time is busy. There is no helper serializer yet,
 * so the pure function [forHelper] pins the rule now and phase 6's helper
 * serializer must use it.
 *
 * Expected API (plan 003):
 *
 *     data class BusyBlock(
 *         ..., // days, start, end, energy, restAfter, pauses as today
 *         val title: String? = null,
 *         val private: Boolean = false,
 *     )
 *
 *     /** What a helper may see of [busyBlock]: a private block without its title. */
 *     fun forHelper(busyBlock: BusyBlock): BusyBlock
 *
 * Scenario: the user has a therapy session on Tuesdays and Thursdays 14:00 to
 * 15:00 (energy 2, 30 minutes rest after, paused over the Christmas week) and
 * school on weekdays 08:00 to 14:00.
 */
class BusyBlockForHelperTest {
    private val christmas = LocalDate(2026, 12, 21)..LocalDate(2026, 12, 27)

    private val therapy =
        BusyBlock(
            days = setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY),
            start = LocalTime(14, 0),
            end = LocalTime(15, 0),
            energy = 2,
            restAfter = 30.minutes,
            pauses = listOf(christmas),
            title = "Terapi hos Lone",
            private = true,
        )

    private val school =
        BusyBlock(
            days = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY),
            start = LocalTime(8, 0),
            end = LocalTime(14, 0),
            energy = 3,
            title = "Skole",
        )

    @Test
    fun `AC-50 busy time has no title and is not private by default`() {
        val plain =
            BusyBlock(days = setOf(DayOfWeek.MONDAY), start = LocalTime(8, 0), end = LocalTime(9, 0), energy = 1)

        assertNull(plain.title)
        assertFalse(plain.private)
    }

    @Test
    fun `AC-50 busy time keeps the title and Private switch it is given`() {
        assertEquals("Terapi hos Lone", therapy.title)
        assertTrue(therapy.private)
    }

    @Test
    fun `AC-50 a helper never gets the title of a private busy block`() {
        assertNull(forHelper(therapy).title)
    }

    @Test
    fun `AC-50 a helper still sees when a private busy block takes place and that it is busy`() {
        val seen = forHelper(therapy)

        assertEquals(therapy.days, seen.days)
        assertEquals(therapy.start, seen.start)
        assertEquals(therapy.end, seen.end)
        assertEquals(therapy.energy, seen.energy)
        assertEquals(therapy.restAfter, seen.restAfter)
        val pausesOf = { block: BusyBlock -> block.pauses.map { it.start to it.endInclusive } }
        assertEquals(pausesOf(therapy), pausesOf(seen))
        assertTrue(seen.private, "the helper is told the block is private")
    }

    @Test
    fun `AC-50 only the title is dropped from a private busy block for a helper`() {
        assertEquals(therapy.copy(title = null), forHelper(therapy))
    }

    @Test
    fun `AC-50 a private busy block without a title is the same for a helper`() {
        val untitled = therapy.copy(title = null)

        assertEquals(untitled, forHelper(untitled))
    }

    @Test
    fun `AC-50 a busy block that is not private keeps its title for a helper`() {
        assertEquals(school, forHelper(school))
        assertEquals("Skole", forHelper(school).title)
    }

    @Test
    fun `AC-50 dropping the title for a helper leaves the user's own busy block as it was`() {
        forHelper(therapy)

        assertEquals("Terapi hos Lone", therapy.title)
    }

    @Test
    fun `AC-50 a private busy block takes place on the same days for a helper`() {
        val seen = forHelper(therapy)

        for (date in listOf(LocalDate(2026, 12, 15), LocalDate(2026, 12, 22), LocalDate(2026, 12, 16))) {
            assertEquals(therapy.isOn(date), seen.isOn(date), "takes place on $date")
        }
    }
}
