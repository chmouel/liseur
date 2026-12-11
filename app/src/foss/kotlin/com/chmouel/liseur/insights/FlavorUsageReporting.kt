package com.chmouel.liseur.insights

import android.content.Context
import com.chmouel.liseur.BuildConfig

fun createUsageReporting(context: Context): UsageReporting = PostHogUsageReporting(
    context = context,
    token = BuildConfig.REPORTING_PROJECT_TOKEN,
    defaultEnabled = false,
    requireFossConsent = true,
)
