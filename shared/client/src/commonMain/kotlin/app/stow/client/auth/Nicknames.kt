package app.stow.client.auth

/**
 * The server's nickname rule on the phone (AC-6, AC-10; design §8.1), so a nickname the server would refuse is
 * not sent: trimmed, 1 to 40 characters counted as Unicode code points (an emoji is one), no ISO control
 * characters.
 */
object Nicknames {
    /** The longest nickname, in Unicode code points, as on the server. */
    const val MAX_LENGTH = 40

    /** [raw] trimmed when it is a usable nickname, else null. */
    fun normalise(raw: String): String? {
        val nickname = raw.trim()
        val usable = nickname.isNotEmpty() && codePoints(nickname) <= MAX_LENGTH && nickname.none(Char::isISOControl)
        return nickname.takeIf { usable }
    }

    /** Counts a surrogate pair as one character, like `String.codePointCount` on the JVM. */
    private fun codePoints(text: String): Int =
        text.indices.count { i -> !(text[i].isLowSurrogate() && i > 0 && text[i - 1].isHighSurrogate()) }
}
