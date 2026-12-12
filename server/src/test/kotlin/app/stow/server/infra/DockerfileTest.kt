package app.stow.server.infra

import app.stow.server.testing.DockerfileModel
import app.stow.server.testing.RepoFiles
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import kotlin.test.Test

/**
 * T-12 (AC-24; ADR-0010; design §7, §8.8): `infra/Dockerfile` builds one image
 * for amd64 and arm64 that runs the server as a non-root user.
 *
 * The multi-arch `docker build` itself runs in CI (plan, test strategy), in a
 * workflow the owner adds; there is no Docker daemon in the test run, so these
 * tests read the Dockerfile.
 *
 * Contract assumed here (for the implementer):
 * - Multi-stage: a build stage runs the Gradle `application` plugin's
 *   `installDist` for `:server` (no fat jar: Flyway's and flyway-mysql's
 *   `META-INF/services` files stay in their own jars under `lib/`), and the
 *   final stage copies `server/build/install/server` from it.
 * - The final stage is based on `eclipse-temurin` with a Java 21 JRE tag
 *   (published for linux/amd64 and linux/arm64). Every `FROM` pins a version
 *   (no `latest`, no untagged image).
 * - The final stage creates a user with a fixed numeric uid other than 0
 *   (`useradd`/`adduser`), and `USER <uid>` (or `<uid>:<gid>`) comes before
 *   `ENTRYPOINT`/`CMD`.
 * - `ENTRYPOINT` or `CMD` runs the start script `bin/server`.
 * - `EXPOSE 8080` (the port in `Main.kt`).
 * - `ENV STOW_LOG_DIR=<absolute path>` in the final stage, and a `RUN` there
 *   creates that directory owned by the user (`chown` or `install -o`), so the
 *   non-root server can write its log files (AC-23).
 * - No `ENV` or `ARG` names a password, secret or token; secrets come from the
 *   environment at run time (design §8.8).
 * - The health check lives in the Compose file (see `ComposeFileTest`), not here.
 */
class DockerfileTest {
    private val dockerfile by lazy { DockerfileModel(RepoFiles.read(DOCKERFILE)) }

    @Test
    fun `AC-24 the Dockerfile is multi-stage`() {
        withClue("$DOCKERFILE needs a build stage and a final stage") {
            dockerfile.stages.size shouldBeGreaterThanOrEqual 2
        }
    }

    @Test
    fun `AC-24 every base image pins a version and none uses latest`() {
        val stageNames = dockerfile.stages.mapNotNull { it.name }.toSet()
        val external = dockerfile.stages.map { it.image }.filterNot { it in stageNames }
        external.shouldNotBeEmpty()
        for (image in external) {
            withClue("FROM $image must not take its image from a build argument") {
                image shouldNotContain "$"
            }
            val tag = tagOf(image)
            withClue("FROM $image must pin a tag or digest") { tag.shouldNotBeNull() }
            withClue("FROM $image must not use latest") { tag shouldNotBe "latest" }
        }
    }

    @Test
    fun `AC-24 the final stage runs on a multi-arch Java 21 JRE image`() {
        val image = dockerfile.finalStage.image
        withClue("final FROM $image: use eclipse-temurin, which publishes linux/amd64 and linux/arm64") {
            image.substringBefore(':') shouldBe "eclipse-temurin"
        }
        val tag = tagOf(image).orEmpty()
        withClue("final FROM $image: the tag must be a Java 21 JRE") {
            Regex("""^21(?:[._-].*)?$""").matches(tag) shouldBe true
            tag shouldContain "jre"
        }
    }

    @Test
    fun `AC-24 the final stage switches to a numeric non-root user before the entrypoint`() {
        val stage = dockerfile.finalStage
        val user = stage.all("USER").lastOrNull()
        withClue("the final stage needs a USER instruction") { user.shouldNotBeNull() }
        val uid = user!!.args.substringBefore(':').trim()
        withClue("USER ${user.args} must be a numeric uid") { uid.toIntOrNull().shouldNotBeNull() }
        withClue("USER ${user.args} must not be root") { uid.toInt() shouldNotBe 0 }

        val userIndex = stage.indexOfLast("USER")
        val start = listOf(stage.indexOfLast("ENTRYPOINT"), stage.indexOfLast("CMD")).filter { it >= 0 }
        withClue("the final stage needs an ENTRYPOINT or CMD") { start.shouldNotBeEmpty() }
        withClue("USER must come before ENTRYPOINT and CMD") { userIndex shouldBeLessThan start.min() }
    }

    @Test
    fun `AC-24 the final stage creates the non-root user it switches to`() {
        val stage = dockerfile.finalStage
        val uid =
            stage
                .all("USER")
                .lastOrNull()
                ?.args
                ?.substringBefore(':')
                ?.trim()
        withClue("the final stage needs a USER instruction") { uid.shouldNotBeNull() }
        val creates =
            stage.all("RUN").filter { run ->
                Regex("""\b(useradd|adduser)\b""").containsMatchIn(run.args) &&
                    Regex("""(^|\D)${Regex.escape(uid!!)}(\D|$)""").containsMatchIn(run.args)
            }
        withClue("a RUN in the final stage must create the user with uid $uid (useradd or adduser)") {
            creates.shouldNotBeEmpty()
        }
    }

    @Test
    fun `AC-24 the image starts the installDist start script`() {
        val stage = dockerfile.finalStage
        val start = (stage.all("ENTRYPOINT") + stage.all("CMD")).joinToString("\n") { it.args }
        withClue("ENTRYPOINT/CMD must run the application plugin's start script") {
            start shouldContain "bin/server"
        }
        withClue("no fat jar: the server runs from the lib/ folder of installDist") {
            start shouldNotContain "-jar"
        }
    }

    @Test
    fun `AC-24 the build stage packages the server with installDist, not a fat jar`() {
        val all = dockerfile.instructions.joinToString("\n") { "${it.keyword} ${it.args}" }
        withClue("a build stage must run :server:installDist") { all shouldContain "installDist" }
        withClue("a fat jar would have to merge Flyway's META-INF/services files") {
            all shouldNotContain "shadowJar"
        }
        val copies = dockerfile.finalStage.all("COPY").filter { it.args.contains("--from=") }
        withClue("the final stage must copy the installDist output from the build stage") {
            copies.filter { it.args.contains("server/build/install/server") }.shouldNotBeEmpty()
        }
    }

    @Test
    fun `AC-24 the server build applies no fat-jar plugin`() {
        val build = RepoFiles.read("server/build.gradle.kts")
        withClue("server/build.gradle.kts: package with the application plugin's installDist") {
            build shouldContain "application"
            build.lowercase() shouldNotContain "shadow"
        }
    }

    @Test
    fun `AC-24 the image exposes the server port 8080`() {
        val exposed =
            dockerfile.finalStage
                .all("EXPOSE")
                .flatMap { it.args.split(Regex("\\s+")) }
                .map { it.substringBefore('/') }
        withClue("the final stage must EXPOSE 8080") { exposed.contains("8080") shouldBe true }
    }

    @Test
    fun `AC-24 the image writes logs to an absolute STOW_LOG_DIR the user owns`() {
        val stage = dockerfile.finalStage
        val logDir = logDirOf(stage)
        withClue("the final stage must set ENV STOW_LOG_DIR") { logDir.shouldNotBeNull() }
        withClue("STOW_LOG_DIR must be an absolute path") { logDir!! shouldStartWith "/" }
        val owned =
            stage.all("RUN").filter { run ->
                val setsOwner = run.args.contains("chown") || Regex("""\binstall\b.*-o""").containsMatchIn(run.args)
                run.args.contains(logDir!!) && setsOwner
            }
        withClue("a RUN in the final stage must create $logDir owned by the non-root user") {
            owned.shouldNotBeEmpty()
        }
    }

    @Test
    fun `AC-24 the Dockerfile holds no secrets`() {
        val secretSettings =
            dockerfile.instructions.filter { it.keyword in setOf("ENV", "ARG") && SECRET_NAME.containsMatchIn(it.args) }
        withClue("passwords, secrets and tokens come from the environment at run time (design §8.8)") {
            secretSettings.shouldBeEmpty()
        }
    }

    companion object {
        const val DOCKERFILE = "infra/Dockerfile"
        private val SECRET_NAME = Regex("PASSWORD|SECRET|TOKEN", RegexOption.IGNORE_CASE)

        /** The tag (or digest) of an image reference, or `null` when it has neither. */
        fun tagOf(image: String): String? {
            if (image.contains('@')) return image.substringAfter('@')
            val lastPart = image.substringAfterLast('/')
            return if (lastPart.contains(':')) lastPart.substringAfter(':') else null
        }

        /** The value of `ENV STOW_LOG_DIR` in [stage], in either `ENV k=v` or `ENV k v` form. */
        fun logDirOf(stage: DockerfileModel.Stage): String? =
            stage.all("ENV").firstNotNullOfOrNull { env ->
                Regex("""\bSTOW_LOG_DIR(?:=|\s+)["']?([^\s"']+)""").find(env.args)?.groupValues?.get(1)
            }
    }
}
