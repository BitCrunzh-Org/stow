package app.stow.api

import app.stow.domain.Priority
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-1 build skeleton (AC-1): proves that `:shared:api` common tests are
 * compiled and run on every test target by `./gradlew check`, that the module
 * depends on `shared/domain`, and that kotlinx.serialization (plugin and JSON)
 * is set up for the API types that T-3 adds (plan 002, "Modules").
 * Needs no main code; the real API types come in T-3.
 */
class ApiModuleTest {
    @Serializable
    private data class Probe(
        val name: String,
        val priority: Priority,
    )

    @Test
    fun `AC-1 api common tests run in the build`() {
        assertEquals(2, 1 + 1)
    }

    @Test
    fun `AC-1 api sees the domain types and can serialize them to JSON`() {
        val probe = Probe(name = "probe", priority = Priority.HIGH)

        val text = Json.encodeToString(Probe.serializer(), probe)

        assertEquals("""{"name":"probe","priority":"HIGH"}""", text)
        assertEquals(probe, Json.decodeFromString(Probe.serializer(), text))
    }
}
