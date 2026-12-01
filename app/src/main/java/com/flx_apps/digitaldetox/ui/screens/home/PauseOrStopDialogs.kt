package com.flx_apps.digitaldetox.ui.screens.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.time.Duration.Companion.milliseconds
import com.flx_apps.digitaldetox.util.toHrMinString
import com.flx_apps.digitaldetox.R
import com.flx_apps.digitaldetox.ui.screens.feature.commitment_password.VerifyPassphraseDialog
import com.flx_apps.digitaldetox.ui.widgets.NumberPickerDialog
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay

/**
 * The dialogs between the home screen's stop button and an actual stop: first the offer to pause
 * instead, then two warnings that each have to be waited out.
 */
@Composable
internal fun PauseOrStopDialogs(homeViewModel: HomeViewModel = viewModel()) {
    val showPauseOrStopDialog by homeViewModel.showPauseOrStopDialog.collectAsState()
    val pausesToday by homeViewModel.pausesToday.collectAsState()
    val pauseAwaitingPassphrase by homeViewModel.pauseAwaitingPassphrase.collectAsState()
    val showStopWarning1 by homeViewModel.showStopWarning1.collectAsState()
    val showStopWarning2 by homeViewModel.showStopWarning2.collectAsState()

    if (showPauseOrStopDialog) {
        PauseOrStopDialog(
            pausesToday = pausesToday,
            onDismiss = { homeViewModel.setShowPauseOrStopDialog(false) },
            onPause = { durationMillis ->
                homeViewModel.pauseDetoxDroid(durationMillis)
                homeViewModel.setShowPauseOrStopDialog(false)
            },
            onStopClicked = { homeViewModel.requestStop() }
        )
    }

    if (pauseAwaitingPassphrase != null) {
        VerifyPassphraseDialog(
            title = stringResource(R.string.home_pauseOrStop_passphrase_title),
            description = stringResource(R.string.home_pauseOrStop_passphrase_description),
            onVerified = { homeViewModel.onPausePassphraseVerified() },
            onDismiss = { homeViewModel.cancelPauseAwaitingPassphrase() }
        )
    }

    if (showStopWarning1) {
        StopWarningDialog1(
            onDismiss = { homeViewModel.setShowStopWarning1(false) },
            onConfirm = {
                homeViewModel.setShowStopWarning1(false)
                homeViewModel.setShowStopWarning2(true)
            }
        )
    }

    if (showStopWarning2) {
        StopWarningDialog2(
            onDismiss = { homeViewModel.setShowStopWarning2(false) },
            onConfirm = { homeViewModel.confirmStop() }
        )
    }
}

@Composable
fun PauseOrStopDialog(
    pausesToday: PausesToday?,
    onDismiss: () -> Unit,
    onPause: (Long) -> Unit,
    onStopClicked: () -> Unit
) {
    val context = LocalContext.current
    val customKey = stringResource(R.string.home_pauseOrStop_option_custom)
    val pauseOptions = remember {
        mapOf(
            context.getString(R.string.home_pauseOrStop_option_5_min) to TimeUnit.MINUTES.toMillis(5),
            context.getString(R.string.home_pauseOrStop_option_10_min) to TimeUnit.MINUTES.toMillis(10),
            context.getString(R.string.home_pauseOrStop_option_15_min) to TimeUnit.MINUTES.toMillis(15),
            context.getString(R.string.home_pauseOrStop_option_30_min) to TimeUnit.MINUTES.toMillis(30),
            customKey to -1L
        )
    }

    var selectedOption by remember { mutableStateOf(pauseOptions.keys.first()) }
    var showCustomTimePicker by remember { mutableStateOf(false) }

    if (showCustomTimePicker) {
        NumberPickerDialog(
            titleText = stringResource(id = R.string.feature_pause_duration),
            initialValue = 5,
            range = 1..120,
            label = { context.getString(R.string.duration_minutes, it) },
            onValueSelected = { minutes ->
                onPause(TimeUnit.MINUTES.toMillis(minutes.toLong()))
                showCustomTimePicker = false
            },
            onDismissRequest = { showCustomTimePicker = false }
        )
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(28.dp)) {
            Column(
                modifier = Modifier.padding(24.dp)
            ) {
                Text(
                    text = stringResource(id = R.string.home_pauseOrStop_title),
                    style = MaterialTheme.typography.headlineSmall
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = stringResource(id = R.string.home_pauseOrStop_subtitle),
                    style = MaterialTheme.typography.bodyMedium
                )
                if (pausesToday != null && pausesToday.count > 0) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(
                            R.string.home_pauseOrStop_nudge,
                            pausesToday.count + 1,
                            pausesToday.totalMs.milliseconds.toHrMinString(context)
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Spacer(Modifier.height(16.dp))

                pauseOptions.forEach { (text, _) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = (text == selectedOption),
                                onClick = { selectedOption = text }
                            )
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = (text == selectedOption),
                            onClick = { selectedOption = text }
                        )
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 16.dp)
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Button(
                        onClick = {
                            if (selectedOption == customKey) {
                                showCustomTimePicker = true
                            } else {
                                onPause(pauseOptions[selectedOption]!!)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.home_pauseOrStop_pause_button))
                    }
                    TextButton(onClick = onStopClicked) {
                        Text(stringResource(R.string.home_pauseOrStop_stop_link))
                    }
                }
            }
        }
    }
}

@Composable
fun StopWarningDialog1(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    var buttonEnabled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(30000)
        buttonEnabled = true
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(id = R.string.home_stop_warning_1_title)) },
        text = { Text(stringResource(id = R.string.home_stop_warning_1_message)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = buttonEnabled
            ) {
                Text(stringResource(id = R.string.home_stop_warning_continue))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(id = R.string.action_cancel))
            }
        }
    )
}

@Composable
fun StopWarningDialog2(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    var buttonEnabled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(30000)
        buttonEnabled = true
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(id = R.string.home_stop_warning_2_title)) },
        text = { Text(stringResource(id = R.string.home_stop_warning_2_message)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = buttonEnabled
            ) {
                Text(stringResource(id = R.string.home_stop_warning_stop_anyway))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(id = R.string.action_cancel))
            }
        }
    )
}
