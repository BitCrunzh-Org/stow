package app.stow.ui.task

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.stow.client.views.TaskForm
import app.stow.ui.LocalDialogModifier
import app.stow.ui.pictogram.Pictogram
import app.stow.ui.pictogram.PictogramCatalogue
import app.stow.ui.pictogram.PictogramCategory
import app.stow.ui.pictogram.label
import app.stow.ui.pictogram.loadPictograms
import app.stow.ui.resources.Res
import app.stow.ui.resources.task_form_close
import app.stow.ui.resources.task_form_pictogram
import app.stow.ui.resources.task_form_pictogram_clear
import app.stow.ui.resources.task_form_pictogram_search
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val PICKER_HEIGHT = 0.9f

/** Shrinks a too-wide name a little more than the exact ratio, so rounding never pushes a letter onto a new line. */
private const val WORD_FIT_MARGIN = 0.95f

/**
 * The "Billede" row under More (AC-52): shows the task's pictogram by picture and name when the app knows it,
 * and opens the picker. A pick or "Fjern billede" reports the whole form with `pictogram` changed through
 * [change] and closes the picker; whether the picker is open is this row's own state.
 */
@Composable
internal fun PictogramRow(
    form: TaskForm,
    change: (TaskForm) -> Unit,
) {
    val catalogue by produceState<PictogramCatalogue?>(null) { value = loadPictograms() }
    var open by remember { mutableStateOf(false) }
    val chosen = form.pictogram?.let { catalogue?.byId(it) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(TaskFormTags.PICTOGRAM)
            .clickable { open = true },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(Res.string.task_form_pictogram), Modifier.weight(1f))
        chosen?.let {
            Image(painterResource(it.drawable), contentDescription = null, modifier = Modifier.size(40.dp))
            Text(it.words.first())
        }
    }
    if (open) {
        PictogramPicker(
            catalogue = catalogue,
            chosen = form.pictogram,
            onPick = { id ->
                open = false
                change(form.copy(pictogram = id))
            },
            onClose = { open = false },
        )
    }
}

/**
 * The picker: a search by Danish words over every category, or else the pictograms of the chosen category;
 * "Fjern billede" when the task has a pictogram ([chosen] not null). [onPick] gets the picked name, or null for
 * "Fjern billede". The search text and the category are the picker's own state.
 */
@Composable
private fun PictogramPicker(
    catalogue: PictogramCatalogue?,
    chosen: String?,
    onPick: (String?) -> Unit,
    onClose: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var category by remember {
        mutableStateOf(chosen?.let { catalogue?.byId(it) }?.category ?: PictogramCategory.entries.first())
    }
    val shown =
        when {
            catalogue == null -> emptyList()
            query.isNotBlank() -> catalogue.search(query)
            else -> catalogue.inCategory(category)
        }
    PickerDialog(onClose) {
        Text(
            stringResource(Res.string.task_form_pictogram),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().testTag(TaskFormTags.PICTOGRAM_SEARCH),
            label = { Text(stringResource(Res.string.task_form_pictogram_search)) },
            singleLine = true,
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 88.dp),
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                // While searching the results come from every category, so no chip is shown as chosen.
                CategoryChips(category.takeIf { query.isBlank() }) {
                    query = ""
                    category = it
                }
            }
            if (chosen != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    TextButton(onClick = { onPick(null) }, Modifier.testTag(TaskFormTags.PICTOGRAM_CLEAR)) {
                        Text(stringResource(Res.string.task_form_pictogram_clear))
                    }
                }
            }
            items(shown, key = { it.id }) { pictogram -> Symbol(pictogram) { onPick(pictogram.id) } }
        }
        TextButton(onClick = onClose, Modifier.align(Alignment.End)) {
            Text(stringResource(Res.string.task_form_close))
        }
    }
}

@Composable
private fun PickerDialog(
    onClose: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onClose) {
        Surface(
            LocalDialogModifier.current
                .fillMaxWidth()
                .fillMaxHeight(PICKER_HEIGHT)
                .testTag(TaskFormTags.PICTOGRAM_PICKER),
            shape = MaterialTheme.shapes.large,
        ) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
        }
    }
}

/** The category choices, one row that scrolls sideways; none is selected when [chosen] is null (searching). */
@Composable
private fun CategoryChips(
    chosen: PictogramCategory?,
    onChoose: (PictogramCategory) -> Unit,
) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PictogramCategory.entries.forEach { category ->
            FilterChip(
                selected = category == chosen,
                onClick = { onChoose(category) },
                label = { Text(stringResource(category.label())) },
                modifier = Modifier.testTag(TaskFormTags.symbolCategory(category)),
            )
        }
    }
}

/** A pictogram to pick: its picture with its name under it, read as one by the screen reader. */
@Composable
private fun Symbol(
    pictogram: Pictogram,
    onPick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .testTag(TaskFormTags.symbol(pictogram.id))
            .clickable(onClick = onPick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(painterResource(pictogram.drawable), contentDescription = null, modifier = Modifier.size(56.dp))
        WholeWordsLabel(pictogram.words.first())
    }
}

/**
 * A name that wraps only between words: when its longest word is wider than the cell, the font is made smaller
 * until that word fits on one line, so no word is broken or cut off at any cell width.
 */
@Composable
private fun WholeWordsLabel(name: String) {
    val style = MaterialTheme.typography.bodySmall
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val available = constraints.maxWidth
        val longest =
            name.split(' ').maxOf { word ->
                measurer.measure(word, style, softWrap = false, maxLines = 1).size.width
            }
        val fitted =
            if (longest <= available || longest == 0) {
                style
            } else {
                style.copy(fontSize = style.fontSize * (available.toFloat() / longest * WORD_FIT_MARGIN))
            }
        Text(name, style = fitted, textAlign = TextAlign.Center)
    }
}
