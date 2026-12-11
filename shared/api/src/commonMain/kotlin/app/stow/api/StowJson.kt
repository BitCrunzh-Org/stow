package app.stow.api

import kotlinx.serialization.json.Json

/**
 * The one JSON configuration the server and the clients share (AC-12).
 * Unknown fields are ignored so older and newer clients keep working, and
 * every sealed type names its subtype in a "type" field.
 */
val StowJson: Json =
    Json {
        ignoreUnknownKeys = true
        classDiscriminator = "type"
        encodeDefaults = true
    }
