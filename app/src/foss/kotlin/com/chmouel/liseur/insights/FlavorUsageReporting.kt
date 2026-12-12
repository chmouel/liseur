package com.chmouel.liseur.insights

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private object DisabledReporting : UsageReporting {
    override val enabled: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

    override suspend fun setEnabled(enabled: Boolean) = Unit

    override fun capture(event: UsageEvent, properties: Map<String, String>) = Unit
}

fun createUsageReporting(context: Context): UsageReporting = DisabledReporting
