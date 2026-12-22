package app.stow.ui.settings

import app.stow.api.AppViewDto
import app.stow.api.ViewSettingsDto
import app.stow.ui.settings.ViewDetail.ANCHOR_ICON
import app.stow.ui.settings.ViewDetail.BUSY_TIME
import app.stow.ui.settings.ViewDetail.DAY_LOAD
import app.stow.ui.settings.ViewDetail.DONE_COUNT
import app.stow.ui.settings.ViewDetail.ENERGY
import app.stow.ui.settings.ViewDetail.ICONS
import app.stow.ui.settings.ViewDetail.MOVED_MARK
import app.stow.ui.settings.ViewDetail.PRIORITY_MARK
import app.stow.ui.settings.ViewDetail.TASKS_PER_DAY
import app.stow.ui.settings.ViewDetail.TASK_NOTE
import app.stow.ui.settings.ViewDetail.THEN_LINE
import app.stow.ui.settings.ViewDetail.TIME
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * T-27 the detail switches the view settings screen offers (spec 003 AC-35; Views "Detail settings").
 *
 * API (plan 003 `shared/ui` `settings`; names chosen by these tests), package `app.stow.ui.settings`, pure:
 * - `enum class ViewDetail { TIME, ANCHOR_ICON, ENERGY, PRIORITY_MARK, THEN_LINE, DONE_COUNT, DAY_LOAD,
 *    TASKS_PER_DAY, BUSY_TIME, MOVED_MARK, TASK_NOTE }`, one per row of the *Views* table, in table order
 * - `fun detailsOf(view: AppViewDto): List<ViewDetail>`: the details [view] uses, in table order
 *   ("Not used" rows left out)
 * - `fun ViewSettingsDto.isOn(view: AppViewDto, detail: ViewDetail): Boolean`: the switch's value
 *   (false for a detail the view does not use)
 * - `fun ViewSettingsDto.withDetail(view: AppViewDto, detail: ViewDetail, on: Boolean): ViewSettingsDto`:
 *   only that one switch changed; unchanged for a detail the view does not use
 */
class ViewDetailsTest {
    /** One row of the Views "Detail settings" table; null is "Not used". */
    private data class Row(
        val detail: ViewDetail,
        val next: Boolean?,
        val today: Boolean?,
        val week: Boolean?,
    ) {
        fun value(view: AppViewDto): Boolean? =
            when (view) {
                AppViewDto.NEXT -> next
                AppViewDto.TODAY -> today
                AppViewDto.WEEK -> week
            }
    }

    private val on = true
    private val off = false
    private val notUsed: Boolean? = null

    /** The Views spec "Detail settings" table, written out as it stands there. */
    private val table =
        listOf(
            Row(TIME, next = on, today = on, week = off),
            Row(ANCHOR_ICON, next = on, today = on, week = on),
            Row(ENERGY, next = off, today = off, week = off),
            Row(PRIORITY_MARK, next = off, today = off, week = off),
            Row(THEN_LINE, next = off, today = notUsed, week = notUsed),
            // AC-35 / OQ-18 owner decision 2026-12-22: Week has no Done count switch.
            Row(DONE_COUNT, next = off, today = on, week = notUsed),
            Row(DAY_LOAD, next = notUsed, today = off, week = on),
            Row(TASKS_PER_DAY, next = notUsed, today = notUsed, week = on),
            Row(BUSY_TIME, next = notUsed, today = on, week = off),
            Row(MOVED_MARK, next = off, today = off, week = off),
            Row(TASK_NOTE, next = off, today = off, week = notUsed),
            // AC-35 "Icons" (owner 2026-12-22, T-27c): "Vis ikoner", off by default, in all three views, put last.
            Row(ICONS, next = off, today = off, week = off),
        )

    private fun usedBy(view: AppViewDto): List<ViewDetail> = table.filter { it.value(view) != null }.map { it.detail }

    @Test
    fun `AC-35 there is one detail per row of the Views table in table order`() {
        assertEquals(table.map { it.detail }, ViewDetail.entries.toList())
    }

    @Test
    fun `AC-35 Next offers exactly the details the Views table uses for Next`() {
        assertEquals(table.filter { it.next != null }.map { it.detail }, detailsOf(AppViewDto.NEXT))
    }

    @Test
    fun `AC-35 Today offers exactly the details the Views table uses for Today`() {
        assertEquals(table.filter { it.today != null }.map { it.detail }, detailsOf(AppViewDto.TODAY))
    }

    @Test
    fun `AC-35 Week offers exactly the details the Views table uses for Week`() {
        assertEquals(table.filter { it.week != null }.map { it.detail }, detailsOf(AppViewDto.WEEK))
    }

    @Test
    fun `AC-35 every switch of a new account has the Views table default`() {
        val defaults = ViewSettingsDto()

        AppViewDto.entries.forEach { view ->
            table.filter { it.value(view) != null }.forEach { row ->
                assertEquals(row.value(view), defaults.isOn(view, row.detail), "${row.detail} in $view")
            }
        }
    }

    @Test
    fun `AC-35 flipping one switch changes only that switch of that view`() {
        val defaults = ViewSettingsDto()
        val switches = AppViewDto.entries.flatMap { view -> usedBy(view).map { view to it } }

        switches.forEach { (view, detail) ->
            val flipped = defaults.withDetail(view, detail, !defaults.isOn(view, detail))

            switches.forEach { (other, otherDetail) ->
                val changed = other == view && otherDetail == detail
                val expected = defaults.isOn(other, otherDetail) != changed
                val what = "$otherDetail in $other after flipping $detail in $view"
                assertEquals(expected, flipped.isOn(other, otherDetail), what)
            }
        }
    }

    @Test
    fun `AC-35 a detail a view does not use is off and cannot be switched on`() {
        val defaults = ViewSettingsDto()

        assertFalse(defaults.isOn(AppViewDto.NEXT, DAY_LOAD))
        assertEquals(defaults, defaults.withDetail(AppViewDto.NEXT, DAY_LOAD, true))
        assertEquals(defaults, defaults.withDetail(AppViewDto.TODAY, THEN_LINE, true))
        assertEquals(defaults, defaults.withDetail(AppViewDto.WEEK, TASK_NOTE, true))
    }

    @Test
    fun `AC-35 switching a detail keeps the start view the hidden views and the calendar`() {
        val settings = ViewSettingsDto(startView = AppViewDto.WEEK, todayHidden = true, calendarOn = false)

        val changed = settings.withDetail(AppViewDto.WEEK, ENERGY, true)

        assertEquals(true, changed.isOn(AppViewDto.WEEK, ENERGY))

        assertEquals(AppViewDto.WEEK, changed.startView)
        assertEquals(true, changed.todayHidden)
        assertEquals(false, changed.calendarOn)
    }

    @Test
    fun `AC-35 Vis ikoner is offered last in Next Today and Week`() {
        AppViewDto.entries.forEach { view ->
            assertEquals(ICONS, detailsOf(view).last(), "$view")
        }
    }

    @Test
    fun `AC-35 Vis ikoner can be switched on in one view without turning it on in the others`() {
        val todayOn = ViewSettingsDto().withDetail(AppViewDto.TODAY, ICONS, true)

        assertEquals(true, todayOn.today.icons)
        assertEquals(true, todayOn.isOn(AppViewDto.TODAY, ICONS))
        assertFalse(todayOn.isOn(AppViewDto.NEXT, ICONS))
        assertFalse(todayOn.isOn(AppViewDto.WEEK, ICONS))
    }

    @Test
    fun `AC-35 the Vis ikoner switch reads each view's own icons field`() {
        val settings =
            ViewSettingsDto()
                .withDetail(AppViewDto.NEXT, ICONS, true)
                .withDetail(AppViewDto.WEEK, ICONS, true)

        assertEquals(true, settings.next.icons)
        assertEquals(true, settings.week.icons)
        assertFalse(settings.today.icons)
    }
}
