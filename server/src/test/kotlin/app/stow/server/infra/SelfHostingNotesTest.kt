package app.stow.server.infra

import app.stow.server.testing.RepoFiles
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.string.shouldContain
import kotlin.test.Test

/**
 * T-12 (AC-24; ADR-0010; design §7; CLAUDE.md trial gate): the self-hosting
 * notes in `infra/README.md` (architecture "Repository layout": `infra/`
 * holds the self-hosting guide).
 *
 * The tests look for key words, case-insensitive, not exact text:
 * - the server must only be reachable through the reverse proxy, because the
 *   per-IP sign-in limit (AC-9) trusts the rightmost `X-Forwarded-For` entry;
 * - starting with the bundled MariaDB (`docker compose --profile <profile>`,
 *   the profile from the Compose file) and without it (an existing MariaDB
 *   through `STOW_DB_URL`);
 * - `.env.example` as the template for `.env`;
 * - where logs go (`STOW_LOG_DIR`);
 * - checking `/health` after `docker compose up`;
 * - the trial gate: no public helper URL to testers until the owner has
 *   filled in `specs/trial-readiness.md`.
 */
class SelfHostingNotesTest {
    private val notes by lazy { RepoFiles.read(NOTES).lowercase() }

    @Test
    fun `AC-24 the notes require the reverse proxy because of X-Forwarded-For`() {
        notes shouldContain "reverse proxy"
        notes shouldContain "x-forwarded-for"
    }

    @Test
    fun `AC-24 the notes show how to start with the bundled MariaDB`() {
        val profiles = ComposeFileTest.mariadbProfiles()
        withClue("the mariadb service in the Compose file needs a profile") { profiles.shouldNotBeEmpty() }
        withClue("the notes must show docker compose --profile ${profiles.first()}") {
            notes shouldContain "docker compose"
            notes shouldContain "--profile ${profiles.first().lowercase()}"
        }
    }

    @Test
    fun `AC-24 the notes show how to start with an existing MariaDB`() {
        notes shouldContain "docker compose up"
        notes shouldContain "stow_db_url"
    }

    @Test
    fun `AC-24 the notes point to the env example`() {
        notes shouldContain ".env.example"
    }

    @Test
    fun `AC-24 the notes say where logs go`() {
        notes shouldContain "stow_log_dir"
    }

    @Test
    fun `AC-24 the notes say how to check health`() {
        notes shouldContain "/health"
    }

    @Test
    fun `AC-24 the notes keep the trial gate`() {
        notes shouldContain "trial-readiness.md"
        notes shouldContain "helper"
    }

    companion object {
        const val NOTES = "infra/README.md"
    }
}
