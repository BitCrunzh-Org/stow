package app.stow.server.config

import java.net.URI
import java.net.URISyntaxException
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlin.io.path.isRegularFile

/**
 * All server configuration, read from environment variables (AC-2, design §8.8).
 * Secrets never appear in [toString].
 */
data class ServerConfig(
    val databaseUrl: String,
    val databaseUser: String,
    val databasePassword: String,
    val smtpHost: String,
    val smtpPort: Int,
    val smtpUser: String,
    val smtpPassword: String,
    val mailFrom: String,
    val publicBaseUrl: String,
    val smtpSecurity: SmtpSecurity = SmtpSecurity.STARTTLS,
    /** Sign-in link requests allowed per email address per hour (AC-9). */
    val linkLimitPerAddress: Int = DEFAULT_LINK_LIMIT_PER_ADDRESS,
    /** Sign-in link requests allowed per client IP address per hour (AC-9). */
    val linkLimitPerIp: Int = DEFAULT_LINK_LIMIT_PER_IP,
    /** Apple Developer Team ID for `apple-app-site-association` (AC-51); null = not served. */
    val appleTeamId: String? = null,
    /** iOS app bundle id for `apple-app-site-association` (AC-51); null = not served. */
    val iosBundleId: String? = null,
    /** Android application id for `assetlinks.json` (AC-51); null = not served. */
    val androidPackageName: String? = null,
    /** SHA-256 fingerprint of the Android signing certificate (`AB:CD:…`) for `assetlinks.json` (AC-51). */
    val androidCertSha256: String? = null,
    /** The folder with the built helper web app, served under `/helper`; null = not served. */
    val helperWebDir: Path? = null,
) {
    /**
     * The origin of [publicBaseUrl] as browsers write it in `Origin`: scheme
     * and host in lower case, and the port only when it is not the usual one.
     */
    val publicOrigin: String = originOf(publicBaseUrl)

    override fun toString(): String =
        "ServerConfig(databaseUrl=$databaseUrl, databaseUser=$databaseUser, databasePassword=$MASK, " +
            "smtpHost=$smtpHost, smtpPort=$smtpPort, smtpUser=$smtpUser, smtpPassword=$MASK, " +
            "smtpSecurity=$smtpSecurity, mailFrom=$mailFrom, publicBaseUrl=$publicBaseUrl, " +
            "linkLimitPerAddress=$linkLimitPerAddress, linkLimitPerIp=$linkLimitPerIp, " +
            "appleTeamId=$appleTeamId, iosBundleId=$iosBundleId, androidPackageName=$androidPackageName, " +
            "androidCertSha256=$androidCertSha256, helperWebDir=$helperWebDir)"

    companion object {
        const val DB_URL = "STOW_DB_URL"
        const val DB_USER = "STOW_DB_USER"
        const val DB_PASSWORD = "STOW_DB_PASSWORD"
        const val SMTP_HOST = "STOW_SMTP_HOST"
        const val SMTP_PORT = "STOW_SMTP_PORT"
        const val SMTP_USER = "STOW_SMTP_USER"
        const val SMTP_PASSWORD = "STOW_SMTP_PASSWORD"
        const val MAIL_FROM = "STOW_MAIL_FROM"
        const val PUBLIC_BASE_URL = "STOW_PUBLIC_BASE_URL"
        const val SMTP_SECURITY = "STOW_SMTP_SECURITY"
        const val LINK_LIMIT_PER_ADDRESS = "STOW_LINK_LIMIT_PER_ADDRESS"
        const val LINK_LIMIT_PER_IP = "STOW_LINK_LIMIT_PER_IP"
        const val APPLE_TEAM_ID = "STOW_APPLE_TEAM_ID"
        const val IOS_BUNDLE_ID = "STOW_IOS_BUNDLE_ID"
        const val ANDROID_PACKAGE_NAME = "STOW_ANDROID_PACKAGE_NAME"
        const val ANDROID_CERT_SHA256 = "STOW_ANDROID_CERT_SHA256"

        const val HELPER_WEB_DIR = "STOW_HELPER_WEB_DIR"

        const val DEFAULT_LINK_LIMIT_PER_ADDRESS = 5
        const val DEFAULT_LINK_LIMIT_PER_IP = 20

        private const val MASK = "***"
        private val PORTS = 1..65535
        private val DEFAULT_PORTS = mapOf("http" to 80, "https" to 443)

        private fun originOf(baseUrl: String): String {
            val url =
                try {
                    URI(baseUrl.trim())
                } catch (ignored: URISyntaxException) {
                    null
                }
            val scheme = url?.scheme?.lowercase()
            val host = url?.host?.lowercase()
            if (scheme !in DEFAULT_PORTS || host == null) {
                throw ConfigException("Environment variable $PUBLIC_BASE_URL must be an http or https address")
            }
            val port = url.port.takeIf { it != -1 && it != DEFAULT_PORTS[scheme] }
            return "$scheme://$host" + port?.let { ":$it" }.orEmpty()
        }

        private fun webAppFolder(raw: String): Path =
            try {
                Path.of(raw).takeIf { it.resolve("index.html").isRegularFile() }
            } catch (ignored: InvalidPathException) {
                null
            } ?: throw ConfigException(
                "Environment variable $HELPER_WEB_DIR must name a folder with the built helper web app (index.html)",
            )

        /**
         * Builds the configuration from [env]. Throws [ConfigException] naming the
         * first variable that is missing, blank or invalid.
         */
        fun fromEnv(env: Map<String, String>): ServerConfig {
            fun required(name: String): String =
                env[name]?.takeIf { it.isNotBlank() }
                    ?: throw ConfigException("Missing required environment variable $name")

            fun optional(name: String): String? = env[name]?.trim()?.takeIf { it.isNotEmpty() }

            fun limit(
                name: String,
                default: Int,
            ): Int {
                val raw = env[name]?.takeIf { it.isNotBlank() } ?: return default
                return raw.trim().toIntOrNull()?.takeIf { it >= 1 }
                    ?: throw ConfigException("Environment variable $name must be a whole number of at least 1")
            }

            fun smtpSecurity(): SmtpSecurity {
                val raw = env[SMTP_SECURITY]?.takeIf { it.isNotBlank() } ?: return SmtpSecurity.STARTTLS
                return SmtpSecurity.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
                    ?: throw ConfigException("Environment variable $SMTP_SECURITY must be starttls, tls or none")
            }

            return ServerConfig(
                databaseUrl = required(DB_URL),
                databaseUser = required(DB_USER),
                databasePassword = required(DB_PASSWORD),
                smtpHost = required(SMTP_HOST),
                smtpPort =
                    required(SMTP_PORT).toIntOrNull()?.takeIf { it in PORTS }
                        ?: throw ConfigException("Environment variable $SMTP_PORT must be a port number (1-65535)"),
                smtpUser = required(SMTP_USER),
                smtpPassword = required(SMTP_PASSWORD),
                mailFrom = required(MAIL_FROM),
                publicBaseUrl = required(PUBLIC_BASE_URL),
                smtpSecurity = smtpSecurity(),
                linkLimitPerAddress = limit(LINK_LIMIT_PER_ADDRESS, DEFAULT_LINK_LIMIT_PER_ADDRESS),
                linkLimitPerIp = limit(LINK_LIMIT_PER_IP, DEFAULT_LINK_LIMIT_PER_IP),
                appleTeamId = optional(APPLE_TEAM_ID),
                iosBundleId = optional(IOS_BUNDLE_ID),
                androidPackageName = optional(ANDROID_PACKAGE_NAME),
                androidCertSha256 = optional(ANDROID_CERT_SHA256),
                helperWebDir = optional(HELPER_WEB_DIR)?.let(::webAppFolder),
            )
        }
    }
}
