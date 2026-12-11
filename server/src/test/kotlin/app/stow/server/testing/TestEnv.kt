package app.stow.server.testing

/**
 * A complete server environment (AC-2) for tests, as `ServerConfig.fromEnv`
 * reads it. Secrets carry marker values so tests can check that they never
 * leak. The database values default to placeholders; [forTestDatabase] points
 * them at the real test database.
 */
object TestEnv {
    const val DB_URL = "STOW_DB_URL"
    const val DB_USER = "STOW_DB_USER"
    const val DB_PASSWORD = "STOW_DB_PASSWORD"
    const val SMTP_HOST = "STOW_SMTP_HOST"
    const val SMTP_PORT = "STOW_SMTP_PORT"
    const val SMTP_USER = "STOW_SMTP_USER"
    const val SMTP_PASSWORD = "STOW_SMTP_PASSWORD"
    const val MAIL_FROM = "STOW_MAIL_FROM"
    const val PUBLIC_BASE_URL = "STOW_PUBLIC_BASE_URL"

    /** Every variable the server needs to start (AC-2), sign-up setting excepted (AC-11, #45). */
    val REQUIRED =
        listOf(DB_URL, DB_USER, DB_PASSWORD, SMTP_HOST, SMTP_PORT, SMTP_USER, SMTP_PASSWORD, MAIL_FROM, PUBLIC_BASE_URL)

    const val DB_PASSWORD_MARKER = "db-secret-Q7xKp2"
    const val SMTP_PASSWORD_MARKER = "smtp-secret-W9mZr4"

    fun valid(): Map<String, String> =
        mapOf(
            DB_URL to "jdbc:mariadb://db.example.test:3306/stow",
            DB_USER to "stow_app",
            DB_PASSWORD to DB_PASSWORD_MARKER,
            SMTP_HOST to "smtp.example.test",
            SMTP_PORT to "587",
            SMTP_USER to "mailer-account",
            SMTP_PASSWORD to SMTP_PASSWORD_MARKER,
            MAIL_FROM to "stow@example.test",
            PUBLIC_BASE_URL to "https://stow.example.test",
        )

    /** [valid], with the database settings pointing at [database]. */
    fun forTestDatabase(database: TestDatabase.Target = TestDatabase.target): Map<String, String> =
        valid() +
            mapOf(
                DB_URL to database.url,
                DB_USER to database.user,
                DB_PASSWORD to database.password,
            )
}
