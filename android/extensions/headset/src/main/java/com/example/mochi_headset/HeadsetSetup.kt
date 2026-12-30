package com.example.mochi_headset

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.mochi_ui.ExtensionCard

@Composable
internal fun HeadsetSetup(
    state: HeadsetSetupState,
    testState: GestureTestState,
    onAction: (SetupAction) -> Unit,
    onCancelTest: () -> Unit,
    onClose: () -> Unit,
) {
    var help by rememberSaveable { mutableStateOf(false) }
    val testing = testState != GestureTestState.IDLE
    BackHandler(enabled = testing, onBack = onCancelTest)
    val primary = when (testState) {
        GestureTestState.WAITING -> R.string.cancel_test
        GestureTestState.RECEIVED -> R.string.start_using
        GestureTestState.TIMED_OUT -> R.string.retry_test
        GestureTestState.IDLE -> when (state.next) {
            SetupAction.CONNECT -> R.string.connect_action
            SetupAction.ASSISTANT -> R.string.choose
            SetupAction.MICROPHONE -> R.string.microphone_action
            SetupAction.LOCKSCREEN -> R.string.lockscreen_action
            SetupAction.TEST -> R.string.test_action
        }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxSize().padding(horizontal = 20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { if (testing) onCancelTest() else onClose() },
                        modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.back)) }
                    Text(stringResource(R.string.headset_title), Modifier.padding(start = 8.dp).semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    if (testing) {
                        ExtensionCard {
                            Text(stringResource(when (testState) {
                                GestureTestState.WAITING -> R.string.test_waiting
                                GestureTestState.RECEIVED -> R.string.success
                                else -> R.string.test_timeout
                            }), style = MaterialTheme.typography.titleLarge)
                            Text(stringResource(when (testState) {
                                GestureTestState.RECEIVED -> R.string.test_done_hint
                                GestureTestState.TIMED_OUT -> R.string.test_retry_hint
                                else -> R.string.test_hint
                            }))
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                when {
                                    state.missing > 0 -> pluralStringResource(R.plurals.setup_remaining, state.missing, state.missing)
                                    state.lockscreen == PermissionState.UNKNOWN -> stringResource(R.string.lockscreen_unverified)
                                    else -> stringResource(R.string.setup_ready)
                                },
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            if (state.missing == 0) Text(stringResource(R.string.ready_hint),
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        ExtensionCard {
                            SetupRow(R.string.headset, state.deviceName ?: stringResource(R.string.disconnected),
                                state.deviceName != null, { onAction(SetupAction.CONNECT) })
                            HorizontalDivider()
                            SetupRow(R.string.assistant, stringResource(if (state.selected) R.string.assistant_selected else R.string.assistant_unset),
                                state.selected, { onAction(SetupAction.ASSISTANT) })
                            HorizontalDivider()
                            SetupRow(R.string.microphone_permission,
                                stringResource(if (state.microphone) R.string.host_microphone_granted else R.string.host_microphone_denied),
                                state.microphone, { onAction(SetupAction.MICROPHONE) })
                            if (state.lockscreen != PermissionState.NOT_REQUIRED) {
                                HorizontalDivider()
                                SetupRow(R.string.lockscreen_permission, stringResource(when (state.lockscreen) {
                                    PermissionState.GRANTED -> R.string.granted
                                    PermissionState.DENIED -> R.string.denied
                                    else -> R.string.permission_unknown
                                }), state.lockscreen == PermissionState.GRANTED, { onAction(SetupAction.LOCKSCREEN) })
                            }
                        }
                    }
                    TextButton(onClick = { help = !help }) {
                        Text(stringResource(if (help) R.string.hide_help else R.string.help))
                    }
                    if (help) {
                        Text(stringResource(R.string.setup_help))
                        if (state.lockscreen == PermissionState.UNKNOWN) Text(stringResource(R.string.permission_unknown_hint))
                        Text(stringResource(R.string.assistant_scope))
                    }
                }
                Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!testing && state.next == SetupAction.ASSISTANT) Text(stringResource(R.string.assistant_scope))
                    if (testState == GestureTestState.WAITING) Text(stringResource(R.string.privacy),
                        style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = {
                        when (testState) {
                            GestureTestState.WAITING -> onCancelTest()
                            GestureTestState.RECEIVED -> onClose()
                            else -> onAction(state.next)
                        }
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(20.dp)) {
                        Text(stringResource(primary))
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupRow(title: Int, status: String, complete: Boolean, onClick: () -> Unit) {
    val color = if (complete) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick)
        .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Canvas(Modifier.size(20.dp)) {
            if (complete) {
                drawLine(color, Offset(size.width * 0.15f, size.height * 0.5f),
                    Offset(size.width * 0.4f, size.height * 0.75f), 2.dp.toPx(), StrokeCap.Round)
                drawLine(color, Offset(size.width * 0.4f, size.height * 0.75f),
                    Offset(size.width * 0.85f, size.height * 0.25f), 2.dp.toPx(), StrokeCap.Round)
            } else {
                drawCircle(color, radius = 3.dp.toPx())
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(status, style = MaterialTheme.typography.bodyMedium, color = color)
        }
        Canvas(Modifier.size(16.dp)) {
            drawLine(color, Offset(size.width * 0.35f, size.height * 0.2f),
                Offset(size.width * 0.65f, size.height * 0.5f), 1.5.dp.toPx(), StrokeCap.Round)
            drawLine(color, Offset(size.width * 0.65f, size.height * 0.5f),
                Offset(size.width * 0.35f, size.height * 0.8f), 1.5.dp.toPx(), StrokeCap.Round)
        }
    }
}
