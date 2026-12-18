package com.chmouel.liseur.tts

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.LiseurModalBottomSheet
import com.chmouel.liseur.ui.Segment
import com.chmouel.liseur.ui.SegmentedChoiceRow
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.windowWidth

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudiobookSpeedSheet(
    speed: Float,
    onSpeedChange: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val title = stringResource(R.string.audiobook_speed)
    val value = stringResource(R.string.read_aloud_speed_value, ReadAloudSpeed.number(speed, locale))
    LiseurModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        Column(
            modifier = Modifier.align(Alignment.CenterHorizontally)
                .widthIn(max = contentWidthCap(windowWidth()))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                value,
                style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FilledTonalIconButton(
                    onClick = { onSpeedChange(ReadAloudSpeed.adjust(speed, -1)) },
                    enabled = speed > ReadAloudSpeed.MIN,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(Icons.Filled.Remove, stringResource(R.string.audiobook_speed_decrease))
                }
                Slider(
                    state = remember {
                        SliderState(speed, ReadAloudSpeed.SLIDER_STEPS, ReadAloudSpeed.MIN..ReadAloudSpeed.MAX)
                    }.also { it.value = speed },
                    onValueChange = { onSpeedChange(ReadAloudSpeed.of(it)) },
                    colors = SliderDefaults.colors(
                        activeTickColor = Color.Transparent,
                        inactiveTickColor = Color.Transparent,
                    ),
                    modifier = Modifier.weight(1f).semantics {
                        contentDescription = title
                        stateDescription = value
                    },
                )
                FilledTonalIconButton(
                    onClick = { onSpeedChange(ReadAloudSpeed.adjust(speed, 1)) },
                    enabled = speed < ReadAloudSpeed.MAX,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(Icons.Filled.Add, stringResource(R.string.audiobook_speed_increase))
                }
            }
            val presets = ReadAloudSpeed.AUDIOBOOK_PRESETS
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Keep all five in view until the longest label needs more room.
                val segmentWidth = with(LocalDensity.current) { (32.sp.toDp() + 8.dp).coerceAtLeast(48.dp) }
                SegmentedChoiceRow(
                    Modifier.horizontalScroll(rememberScrollState()).width(maxOf(maxWidth, segmentWidth * presets.size)),
                ) {
                    presets.forEachIndexed { index, preset ->
                        Segment(
                            index = index,
                            count = presets.size,
                            selected = speed == preset,
                            onClick = { onSpeedChange(preset) },
                            contentPadding = PaddingValues(vertical = 8.dp),
                            icon = {},
                        ) {
                            Text(ReadAloudSpeed.number(preset, locale, preset = true), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
