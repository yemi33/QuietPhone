package com.quietphone.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AnalyticsConsentUi(source: TelemetryEvent.ConsentSource, onSetupDismiss: (() -> Unit)? = null) {
    val available = BuildConfig.QP_ANALYTICS
    val granted by ProcessTelemetry.consentGranted.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var showDisclosure by remember { mutableStateOf(onSetupDismiss != null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<TelemetryConsent?>(null) }
    val choose: (TelemetryConsent) -> Unit = { consent ->
        if (available && !busy) {
            busy = true
            failed = null
            scope.launch {
                val saved = withContext(Dispatchers.IO) { ProcessTelemetry.setConsent(consent, source) }
                busy = false
                if (saved) {
                    showDisclosure = false
                    onSetupDismiss?.invoke()
                } else {
                    failed = consent
                }
            }
        }
    }
    if (onSetupDismiss == null) {
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp)
                    .toggleable(granted, enabled = available && !busy, role = Role.Switch) { on ->
                        if (on) {
                            failed = null
                            showDisclosure = true
                        } else {
                            choose(TelemetryConsent.DENIED)
                        }
                    }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.analytics_title), fontSize = 19.sp, lineHeight = 25.sp)
                    Text(
                        stringResource(when {
                            !available -> R.string.analytics_unavailable
                            granted -> R.string.analytics_on
                            else -> R.string.analytics_off
                        }),
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = granted, onCheckedChange = null, enabled = available && !busy)
            }
            if (failed == TelemetryConsent.DENIED && !showDisclosure) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    ConsentError(R.string.analytics_denial_failed)
                    ConsentButton(R.string.analytics_retry, !busy) { choose(TelemetryConsent.DENIED) }
                }
            }
        }
    }
    if (available && showDisclosure) {
        AlertDialog(
            onDismissRequest = { choose(TelemetryConsent.DENIED) },
            title = { Text(stringResource(R.string.analytics_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.analytics_disclosure_data), fontSize = 17.sp, lineHeight = 24.sp)
                    Text(stringResource(R.string.analytics_disclosure_choice), fontSize = 17.sp, lineHeight = 24.sp)
                    when (failed) {
                        TelemetryConsent.GRANTED -> ConsentError(R.string.analytics_grant_failed)
                        TelemetryConsent.DENIED -> ConsentError(R.string.analytics_denial_failed)
                        else -> Unit
                    }
                }
            },
            confirmButton = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ConsentButton(R.string.analytics_decline, !busy) { choose(TelemetryConsent.DENIED) }
                    ConsentButton(R.string.analytics_accept, !busy) { choose(TelemetryConsent.GRANTED) }
                }
            },
        )
    }
}

@Composable
private fun ConsentButton(label: Int, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = enabled) {
        Text(stringResource(label), fontSize = 17.sp)
    }
}

@Composable
private fun ConsentError(message: Int) {
    Text(stringResource(message), color = MaterialTheme.colorScheme.error, fontSize = 16.sp)
}
