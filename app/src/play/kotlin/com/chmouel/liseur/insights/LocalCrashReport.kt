package com.chmouel.liseur.insights

import android.content.Context
import androidx.compose.runtime.Composable

internal fun Context.hasPendingCrashReport() = false

internal fun installLocalCrashHandler(context: Context) = Unit

@Composable
internal fun LocalCrashPrompt() = Unit
