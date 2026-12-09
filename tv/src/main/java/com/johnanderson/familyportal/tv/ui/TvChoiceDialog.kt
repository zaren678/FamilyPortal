package com.johnanderson.familyportal.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text

/** One option in a [TvChoiceDialog]. Consecutive options with the same [group] are listed under it. */
internal data class TvChoice(
    val key: String,
    val title: String,
    val subtitle: String? = null,
    val group: String? = null,
)

/**
 * Picks one of a long list without making the screen behind it long: opens on the
 * current choice, OK picks and closes, Back closes without changing anything.
 */
@Composable
internal fun TvChoiceDialog(
    title: String,
    choices: List<TvChoice>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val selectedIndex = choices.indexOfFirst { it.key == selectedKey }.coerceAtLeast(0)
    // Start scrolled to the current choice so it's composed and can take focus.
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex)
    val initialFocus = rememberInitialFocus()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(12.dp), modifier = Modifier.width(560.dp).heightIn(max = 460.dp)) {
            Column(Modifier.padding(24.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(16.dp))
                LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(choices, key = { _, choice -> choice.key }) { index, choice ->
                        Column {
                            if (choice.group != null && choice.group != choices.getOrNull(index - 1)?.group) {
                                Text(
                                    choice.group,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                                )
                            }
                            val current = choice.key == selectedKey
                            ListItem(
                                selected = current,
                                onClick = { onSelect(choice.key) },
                                modifier = Modifier.initialFocus(initialFocus, enabled = index == selectedIndex),
                                headlineContent = { Text(choice.title) },
                                supportingContent = choice.subtitle?.let { { Text(it) } },
                                trailingContent = if (current) {
                                    { Icon(Icons.Default.Check, contentDescription = "Current") }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
