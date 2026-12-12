package app.stow.server.testing

/**
 * A small reader for Dockerfiles, enough for the T-12 tests (AC-24): it joins
 * continuation lines, drops comments, keeps heredoc bodies with their
 * instruction and splits the file into build stages.
 */
class DockerfileModel(
    text: String,
) {
    data class Instruction(
        val keyword: String,
        val args: String,
    )

    /** One build stage: its `FROM` and the instructions after it. */
    data class Stage(
        val from: Instruction,
        val instructions: List<Instruction>,
    ) {
        /** The image reference of `FROM`, without `--platform=` flags or `AS name`. */
        val image: String =
            from.args
                .split(Regex("\\s+"))
                .first { it.isNotBlank() && !it.startsWith("--") }

        val name: String? =
            from.args
                .split(Regex("\\s+"))
                .let { parts ->
                    val asIndex = parts.indexOfFirst { it.equals("AS", ignoreCase = true) }
                    if (asIndex >= 0) parts.getOrNull(asIndex + 1) else null
                }

        fun all(keyword: String): List<Instruction> = instructions.filter { it.keyword == keyword }

        fun indexOfLast(keyword: String): Int = instructions.indexOfLast { it.keyword == keyword }
    }

    val instructions: List<Instruction> = parse(text)

    val stages: List<Stage> =
        buildList {
            var from: Instruction? = null
            val body = mutableListOf<Instruction>()
            for (instruction in instructions) {
                if (instruction.keyword == "FROM") {
                    from?.let { add(Stage(it, body.toList())) }
                    from = instruction
                    body.clear()
                } else if (from != null) {
                    body += instruction
                }
            }
            from?.let { add(Stage(it, body.toList())) }
        }

    val finalStage: Stage get() = stages.last()

    private companion object {
        val HEREDOC = Regex("""<<-?["']?([A-Za-z_][A-Za-z0-9_]*)["']?""")

        fun parse(text: String): List<Instruction> {
            val lines = text.lines()
            val result = mutableListOf<Instruction>()
            var index = 0
            while (index < lines.size) {
                var line = lines[index].trim()
                index++
                if (line.isEmpty() || line.startsWith("#")) continue
                val logical = StringBuilder()
                while (line.endsWith("\\")) {
                    logical.append(line.removeSuffix("\\")).append(' ')
                    line = nextContentLine(lines, index).also { index = it.second }.first
                }
                logical.append(line)
                HEREDOC.find(logical)?.let { match ->
                    val end = match.groupValues[1]
                    while (index < lines.size && lines[index].trim() != end) {
                        logical.append('\n').append(lines[index])
                        index++
                    }
                    index++
                }
                val full = logical.toString().trim()
                val keyword = full.substringBefore(' ').substringBefore('\t').uppercase()
                result += Instruction(keyword, full.substring(keyword.length).trim())
            }
            return result
        }

        /** The next line of a continuation, skipping comment lines (Docker ignores them there). */
        fun nextContentLine(
            lines: List<String>,
            start: Int,
        ): Pair<String, Int> {
            var index = start
            while (index < lines.size && lines[index].trim().startsWith("#")) index++
            if (index >= lines.size) return "" to index
            return lines[index].trim() to index + 1
        }
    }
}
