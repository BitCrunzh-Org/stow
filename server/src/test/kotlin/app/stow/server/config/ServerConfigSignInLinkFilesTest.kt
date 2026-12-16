package app.stow.server.config

import app.stow.server.testing.TestEnv
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import kotlin.test.Test

/**
 * T-30 (AC-51; ADR-0009; OQ-1 a): the values for the sign-in link files are
 * server settings read from the environment, never from the repository.
 *
 * Contract assumed here (for the implementer), all optional variables:
 * - `STOW_APPLE_TEAM_ID` -> `ServerConfig.appleTeamId: String? = null`
 * - `STOW_IOS_BUNDLE_ID` -> `ServerConfig.iosBundleId: String? = null`
 * - `STOW_ANDROID_PACKAGE_NAME` -> `ServerConfig.androidPackageName: String? = null`
 * - `STOW_ANDROID_CERT_SHA256` -> `ServerConfig.androidCertSha256: String? = null`
 *   (the signing certificate's SHA-256 fingerprint, `AB:CD:…`, as Android
 *   expects it in `assetlinks.json`)
 *
 * A missing or blank variable is null (not set); values are trimmed. None of
 * them is required, so the server starts without them (AC-51: paste-in still
 * works).
 */
class ServerConfigSignInLinkFilesTest {
    private companion object {
        const val APPLE_TEAM_ID = "STOW_APPLE_TEAM_ID"
        const val IOS_BUNDLE_ID = "STOW_IOS_BUNDLE_ID"
        const val ANDROID_PACKAGE_NAME = "STOW_ANDROID_PACKAGE_NAME"
        const val ANDROID_CERT_SHA256 = "STOW_ANDROID_CERT_SHA256"

        const val FINGERPRINT =
            "14:6D:E9:83:C5:73:06:50:D8:EE:B9:95:2F:34:FC:64:16:A0:83:42:E6:1D:BE:A8:8A:04:96:B2:3F:CF:44:E5"
    }

    @Test
    fun `AC-51 the sign-in link file settings are unset by default`() {
        val config = ServerConfig.fromEnv(TestEnv.valid())

        config.appleTeamId.shouldBeNull()
        config.iosBundleId.shouldBeNull()
        config.androidPackageName.shouldBeNull()
        config.androidCertSha256.shouldBeNull()
    }

    @Test
    fun `AC-51 the sign-in link file settings are read from the environment`() {
        val config =
            ServerConfig.fromEnv(
                TestEnv.valid() +
                    mapOf(
                        APPLE_TEAM_ID to "ABCDE12345",
                        IOS_BUNDLE_ID to "app.stow.ios",
                        ANDROID_PACKAGE_NAME to "app.stow.android",
                        ANDROID_CERT_SHA256 to FINGERPRINT,
                    ),
            )

        config.appleTeamId shouldBe "ABCDE12345"
        config.iosBundleId shouldBe "app.stow.ios"
        config.androidPackageName shouldBe "app.stow.android"
        config.androidCertSha256 shouldBe FINGERPRINT
    }

    @Test
    fun `AC-51 blank sign-in link file settings count as not set`() {
        val config =
            ServerConfig.fromEnv(
                TestEnv.valid() +
                    mapOf(
                        APPLE_TEAM_ID to "",
                        IOS_BUNDLE_ID to "  ",
                        ANDROID_PACKAGE_NAME to "",
                        ANDROID_CERT_SHA256 to " ",
                    ),
            )

        config.appleTeamId.shouldBeNull()
        config.iosBundleId.shouldBeNull()
        config.androidPackageName.shouldBeNull()
        config.androidCertSha256.shouldBeNull()
    }

    @Test
    fun `AC-51 the sign-in link file settings are trimmed`() {
        val config =
            ServerConfig.fromEnv(
                TestEnv.valid() + mapOf(APPLE_TEAM_ID to " ABCDE12345 ", ANDROID_PACKAGE_NAME to "app.stow.android\n"),
            )

        config.appleTeamId shouldBe "ABCDE12345"
        config.androidPackageName shouldBe "app.stow.android"
    }

    @Test
    fun `AC-51 the configuration text still hides the secrets with the sign-in link file settings set`() {
        val text =
            ServerConfig
                .fromEnv(TestEnv.valid() + mapOf(APPLE_TEAM_ID to "ABCDE12345", ANDROID_CERT_SHA256 to FINGERPRINT))
                .toString()

        text shouldNotContain TestEnv.DB_PASSWORD_MARKER
        text shouldNotContain TestEnv.SMTP_PASSWORD_MARKER
    }
}
