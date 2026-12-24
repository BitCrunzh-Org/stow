package app.stow.server.infra

import app.stow.server.testing.ComposeYaml
import app.stow.server.testing.DockerfileModel
import app.stow.server.testing.DockerignoreModel
import app.stow.server.testing.RepoFiles
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import kotlin.test.Test

/**
 * Slice 005, T-27 (AC-2; plan "Page"): the server image holds the built helper
 * web app, so the server serves `/helper` from its own image.
 *
 * As in [DockerfileTest], the image itself is built in CI; these tests read
 * the files. That `/helper` answers from the folder in `STOW_HELPER_WEB_DIR`,
 * and does not exist when it is blank, is tested in `HelperWebFilesRouteTest`.
 *
 * Contract assumed here (for the implementer):
 * - A build stage runs `:server:installDist` and
 *   `:apps:helper-web:wasmJsBrowserDistribution`.
 * - One `COPY --from=<that stage>` in the final stage copies
 *   `apps/helper-web/build/dist/wasmJs/productionExecutable` to an absolute
 *   folder outside the server's own `lib/` and `bin/`. It stays owned by root:
 *   no `--chown` or `--chmod`, and no `chown`, `chmod` or `install` in a `RUN`
 *   that names the folder or a folder above it.
 * - `ENV STOW_HELPER_WEB_DIR` in the final stage is exactly that folder.
 * - A blank `STOW_HELPER_WEB_DIR=` in `.env` switches the web app off, so the
 *   Compose file does not set the variable itself, and `.env.example` lists it
 *   commented out (a blank active line would switch it off for everyone).
 * - `.dockerignore` lets the Yarn lock and all sources through, and keeps out
 *   secrets, build output and `.git`.
 * - `infra/README.md` and `.env.example` no longer say that the image lacks
 *   the web app.
 */
class HelperWebImageTest {
    private val dockerfile by lazy { DockerfileModel(RepoFiles.read(DockerfileTest.DOCKERFILE)) }
    private val dockerignore by lazy { DockerignoreModel(RepoFiles.read(".dockerignore")) }

    @Test
    fun `AC-2 a build stage builds the server and the production web app`() {
        val runs =
            dockerfile.stages
                .dropLast(1)
                .flatMap { it.all("RUN") }
                .joinToString("\n") { it.args }
        runs shouldContain ":server:installDist"
        runs shouldContain ":apps:helper-web:wasmJsBrowserDistribution"
    }

    @Test
    fun `AC-2 the image holds the web app from the stage that built it`() {
        val copy = webAppCopy()
        val source = dockerfile.stages.dropLast(1).firstOrNull { it.name == copy.fromStage }
        withClue("COPY --from=${copy.fromStage} must name a build stage") { source.shouldNotBeNull() }
        withClue("stage ${copy.fromStage} must build the web app it is copied from") {
            source!!.all("RUN").joinToString("\n") { it.args } shouldContain "wasmJsBrowserDistribution"
        }
    }

    @Test
    fun `AC-2 the web app is outside the server's own lib and bin`() {
        val folder = webAppCopy().target
        folder shouldStartWith "/"
        for (own in listOf("/opt/stow/lib", "/opt/stow/bin")) {
            withClue("$folder must not be in $own") { "$folder/".startsWith("$own/") shouldBe false }
        }
        withClue("the web app needs a folder of its own") { (folder in setOf("/", "/opt/stow")) shouldBe false }
    }

    @Test
    fun `AC-2 the server's user cannot write the web app`() {
        val copy = webAppCopy()
        withClue("COPY makes the files root's own; leave out --chown and --chmod") {
            copy.flags.filter { it.startsWith("--chown") || it.startsWith("--chmod") }.shouldBeEmpty()
        }
        val folderAndParents =
            generateSequence(copy.target) { it.substringBeforeLast('/') }
                .takeWhile { it.isNotEmpty() }
                .toSet()
        val opened =
            dockerfile.finalStage
                .all("RUN")
                .flatMap { it.args.split(Regex("&&|;|\\n")) }
                .filter { Regex("""\b(chown|chmod|install)\b""").containsMatchIn(it) }
                .filter { command ->
                    command.split(Regex("\\s+")).any { it.trim('"', '\'').removeSuffix("/") in folderAndParents }
                }
        withClue("no RUN may hand ${copy.target} or a folder above it to another user") { opened.shouldBeEmpty() }
    }

    @Test
    fun `AC-2 STOW_HELPER_WEB_DIR is the folder the web app is copied to`() {
        val value =
            dockerfile.finalStage.all("ENV").firstNotNullOfOrNull { env ->
                Regex("""\b$WEB_DIR(?:=|\s+)["']?([^\s"']+)""").find(env.args)?.groupValues?.get(1)
            }
        withClue("the final stage must set ENV $WEB_DIR") { value.shouldNotBeNull() }
        value shouldBe webAppCopy().target
    }

    @Test
    fun `AC-2 a blank STOW_HELPER_WEB_DIR in the env file can switch the web app off`() {
        val environment =
            ComposeYaml(RepoFiles.read(ComposeFileTest.COMPOSE_FILE)).block("services", "stow", "environment").orEmpty()
        withClue("a value under stow.environment would win over .env") { environment shouldNotContain WEB_DIR }
        val listed = EnvExampleTest.parse(RepoFiles.read(EnvExampleTest.ENV_EXAMPLE)).filter { it.key == WEB_DIR }
        withClue("$WEB_DIR must be listed in the env example, commented out") {
            listed.shouldNotBeEmpty()
            listed.all { it.commented } shouldBe true
        }
    }

    @Test
    fun `AC-2 the build context holds the Yarn lock and every source file`() {
        val sources =
            listOf("apps/helper-web", "shared", "server", "build-logic").flatMap { module ->
                RepoFiles
                    .file(module)
                    .walkTopDown()
                    .onEnter { it.name !in OUTPUT_FOLDERS || "/src/" in it.invariantSeparatorsPath }
                    .filter { it.isFile }
                    .map { it.relativeTo(RepoFiles.root).invariantSeparatorsPath }
                    .filter { "/src/" in it || it.endsWith(".gradle.kts") }
                    .toList()
            }
        sources.shouldNotBeEmpty()
        withClue("files the image build needs but .dockerignore keeps out") {
            (BUILD_FILES + sources).filter(dockerignore::excludes).shouldBeEmpty()
        }
    }

    @Test
    fun `AC-2 the build context keeps out secrets, build output and git`() {
        withClue("files .dockerignore must keep out (design §8.8)") {
            KEPT_OUT.filterNot(dockerignore::excludes).shouldBeEmpty()
        }
    }

    @Test
    fun `AC-2 the notes say the image holds the web app`() {
        val notes = plainText(SelfHostingNotesTest.NOTES)
        notes shouldContain "stow_helper_web_dir"
        for (file in listOf(SelfHostingNotesTest.NOTES, EnvExampleTest.ENV_EXAMPLE)) {
            withClue("$file still says the image lacks the web app") {
                plainText(file) shouldNotContain "does not hold the web app"
            }
        }
    }

    private data class Copy(
        val flags: List<String>,
        val target: String,
    ) {
        val fromStage: String = flags.first { it.startsWith("--from=") }.removePrefix("--from=")
    }

    /** The one `COPY` in the final stage that brings in the built web app. */
    private fun webAppCopy(): Copy {
        val copies =
            dockerfile.finalStage
                .all("COPY")
                .map { it.args.split(Regex("\\s+")) }
                .filter { words -> words.any { it.startsWith("--from=") } }
                .filter { words ->
                    words.dropLast(1).any { it.removeSuffix(".").removeSuffix("/").endsWith(WEB_OUTPUT) }
                }
        withClue("the final stage must COPY --from=<build stage> …/$WEB_OUTPUT once") { copies shouldHaveSize 1 }
        val words = copies.single()
        return Copy(words.filter { it.startsWith("--") }, words.last().removeSuffix("/").ifEmpty { "/" })
    }

    /** [path] in lower case on one line, without comment marks, so line breaks do not matter. */
    private fun plainText(path: String): String =
        RepoFiles
            .read(path)
            .lowercase()
            .lines()
            .joinToString(" ") { it.trim().removePrefix("#").trim() }

    private companion object {
        const val WEB_DIR = "STOW_HELPER_WEB_DIR"
        const val WEB_OUTPUT = "apps/helper-web/build/dist/wasmJs/productionExecutable"
        val OUTPUT_FOLDERS = setOf("build", ".gradle", ".kotlin", "node_modules")
        val BUILD_FILES =
            listOf(
                "gradlew",
                "settings.gradle.kts",
                "gradle.properties",
                "gradle/libs.versions.toml",
                "gradle/wrapper/gradle-wrapper.jar",
                "gradle/wrapper/gradle-wrapper.properties",
                "kotlin-js-store/wasm/yarn.lock",
            )
        val KEPT_OUT =
            listOf(
                ".env",
                "infra/.env",
                "infra/.env.local",
                "local.properties",
                ".git/config",
                ".gradle/file",
                ".kotlin/file",
                "build/file",
                "server/build/install/server/bin/server",
                "$WEB_OUTPUT/index.html",
                "node_modules/file",
                "server/logs/stow.log",
            )
    }
}
