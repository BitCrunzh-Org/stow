package app.stow.ui.pictogram

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T-39 the bundled set of Mulberry pictograms (spec 003 AC-52; ADR-0016 "a hand-picked subset of about 150
 * symbols ... care, food, home, health, school and work, people, places, transport and leisure"), on the JVM.
 *
 * API assumed (names chosen here), package `app.stow.ui.pictogram`, besides the types in [PictogramSearchTest]:
 * - `suspend fun loadPictograms(): PictogramCatalogue`: the bundled set. It is suspending so the Danish words can
 *   live in Compose resources (user-facing text lives in resources, CLAUDE.md).
 * - `internal fun PictogramCategory.label(): StringResource`: the Danish name of the category shown in the picker.
 * Each id is a Mulberry file name made to fit the task's format (`brush_teeth_,_to.svg` -> `brush_teeth`); the
 * converted vector drawables live in `shared/ui` Compose resources.
 */
@OptIn(ExperimentalTestApi::class)
class PictogramCatalogueTest {
    private val catalogue: PictogramCatalogue by lazy { runBlocking { loadPictograms() } }

    private val taskFormat = Regex("[a-z0-9_]{1,64}")

    @Test
    fun `AC-52 the set holds about 150 pictograms`() {
        val count = catalogue.all.size
        assertTrue(count in 120..200, "$count pictograms")
    }

    @Test
    fun `AC-52 every pictogram name fits the task's pictogram format`() {
        val misfits = catalogue.all.map { it.id }.filterNot { taskFormat.matches(it) }
        assertEquals(emptyList(), misfits)
    }

    @Test
    fun `AC-52 no two pictograms share a name`() {
        val twice =
            catalogue.all
                .groupBy { it.id }
                .filterValues { it.size > 1 }
                .keys
        assertEquals(emptySet(), twice)
    }

    @Test
    fun `AC-52 no two pictograms share a picture`() {
        val twice =
            catalogue.all
                .groupBy { it.drawable }
                .filterValues { it.size > 1 }
                .values
                .map { shared -> shared.map { it.id } }
        assertEquals(emptyList(), twice)
    }

    @Test
    fun `AC-52 every pictogram has at least one Danish word`() {
        val wordless = catalogue.all.filter { p -> p.words.isEmpty() || p.words.any { it.isBlank() } }.map { it.id }
        assertEquals(emptyList(), wordless)
    }

    @Test
    fun `AC-52 the words are Danish`() {
        val words = catalogue.all.flatMap { it.words }
        assertTrue(words.any { w -> w.any { it in "æøåÆØÅ" } }, "no word with æ, ø or å")
    }

    @Test
    fun `AC-52 every category has pictograms`() {
        val empty = PictogramCategory.entries.filter { catalogue.inCategory(it).isEmpty() }
        assertEquals(emptyList(), empty)
    }

    @Test
    fun `AC-52 browsing every category shows the whole set once`() {
        val browsed = PictogramCategory.entries.flatMap { catalogue.inCategory(it) }
        assertEquals(catalogue.all.toSet(), browsed.toSet())
        assertEquals(catalogue.all.size, browsed.size)
    }

    @Test
    fun `AC-52 every category has its own Danish name`() {
        val names = runBlocking { PictogramCategory.entries.map { getString(it.label()) } }
        assertTrue(names.none { it.isBlank() }, names.toString())
        assertEquals(names.size, names.toSet().size, names.toString())
    }

    @Test
    fun `AC-52 every pictogram is found by its name`() {
        val lost = catalogue.all.filter { catalogue.byId(it.id) != it }.map { it.id }
        assertEquals(emptyList(), lost)
    }

    @Test
    fun `AC-52 every pictogram is found by each of its words`() {
        val lost = catalogue.all.flatMap { p -> p.words.filter { p !in catalogue.search(it) }.map { "${p.id}: $it" } }
        assertEquals(emptyList(), lost)
    }

    @Test
    fun `AC-52 brushing teeth is a care pictogram found by the Danish word for teeth`() {
        val teeth = assertNotNull(catalogue.byId("brush_teeth"), "ADR-0016's example brush_teeth")

        assertEquals(PictogramCategory.CARE, teeth.category)
        assertTrue(teeth in catalogue.search("TÆNDER"), teeth.words.toString())
    }

    @Test
    fun `AC-52 every pictogram has a picture that loads`() =
        runComposeUiTest {
            val sizes = mutableMapOf<String, Size>()
            setContent {
                Column {
                    catalogue.all.forEach { pictogram ->
                        val painter = painterResource(pictogram.drawable)
                        sizes[pictogram.id] = painter.intrinsicSize
                        Image(painter, contentDescription = null, modifier = Modifier.size(1.dp))
                    }
                }
            }
            waitForIdle()

            val blank = catalogue.all.map { it.id }.filter { id -> sizes[id].isBlankPicture() }
            assertEquals(emptyList(), blank)
        }

    private fun Size?.isBlankPicture(): Boolean = this == null || this == Size.Unspecified || minDimension <= 0f
}
