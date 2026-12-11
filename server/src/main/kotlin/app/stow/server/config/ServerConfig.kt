package app.stow.server.config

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
) {
    override fun toString(): String =
        "ServerConfig(databaseUrl=$databaseUrl, databaseUser=$databaseUser, databasePassword=$MASK, " +
            "smtpHost=$smtpHost, smtpPort=$smtpPort, smtpUser=$smtpUser, smtpPassword=$MASK, " +
            "mailFrom=$mailFrom, publicBaseUrl=$publicBaseUrl)"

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

        private const val MASK = "***"
        private val PORTS = 1..65535

        /**
         * Builds the configuration from [env]. Throws [ConfigException] naming the
         * first variable that is missing, blank or invalid.
         */
        fun fromEnv(env: Map<String, String>): ServerConfig {
            fun required(name: String): String =
                env[name]?.takeIf { it.isNotBlank() }
                    ?: throw ConfigException("Missing required environment variable $name")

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
            )
        }
    }
}
