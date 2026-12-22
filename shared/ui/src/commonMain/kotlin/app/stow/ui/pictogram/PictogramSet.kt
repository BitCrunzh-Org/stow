package app.stow.ui.pictogram

import app.stow.ui.resources.Res
import app.stow.ui.resources.allDrawableResources
import app.stow.ui.resources.allStringArrayResources
import org.jetbrains.compose.resources.getStringArray

/**
 * The bundled set (ADR-0016): about 150 Mulberry Symbols (© Steve Lee, CC BY-SA 4.0), in picker order. The
 * picture of `id` is the drawable `pict_<id>` and its Danish words the string array `pict_<id>`
 * (`values/pictograms.xml`); `tools/pictograms/` tells which Mulberry file each one was made from.
 */
private val BUNDLED: List<Pair<PictogramCategory, List<String>>> =
    listOf(
        PictogramCategory.CARE to
            listOf(
                "brush_teeth",
                "toothbrush",
                "shower_gel",
                "bath",
                "toilet",
                "clean_hands",
                "get_dressed",
                "change_clothes",
                "brush_hair",
                "shampoo_hair",
                "haircut",
                "shave",
                "clip_nails",
                "deodorant",
                "tampon",
                "pyjamas",
                "bed_time",
                "sleep_female",
                "wake_up",
            ),
        PictogramCategory.FOOD to
            listOf(
                "breakfast_1",
                "lunch_1",
                "dinner",
                "cook",
                "bake",
                "eat",
                "drink",
                "water",
                "coffee",
                "tea",
                "fruit",
                "vegetables",
                "packed_lunch",
                "biscuits",
                "recipe",
                "takeaway_pizza",
                "food",
            ),
        PictogramCategory.HOME to
            listOf(
                "wash_up",
                "dishwasher",
                "washing_machine",
                "rotary_washing_line",
                "iron",
                "hoover",
                "mop",
                "clean_window",
                "clean_room",
                "tidy_up",
                "make_the_bed",
                "put_out_rubbish",
                "recycling_bins",
                "fridge",
                "water_plants",
                "back_garden",
                "lawnmower",
                "lightbulb",
                "key_1",
                "feed_cat",
                "feed_dog",
                "walk_dog",
            ),
        PictogramCategory.HEALTH to
            listOf(
                "medicine",
                "tablets",
                "doctor_1a",
                "dentist_1a",
                "physio_therapist_1a",
                "surgery_health_centre",
                "operating_theatre",
                "inhaler",
                "eye_drops",
                "glasses",
                "thermometer",
                "blood_pressure",
                "syringe",
                "plaster",
                "headache",
                "exercise",
                "relax",
                "wheelchair",
            ),
        PictogramCategory.SCHOOL_WORK to
            listOf(
                "school",
                "study",
                "work",
                "take_a_work_break",
                "office_block",
                "group_work",
                "computer_2",
                "email",
                "write",
                "pen_and_paper",
                "calendar",
                "clock",
                "filing_cabinet",
                "letter",
                "post_letter",
                "money",
                "bank_card",
                "cash_point",
            ),
        PictogramCategory.PEOPLE to
            listOf(
                "family",
                "wife",
                "husband",
                "partner",
                "visit",
                "visitor_1a",
                "meet",
                "care_assistant_1a",
                "mobile_phone",
                "telephone_mobile",
                "talk_1",
                "hug",
                "celebrate_birthday",
                "present",
                "party_celebration",
            ),
        PictogramCategory.PLACES to
            listOf(
                "house",
                "front_door",
                "shop",
                "shop_2",
                "cafe",
                "bank",
                "church",
                "return_book",
                "gym_1",
                "beach",
                "tree",
                "mountains",
                "theme_park",
                "outside",
            ),
        PictogramCategory.TRANSPORT to
            listOf(
                "bus",
                "get_on_bus",
                "train",
                "bicycle",
                "cycle",
                "car",
                "drive",
                "taxi",
                "aeroplane",
                "ferry",
                "walk",
                "travel",
                "pack_suitcase",
                "passport",
                "car_mechanic_1a",
                "flat_tyre",
            ),
        PictogramCategory.LEISURE to
            listOf(
                "read_book",
                "switch_on_television",
                "music",
                "computer_game",
                "playing_cards",
                "jigsaw_puzzle",
                "knit",
                "paint",
                "camera",
                "dance",
                "swim",
                "run",
                "hike",
                "fish",
                "picnic",
                "christmas_tree",
                "easter_egg",
            ),
    )

/** The bundled set with its Danish words, read from the Compose resources. */
suspend fun loadPictograms(): PictogramCatalogue {
    val drawables = Res.allDrawableResources
    val words = Res.allStringArrayResources
    val all =
        BUNDLED.flatMap { (category, ids) ->
            ids.map { id ->
                val name = "pict_$id"
                Pictogram(id, category, getStringArray(words.getValue(name)), drawables.getValue(name))
            }
        }
    return PictogramCatalogue(all)
}
