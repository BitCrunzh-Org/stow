package app.stow.ui.helpers

/** Hands a text to the phone's own share sheet (slice 005 AC-6). The app shell provides it where there is one. */
fun interface TextSharer {
    fun share(text: String)
}
