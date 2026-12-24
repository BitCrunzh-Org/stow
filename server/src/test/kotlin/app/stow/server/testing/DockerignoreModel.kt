package app.stow.server.testing

/**
 * A small reader for `.dockerignore`, enough for the T-27 tests (slice 005,
 * AC-2): `*`, `?` and `**` in patterns, `!` exceptions, the last matching line
 * wins, and a pattern that matches a folder covers everything in it.
 */
class DockerignoreModel(
    text: String,
) {
    private data class Rule(
        val pattern: Regex,
        val excludes: Boolean,
    )

    private val rules: List<Rule> =
        text
            .lines()
            .map { it.trim() }
            .filterNot { it.isEmpty() || it.startsWith("#") }
            .map { line -> Rule(toRegex(line.removePrefix("!").trim().trim('/')), !line.startsWith("!")) }

    /** Whether [path] (relative to the repository root, with `/`) stays out of the build context. */
    fun excludes(path: String): Boolean {
        val parts = path.split('/')
        val pathAndParents = parts.indices.map { parts.take(it + 1).joinToString("/") }
        return rules.lastOrNull { rule -> pathAndParents.any(rule.pattern::matches) }?.excludes ?: false
    }

    private companion object {
        val TOKEN = Regex("""\*\*/|\*\*|\*|\?|[^*?]+""")

        fun toRegex(pattern: String): Regex =
            TOKEN
                .findAll(pattern)
                .joinToString("") { token ->
                    when (token.value) {
                        "**/" -> "(?:.*/)?"
                        "**" -> ".*"
                        "*" -> "[^/]*"
                        "?" -> "[^/]"
                        else -> Regex.escape(token.value)
                    }
                }.toRegex()
    }
}
