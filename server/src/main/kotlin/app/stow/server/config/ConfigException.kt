package app.stow.server.config

/**
 * The server cannot start because its configuration is incomplete or invalid
 * (AC-2). The message names the environment variable and never holds a value,
 * so no secret is printed.
 */
class ConfigException(
    message: String,
) : RuntimeException(message)
