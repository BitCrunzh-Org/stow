package app.stow.ui.settings

import app.stow.api.BusyBlockDto
import app.stow.ui.setup.SCHOOL_OR_WORK_DEFAULTS
import kotlinx.coroutines.flow.update
import kotlinx.datetime.LocalTime

/** The longest busy title, in code points as the server counts it (AC-50). */
private const val MAX_BUSY_TITLE_LENGTH = 60

/** The hours new busy time starts with, as in setup. */
private const val NEW_BUSY_START_HOUR = 8
private const val NEW_BUSY_END_HOUR = 15

/**
 * Editing busy time (AC-41, AC-50). Busy blocks have no id, so the editor and Remove follow the block itself:
 * they look for it in the latest settings at the place it was shown first and, when a pull has moved it,
 * anywhere else in the list. Other blocks never change. The draft sends nothing until it is saved.
 */
interface BusyEditing {
    /** Opens a draft for new busy time with setup's school-or-work defaults. */
    fun addBusy()

    /** Opens the busy time at [index] in a draft. */
    fun editBusy(index: Int)

    /** Changes the open draft. */
    fun changeDraft(block: BusyBlockDto)

    /** Closes the draft without sending anything. */
    fun cancelBusy()

    /**
     * Sends the draft in the place of the block it was opened on (at the end when new, or when that block is
     * gone) and closes it; a draft
     * without a weekday, that does not end after it starts, with a title over 60 characters or with a pause that
     * ends before it starts is not sent, and the state names the problem. The title is sent trimmed, and an
     * empty title as none.
     */
    suspend fun saveBusy()

    /**
     * Removes the busy time the user meant and closes the draft: the block the open draft was opened on, or
     * without one the block shown at [index]. When that block is gone, nothing is sent.
     */
    suspend fun removeBusy(index: Int)
}

/** [BusyEditing] over the plan settings in [store]. */
internal class BusyDrafts(
    private val store: PlanSettingsStore,
) : BusyEditing {
    override fun addBusy() {
        if (store.screen.value.settings == null) return
        store.screen.update { it.copy(busyDraft = newBusyDraft(), problem = null) }
    }

    override fun editBusy(index: Int) {
        val block =
            store.screen.value.settings
                ?.busy
                ?.getOrNull(index) ?: return
        store.screen.update { it.copy(busyDraft = BusyDraft(index, block, original = block), problem = null) }
    }

    override fun changeDraft(block: BusyBlockDto) {
        store.screen.update { state ->
            state.busyDraft?.let { state.copy(busyDraft = it.copy(block = block), problem = null) } ?: state
        }
    }

    override fun cancelBusy() {
        store.screen.update { it.copy(busyDraft = null, problem = null) }
    }

    override suspend fun saveBusy() {
        val draft = store.screen.value.busyDraft ?: return
        val block = draft.block.cleaned()
        val problem = problemOf(block)
        if (problem != null) {
            store.screen.update { it.copy(problem = problem) }
            return
        }
        store.change { settings ->
            val busy = settings.busy
            val index = draft.original?.let { busy.placeOf(it, draft.index) }
            if (index == null) {
                settings.copy(busy = busy + block)
            } else {
                settings.copy(busy = busy.mapIndexed { i, old -> if (i == index) block else old })
            }
        }
        store.screen.update { it.copy(busyDraft = null) }
    }

    override suspend fun removeBusy(index: Int) {
        val screen = store.screen.value
        val draft = screen.busyDraft?.takeIf { it.original != null }
        val meant = draft?.original ?: screen.settings?.busy?.getOrNull(index) ?: return
        val shownAt = draft?.index ?: index
        if (store.current()?.busy?.placeOf(meant, shownAt) == null) return
        store.change { settings ->
            val place = settings.busy.placeOf(meant, shownAt)
            if (place == null) settings else settings.copy(busy = settings.busy.filterIndexed { i, _ -> i != place })
        }
        store.screen.update { it.copy(busyDraft = null) }
    }
}

/** A draft for new busy time with setup's school-or-work defaults. */
internal fun newBusyDraft(): BusyDraft =
    BusyDraft(
        index = null,
        block =
            BusyBlockDto(
                days = emptyList(),
                start = LocalTime(NEW_BUSY_START_HOUR, 0),
                end = LocalTime(NEW_BUSY_END_HOUR, 0),
                energy = SCHOOL_OR_WORK_DEFAULTS.energy,
                restAfterMinutes = SCHOOL_OR_WORK_DEFAULTS.restAfter.inWholeMinutes.toInt(),
                pauses = emptyList(),
            ),
    )

/** Where [block] is now: at [shownAt] when it is still there, else its first place by value; null when gone. */
private fun List<BusyBlockDto>.placeOf(
    block: BusyBlockDto,
    shownAt: Int?,
): Int? = if (shownAt != null && getOrNull(shownAt) == block) shownAt else indexOf(block).takeIf { it >= 0 }

/** The block as it is sent: the title trimmed (empty is no title), energy and rest not below zero. */
internal fun BusyBlockDto.cleaned(): BusyBlockDto =
    copy(
        title = title?.trim()?.ifEmpty { null },
        energy = energy.coerceAtLeast(0),
        restAfterMinutes = restAfterMinutes.coerceAtLeast(0),
    )

/** Why [block] cannot be saved; null when it can. */
internal fun problemOf(block: BusyBlockDto): PlanSettingsProblem? =
    when {
        block.days.isEmpty() -> PlanSettingsProblem.NO_DAYS
        block.end <= block.start -> PlanSettingsProblem.END_NOT_AFTER_START
        (block.title?.lengthInCodePoints() ?: 0) > MAX_BUSY_TITLE_LENGTH -> PlanSettingsProblem.TITLE_TOO_LONG
        block.pauses.any { it.last < it.first } -> PlanSettingsProblem.PAUSE_ENDS_BEFORE_START
        else -> null
    }

/** Code points in a well-formed string: each surrogate pair counts once. */
private fun String.lengthInCodePoints(): Int = count { !it.isLowSurrogate() }
