package com.geochitra.camera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MicrophonePermission internal constructor(
    private val isGranted: () -> Boolean,
    private val launchRequest: () -> Unit,
    private val proceed: () -> Unit
) {

    fun requestOrProceed() {
        if (isGranted()) proceed() else launchRequest()
    }
}

private enum class MicrophoneDialog { NONE, RATIONALE, SETTINGS }

@Composable
fun rememberMicrophonePermission(onProceed: () -> Unit): MicrophonePermission {
    val context = LocalContext.current
    val latestProceed by rememberUpdatedState(onProceed)
    var dialog by remember { mutableStateOf(MicrophoneDialog.NONE) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            latestProceed()
        } else {
            val activity = context.findActivity()
            val canAskAgain =
                activity != null && ActivityCompat.shouldShowRequestPermissionRationale(
                    activity, Manifest.permission.RECORD_AUDIO
                )

            dialog = if (canAskAgain) MicrophoneDialog.RATIONALE else MicrophoneDialog.SETTINGS
        }
    }

    when (dialog) {
        MicrophoneDialog.NONE -> Unit

        MicrophoneDialog.RATIONALE -> AlertDialog(onDismissRequest = {
            dialog = MicrophoneDialog.NONE
        }, title = { Text("Microphone Permission") }, text = {
            Text("This app needs the Microphone permission to record sound with videos. Allow it to continue.")
        }, confirmButton = {
            TextButton(onClick = {
                dialog = MicrophoneDialog.NONE
                launcher.launch(Manifest.permission.RECORD_AUDIO)
            }) {
                Text("Try Again")
            }
        }, dismissButton = {
            TextButton(onClick = {
                dialog = MicrophoneDialog.NONE
                latestProceed()
            }) {
                Text("Record Without Sound")
            }
        })

        MicrophoneDialog.SETTINGS -> AlertDialog(onDismissRequest = {
            dialog = MicrophoneDialog.NONE
        }, title = { Text("Permission Denied") }, text = {
            Text("Microphone permission was denied. Please allow it in App Settings to record sound.")
        }, confirmButton = {
            TextButton(onClick = {
                dialog = MicrophoneDialog.NONE
                context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)
                    )
                )
            }) {
                Text("Open Settings")
            }
        }, dismissButton = {
            TextButton(onClick = {
                dialog = MicrophoneDialog.NONE
                latestProceed()
            }) {
                Text("Record Without Sound")
            }
        })
    }

    return remember {
        MicrophonePermission(
            isGranted = {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        },
            launchRequest = { launcher.launch(Manifest.permission.RECORD_AUDIO) },
            proceed = { latestProceed() })
    }
}
