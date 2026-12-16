package app.stow.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-29 no red marks (AC-42; design §2 "Trial support"; Tasks "Completion statistics" — Tone): no mark, load
 * level, count or problem text is red. Marks take their colour from the theme, so the check is on the theme's
 * colour schemes (light and dark, including Material's defaults Stow does not override) and on every colour
 * written in `shared/ui`'s main sources (`Color(0xAARRGGBB)`, a `0xAARRGGBB` constant, `Color.Red`).
 *
 * "Red" is read as a hue within 20 degrees of pure red, with saturation at least 0.45 and brightness at
 * least 0.35 (HSV): pale pinks and near-black text colours are not marks that read as red; Stow's soft brown
 * (hue about 30 degrees) is not red. The classifier is tested on samples so it cannot pass silently.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class CalmColoursTest {
    private fun isRed(argb: Long): Boolean {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val high = max(r, max(g, b))
        val low = min(r, min(g, b))
        val chroma = high - low
        val vivid = high >= MIN_VALUE && chroma / high >= MIN_SATURATION && high == r
        val hue = if (vivid) (FULL_TURN + SIXTY * (g - b) / chroma) % FULL_TURN else FULL_TURN / 2
        return vivid && (hue <= RED_HUE_RANGE || hue >= FULL_TURN - RED_HUE_RANGE)
    }

    private fun isRed(color: Color): Boolean = isRed(color.toArgbLong())

    private fun Color.toArgbLong(): Long {
        val a = (alpha * 255).toLong() shl 24
        return a or ((red * 255).toLong() shl 16) or ((green * 255).toLong() shl 8) or (blue * 255).toLong()
    }

    private fun ColorScheme.named(): Map<String, Color> =
        mapOf(
            "primary" to primary,
            "onPrimary" to onPrimary,
            "primaryContainer" to primaryContainer,
            "onPrimaryContainer" to onPrimaryContainer,
            "inversePrimary" to inversePrimary,
            "secondary" to secondary,
            "onSecondary" to onSecondary,
            "secondaryContainer" to secondaryContainer,
            "onSecondaryContainer" to onSecondaryContainer,
            "tertiary" to tertiary,
            "onTertiary" to onTertiary,
            "tertiaryContainer" to tertiaryContainer,
            "onTertiaryContainer" to onTertiaryContainer,
            "background" to background,
            "onBackground" to onBackground,
            "surface" to surface,
            "onSurface" to onSurface,
            "surfaceVariant" to surfaceVariant,
            "onSurfaceVariant" to onSurfaceVariant,
            "surfaceTint" to surfaceTint,
            "inverseSurface" to inverseSurface,
            "inverseOnSurface" to inverseOnSurface,
            "error" to error,
            "onError" to onError,
            "errorContainer" to errorContainer,
            "onErrorContainer" to onErrorContainer,
            "outline" to outline,
            "outlineVariant" to outlineVariant,
            "surfaceBright" to surfaceBright,
            "surfaceDim" to surfaceDim,
            "surfaceContainer" to surfaceContainer,
            "surfaceContainerHigh" to surfaceContainerHigh,
            "surfaceContainerHighest" to surfaceContainerHighest,
            "surfaceContainerLow" to surfaceContainerLow,
            "surfaceContainerLowest" to surfaceContainerLowest,
        )

    private fun schemeFor(theme: SystemTheme): ColorScheme {
        var scheme: ColorScheme? = null
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalSystemTheme provides theme) {
                    StowTheme { scheme = MaterialTheme.colorScheme }
                }
            }
            waitForIdle()
        }
        return checkNotNull(scheme)
    }

    private fun redIn(scheme: ColorScheme): List<String> =
        scheme.named().filterValues { isRed(it) }.map { (name, color) -> "$name ${hex(color.toArgbLong())}" }

    private fun hex(argb: Long): String = "0x" + argb.toString(HEX).uppercase().padStart(ARGB_DIGITS, '0')

    @Test
    fun `AC-42 the light theme has no red colour for a mark to use`() {
        val red = redIn(schemeFor(SystemTheme.Light))

        assertTrue(red.isEmpty(), "red colours in the light theme: $red")
    }

    @Test
    fun `AC-42 the dark theme has no red colour for a mark to use`() {
        val red = redIn(schemeFor(SystemTheme.Dark))

        assertTrue(red.isEmpty(), "red colours in the dark theme: $red")
    }

    @Test
    fun `AC-42 the light and dark themes differ so both were checked`() {
        val light = schemeFor(SystemTheme.Light)
        val dark = schemeFor(SystemTheme.Dark)

        assertTrue(light.background != dark.background, "the dark scheme was not picked up; the check proves nothing")
    }

    private val hexColour = Regex("""\b0x([0-9A-Fa-f]{8})\b""")
    private val namedRed = Regex("""\bColor\.(Red|Magenta)\b""")

    private fun writtenColours(source: String): List<Long> {
        val literals = hexColour.findAll(source).map { it.groupValues[1] }
        return literals.map { it.toLong(HEX) }.toList()
    }

    private fun mainSources(): List<File> {
        val start = File(System.getProperty("user.dir")).absoluteFile
        val root =
            generateSequence(start) { it.parentFile }
                .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/ui").isDirectory }
                ?: error("No repository root with settings.gradle.kts above $start")
        return File(root, "shared/ui/src")
            .listFiles { dir -> dir.isDirectory && dir.name.endsWith("Main") }
            .orEmpty()
            .flatMap { set -> set.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
    }

    @Test
    fun `AC-42 no colour written in the screens is red`() {
        val sources = mainSources()
        assertTrue(sources.isNotEmpty(), "shared/ui has no main sources to check")

        val found =
            sources.flatMap { file ->
                val text = file.readText()
                writtenColours(text).filter { isRed(it) }.map { "${file.name}: ${hex(it)}" } +
                    namedRed.findAll(text).map { "${file.name}: ${it.value}" }.toList()
            }

        assertTrue(found.isEmpty(), "red colours in shared/ui:\n" + found.joinToString("\n"))
    }

    @Test
    fun `AC-42 the red check tells red from calm colours`() {
        listOf(0xFFFF0000, 0xFFB3261E, 0xFF8C1D18, 0xFFD32F2F, 0xFFE53935, 0xFFF44336)
            .forEach { assertTrue(isRed(it), "${hex(it)} should count as red") }
        listOf(0xFF8A5A2B, 0xFFE0B98F, 0xFF3F6B66, 0xFF5E6B7A, 0xFFF8F7F4, 0xFFF9DEDC, 0xFF410E0B, 0xFF000000)
            .forEach { assertFalse(isRed(it), "${hex(it)} should not count as red") }
        assertTrue(isRed(Color(0xFFB3261E)))
        assertEquals(listOf(0xFFB3261E), writtenColours("val Danger = Color(0xFFB3261E)"))
    }

    private companion object {
        const val MIN_SATURATION = 0.45f
        const val MIN_VALUE = 0.35f
        const val RED_HUE_RANGE = 20f
        const val FULL_TURN = 360f
        const val SIXTY = 60f
        const val HEX = 16
        const val ARGB_DIGITS = 8
    }
}
