package com.chmouel.liseur.ui.reading

import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material.icons.outlined.BrightnessLow
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.EdgeBrightness
import com.chmouel.liseur.data.settings.ReaderOrientation
import com.chmouel.liseur.data.settings.TypographyRange
import java.text.NumberFormat
import kotlin.math.roundToInt
import com.chmouel.liseur.data.settings.ColumnMode
import com.chmouel.liseur.data.settings.PageTurnStyle
import com.chmouel.liseur.data.settings.FooterMode
import com.chmouel.liseur.data.settings.FooterField
import com.chmouel.liseur.data.settings.FooterSlot
import com.chmouel.liseur.data.settings.ReaderFont
import com.chmouel.liseur.reader.chrome.PinchResize
import com.chmouel.liseur.data.settings.ReaderPrefs
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.data.settings.ReaderThemeChoice
import com.chmouel.liseur.data.settings.ReadingFont
import com.chmouel.liseur.data.settings.fonts.UserFont
import com.chmouel.liseur.data.settings.formatHex
import com.chmouel.liseur.data.settings.parseHexColor
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.Segment
import com.chmouel.liseur.ui.SegmentedChoiceRow
import com.chmouel.liseur.ui.theme.contrastRatio
import com.chmouel.liseur.ui.widthClass

/*
 * The controls that say how a page looks, in one place.
 *
 * Two screens draw them: the "Aa" sheet over an open book, and the
 * reading appearance screen in Settings. They were only in the sheet
 * once, which meant the only way to find the dark reading theme was to
 * open a book and press a button labelled "Aa". Having them in both
 * places is deliberate; having them written twice would not be, so they
 * live here and both callers ask for the same composable.
 */

@Composable
fun ReadingSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** A line under a control, saying what it cannot do or will do anyway. */
@Composable
fun ReadingSupportingText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp),
    )
}

/**
 * The one line a fixed-layout book gets, at the top of a sheet.
 *
 * A fixed-layout EPUB is placed by the publisher, page by page, and
 * Readium honours no reflowable-text preference inside one. Several rows
 * on each sheet are greyed because of it, and a note under each would
 * print the same sentence three times, so it is said once, above
 * everything it answers for.
 *
 * See `docs/adr/0020-fixed-layout-reading-settings.md`.
 */
@Composable
fun FixedLayoutNotice() {
    ReadingSupportingText(stringResource(R.string.reader_typography_fixed_layout))
}

/**
 * The reading themes, as swatches of themselves.
 *
 * [resolved] is what the page is actually set in, which for
 * [ReaderThemeChoice.FOLLOW_APP] is not something the choice can say on
 * its own — so the Auto swatch borrows those colours and marks itself
 * with an icon rather than the "Aa" the fixed themes show. Selection is
 * compared on the choice, so sitting on Auto in the dark and having
 * asked for Dark outright stay visibly different states.
 */
@Composable
fun ReadingThemeRow(
    selected: ReaderThemeChoice,
    resolved: ReaderTheme,
    customTheme: ReaderTheme.Custom? = null,
    onSelected: (ReaderThemeChoice) -> Unit,
) {
    val eInk = LocalEInk.current
    var lowLightOpen by rememberSaveable { mutableStateOf(false) }
    var customDialogOpen by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val effectiveCustom = customTheme ?: (selected as? ReaderThemeChoice.Custom)?.theme
    // The Low light and Custom swatches end past a phone's edge; keep
    // them in view while one of them is in use or Low light is open.
    val keepEndInView = selected.isLowLight || lowLightOpen || selected is ReaderThemeChoice.Custom
    LaunchedEffect(keepEndInView, selected) {
        if (keepEndInView) scroll.animateScrollTo(scroll.maxValue)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ReadingSectionLabel(stringResource(R.string.settings_theme))
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scroll),
        ) {
            val shownFallback = !selected.offeredOn(eInk)
            ReaderThemeChoice.everyday.forEach { choice ->
                val palette = choice.palette ?: resolved
                // A hidden saved choice marks the palette it falls back to.
                ThemeSwatch(
                    background = palette.background,
                    selected = choice == selected || (shownFallback && choice.palette == resolved),
                    label = stringResource(choice.label),
                    onClick = { onSelected(choice) },
                ) {
                    if (choice.palette == null) {
                        Icon(
                            Icons.Outlined.BrightnessAuto,
                            contentDescription = null,
                            tint = palette.foreground,
                        )
                    } else {
                        Text(
                            text = "Aa",
                            color = palette.foreground,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }
            if (!eInk) {
                // Stands in for the warm themes: wears the one in use,
                // and opens their previews below the row.
                val warm = selected.palette?.takeIf { selected.isLowLight }
                ThemeSwatch(
                    background = warm?.background ?: MaterialTheme.colorScheme.surfaceVariant,
                    selected = warm != null,
                    label = stringResource(R.string.reader_low_light),
                    onClick = { lowLightOpen = !lowLightOpen },
                ) {
                    Icon(
                        if (lowLightOpen) Icons.Outlined.ExpandLess else Icons.Outlined.Bedtime,
                        contentDescription = null,
                        tint = warm?.foreground ?: MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val isCustomSelected = selected is ReaderThemeChoice.Custom
                ThemeSwatch(
                    background = effectiveCustom?.background ?: MaterialTheme.colorScheme.surfaceContainerLow,
                    selected = isCustomSelected,
                    label = stringResource(R.string.reader_theme_custom),
                    onClick = {
                        if (effectiveCustom == null || isCustomSelected) {
                            customDialogOpen = true
                        } else {
                            onSelected(ReaderThemeChoice.Custom(effectiveCustom))
                        }
                    },
                ) {
                    if (effectiveCustom == null) {
                        Icon(
                            Icons.Outlined.Palette,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            text = "Aa",
                            color = effectiveCustom.foreground,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }
        }
        if (selected == ReaderThemeChoice.FOLLOW_APP) {
            // The one theme whose swatch cannot show what it is: it
            // borrows another's colours, so it has to say so in words.
            Text(
                text = stringResource(R.string.reader_theme_auto_detail),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (selected is ReaderThemeChoice.Custom && !eInk) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(
                        R.string.reader_theme_custom_summary,
                        formatHex(selected.theme.foreground),
                        formatHex(selected.theme.background),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { customDialogOpen = true }) {
                    Text(text = stringResource(R.string.reader_theme_custom_edit))
                }
            }
        }
        AnimatedVisibility(visible = lowLightOpen && !eInk) {
            LowLightPreviews(selected = selected, onSelected = onSelected)
        }
    }
    if (customDialogOpen && !eInk) {
        CustomThemeDialog(
            initialTheme = effectiveCustom ?: resolved,
            resolved = resolved,
            onApply = { custom ->
                customDialogOpen = false
                onSelected(ReaderThemeChoice.Custom(custom))
            },
            onDismiss = { customDialogOpen = false },
        )
    }
}

@Composable
private fun CustomThemeDialog(
    initialTheme: ReaderTheme,
    resolved: ReaderTheme,
    onApply: (ReaderTheme.Custom) -> Unit,
    onDismiss: () -> Unit,
) {
    var textHex by rememberSaveable {
        mutableStateOf(formatHex(initialTheme.foreground).removePrefix("#"))
    }
    var pageHex by rememberSaveable {
        mutableStateOf(formatHex(initialTheme.background).removePrefix("#"))
    }
    val parsedText = parseHexColor(textHex)
    val parsedPage = parseHexColor(pageHex)
    var lastValidText by remember { mutableStateOf(initialTheme.foreground) }
    var lastValidPage by remember { mutableStateOf(initialTheme.background) }
    if (parsedText != null) lastValidText = parsedText
    if (parsedPage != null) lastValidPage = parsedPage
    val previewTheme = ReaderTheme.Custom(
        background = parsedPage ?: lastValidPage,
        foreground = parsedText ?: lastValidText,
    )
    val ratio = contrastRatio(previewTheme.foreground, previewTheme.background)
    val canApply = parsedText != null && parsedPage != null

    // Wrap the dialog in a standard light or dark scheme so inputs, labels,
    // and buttons stay readable even if a zero-contrast custom theme was
    // previously applied; candidate custom colours stay inside the preview card.
    MaterialTheme(
        colorScheme = if (resolved.isDarkPage) darkColorScheme() else lightColorScheme(),
    ) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.reader_theme_custom_title)) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = previewTheme.background,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.reader_low_light_sample),
                                color = previewTheme.foreground,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Serif,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val footerTint = previewTheme.faded(0.6f)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = stringResource(R.string.footer_page, 12, 340),
                                    color = footerTint,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                LinearProgressIndicator(
                                    progress = { 12f / 340f },
                                    color = footerTint,
                                    trackColor = footerTint.copy(alpha = 0.25f),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(2.dp),
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (ratio < 4.5) {
                            Icon(
                                Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            text = when {
                                ratio >= 7.0 -> stringResource(R.string.reader_theme_custom_contrast_aaa, ratio)
                                ratio >= 4.5 -> stringResource(R.string.reader_theme_custom_contrast_aa, ratio)
                                else -> stringResource(R.string.reader_theme_custom_contrast_low, ratio)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            HexColorField(
                                label = stringResource(R.string.reader_theme_custom_text),
                                value = textHex,
                                swatchColor = previewTheme.foreground,
                                isValid = parsedText != null,
                                onValueChange = { textHex = sanitizeHexInput(it) },
                            )
                            HexColorField(
                                label = stringResource(R.string.reader_theme_custom_page),
                                value = pageHex,
                                swatchColor = previewTheme.background,
                                isValid = parsedPage != null,
                                onValueChange = { pageHex = sanitizeHexInput(it) },
                            )
                        }
                        IconButton(
                            onClick = {
                                val previousText = textHex
                                textHex = pageHex
                                pageHex = previousText
                            },
                        ) {
                            Icon(
                                Icons.Outlined.SwapVert,
                                contentDescription = stringResource(R.string.reader_theme_custom_swap),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = canApply,
                    onClick = {
                        if (parsedPage != null && parsedText != null) {
                            onApply(ReaderTheme.Custom(background = parsedPage, foreground = parsedText))
                        }
                    },
                ) {
                    Text(stringResource(R.string.reader_theme_custom_apply))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun HexColorField(
    label: String,
    value: String,
    swatchColor: Color,
    isValid: Boolean,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = !isValid && value.isNotEmpty(),
        leadingIcon = {
            Surface(
                shape = CircleShape,
                color = swatchColor,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.size(28.dp),
            ) {}
        },
        prefix = {
            Text(
                text = "#",
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

internal fun sanitizeHexInput(raw: String): String =
    raw.trim()
        .removePrefix("#")
        .filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        .take(6)
        .uppercase(java.util.Locale.ROOT)

/**
 * The warm night palettes, each previewed as a short passage set in its
 * own colours, so the choice is made by reading rather than by swatch.
 *
 * See `docs/adr/0069-warm-night-reading-themes.md`.
 */
@Composable
private fun LowLightPreviews(
    selected: ReaderThemeChoice,
    onSelected: (ReaderThemeChoice) -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 4.dp),
    ) {
        ReadingSectionLabel(stringResource(R.string.reader_low_light))
        ReadingSupportingText(stringResource(R.string.reader_low_light_hint))
        val sample = stringResource(R.string.reader_low_light_sample)
        ReaderThemeChoice.lowLight.forEach { choice ->
            val palette = choice.palette ?: return@forEach
            val isSelected = choice == selected
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = palette.background,
                border = BorderStroke(
                    width = if (isSelected) 3.dp else 1.dp,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = isSelected,
                        role = Role.RadioButton,
                        onClick = { onSelected(choice) },
                    ),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(choice.label),
                            color = palette.foreground,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        if (isSelected) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = null,
                                tint = palette.foreground,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Text(
                        text = sample,
                        color = palette.foreground,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Serif,
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeSwatch(
    background: Color,
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = background,
        border = BorderStroke(
            width = if (selected) 3.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        modifier = Modifier
            .size(56.dp)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

/**
 * The reading face, bundled and imported alike.
 *
 * [enabled] is false in a fixed-layout book, whose pages carry their own
 * typesetting: Readium gates `fontFamily` on a reflowable publication,
 * so opening this menu there would take a tap and change nothing. The
 * chosen face still shows, because it has not been lost — the next book
 * that can be set in it will be.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingFontDropdown(
    selected: ReadingFont,
    imported: List<UserFont>,
    enabled: Boolean,
    onSelected: (ReadingFont) -> Unit,
    onImport: () -> Unit,
    onRemove: (UserFont) -> Unit,
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var pendingRemoval by remember { mutableStateOf<UserFont?>(null) }
    val open = expanded && enabled

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ReadingSectionLabel(stringResource(R.string.reader_font))
        ExposedDropdownMenuBox(
            expanded = open,
            onExpandedChange = { if (enabled) expanded = it },
        ) {
            OutlinedTextField(
                value = selected.displayName(imported),
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                enabled = enabled,
                textStyle = LocalTextStyle.current.copy(
                    fontFamily = selected.readingFamily(imported),
                    fontSize = 18.sp,
                ),
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
                modifier = Modifier
                    .fillMaxWidth()
                    // The anchor takes the same answer, not just the
                    // field. Without it the node keeps its `expandable`
                    // semantics and a screen reader announces a menu
                    // that can be opened, which this one cannot.
                    .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled),
            )
            ExposedDropdownMenu(
                expanded = open,
                onDismissRequest = { expanded = false },
            ) {
                ReaderFont.entries.forEach { font ->
                    val choice = ReadingFont.Bundled(font)
                    val family = remember(font) { font.composeFamily(context.assets) }
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(font.label),
                                fontFamily = family,
                                fontSize = 18.sp,
                            )
                        },
                        trailingIcon = { SelectedMark(choice.id == selected.id) },
                        onClick = {
                            onSelected(choice)
                            expanded = false
                        },
                    )
                }

                imported.forEach { font ->
                    val choice = ReadingFont.Imported(font.digest)
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = font.displayName,
                                fontFamily = rememberImportedFamily(font),
                                fontSize = 18.sp,
                            )
                        },
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SelectedMark(choice.id == selected.id)
                                IconButton(onClick = { pendingRemoval = font }) {
                                    Icon(
                                        Icons.Outlined.Delete,
                                        contentDescription = stringResource(
                                            R.string.reader_font_remove,
                                            font.displayName,
                                        ),
                                    )
                                }
                            }
                        },
                        onClick = {
                            onSelected(choice)
                            expanded = false
                        },
                    )
                }

                DropdownMenuItem(
                    text = { Text(stringResource(R.string.reader_font_add)) },
                    leadingIcon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                    onClick = {
                        expanded = false
                        onImport()
                    },
                )
            }
        }
    }

    pendingRemoval?.let { font ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text(stringResource(R.string.reader_font_remove_title, font.displayName)) },
            // Says plainly what happens, because neither half is
            // guessable: books reading in it fall back rather than break,
            // and the choice is dormant rather than gone, so importing the
            // same file again puts every one of them back.
            text = { Text(stringResource(R.string.reader_font_remove_body)) },
            confirmButton = {
                TextButton(onClick = {
                    onRemove(font)
                    pendingRemoval = null
                }) { Text(stringResource(R.string.reader_font_remove_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoval = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun SelectedMark(selected: Boolean) {
    if (!selected) return
    Icon(
        Icons.Default.Check,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
    )
}

/**
 * A preview face for an imported font, or the default if it will not load.
 *
 * The import path already refuses a file the platform cannot make a
 * [android.graphics.Typeface] of, so this should never fire. It is here
 * because the alternative is throwing inside composition — the settings
 * screen would not fail to draw one row, it would fail to draw at all,
 * and the reader would have no way back to the font that did it.
 */
@Composable
private fun rememberImportedFamily(font: UserFont): FontFamily? = remember(font.id) {
    runCatching { FontFamily(Font(font.file)) }.getOrNull()
}

/**
 * The name to show for a font, resolving one that is no longer installed.
 *
 * An imported font whose file has gone is shown as the default, because
 * the default is what the page is actually rendering in. The stored id is
 * not drawn as a ghost row and, crucially, is not written over — only the
 * reader picking something replaces it.
 */
@Composable
private fun ReadingFont.displayName(imported: List<UserFont>): String =
    when (val resolved = effective(imported.mapTo(HashSet()) { it.id })) {
        is ReadingFont.Bundled -> stringResource(resolved.font.label)
        is ReadingFont.Imported ->
            imported.first { it.id == resolved.id }.displayName
    }

/** The face to preview a font in, resolving one that is no longer installed. */
@Composable
internal fun ReadingFont.readingFamily(imported: List<UserFont>): FontFamily? {
    val context = LocalContext.current
    return when (val resolved = effective(imported.mapTo(HashSet()) { it.id })) {
        is ReadingFont.Bundled -> remember(resolved.font) {
            resolved.font.composeFamily(context.assets)
        }
        is ReadingFont.Imported ->
            rememberImportedFamily(imported.first { it.id == resolved.id })
    }
}

/**
 * What each of the reading footer's three slots shows.
 *
 * In the order they appear on the page, so that the sheet reads like
 * the footer does. The two edges share one catalog of figures; the
 * middle keeps the [FooterMode] it has had since the footer had a
 * single slot, because the chapter's name and the smart fallback need
 * room the edges do not have, and because hiding the footer outright
 * belongs to the slot that cannot then be tapped to bring it back.
 */
@Composable
fun ReadingFooterControls(
    footerMode: FooterMode,
    footerLeft: FooterField,
    footerRight: FooterField,
    onModeSelected: (FooterMode) -> Unit,
    onFieldSelected: (FooterSlot, FooterField) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ReadingSectionLabel(stringResource(R.string.reader_progress))
        FooterSlotDropdown(
            label = stringResource(R.string.footer_slot_left),
            selected = footerLeft,
            entries = FooterField.entries,
            labelOf = { it.label },
            onSelected = { onFieldSelected(FooterSlot.LEFT, it) },
        )
        FooterSlotDropdown(
            label = stringResource(R.string.footer_slot_middle),
            selected = footerMode,
            entries = FooterMode.entries,
            labelOf = { it.label },
            onSelected = onModeSelected,
        )
        FooterSlotDropdown(
            label = stringResource(R.string.footer_slot_right),
            selected = footerRight,
            entries = FooterField.entries,
            labelOf = { it.label },
            onSelected = { onFieldSelected(FooterSlot.RIGHT, it) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> FooterSlotDropdown(
    label: String,
    selected: T,
    entries: List<T>,
    labelOf: (T) -> Int,
    onSelected: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
    ) {
        OutlinedTextField(
            value = stringResource(labelOf(selected)),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            entries.forEach { entry ->
                DropdownMenuItem(
                    text = { Text(stringResource(labelOf(entry))) },
                    trailingIcon = {
                        if (entry == selected) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                    onClick = {
                        onSelected(entry)
                        expanded = false
                    },
                )
            }
        }
    }
}

/**
 * How big the text is set.
 *
 * [enabled] is false in a fixed-layout book: Readium gates `fontSize` on
 * a reflowable publication, so the thumb would slide and the page would
 * not move. The stored size still shows, and comes back with the next
 * book that can be resized.
 */
@Composable
fun ReadingFontSizeSlider(value: Double, enabled: Boolean, onChanged: (Double) -> Unit) {
    var sliderValue by remember(value) { mutableFloatStateOf(value.toFloat()) }
    val decreaseFontSize = stringResource(R.string.reader_size_decrease)
    val increaseFontSize = stringResource(R.string.reader_size_increase)
    fun step(delta: Int) {
        val next = PinchResize.sizeAt(PinchResize.positionOf(sliderValue.toDouble()) + delta)
        sliderValue = next.toFloat()
        onChanged(next)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReadingSectionLabel(stringResource(R.string.reader_size))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                enabled = enabled && sliderValue > ReaderPrefs.MIN_FONT_SIZE.toFloat(),
                onClick = { step(-1) },
            ) {
                Text(
                    "A",
                    fontSize = 14.sp,
                    modifier = Modifier.semantics {
                        contentDescription = decreaseFontSize
                    },
                )
            }
            Slider(
                value = sliderValue,
                enabled = enabled,
                onValueChange = { sliderValue = it },
                onValueChangeFinished = { onChanged(sliderValue.toDouble()) },
                valueRange = ReaderPrefs.MIN_FONT_SIZE.toFloat()..ReaderPrefs.MAX_FONT_SIZE.toFloat(),
                steps = ReaderPrefs.FONT_SIZE_SLIDER_STEPS,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            )
            IconButton(
                enabled = enabled && sliderValue < ReaderPrefs.MAX_FONT_SIZE.toFloat(),
                onClick = { step(1) },
            ) {
                Text(
                    "A",
                    fontSize = 26.sp,
                    modifier = Modifier.semantics {
                        contentDescription = increaseFontSize
                    },
                )
            }
        }
    }
}

/** The short name of an edge, for the brightness row and the settings. */
val EdgeBrightness.label: Int
    get() = when (this) {
        EdgeBrightness.OFF -> R.string.brightness_edge_off
        EdgeBrightness.LEFT -> R.string.brightness_edge_left
        EdgeBrightness.RIGHT -> R.string.brightness_edge_right
    }

private const val BRIGHTNESS_STEP = 0.1f
private const val BRIGHTNESS_BOUNDARY_EPSILON = 0.0001f

@Composable
fun ReadingBrightnessSlider(value: Float?, onChanged: (Float?) -> Unit) {
    var sliderValue by remember(value) { mutableFloatStateOf(value ?: 0.5f) }
    fun step(delta: Float) {
        val next = when {
            delta < 0f && sliderValue <= BRIGHTNESS_STEP + BRIGHTNESS_BOUNDARY_EPSILON -> 0f
            delta > 0f && sliderValue >= 1f - BRIGHTNESS_STEP - BRIGHTNESS_BOUNDARY_EPSILON -> 1f
            else -> (sliderValue + delta).coerceIn(0f, 1f)
        }
        sliderValue = next
        onChanged(next)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReadingSectionLabel(stringResource(R.string.reader_brightness))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                enabled = sliderValue > BRIGHTNESS_BOUNDARY_EPSILON,
                onClick = { step(-BRIGHTNESS_STEP) },
            ) {
                Icon(
                    Icons.Outlined.BrightnessLow,
                    contentDescription = stringResource(R.string.reader_brightness_decrease),
                )
            }
            Slider(
                value = sliderValue,
                onValueChange = {
                    sliderValue = it
                    onChanged(it)
                },
                valueRange = 0f..1f,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            )
            IconButton(
                enabled = sliderValue < 1f - BRIGHTNESS_BOUNDARY_EPSILON,
                onClick = { step(BRIGHTNESS_STEP) },
            ) {
                Icon(
                    Icons.Outlined.BrightnessHigh,
                    contentDescription = stringResource(R.string.reader_brightness_increase),
                )
            }
            IconButton(onClick = { onChanged(null) }) {
                Icon(
                    Icons.Outlined.BrightnessAuto,
                    contentDescription = stringResource(R.string.reader_brightness_system),
                    tint = if (value == null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

/**
 * The shape of the text block: line spacing, margins and columns.
 *
 * [showColumns] hides the column count where it cannot apply — a
 * scrolled chapter is one running column, and a phone has no room for
 * two. [showVerticalMargins] hides the top and bottom margins in a
 * scrolled chapter, which has no page edges for them to act on. [enabled] is a different question: all three rules are gated on a
 * reflowable publication, so in a fixed-layout book every row here is
 * greyed and goes on showing what the reader chose.
 */
@Composable
fun ReadingLayoutControls(
    lineHeight: Double?,
    pageMargins: Double?,
    topMargin: Double?,
    bottomMargin: Double?,
    syncVerticalMargins: Boolean,
    columnMode: ColumnMode,
    showColumns: Boolean,
    showVerticalMargins: Boolean,
    enabled: Boolean,
    onLineHeightChanged: (Double?) -> Unit,
    onPageMarginsChanged: (Double?) -> Unit,
    onTopMarginChanged: (Double?) -> Unit,
    onBottomMarginChanged: (Double?) -> Unit,
    onVerticalMarginsChanged: (Double?) -> Unit,
    onSyncVerticalMarginsChanged: (Boolean) -> Unit,
    onColumnModeChanged: (ColumnMode) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ReadingSectionLabel(stringResource(R.string.reader_line_spacing))
        // A stored value that is none of the three — from an older
        // build, or a hand-edited row — leaves nothing selected, which
        // is deliberate: snapping it to the nearest option would change
        // the page to a setting the reader never chose, and do it
        // silently, just because they opened this sheet.
        SegmentedChoiceRow(Modifier.fillMaxWidth()) {
            val options = listOf(
                R.string.reader_spacing_compact to 1.2,
                R.string.reader_spacing_default to null,
                R.string.reader_spacing_relaxed to 1.8,
            )
            options.forEachIndexed { index, (label, v) ->
                Segment(
                    index,
                    options.size,
                    selected = lineHeight == v,
                    enabled = enabled,
                    onClick = { onLineHeightChanged(v) },
                ) { Text(stringResource(label)) }
            }
        }
        DefaultableSpacingSlider(
            label = stringResource(R.string.reader_side_margins),
            value = pageMargins,
            range = TypographyRange.PAGE_MARGINS,
            enabled = enabled,
            note = null,
            onChanged = onPageMarginsChanged,
            formatValue = { marginMultiplierLabel(it) },
        )
        if (showVerticalMargins) {
            if (syncVerticalMargins) {
                DefaultableSpacingSlider(
                    label = stringResource(R.string.reader_vertical_margins),
                    value = topMargin,
                    range = TypographyRange.VERTICAL_MARGINS,
                    enabled = enabled,
                    note = null,
                    onChanged = onVerticalMarginsChanged,
                    formatValue = { marginDpLabel(it) },
                )
            } else {
                DefaultableSpacingSlider(
                    label = stringResource(R.string.reader_top_margin),
                    value = topMargin,
                    range = TypographyRange.VERTICAL_MARGINS,
                    enabled = enabled,
                    note = null,
                    onChanged = onTopMarginChanged,
                    formatValue = { marginDpLabel(it) },
                )
                DefaultableSpacingSlider(
                    label = stringResource(R.string.reader_bottom_margin),
                    value = bottomMargin,
                    range = TypographyRange.VERTICAL_MARGINS,
                    enabled = enabled,
                    note = null,
                    onChanged = onBottomMarginChanged,
                    formatValue = { marginDpLabel(it) },
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = syncVerticalMargins,
                        enabled = enabled,
                        role = Role.Switch,
                        onValueChange = onSyncVerticalMarginsChanged,
                    ),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReadingSectionLabel(stringResource(R.string.reader_sync_vertical_margins))
                Switch(checked = syncVerticalMargins, onCheckedChange = null, enabled = enabled)
            }
        }
        // Only offered where it can be honoured. Two columns need room
        // for two columns, and on a phone there is none: the control
        // would sit there taking a tap and changing nothing.
        if (showColumns && widthClass().isAtLeastMedium) {
            ReadingSectionLabel(stringResource(R.string.reader_columns))
            SegmentedChoiceRow(Modifier.fillMaxWidth()) {
                val options = ColumnMode.entries
                options.forEachIndexed { index, mode ->
                    Segment(
                        index,
                        options.size,
                        selected = columnMode == mode,
                        enabled = enabled,
                        onClick = { onColumnModeChanged(mode) },
                    ) { Text(stringResource(mode.label)) }
                }
            }
        }
    }
}

/**
 * How a tapped page gets out of the way, in the three motions it can
 * make.
 *
 * A segmented row rather than a switch because the answer stopped being
 * yes or no: a reader who wanted the seamless slide a finger drag gives
 * had no way to ask for it on a tap (#156). What the names describe is
 * the movement, not the machinery behind it — the reader is choosing
 * between a page being lifted, a page sliding across, and a page simply
 * being the next one.
 */
@Composable
fun ReadingPageTurnStyleControl(
    selected: PageTurnStyle,
    onSelected: (PageTurnStyle) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReadingSectionLabel(stringResource(R.string.reader_page_turn_style))
        SegmentedChoiceRow(Modifier.fillMaxWidth()) {
            val options = PageTurnStyle.entries
            options.forEachIndexed { index, style ->
                Segment(
                    index,
                    options.size,
                    selected = selected == style,
                    onClick = { onSelected(style) },
                ) { Text(stringResource(style.label)) }
            }
        }
        Text(
            text = stringResource(selected.detail),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Which edge of the page a vertical swipe changes the brightness from (#393). */
@Composable
fun ReadingBrightnessEdgeControl(
    selected: EdgeBrightness,
    onSelected: (EdgeBrightness) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReadingSectionLabel(stringResource(R.string.settings_brightness_edge))
        SegmentedChoiceRow(Modifier.fillMaxWidth()) {
            val options = EdgeBrightness.entries
            options.forEachIndexed { index, option ->
                Segment(
                    index,
                    options.size,
                    selected = selected == option,
                    onClick = { onSelected(option) },
                ) { Text(stringResource(option.label)) }
            }
        }
        Text(
            text = stringResource(R.string.reader_brightness_edge),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The short name of an orientation, for the reader sheet and the settings. */
val ReaderOrientation.label: Int
    get() = when (this) {
        ReaderOrientation.AUTO -> R.string.reader_orientation_auto
        ReaderOrientation.PORTRAIT -> R.string.reader_orientation_portrait
        ReaderOrientation.LANDSCAPE -> R.string.reader_orientation_landscape
    }

/**
 * Whether the system would obey the orientation lock on this screen.
 * Android 16 judges the whole display, not the app's window, so a split
 * screen on a tablet still counts as large.
 */
@Composable
fun orientationLockHonoured(): Boolean {
    val context = LocalContext.current
    // Read so a fold or display change recomposes the check.
    LocalConfiguration.current
    if (Build.VERSION.SDK_INT < 36) return true
    val display = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
    val smallestDp = minOf(display.width(), display.height()) / context.resources.displayMetrics.density
    return ReaderOrientation.honoured(Build.VERSION.SDK_INT, smallestDp.toInt())
}

/** Whether the reader turns with the phone or stays one way up (#438). */
@Composable
fun ReadingOrientationControl(
    selected: ReaderOrientation,
    onSelected: (ReaderOrientation) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReadingSectionLabel(stringResource(R.string.settings_reader_orientation))
        SegmentedChoiceRow(Modifier.fillMaxWidth()) {
            val options = ReaderOrientation.entries
            options.forEachIndexed { index, option ->
                Segment(
                    index,
                    options.size,
                    selected = selected == option,
                    onClick = { onSelected(option) },
                ) { Text(stringResource(option.label)) }
            }
        }
    }
}

private val PageTurnStyle.label: Int
    get() = when (this) {
        PageTurnStyle.LIFT -> R.string.reader_page_turn_style_lift
        PageTurnStyle.SLIDE -> R.string.reader_page_turn_style_slide
        PageTurnStyle.NONE -> R.string.reader_page_turn_style_none
    }

private val PageTurnStyle.detail: Int
    get() = when (this) {
        PageTurnStyle.LIFT -> R.string.reader_page_turn_style_lift_detail
        PageTurnStyle.SLIDE -> R.string.reader_page_turn_style_slide_detail
        PageTurnStyle.NONE -> R.string.reader_page_turn_style_none_detail
    }

internal fun ReaderFont.composeFamily(assets: android.content.res.AssetManager): FontFamily? =
    when (this) {
        ReaderFont.LITERATA -> FontFamily(Font("fonts/Literata.ttf", assets))
        ReaderFont.VOLLKORN -> FontFamily(Font("fonts/Vollkorn.ttf", assets))
        ReaderFont.ATKINSON -> FontFamily(Font("fonts/AtkinsonHyperlegible-Regular.ttf", assets))
        ReaderFont.INTER -> FontFamily(Font("fonts/Inter.ttf", assets))
        ReaderFont.PUBLISHER -> null
    }

/*
 * The names these settings go by, mapped where the strings live rather
 * than carried on the enums, which stay pure Kotlin and testable off a
 * device. Same shape as ThemeMode.label and EInkMode.label in Settings.
 */

val ReaderThemeChoice.label: Int
    get() = when (this) {
        ReaderThemeChoice.Preset.FOLLOW_APP -> R.string.reader_theme_auto
        ReaderThemeChoice.Preset.LIGHT -> R.string.reader_theme_light
        ReaderThemeChoice.Preset.SEPIA -> R.string.reader_theme_sepia
        ReaderThemeChoice.Preset.DARK -> R.string.reader_theme_dark
        ReaderThemeChoice.Preset.BLACK -> R.string.reader_theme_black
        ReaderThemeChoice.Preset.AMBER -> R.string.reader_theme_amber
        ReaderThemeChoice.Preset.NIGHT_RED -> R.string.reader_theme_night_red
        ReaderThemeChoice.Preset.CHARCOAL -> R.string.reader_theme_charcoal
        is ReaderThemeChoice.Custom -> R.string.reader_theme_custom
    }

val ReaderFont.label: Int
    get() = when (this) {
        ReaderFont.LITERATA -> R.string.reader_font_literata
        ReaderFont.VOLLKORN -> R.string.reader_font_vollkorn
        ReaderFont.ATKINSON -> R.string.reader_font_atkinson
        ReaderFont.INTER -> R.string.reader_font_inter
        ReaderFont.PUBLISHER -> R.string.reader_font_publisher
    }

val ColumnMode.label: Int
    get() = when (this) {
        ColumnMode.AUTO -> R.string.reader_columns_auto
        ColumnMode.ONE -> R.string.reader_columns_one
        ColumnMode.TWO -> R.string.reader_columns_two
    }

val FooterMode.label: Int
    get() = when (this) {
        FooterMode.SMART -> R.string.footer_mode_smart
        FooterMode.PAGES_LEFT_CHAPTER -> R.string.footer_mode_pages_chapter
        FooterMode.TIME_LEFT_BOOK -> R.string.footer_mode_time_book
        FooterMode.CHAPTER_TITLE -> R.string.footer_mode_chapter
        FooterMode.EMPTY -> R.string.footer_mode_empty
        FooterMode.NONE -> R.string.footer_mode_none
    }

val FooterField.label: Int
    get() = when (this) {
        FooterField.PERCENT_READ -> R.string.footer_field_percent
        FooterField.PERCENT_LEFT -> R.string.footer_field_percent_left
        FooterField.PAGE_OF_BOOK -> R.string.footer_field_page
        FooterField.PAGES_LEFT_BOOK -> R.string.footer_field_pages_left_book
        FooterField.TIME_LEFT_BOOK -> R.string.footer_field_time_book
        FooterField.LOCATION -> R.string.footer_field_location
        FooterField.PAGES_LEFT_CHAPTER -> R.string.footer_field_pages_chapter
        FooterField.PAGE_IN_CHAPTER -> R.string.footer_field_page_chapter
        FooterField.PERCENT_READ_CHAPTER -> R.string.footer_field_percent_chapter
        FooterField.PERCENT_LEFT_CHAPTER -> R.string.footer_field_percent_left_chapter
        FooterField.TIME_LEFT_CHAPTER -> R.string.footer_field_time_chapter
        FooterField.CLOCK -> R.string.footer_field_clock
        FooterField.BATTERY -> R.string.footer_field_battery
        FooterField.EMPTY -> R.string.footer_field_empty
    }

@Composable
private fun marginMultiplierLabel(value: Double?): String {
    val locale = Locale.current
    val format = remember(locale) {
        NumberFormat.getNumberInstance(java.util.Locale.forLanguageTag(locale.toLanguageTag()))
            .apply {
                minimumFractionDigits = 0
                maximumFractionDigits = 2
            }
    }
    return when {
        value == null -> stringResource(R.string.reader_spacing_value_default)
        value == 0.0 -> stringResource(R.string.reader_spacing_value_none)
        else -> stringResource(R.string.reader_margin_multiplier_value, format.format(value))
    }
}

@Composable
private fun marginDpLabel(value: Double?): String = when {
    value == null -> stringResource(R.string.reader_spacing_value_default)
    value == 0.0 -> stringResource(R.string.reader_spacing_value_none)
    else -> stringResource(R.string.reader_margin_dp_value, value.roundToInt())
}
