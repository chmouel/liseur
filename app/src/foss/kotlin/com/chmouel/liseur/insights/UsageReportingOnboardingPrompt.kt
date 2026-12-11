package com.chmouel.liseur.insights

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.settings.RowDivider
import com.chmouel.liseur.ui.settings.SwitchRow
import kotlinx.coroutines.launch

@Composable
internal fun UsageReportingOnboardingPrompt(
    enabled: Boolean,
    onEnabledChange: suspend (Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RowDivider()
        SwitchRow(
            title = stringResource(R.string.reporting_title),
            subtitle = stringResource(R.string.reporting_onboarding_detail),
            checked = enabled,
            enabled = !saving,
            onCheckedChange = { choice ->
                saving = true
                scope.launch {
                    try {
                        onEnabledChange(choice)
                        failed = false
                    } catch (_: java.io.IOException) {
                        failed = true
                    } finally {
                        saving = false
                    }
                }
            },
        )
        if (failed) {
            Text(
                text = stringResource(R.string.reporting_save_failed),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        TextButton(onClick = { uri.openUri("https://chmouel.github.io/liseur/PRIVACY.html") }) {
            Text(stringResource(R.string.reporting_privacy))
        }
    }
}
