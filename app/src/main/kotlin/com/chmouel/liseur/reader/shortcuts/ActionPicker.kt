package com.chmouel.liseur.reader.shortcuts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.ReaderAction
import com.chmouel.liseur.ui.LiseurModalBottomSheet
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActionPicker(
    title: String,
    selected: ReaderAction?,
    onSelect: (ReaderAction) -> Unit,
    onDismiss: () -> Unit,
    actions: List<ReaderAction> = ReaderAction.entries,
    unavailable: (ReaderAction) -> Int? = { null },
) {
    var query by rememberSaveable { mutableStateOf("") }
    val resources = LocalResources.current
    val groups = actions.filter { it.matches(query, resources::getString) }.groupBy { it.info.category }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = selected == null)
    val scope = rememberCoroutineScope()
    LiseurModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
    ) {
        Text(title, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, null) },
            label = { Text(stringResource(R.string.shortcut_search_actions)) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Default.Clear, stringResource(R.string.clear_search))
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                .onFocusChanged {
                    if (it.hasFocus && sheet.hasPartiallyExpandedState) scope.launch { sheet.expand() }
                },
        )
        LazyColumn(Modifier.fillMaxWidth().imePadding()) {
            if (groups.isEmpty()) {
                item { Text(stringResource(R.string.search_no_results, query), Modifier.padding(20.dp)) }
            }
            groups.forEach { (category, entries) ->
                item(key = category) {
                    Text(
                        stringResource(category),
                        Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                items(entries, key = { it.id }) { action ->
                    val info = action.info
                    val reason = unavailable(action)
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(action == selected, enabled = reason == null) { onSelect(action) }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(info.icon, null)
                        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                            Text(stringResource(info.title), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                stringResource(reason ?: info.description),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (action == selected) Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
