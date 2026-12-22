package app.stow.ui.pictogram

import app.stow.ui.resources.Res
import app.stow.ui.resources.pictogram_category_care
import app.stow.ui.resources.pictogram_category_food
import app.stow.ui.resources.pictogram_category_health
import app.stow.ui.resources.pictogram_category_home
import app.stow.ui.resources.pictogram_category_leisure
import app.stow.ui.resources.pictogram_category_people
import app.stow.ui.resources.pictogram_category_places
import app.stow.ui.resources.pictogram_category_school_work
import app.stow.ui.resources.pictogram_category_transport
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource

/** The groups the picker browses by (ADR-0016). */
enum class PictogramCategory { CARE, FOOD, HOME, HEALTH, SCHOOL_WORK, PEOPLE, PLACES, TRANSPORT, LEISURE }

/**
 * A bundled Mulberry pictogram (spec 003 AC-52; ADR-0016). [id] is the name a task stores (`[a-z0-9_]{1,64}`),
 * [words] are its Danish search words, the first one its name (shown and read by the screen reader).
 */
data class Pictogram(
    val id: String,
    val category: PictogramCategory,
    val words: List<String>,
    val drawable: DrawableResource,
)

/** The bundled set, in picker order: searched by Danish words and browsed by category (AC-52). */
class PictogramCatalogue(
    val all: List<Pictogram>,
) {
    private val byName = all.associateBy { it.id }

    /** The pictogram a task names, or null for a name the app does not know. */
    fun byId(id: String): Pictogram? = byName[id]

    /** The pictograms of [category], in catalogue order. */
    fun inCategory(category: PictogramCategory): List<Pictogram> = all.filter { it.category == category }

    /**
     * Every pictogram when [query] is blank; else those with a word containing the trimmed [query], ignoring
     * upper and lower case, in catalogue order.
     */
    fun search(query: String): List<Pictogram> {
        val wanted = query.trim()
        if (wanted.isEmpty()) return all
        return all.filter { pictogram -> pictogram.words.any { it.contains(wanted, ignoreCase = true) } }
    }
}

/** The Danish name of the category shown in the picker. */
internal fun PictogramCategory.label(): StringResource =
    when (this) {
        PictogramCategory.CARE -> Res.string.pictogram_category_care
        PictogramCategory.FOOD -> Res.string.pictogram_category_food
        PictogramCategory.HOME -> Res.string.pictogram_category_home
        PictogramCategory.HEALTH -> Res.string.pictogram_category_health
        PictogramCategory.SCHOOL_WORK -> Res.string.pictogram_category_school_work
        PictogramCategory.PEOPLE -> Res.string.pictogram_category_people
        PictogramCategory.PLACES -> Res.string.pictogram_category_places
        PictogramCategory.TRANSPORT -> Res.string.pictogram_category_transport
        PictogramCategory.LEISURE -> Res.string.pictogram_category_leisure
    }
