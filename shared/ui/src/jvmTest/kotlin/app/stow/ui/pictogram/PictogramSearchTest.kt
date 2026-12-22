package app.stow.ui.pictogram

import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_type_other
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-39 searching the pictogram picker (spec 003 AC-52 "The picker can be searched by Danish words and browsed by
 * category"; ADR-0016). Pure rules over a small hand-made catalogue, so they do not depend on the words the
 * owner checks in the real set (see [PictogramCatalogueTest]).
 *
 * API assumed (names chosen here), package `app.stow.ui.pictogram`:
 * - `enum class PictogramCategory { CARE, FOOD, HOME, HEALTH, SCHOOL_WORK, PEOPLE, PLACES, TRANSPORT, LEISURE }`
 *   (the groups of ADR-0016)
 * - `data class Pictogram(val id: String, val category: PictogramCategory, val words: List<String>,
 *    val drawable: DrawableResource)`: `id` is the name the task stores (`[a-z0-9_]{1,64}`), `words` the Danish
 *   search words, the first one the symbol's name (shown and read by the screen reader)
 * - `class PictogramCatalogue(val all: List<Pictogram>)` with `fun byId(id: String): Pictogram?`,
 *   `fun inCategory(category: PictogramCategory): List<Pictogram>` and `fun search(query: String): List<Pictogram>`
 *   (catalogue order kept). A blank query finds every symbol; otherwise a symbol is found when one of its words
 *   contains the trimmed query, ignoring upper and lower case (also for æ, ø and å).
 */
class PictogramSearchTest {
    private val picture = Res.drawable.ic_type_other

    private fun symbol(
        id: String,
        category: PictogramCategory,
        vararg words: String,
    ): Pictogram = Pictogram(id, category, words.toList(), picture)

    private val teeth = symbol("brush_teeth", PictogramCategory.CARE, "børste tænder", "tandbørste")
    private val apple = symbol("apple", PictogramCategory.FOOD, "Æble", "frugt")
    private val laundry = symbol("washing_machine", PictogramCategory.HOME, "vaskemaskine", "vasketøj")
    private val dentist = symbol("dentist_1a", PictogramCategory.HEALTH, "tandlæge")
    private val boat = symbol("boat", PictogramCategory.TRANSPORT, "båd", "færge")

    private val catalogue = PictogramCatalogue(listOf(teeth, apple, laundry, dentist, boat))

    @Test
    fun `AC-52 an empty search shows every pictogram`() {
        assertEquals(catalogue.all, catalogue.search(""))
        assertEquals(catalogue.all, catalogue.search("   "))
    }

    @Test
    fun `AC-52 a Danish word finds its pictogram`() {
        assertEquals(listOf(laundry), catalogue.search("vaskemaskine"))
    }

    @Test
    fun `AC-52 any of the words of a pictogram finds it`() {
        assertEquals(listOf(apple), catalogue.search("frugt"))
    }

    @Test
    fun `AC-52 the start of a word is enough`() {
        assertEquals(listOf(laundry), catalogue.search("vask"))
    }

    @Test
    fun `AC-52 a word inside the words finds it too`() {
        assertEquals(listOf(teeth), catalogue.search("tænder"))
    }

    @Test
    fun `AC-52 search ignores upper and lower case`() {
        assertEquals(listOf(laundry), catalogue.search("VASKEMASKINE"))
        assertEquals(listOf(apple), catalogue.search("æble"))
    }

    @Test
    fun `AC-52 search ignores case of the Danish letters ae oe and aa`() {
        assertEquals(listOf(apple), catalogue.search("ÆBLE"))
        assertEquals(listOf(teeth), catalogue.search("BØRSTE"))
        assertEquals(listOf(boat), catalogue.search("BÅD"))
    }

    @Test
    fun `AC-52 the Danish letters are not the same as their look-alikes`() {
        assertEquals(emptyList(), catalogue.search("bad"))
    }

    @Test
    fun `AC-52 search ignores spaces around the words`() {
        assertEquals(listOf(dentist), catalogue.search("  tandlæge "))
    }

    @Test
    fun `AC-52 every pictogram matching the search is found in catalogue order`() {
        assertEquals(listOf(teeth, dentist), catalogue.search("tand"))
    }

    @Test
    fun `AC-52 a word no pictogram has finds nothing`() {
        assertEquals(emptyList(), catalogue.search("rumskib"))
    }

    @Test
    fun `AC-52 browsing a category shows its pictograms only`() {
        assertEquals(listOf(apple), catalogue.inCategory(PictogramCategory.FOOD))
        assertEquals(emptyList(), catalogue.inCategory(PictogramCategory.PEOPLE))
    }

    @Test
    fun `AC-52 a pictogram is found by the name the task stores`() {
        assertEquals(dentist, catalogue.byId("dentist_1a"))
    }

    @Test
    fun `AC-52 a name the app does not know has no pictogram`() {
        assertEquals(null, catalogue.byId("not_in_the_set"))
        assertEquals(null, catalogue.byId(""))
    }
}
