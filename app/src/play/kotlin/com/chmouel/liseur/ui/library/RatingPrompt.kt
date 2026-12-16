package com.chmouel.liseur.ui.library

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.db.SupportReading
import com.chmouel.liseur.reader.ReaderPresence
import com.chmouel.liseur.ui.LiseurModalBottomSheet
import com.chmouel.liseur.ui.launch.LaunchRequests
import com.chmouel.liseur.ui.theme.homePalette
import java.io.IOException
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val PLAY_STORE = "com.android.vending"
private val Context.ratingStore by preferencesDataStore(name = "rating_prompt")
private val asked = booleanPreferencesKey("asked")

// Reserve the one prompt before showing it, even if the app closes without an answer.
internal suspend fun DataStore<Preferences>.claimRatingPrompt(): Boolean {
    var first = false
    edit {
        first = it[asked] != true
        it[asked] = true
    }
    return first
}

internal fun ratingMilestoneHours(reading: List<SupportReading>, time: LocalTime, sessionWindow: LongRange): Int? {
    if (time.hour < 18 || reading.none { it.lastReadAt in sessionWindow }) return null
    return TimeUnit.MILLISECONDS.toHours(reading.sumOf { it.durationMs }).toInt().takeIf { it >= 5 }
}

private fun Context.installedByPlay(): Boolean = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        packageManager.getInstallSourceInfo(packageName).installingPackageName
    } else {
        @Suppress("DEPRECATION")
        packageManager.getInstallerPackageName(packageName)
    }
}.getOrNull() == PLAY_STORE

internal fun ratingAction(context: Context): () -> Unit = {
    val app = context.applicationContext
    app.container.applicationScope.launch {
        try {
            app.ratingStore.claimRatingPrompt()
        } catch (_: IOException) {
            // The store listing is still available if the preference cannot be saved.
        }
    }
    openListing(context)
}

private fun openListing(context: Context) {
    val market = Intent(Intent.ACTION_VIEW, "market://details?id=com.chmouel.liseur".toUri())
        .setPackage(PLAY_STORE)
    runCatching { context.startActivity(market) }.onFailure {
        val listing = "https://play.google.com/store/apps/details?id=com.chmouel.liseur"
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, listing.toUri())) }
    }
}

@Composable
internal fun RatingPrompt() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current
    var milestone by rememberSaveable { mutableStateOf<Int?>(null) }

    LaunchedEffect(lifecycle) {
        var seen = LaunchRequests.shared.readerStarts
        var lastResume = System.currentTimeMillis()
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val sessionWindow = lastResume..System.currentTimeMillis()
            lastResume = sessionWindow.last
            val starts = LaunchRequests.shared.readerStarts
            if (starts == seen) return@repeatOnLifecycle
            seen = starts
            // Let the reader finish saving the session and the library settle.
            delay(2_000)
            val container = context.container
            val voice = container.readAloud.session.value
            if (!view.hasWindowFocus() || ReaderPresence.isOpen || voice?.playing == true || voice?.preparing == true) {
                return@repeatOnLifecycle
            }
            try {
                if (context.ratingStore.data.first()[asked] == true || !context.installedByPlay()) return@repeatOnLifecycle
                val reading = container.database.readingSessionDao().observeSupportReading().first()
                val hours = ratingMilestoneHours(reading, LocalTime.now(), sessionWindow) ?: return@repeatOnLifecycle
                if (context.ratingStore.claimRatingPrompt()) milestone = hours
            } catch (_: IOException) {
                // Skip the prompt if we cannot remember showing it.
            }
        }
    }

    val hours = milestone ?: return
    RatingSheet(
        hours = hours,
        onDismiss = { milestone = null },
        onReview = {
            milestone = null
            openListing(context)
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RatingSheet(hours: Int, onDismiss: () -> Unit, onReview: () -> Unit) {
    val palette = homePalette()
    val colors = MaterialTheme.colorScheme
    val accent = palette?.reading?.content ?: colors.primary
    LiseurModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    if (palette == null) return@drawBehind
                    // Extend behind the sheet handle, clipped by the rounded surface.
                    val wave = Path().apply {
                        moveTo(size.width, -48.dp.toPx())
                        lineTo(size.width - 168.dp.toPx(), -48.dp.toPx())
                        relativeCubicTo(
                            80.dp.toPx(), 20.dp.toPx(),
                            64.dp.toPx(), 80.dp.toPx(),
                            168.dp.toPx(), 88.dp.toPx(),
                        )
                        close()
                    }
                    drawPath(wave, accent.copy(alpha = 0.06f))
                    wave.translate(Offset(48.dp.toPx(), -4.dp.toPx()))
                    drawPath(wave, accent.copy(alpha = 0.08f))
                }
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(64.dp).background(
                        palette?.pill ?: colors.primaryContainer,
                        RoundedCornerShape(18.dp),
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_brand_emblem_transparent),
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.padding(top = 4.dp, end = 4.dp).size(44.dp),
                    )
                    Icon(
                        Icons.Filled.Star,
                        contentDescription = null,
                        tint = palette?.onAccent ?: colors.onPrimary,
                        modifier = Modifier.align(Alignment.TopEnd).padding(5.dp)
                            .background(palette?.accent ?: colors.primary, CircleShape).padding(3.dp).size(14.dp),
                    )
                }
                Column(Modifier.padding(start = 14.dp)) {
                    Text(
                        pluralStringResource(R.plurals.rating_milestone, hours, hours),
                        style = MaterialTheme.typography.titleLarge,
                        fontSize = 22.sp,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        stringResource(R.string.rating_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = accent,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
            Text(
                stringResource(R.string.rating_message),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(vertical = 16.dp),
            )
            Button(
                onClick = onReview,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette?.accent ?: colors.primary,
                    contentColor = palette?.onAccent ?: colors.onPrimary,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    painterResource(R.drawable.ic_google_play),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.padding(end = 10.dp).size(22.dp),
                )
                Text(
                    stringResource(R.string.rating_review),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
            }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                Text(stringResource(R.string.rating_decline), color = accent)
            }
        }
    }
}
