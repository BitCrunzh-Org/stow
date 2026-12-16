package app.stow.server.infra

import app.stow.server.testing.RepoFiles
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlin.test.Test

/**
 * T-30 (AC-51; plan "Sign-in links (AC-51, OQ-1 a)"): the sign-in link file
 * settings are server settings, not repository content. They are listed in
 * `infra/.env.example` with empty values (set or commented out), so a copied
 * example serves no link files until the owner fills them in, and the
 * self-hosting notes in `infra/README.md` name them.
 *
 * The variable names are the ones in `ServerConfigSignInLinkFilesTest`.
 */
class SignInLinkFilesSettingsTest {
    private companion object {
        val SETTINGS =
            listOf("STOW_APPLE_TEAM_ID", "STOW_IOS_BUNDLE_ID", "STOW_ANDROID_PACKAGE_NAME", "STOW_ANDROID_CERT_SHA256")
    }

    private val entries by lazy { EnvExampleTest.parse(RepoFiles.read(EnvExampleTest.ENV_EXAMPLE)) }

    @Test
    fun `AC-51 the env example lists the sign-in link file settings`() {
        val listed = entries.map { it.key }.toSet()
        withClue("settings missing from ${EnvExampleTest.ENV_EXAMPLE}") {
            (SETTINGS - listed).shouldBeEmpty()
        }
    }

    @Test
    fun `AC-51 the env example leaves the sign-in link file settings empty`() {
        val filled = entries.filter { it.key in SETTINGS && it.value.isNotEmpty() }.map { it.key }
        withClue("these values come from the owner's Apple and Google accounts, not the repository") {
            filled.shouldBeEmpty()
        }
    }

    @Test
    fun `AC-51 the self-hosting notes name the sign-in link file settings`() {
        val notes = RepoFiles.read("infra/README.md").lowercase()
        SETTINGS.forEach { name ->
            withClue("infra/README.md must explain $name") { (name.lowercase() in notes) shouldBe true }
        }
    }
}
