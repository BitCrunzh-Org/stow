package app.stow.android.helpers

import android.content.Context
import android.content.Intent
import app.stow.ui.helpers.TextSharer

/** The phone's own share sheet (slice 005 AC-6). The app the user picks there gets the text and nothing else. */
class ShareSheet(
    private val context: Context,
) : TextSharer {
    override fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        // Not an activity's context, so the sheet needs a task of its own.
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
