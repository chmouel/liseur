package com.chmouel.liseur.reader

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.chmouel.liseur.R
import com.chmouel.liseur.translate.TranslateFeature
import java.util.Locale

/** Translation actions in the reader's ⋮ menu. */
@Composable
internal fun ReaderTranslateMenuItem(
    entry: ReaderTranslateEntry,
    uiLocale: Locale,
    onClick: () -> Unit,
) {
    val label = when (entry) {
        is ReaderTranslateEntry.Into -> {
            val target = entry.languages.target
            // Mid-sentence, as the language names itself: "français", not "Français".
            stringResource(R.string.reader_translate_into, Locale.forLanguageTag(target).getDisplayName(uiLocale).ifBlank { target })
        }
        ReaderTranslateEntry.SetUp -> stringResource(R.string.reader_menu_translate)
        ReaderTranslateEntry.Stop -> stringResource(R.string.translation_page_stop)
    }
    val icon = if (entry == ReaderTranslateEntry.Stop) Icons.Filled.Close else Icons.Outlined.Translate
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        onClick = onClick,
    )
}

/** Translation settings over the reader, as the selected-passage sheet opens them. */
@Composable
internal fun ReaderTranslationSettings(translate: TranslateFeature, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) { translate.SettingsScreen(onBack = onClose) }
    }
}
