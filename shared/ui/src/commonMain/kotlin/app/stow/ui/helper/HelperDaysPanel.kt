package app.stow.ui.helper

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.stow.api.helper.DayLevelDto
import app.stow.api.helper.HelperDayDto
import app.stow.client.helper.HelperPlanDay
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_day_energy_short
import app.stow.ui.resources.helper_day_over_short
import app.stow.ui.resources.helper_days
import app.stow.ui.resources.helper_days_about
import app.stow.ui.resources.helper_legend_private
import app.stow.ui.resources.helper_legend_shared
import app.stow.ui.resources.load_full
import app.stow.ui.text.dayName
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The least room for a day with its words, at the normal font size; it decides how many days stand in a row. */
private val DAY_WIDTH = 40.dp

/** The height of the day, or the limit, with the most points. */
private val BARS_HEIGHT = 96.dp

/** "Man" of "Mandag". */
private const val SHORT_DAY = 3

/** The private share is paler than the rest of the bar. */
private const val PRIVATE_ALPHA = 0.4f

/** The load of each of [days] as a bar with its limit (AC-18); pressing one chooses that day. */
@Composable
internal fun DaysPanel(
    days: List<HelperPlanDay>,
    chosen: LocalDate,
    nickname: String,
    onChoose: (LocalDate) -> Unit,
) {
    val mostPoints = days.maxOf { maxOf(it.load.energy, it.load.energyLimit, 1) }
    Panel(stringResource(Res.string.helper_days), stringResource(Res.string.helper_days_about, nickname)) {
        BoxWithConstraints(Modifier.selectableGroup()) {
            val perRow = (maxWidth / (DAY_WIDTH * LocalDensity.current.fontScale)).toInt().coerceIn(1, days.size)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                days.chunked(perRow).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { day ->
                            DayChoice(day, day.date == chosen, mostPoints, Modifier.weight(1f)) { onChoose(day.date) }
                        }
                        repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        Legend()
    }
}

/** A day's bar with its short words; a screen reader gets the full ones. */
@Composable
private fun DayChoice(
    day: HelperPlanDay,
    isChosen: Boolean,
    mostPoints: Int,
    modifier: Modifier,
    onChoose: () -> Unit,
) {
    val load = day.load
    val said = listOfNotNull(dateWords(day.date), energyWords(load), levelWords(load)).joinToString(", ")
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (isChosen) colors.secondaryContainer else Color.Transparent)
            .testTag(HelperTags.day(day.date))
            .selectable(selected = isChosen, role = Role.Tab, onClick = onChoose)
            .semantics { contentDescription = said },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 6.dp).clearAndSetSemantics {},
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Bar(load, mostPoints)
            val weight = if (day.isToday) FontWeight.Bold else FontWeight.Normal
            Words(stringResource(day.date.dayOfWeek.dayName()).take(SHORT_DAY), weight = weight)
            Words("${day.date.day}.", weight = weight)
            Words(stringResource(Res.string.helper_day_energy_short, load.energy, load.energyLimit))
            when (load.level) {
                DayLevelDto.ROOM_LEFT -> Unit
                DayLevelDto.FULL -> Words(stringResource(Res.string.load_full))
                DayLevelDto.OVER -> Words(stringResource(Res.string.helper_day_over_short), colors.error)
            }
        }
    }
}

@Composable
private fun Words(
    text: String,
    color: Color = Color.Unspecified,
    weight: FontWeight = FontWeight.Normal,
) {
    Text(
        text,
        color = color,
        fontWeight = weight,
        style = MaterialTheme.typography.labelMedium,
        textAlign = TextAlign.Center,
    )
}

/** The day's points with the private share on top, and a line at the limit. */
@Composable
private fun Bar(
    load: HelperDayDto,
    mostPoints: Int,
) {
    val colors = MaterialTheme.colorScheme
    val point = BARS_HEIGHT / mostPoints
    val shared = if (load.level == DayLevelDto.OVER) colors.error else colors.primary
    Box(Modifier.fillMaxWidth().height(BARS_HEIGHT), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier
                .padding(horizontal = 4.dp)
                .widthIn(max = 72.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)),
        ) {
            Box(Modifier.fillMaxWidth().height(point * load.privateEnergy).background(privateColour()))
            Box(Modifier.fillMaxWidth().height(point * (load.energy - load.privateEnergy)).background(shared))
        }
        Box(
            Modifier
                .padding(bottom = (point * load.energyLimit - 2.dp).coerceAtLeast(0.dp))
                .widthIn(max = 84.dp)
                .fillMaxWidth()
                .height(2.dp)
                .background(colors.onSurface),
        )
    }
}

@Composable
private fun privateColour(): Color = MaterialTheme.colorScheme.secondary.copy(alpha = PRIVATE_ALPHA)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend() {
    FlowRow(
        Modifier.padding(top = 12.dp).testTag(HelperTags.LEGEND),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        LegendItem(MaterialTheme.colorScheme.primary, Res.string.helper_legend_shared)
        LegendItem(privateColour(), Res.string.helper_legend_private)
    }
}

@Composable
private fun LegendItem(
    color: Color,
    words: StringResource,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(14.dp).background(color, RoundedCornerShape(3.dp)))
        QuietText(stringResource(words))
    }
}
