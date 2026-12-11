package app.stow.server.auth

import java.util.Locale

/**
 * Normalises email addresses before they are stored, compared or counted
 * (AC-5, AC-9, AC-11), so `Alice@Example.TEST` and `alice@example.test` are
 * one address.
 *
 * Only trimming and lower-casing (with [Locale.ROOT], so the server's locale
 * never matters) are applied; nothing is folded to look-alike characters.
 *
 * For the trial only plain ASCII addresses are accepted: a non-ASCII address
 * needs SMTPUTF8 support on every mail server on the way, which a self-hosted
 * relay cannot promise. Internationalised domains still work in their `xn--`
 * form.
 */
object EmailAddresses {
    /** The `accounts.email` column length (RFC 5321 path limit). */
    const val MAX_LENGTH = 254
    private const val MAX_LOCAL_LENGTH = 64
    private const val MAX_LABEL_LENGTH = 63

    /** Characters allowed in an unquoted local part (RFC 5322 `dot-atom`). */
    private val localPart = Regex("""[a-z0-9!#$%&'*+/=?^_`{|}~-]+(\.[a-z0-9!#$%&'*+/=?^_`{|}~-]+)*""")
    private val domainLabel = Regex("""[a-z0-9]([a-z0-9-]*[a-z0-9])?""")

    /**
     * Returns [raw] trimmed and lower-cased, or null when it is not a usable
     * address: not exactly one `@`, an empty or invalid part on either side,
     * a domain without a dot, any whitespace, control or non-ASCII character
     * (so no mail header can be injected), or longer than [MAX_LENGTH].
     */
    fun normalise(raw: String): String? {
        val address = raw.trim().lowercase(Locale.ROOT)
        val parts = address.split('@')
        val local = parts.first()
        val domain = parts.last()
        val labels = domain.split('.')
        val usable =
            address.length <= MAX_LENGTH &&
                parts.size == 2 &&
                local.length <= MAX_LOCAL_LENGTH &&
                localPart.matches(local) &&
                labels.size >= 2 &&
                labels.all { it.length <= MAX_LABEL_LENGTH && domainLabel.matches(it) }
        return address.takeIf { usable }
    }
}
