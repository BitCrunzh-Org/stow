package app.stow.server.auth

/**
 * The rule for a nickname (AC-7, AC-10; design §8.1), used when an account is
 * created and when the nickname is changed.
 */
object Nicknames {
    /** The longest nickname, in Unicode code points. */
    const val MAX_LENGTH = 40

    /**
     * [raw] trimmed of leading and trailing whitespace, or null when the result
     * is empty, longer than [MAX_LENGTH] code points, or holds a control
     * character (Unicode category Cc: C0, DEL and C1).
     */
    fun normalise(raw: String): String? {
        val nickname = raw.trim()
        val length = nickname.codePointCount(0, nickname.length)
        val hasControl = nickname.codePoints().anyMatch(Character::isISOControl)
        return nickname.takeIf { it.isNotEmpty() && length <= MAX_LENGTH && !hasControl }
    }
}
