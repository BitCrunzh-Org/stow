package app.stow.client

import kotlinx.datetime.TimeZone

/**
 * True when the platform can make every named (IANA) zone in [ids]. Kotlin/Wasm
 * ships no time-zone database (kotlinx-datetime 0.8.0), so `TimeZone.of` throws
 * there for every named zone; the JVM, Android and iOS have them all.
 */
fun namedZonesAvailable(vararg ids: String): Boolean =
    runCatching { TimeZone.availableZoneIds.containsAll(ids.toList()) }.getOrDefault(false)

/**
 * Runs [body] only where the named zones in [ids] are available, and does
 * nothing elsewhere (Wasm), as `storeTest` does where there is no store.
 * Make the zones inside [body], not in class properties.
 */
inline fun zoneTest(
    vararg ids: String,
    body: () -> Unit,
) {
    if (!namedZonesAvailable(*ids)) return
    body()
}
