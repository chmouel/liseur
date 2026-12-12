package com.chmouel.liseur.reader.annotations

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.scrollEdgeCue

/** What the reader can do with a passage they have just selected. */
class SelectionActions(
    val onHighlight: (HighlightTint) -> Unit,
    val onNote: (() -> Unit)?,
    val onSearch: () -> Unit,
    val onLookUp: () -> Unit,
    val onShare: () -> Unit,
    val layout: SelectionActionLayout = SelectionActionLayout.default,
    val onExtend: (() -> Unit)? = null,
    val onCopy: (() -> Unit)? = null,
    val onSaveVocabulary: (() -> Unit)? = null,
    val onCitation: (() -> Unit)? = null,
    val onOpenWith: (() -> Unit)? = null,
    val onWebSearch: (() -> Unit)? = null,
    val onWebsite: ((SelectionActionEntry) -> Unit)? = null,
    val onDelete: (() -> Unit)? = null,
    /** Translates the passage, when a service can. */
    val onTranslate: (() -> Unit)? = null,
    /** The translate button's label, as the chosen service's terms word it. */
    @param:StringRes val translateLabel: Int = R.string.translation_action,
    /** Reads aloud from here, where the build can. */
    val onReadAloud: (() -> Unit)? = null,
    /** Describes the selected character from the chapters before this one. */
    val onCompanion: (() -> Unit)? = null,
    /** False while the page shows a translation, whose words a highlight or note could not keep. */
    val annotate: Boolean = true,
    @param:StringRes val noteLabel: Int = R.string.annotation_note,
    val smartActions: List<SmartSelectionAction> = emptyList(),
)

/**
 * The bar of things to do with a selected passage.
 *
 * It is placed just above the selection where there is room and just below
 * it otherwise, so it never covers the words being acted on — the one thing
 * that makes an in-page menu feel wrong.
 *
 * [palette] is how much of the bar is colours. It is the reader's to
 * set, because six chips and five actions over the passage they are
 * trying to look at is more bar than passage on a phone. When it offers
 * none, a plain Highlight takes their place: a bar with no way to mark
 * a passage would be a regression wearing a setting's clothes.
 *
 * [dismissOnOutsideTouch] must be off while the web view holds a live
 * selection. Its handles are windows of their own, so grabbing one is a
 * touch outside this bar, and dismissing then clears the selection out
 * from under the finger dragging it (#257). The web view already lets
 * the selection go on a tap elsewhere, and the bar follows it.
 */
@Composable
fun SelectionPopup(
    offset: IntOffset,
    actions: SelectionActions,
    activeTint: HighlightTint?,
    palette: HighlightPalette,
    onDismiss: () -> Unit,
    dismissOnOutsideTouch: Boolean = true,
    extended: Boolean = false,
) {
    Popup(
        alignment = Alignment.TopCenter,
        offset = offset,
        onDismissRequest = onDismiss,
        properties = PopupProperties(
            focusable = false,
            dismissOnClickOutside = dismissOnOutsideTouch,
        ),
    ) {
        // Electronic paper has no way to draw a soft shadow: it arrives as
        // a band of dithered grey that costs a repaint and reads as dirt.
        // An outline says the same thing — this floats over the page — in
        // ink the panel can actually print.
        val eInk = LocalEInk.current
        val completed = stringResource(R.string.selection_extended)
        Surface(
            modifier = if (extended) Modifier.semantics {
                stateDescription = completed
                liveRegion = LiveRegionMode.Polite
            } else Modifier,
            shape = RoundedCornerShape(24.dp),
            tonalElevation = if (eInk) 0.dp else 3.dp,
            shadowElevation = if (eInk) 0.dp else 8.dp,
            border = if (eInk) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            } else {
                null
            },
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
        ) {
            SelectionActionRow(
                actions = actions,
                activeTint = activeTint,
                palette = palette,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

/**
 * The colours and actions of [SelectionPopup], laid out as a full-width tonal
 * bar at the foot of the definition sheet a long press opens. That sheet is
 * the look-up already, so Define is omitted and the remaining actions spread
 * across the width of the card.
 */
@Composable
fun SheetSelectionActionBar(
    actions: SelectionActions,
    activeTint: HighlightTint?,
    palette: HighlightPalette,
    modifier: Modifier = Modifier,
    lookUp: Boolean = false,
) {
    val eInk = LocalEInk.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (eInk) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (eInk) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        } else {
            null
        },
        modifier = modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            val paletteMaxWidth = maxWidth / 2
            val cueColor = MaterialTheme.colorScheme.onSurfaceVariant
            Row(verticalAlignment = Alignment.CenterVertically) {
                val chips = if (actions.annotate) palette.chipsFor(activeTint) else emptyList()
                if (chips.isNotEmpty()) {
                    val chipScroll = rememberScrollState()
                    Row(
                        Modifier
                            .widthIn(max = paletteMaxWidth)
                            .padding(horizontal = 4.dp)
                            .scrollEdgeCue(chipScroll, eInk, cueColor)
                            .horizontalScroll(chipScroll)
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        chips.forEach { tint ->
                            TintChip(
                                tint = tint,
                                selected = tint == activeTint,
                                onClick = { actions.onHighlight(tint) },
                            )
                        }
                    }
                    Box(
                        Modifier
                            .padding(start = 8.dp, end = 4.dp)
                            .size(width = 1.dp, height = 22.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant),
                    )
                }
                BoxWithConstraints(Modifier.weight(1f)) {
                    val actionScroll = rememberScrollState()
                    Row(
                        Modifier
                            .widthIn(min = maxWidth)
                            .scrollEdgeCue(actionScroll, eInk, cueColor)
                            .horizontalScroll(actionScroll),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        ActionButtons(
                            actions = actions,
                            palette = palette,
                            lookUp = lookUp,
                            buttonSize = 44.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SelectionActionRow(
    actions: SelectionActions,
    activeTint: HighlightTint?,
    palette: HighlightPalette,
    modifier: Modifier = Modifier,
    lookUp: Boolean = true,
) {
    val eInk = LocalEInk.current
    val cueColor = MaterialTheme.colorScheme.onSurfaceVariant
    BoxWithConstraints(modifier) {
        val paletteMaxWidth = maxWidth / 2
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val chips = if (actions.annotate) palette.chipsFor(activeTint) else emptyList()
            // The colours are one choice among themselves, not among the
            // actions beside them, so they are grouped on their own.
            if (chips.isNotEmpty()) {
                val chipScroll = rememberScrollState()
                Row(
                    Modifier
                        .widthIn(max = paletteMaxWidth)
                        .scrollEdgeCue(chipScroll, eInk, cueColor)
                        .horizontalScroll(chipScroll)
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    chips.forEach { tint ->
                        TintChip(
                            tint = tint,
                            selected = tint == activeTint,
                            onClick = { actions.onHighlight(tint) },
                        )
                    }
                }
                // Each side scrolls on its own and fades on its own; the
                // rule keeps the two fades from reading as one blurred bar.
                Box(
                    Modifier
                        .size(width = 1.dp, height = 22.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )
            }
            // On a narrow phone with large text the actions outgrow the
            // bar; they scroll behind the chips rather than fall off it.
            val actionScroll = rememberScrollState()
            Row(
                Modifier
                    .weight(1f, fill = false)
                    .scrollEdgeCue(actionScroll, eInk, cueColor)
                    .horizontalScroll(actionScroll),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                ActionButtons(
                    actions = actions,
                    palette = palette,
                    lookUp = lookUp,
                    buttonSize = 36.dp,
                )
            }
        }
    }
}

@Composable
private fun ActionButtons(
    actions: SelectionActions,
    palette: HighlightPalette,
    lookUp: Boolean,
    buttonSize: androidx.compose.ui.unit.Dp,
) {
    if (actions.annotate && palette.isEmpty) {
        PopupAction(label = stringResource(R.string.annotation_highlight), buttonSize = buttonSize, onClick = { actions.onHighlight(palette.default) })
    }
    actions.smartActions.forEach { smartAction ->
        val icon = when (smartAction.entityKind) {
            SmartEntityKind.URL -> Icons.Outlined.Public
            SmartEntityKind.ADDRESS -> Icons.Outlined.Place
            SmartEntityKind.EMAIL,
            SmartEntityKind.PHONE,
            SmartEntityKind.DATETIME,
            SmartEntityKind.FLIGHT -> Icons.AutoMirrored.Outlined.OpenInNew
        }
        val description = smartAction.contentDescription.ifBlank { smartAction.title }
        Row(
            Modifier
                .heightIn(min = 48.dp)
                .widthIn(min = 48.dp)
                .clip(RoundedCornerShape(50))
                .clickable(role = Role.Button, onClick = smartAction.onInvoke)
                .semantics {
                    if (description.isNotEmpty()) contentDescription = description
                }
                .padding(horizontal = if (smartAction.title.isBlank()) 6.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null)
            if (smartAction.title.isNotBlank()) {
                Text(
                    text = smartAction.title,
                    modifier = Modifier.padding(start = 6.dp),
                    style = selectionLabelStyle(buttonSize),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    actions.layout.entries.forEach { entry ->
        val action = entry.action
        val callback = when (action) {
            SelectionAction.NOTE -> actions.onNote
            SelectionAction.EXTEND -> actions.onExtend
            SelectionAction.LOOK_UP -> actions.onLookUp.takeIf { lookUp }
            SelectionAction.SAVE_VOCABULARY -> actions.onSaveVocabulary
            SelectionAction.COMPANION -> actions.onCompanion
            SelectionAction.SEARCH -> actions.onSearch
            SelectionAction.DELETE -> actions.onDelete
            SelectionAction.TRANSLATE -> actions.onTranslate
            SelectionAction.READ_ALOUD -> actions.onReadAloud
            SelectionAction.SHARE -> actions.onShare
            SelectionAction.COPY -> actions.onCopy
            SelectionAction.CITATION -> actions.onCitation
            SelectionAction.OPEN_WITH -> actions.onOpenWith
            SelectionAction.WEB_SEARCH -> actions.onWebSearch
            SelectionAction.WIKIPEDIA, SelectionAction.OPEN_LIBRARY, SelectionAction.ASK_BRAVE, SelectionAction.DUCK_AI, null -> actions.onWebsite?.let { open -> { open(entry) } }
        }
        if (callback != null && entry.style != SelectionActionStyle.HIDDEN) {
            val label = entry.customLabel ?: stringResource(when (action) {
                SelectionAction.NOTE -> actions.noteLabel
                SelectionAction.TRANSLATE -> actions.translateLabel
                else -> requireNotNull(action).label
            })
            Row(
                Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(RoundedCornerShape(50))
                    .clickable(role = Role.Button, onClick = callback)
                    .semantics { if (entry.style == SelectionActionStyle.ICON) contentDescription = label }
                    .padding(horizontal = if (entry.style == SelectionActionStyle.ICON) 6.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (entry.style != SelectionActionStyle.LABEL) Icon(entry.icon, contentDescription = null)
                if (entry.style != SelectionActionStyle.ICON) {
                    Text(label, modifier = Modifier.padding(start = if (entry.style == SelectionActionStyle.BOTH) 6.dp else 0.dp),
                        style = selectionLabelStyle(buttonSize), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}


@Composable
internal fun TintChip(
    tint: HighlightTint,
    selected: Boolean,
    onClick: () -> Unit,
    ringColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val label = stringResource(tint.label)
    Box(
        Modifier
            .size(48.dp)
            .semantics { contentDescription = label }
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(tint.color)
            .border(
                width = if (selected) 2.dp else 0.dp,
                color = if (selected) ringColor else Color.Transparent,
                shape = CircleShape,
            ),
        )
    }
}

@Composable
private fun PopupAction(
    label: String,
    buttonSize: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick, role = Role.Button)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = selectionLabelStyle(buttonSize), maxLines = 1)
    }
}

@Composable
internal fun selectionLabelStyle(height: Dp): TextStyle {
    val style = MaterialTheme.typography.labelLarge
    val lineHeight = with(LocalDensity.current) { style.lineHeight.toDp() }
    val scale = (height / lineHeight).coerceAtMost(1f)
    return style.copy(fontSize = style.fontSize * scale, lineHeight = style.lineHeight * scale)
}

internal val SelectionAction.label: Int get() = when (this) {
    SelectionAction.NOTE -> R.string.annotation_note
    SelectionAction.EXTEND -> R.string.selection_extend
    SelectionAction.LOOK_UP -> R.string.annotation_look_up
    SelectionAction.SAVE_VOCABULARY -> R.string.vocabulary_save
    SelectionAction.COMPANION -> R.string.companion_action
    SelectionAction.SEARCH -> R.string.reader_search
    SelectionAction.DELETE -> R.string.annotation_delete
    SelectionAction.TRANSLATE -> R.string.translation_action
    SelectionAction.READ_ALOUD -> R.string.read_aloud_from_here
    SelectionAction.SHARE -> R.string.annotation_share
    SelectionAction.COPY -> R.string.selection_copy
    SelectionAction.CITATION -> R.string.selection_citation
    SelectionAction.OPEN_WITH -> R.string.selection_open_with
    SelectionAction.WEB_SEARCH -> R.string.selection_web_search
    SelectionAction.WIKIPEDIA -> R.string.selection_wikipedia
    SelectionAction.OPEN_LIBRARY -> R.string.selection_open_library
    SelectionAction.ASK_BRAVE -> R.string.selection_ask_brave
    SelectionAction.DUCK_AI -> R.string.selection_duck_ai
}

internal val SelectionActionEntry.icon: ImageVector get() = (customIcon ?: defaultIcon).vector

internal val SelectionActionIcon.vector: ImageVector get() = when (this) {
    SelectionActionIcon.RANGE -> RangeIcon
    SelectionActionIcon.NOTE -> Icons.Outlined.EditNote
    SelectionActionIcon.BOOK -> Icons.AutoMirrored.Outlined.MenuBook
    SelectionActionIcon.COMPANION -> Icons.Outlined.PersonSearch
    SelectionActionIcon.SEARCH -> Icons.Outlined.Search
    SelectionActionIcon.DELETE -> Icons.Outlined.Delete
    SelectionActionIcon.TRANSLATE -> Icons.Outlined.Translate
    SelectionActionIcon.READ_ALOUD -> Icons.AutoMirrored.Outlined.VolumeUp
    SelectionActionIcon.SHARE -> Icons.Outlined.Share
    SelectionActionIcon.COPY -> Icons.Outlined.ContentCopy
    SelectionActionIcon.QUOTE -> Icons.Outlined.FormatQuote
    SelectionActionIcon.OPEN_WITH -> Icons.AutoMirrored.Outlined.OpenInNew
    SelectionActionIcon.GLOBE -> Icons.Outlined.Public
    SelectionActionIcon.STAR -> Icons.Outlined.StarBorder
    SelectionActionIcon.BOOKMARK -> Icons.Outlined.BookmarkBorder
    SelectionActionIcon.HEART -> Icons.Outlined.FavoriteBorder
    SelectionActionIcon.CHECK -> Icons.Outlined.Check
    SelectionActionIcon.BRAVE -> BraveIcon
    SelectionActionIcon.DUCKDUCKGO -> DuckDuckGoIcon
}

private val RangeIcon by lazy {
    simpleIcon("SelectionRange", "M3 4H5V16H3ZM19 4H21V16H19ZM7 7H17V9H7ZM7 11H17V13H7Z " +
        "M5 16V19A2.5 2.5 0 1 1 2.5 16ZM19 16V19A2.5 2.5 0 1 0 21.5 16Z")
}

// Brand marks from Simple Icons (CC0); the marks themselves remain their owners' trademarks.
private val BraveIcon: ImageVector by lazy { simpleIcon("Brave", "M15.68 0l2.096 2.38s1.84-.512 2.709.358c.868.87 1.584 1.638 1.584 1.638l-.562 1.381.715 2.047s-2.104 7.98-2.35 8.955c-.486 1.919-.818 2.66-2.198 3.633-1.38.972-3.884 2.66-4.293 2.916-.409.256-.92.692-1.38.692-.46 0-.97-.436-1.38-.692a185.796 185.796 0 0 1-4.293-2.916c-1.38-.973-1.712-1.714-2.197-3.633-.247-.975-2.351-8.955-2.351-8.955l.715-2.047-.562-1.381s.716-.768 1.585-1.638c.868-.87 2.708-.358 2.708-.358L8.321 0h7.36zm-3.679 14.936c-.14 0-1.038.317-1.758.69-.72.373-1.242.637-1.409.742-.167.104-.065.301.087.409.152.107 2.194 1.69 2.393 1.866.198.175.489.464.687.464.198 0 .49-.29.688-.464.198-.175 2.24-1.759 2.392-1.866.152-.108.254-.305.087-.41-.167-.104-.689-.368-1.41-.741-.72-.373-1.617-.69-1.757-.69zm0-11.278s-.409.001-1.022.206-1.278.46-1.584.46c-.307 0-2.581-.434-2.581-.434S4.119 7.152 4.119 7.849c0 .697.339.881.68 1.243l2.02 2.149c.192.203.59.511.356 1.066-.235.555-.58 1.26-.196 1.977.384.716 1.042 1.194 1.464 1.115.421-.08 1.412-.598 1.776-.834.364-.237 1.518-1.19 1.518-1.554 0-.365-1.193-1.02-1.413-1.168-.22-.15-1.226-.725-1.247-.95-.02-.227-.012-.293.284-.851.297-.559.831-1.304.742-1.8-.089-.495-.95-.753-1.565-.986-.615-.232-1.799-.671-1.947-.74-.148-.068-.11-.133.339-.175.448-.043 1.719-.212 2.292-.052.573.16 1.552.403 1.632.532.079.13.149.134.067.579-.081.445-.5 2.581-.541 2.96-.04.38-.12.63.288.724.409.094 1.097.256 1.333.256s.924-.162 1.333-.256c.408-.093.329-.344.288-.723-.04-.38-.46-2.516-.541-2.961-.082-.445-.012-.45.067-.579.08-.129 1.059-.372 1.632-.532.573-.16 1.845.009 2.292.052.449.042.487.107.339.175-.148.069-1.332.508-1.947.74-.615.233-1.476.49-1.565.986-.09.496.445 1.241.742 1.8.297.558.304.624.284.85-.02.226-1.026.802-1.247.95-.22.15-1.413.804-1.413 1.169 0 .364 1.154 1.317 1.518 1.554.364.236 1.355.755 1.776.834.422.079 1.08-.4 1.464-1.115.384-.716.039-1.422-.195-1.977-.235-.555.163-.863.355-1.066l2.02-2.149c.341-.362.68-.546.68-1.243 0-.697-2.695-3.96-2.695-3.96s-2.274.436-2.58.436c-.307 0-.972-.256-1.585-.461-.613-.205-1.022-.206-1.022-.206z") }

private val DuckDuckGoIcon: ImageVector by lazy { simpleIcon("DuckDuckGo", "M12 0C5.37 0 0 5.37 0 12s5.37 12 12 12 12-5.37 12-12S18.63 0 12 0zm0 .984C18.083.984 23.016 5.916 23.016 12S18.084 23.016 12 23.016.984 18.084.984 12C.984 5.917 5.916.984 12 .984zm0 .938C6.434 1.922 1.922 6.434 1.922 12c0 4.437 2.867 8.205 6.85 9.55-.237-.82-.776-2.753-1.6-6.052-1.184-4.741-2.064-8.606 2.379-9.813.047-.011.064-.064.03-.093-.514-.467-1.382-.548-2.233-.38a.06.06 0 0 1-.07-.058c0-.011 0-.023.011-.035.205-.286.572-.507.822-.64a1.843 1.843 0 0 0-.607-.335c-.059-.022-.059-.12-.006-.144.006-.006.012-.012.024-.012 1.749-.233 3.586.292 4.49 1.448.011.011.023.017.035.023 2.968.635 3.509 4.837 3.328 5.998a9.607 9.607 0 0 0 2.346-.576c.746-.286 1.008-.222 1.101-.053.1.193-.018.513-.28.81-.496.567-1.393 1.01-2.974 1.137-.546.044-1.029.024-1.445.006-.789-.035-1.339-.059-1.633.39-.192.298-.041.998 1.487 1.22 1.09.157 2.078.047 2.798-.034.643-.07 1.073-.118 1.172.069.21.402-.996 1.207-3.066 1.224-.158 0-.315-.006-.467-.011-1.283-.065-2.227-.414-2.816-.735a.094.094 0 0 1-.035-.017c-.105-.059-.31.045-.188.267.07.134.444.478 1.004.776-.058.466.087 1.184.338 2l.088-.016c.041-.009.087-.019.134-.025.507-.082.775.012.926.175.717-.536 1.913-1.294 2.03-1.154.583.694.66 2.332.53 2.99-.004.012-.017.024-.04.035-.274.117-1.783-.296-1.783-.511-.059-1.075-.26-1.173-.493-1.225h-.156c.006.006.012.018.018.03l.052.12c.093.257.24 1.063.13 1.26-.112.199-.835.297-1.284.303-.443.006-.543-.158-.637-.408-.07-.204-.103-.675-.103-.95a.857.857 0 0 1 .012-.216c-.134.058-.333.193-.397.281-.017.262-.017.682.123 1.149.07.221-1.518 1.164-1.74.99-.227-.181-.634-1.952-.459-2.67-.187.017-.338.075-.42.191-.367.508.093 2.933.582 3.248.257.169 1.54-.553 2.176-1.095.105.145.305.158.553.158.326-.012.782-.06 1.103-.158.192.45.423.972.613 1.388 4.47-1.032 7.803-5.037 7.803-9.82 0-5.566-4.512-10.078-10.078-10.078zm1.791 5.646c-.42 0-.678.146-.795.332-.023.047.047.094.094.07.14-.075.357-.161.701-.156.328.006.516.09.67.159l.023.01c.041.017.088-.03.059-.065-.134-.18-.332-.35-.752-.35zm-5.078.198a1.24 1.24 0 0 0-.522.082c-.454.169-.67.526-.67.76 0 .051.112.057.141.011.081-.123.21-.31.617-.478.408-.17.73-.146.951-.094.047.012.083-.041.041-.07a.989.989 0 0 0-.558-.211zm5.434 1.423a.651.651 0 0 0-.655.647.652.652 0 0 0 1.307 0 .646.646 0 0 0-.652-.647zm.283.262h.008a.17.17 0 0 1 .17.17c0 .093-.077.17-.17.17a.17.17 0 0 1-.17-.17c0-.09.072-.165.162-.17zm-5.358.076a.752.752 0 0 0-.758.758c0 .42.338.758.758.758s.758-.337.758-.758a.756.756 0 0 0-.758-.758zm.328.303h.01c.112 0 .2.089.2.2 0 .11-.088.197-.2.197a.195.195 0 0 1-.197-.198c0-.107.082-.194.187-.199z") }

private fun simpleIcon(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()

internal val SelectionActionIcon.label: Int get() = when (this) {
    SelectionActionIcon.RANGE -> R.string.selection_extend
    SelectionActionIcon.NOTE -> R.string.annotation_note
    SelectionActionIcon.BOOK -> R.string.annotation_look_up
    SelectionActionIcon.COMPANION -> R.string.companion_action
    SelectionActionIcon.SEARCH -> R.string.reader_search
    SelectionActionIcon.DELETE -> R.string.annotation_delete
    SelectionActionIcon.TRANSLATE -> R.string.translation_action
    SelectionActionIcon.READ_ALOUD -> R.string.read_aloud_from_here
    SelectionActionIcon.SHARE -> R.string.annotation_share
    SelectionActionIcon.COPY -> R.string.selection_copy
    SelectionActionIcon.QUOTE -> R.string.selection_citation
    SelectionActionIcon.OPEN_WITH -> R.string.selection_open_with
    SelectionActionIcon.GLOBE -> R.string.selection_web_search
    SelectionActionIcon.STAR -> R.string.selection_icon_star
    SelectionActionIcon.BOOKMARK -> R.string.reader_bookmarks
    SelectionActionIcon.HEART -> R.string.selection_icon_heart
    SelectionActionIcon.CHECK -> R.string.selection_icon_check
    SelectionActionIcon.BRAVE -> R.string.selection_icon_brave
    SelectionActionIcon.DUCKDUCKGO -> R.string.selection_icon_duckduckgo
}
