package app.stow.ui.helper

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.stow.api.BusyBlockDto
import app.stow.api.PlanSettingsDto
import app.stow.client.helper.HelperSettingsChange
import app.stow.ui.settings.BusyDraft
import app.stow.ui.settings.BusyTimeActions
import app.stow.ui.settings.PlanSettingsProblem
import app.stow.ui.settings.cleaned
import app.stow.ui.settings.newBusyDraft
import app.stow.ui.settings.problemOf
import org.jetbrains.compose.resources.StringResource

/** Busy time, saved one at a time from a [draft], which stays open until the server has it. */
@Stable
internal class HelperBusyTime(
    private val page: PageNow,
    private val sender: SheetSender,
    private val onLate: (StringResource) -> Unit,
    private val onPage: () -> Unit,
) : BusyTimeActions {
    var draft by mutableStateOf<BusyDraft?>(null)
        private set
    var invalid by mutableStateOf<PlanSettingsProblem?>(null)
        private set
    val problem: StringResource? get() = sender.problem

    private val settings: PlanSettingsDto? get() = page.shown()?.plan?.planSettings

    /** The settings as they were when the draft was opened. */
    private var opened: PlanSettingsDto? = null

    /** What was sent last from the open draft. */
    private var tried: HelperSettingsChange.Busy? = null

    override fun addBusy() = open(newBusyDraft())

    override fun editBusy(index: Int) {
        settings?.busy?.getOrNull(index)?.let { open(BusyDraft(index, it, original = it)) }
    }

    private fun open(new: BusyDraft) {
        forget()
        opened = settings
        draft = new
        onPage()
    }

    override fun draft(block: BusyBlockDto) {
        draft = draft?.copy(block = block)
        invalid = null
        sender.problem = null
    }

    override fun saveBusy() {
        val block = draft?.block?.cleaned() ?: return
        invalid = problemOf(block)
        if (invalid == null) send(block)
    }

    override fun removeBusy(index: Int) = send(block = null)

    override fun cancelBusy() {
        forget()
        onPage()
    }

    /** Sends the draft as [block], or removes the busy time it was opened on. */
    private fun send(block: BusyBlockDto?) {
        goOnFromLastTry()
        val change = HelperSettingsChange.Busy(opened ?: return, draft?.original, block)
        val isSent =
            sender.send({ page.sendSettings(change) }, { it.words(isAlone = true) }, onLate) {
                forget()
                onPage()
            }
        if (isSent) tried = change
    }

    /** When only the answer to the last try was lost, that is the busy time to change now. */
    private fun goOnFromLastTry() {
        val now = settings
        val last = tried
        if (now == null || last?.block == null || last.onto(now) != now) return
        opened = now
        draft = draft?.copy(original = last.block)
        tried = null
    }

    fun forget() {
        sender.startOver()
        opened = null
        tried = null
        draft = null
        invalid = null
    }
}
