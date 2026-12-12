package app.stow.server.testing

/**
 * A small, indentation-based reader for the Compose file, enough for the T-12
 * tests (AC-24). No YAML library is on the server's test compile classpath,
 * and the architecture table does not list one, so this only finds mapping
 * keys by indentation and returns the text below them.
 */
class ComposeYaml(
    text: String,
) {
    private val lines: List<String> =
        text
            .lines()
            .filterNot { it.trim().startsWith("#") }

    /**
     * The block under the key path, for example `block("services", "stow", "build")`:
     * the inline value on the key's own line followed by every more-indented
     * line below it. `null` when the key does not exist.
     */
    fun block(vararg path: String): String? {
        var from = 0
        var to = lines.size
        var parentIndent = -1
        var text: String? = null
        for (key in path) {
            val found = findKey(key, from, to, parentIndent) ?: return null
            val keyIndent = indentOf(lines[found])
            var end = found + 1
            while (end < to && (lines[end].isBlank() || indentOf(lines[end]) > keyIndent)) end++
            val inline = lines[found].trim().substringAfter(':').trim()
            text = (listOf(inline) + lines.subList(found + 1, end)).joinToString("\n")
            from = found + 1
            to = end
            parentIndent = keyIndent
        }
        return text
    }

    /** The keys directly below the key path, for example the service names below `services`. */
    fun keys(vararg path: String): List<String> {
        val children =
            block(*path)
                ?.lines()
                ?.drop(1)
                ?.filter { it.isNotBlank() }
                .orEmpty()
        val childIndent = children.minOfOrNull { indentOf(it) }
        return children
            .filter { indentOf(it) == childIndent && !it.trim().startsWith("-") }
            .map {
                it
                    .trim()
                    .substringBefore(':')
                    .trim()
                    .trim('"', '\'')
            }
    }

    private fun findKey(
        key: String,
        from: Int,
        to: Int,
        parentIndent: Int,
    ): Int? {
        val candidates = (from until to).filter { lines[it].isNotBlank() && indentOf(lines[it]) > parentIndent }
        val childIndent = candidates.minOfOrNull { indentOf(lines[it]) } ?: return null
        val keyLine = Regex("""^["']?${Regex.escape(key)}["']?\s*:(\s|$).*""")
        return candidates.firstOrNull { indentOf(lines[it]) == childIndent && keyLine.matches(lines[it].trim()) }
    }

    companion object {
        fun indentOf(line: String): Int = line.length - line.trimStart().length

        /**
         * The items of a block: `- item` lines, or the entries of an inline
         * `[a, b]` list, with quotes removed.
         */
        fun items(block: String): List<String> {
            val inline = block.lines().first().trim()
            if (inline.startsWith("[")) {
                return inline
                    .removePrefix("[")
                    .removeSuffix("]")
                    .split(',')
                    .map { it.trim().trim('"', '\'') }
                    .filter { it.isNotEmpty() }
            }
            return block
                .lines()
                .drop(1)
                .map { it.trim() }
                .filter { it.startsWith("-") }
                .map {
                    it
                        .removePrefix("-")
                        .trim()
                        .trim('"', '\'')
                }
        }

        /** The scalar value of a block's own line, with quotes removed. */
        fun scalar(block: String): String =
            block
                .lines()
                .first()
                .trim()
                .trim('"', '\'')
    }
}
