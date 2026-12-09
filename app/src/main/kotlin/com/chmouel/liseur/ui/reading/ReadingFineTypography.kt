package com.chmouel.liseur.ui.reading

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.intl.Locale
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.ReaderFontWeight
import com.chmouel.liseur.data.settings.ReaderTextAlign
import com.chmouel.liseur.data.settings.ReadingCss
import java.text.NumberFormat

/**
 * The six fine typography settings, gathered so the reader has one thing
 * to hand to a sheet or a settings screen rather than six.
 *
 * They are declared here beside the control that calls them, and not in
 * `ReaderScreen.kt` where the reader's other action bundles live, so
 * that the settings screen can use the same control without depending on
 * a type belonging to the reader.
 */
data class FineTypographyActions(
    val onTextAlignChanged: (ReaderTextAlign) -> Unit,
    val onHyphensChanged: (Boolean?) -> Unit,
    val onFontWeightChanged: (ReaderFontWeight) -> Unit,
    val onLetterSpacingChanged: (Double?) -> Unit,
    val onWordSpacingChanged: (Double?) -> Unit,
    val onParagraphSpacingChanged: (Double?) -> Unit,
)

/**
 * Why hyphenation and letter and word spacing do not apply here, said
 * once for the three of them rather than under each.
 */
@Composable
internal fun latinNote(css: ReadingCss, enabled: Boolean): String? = when {
    !enabled -> null
    css == ReadingCss.Rtl -> stringResource(R.string.reader_typography_latin_not_in_rtl)
    css == ReadingCss.Cjk -> stringResource(R.string.reader_typography_latin_not_in_cjk)
    css == ReadingCss.Unknown -> stringResource(R.string.reader_typography_latin_only)
    else -> null
}

internal fun ReaderFontWeight.labelRes(): Int = when (this) {
    ReaderFontWeight.DEFAULT -> R.string.reader_font_weight_default
    ReaderFontWeight.LIGHT -> R.string.reader_font_weight_light
    ReaderFontWeight.NORMAL -> R.string.reader_font_weight_normal
    ReaderFontWeight.BOLD -> R.string.reader_font_weight_bold
}

/**
 * What a spacing reads as.
 *
 * A `Double` cannot hold most of these increments exactly, so the
 * promise that the slider lands on round numbers is kept here, by
 * formatting, rather than by arithmetic — and through [NumberFormat], so
 * a reader whose locale writes `0,15` sees that.
 *
 * The formatter is remembered against the composition's locale rather
 * than held in a static, because a static one is fixed to whichever
 * locale was current when the class loaded and would go on writing
 * `0.15` after the reader switches languages. [NumberFormat] is also
 * not thread-safe, and one per composition is not shared.
 */
@Composable
internal fun spacingLabel(value: Double?): String {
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
        else -> stringResource(R.string.reader_spacing_value, format.format(value))
    }
}
