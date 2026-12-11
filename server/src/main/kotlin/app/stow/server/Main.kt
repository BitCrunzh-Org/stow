package app.stow.server

import app.stow.server.config.ConfigException
import app.stow.server.config.ServerConfig
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import java.time.Clock
import kotlin.system.exitProcess

private const val PORT = 8080

/** Starts the server with configuration from the environment (AC-2). */
fun main() {
    val config =
        try {
            ServerConfig.fromEnv(System.getenv())
        } catch (e: ConfigException) {
            System.err.println("Stow server cannot start: ${e.message}")
            exitProcess(1)
        }
    embeddedServer(Netty, port = PORT, host = "0.0.0.0") {
        module(config, Clock.systemUTC())
    }.start(wait = true)
}
