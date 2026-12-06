package com.geochitra

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.geochitra.navigation.AppNavigation
import com.geochitra.ui.theme.GeoChitraTheme

class MainActivity : ComponentActivity() {

    private val hasRequiredPermissions = mutableStateOf(false)
    private val showRationaleDialog = mutableStateOf(false)
    private val showSettingsDialog = mutableStateOf(false)

    private val requiredPermissions = arrayOf(
        Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION
    )

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.values.all { it }
        hasRequiredPermissions.value = allGranted

        if (!allGranted) {
            // Determine if we should show a rationale or redirect to settings
            val shouldShowRationale = requiredPermissions.any { permission ->
                ActivityCompat.shouldShowRequestPermissionRationale(this, permission)
            }

            if (shouldShowRationale) {
                // First Denial: Show rationale dialog and prompt to try again
                showRationaleDialog.value = true
                showSettingsDialog.value = false
            } else {
                // Second Denial is Permanent Denial ("Don't ask again"): Prompt to open settings
                showRationaleDialog.value = false
                showSettingsDialog.value = true
            }
        } else {
            showRationaleDialog.value = false
            showSettingsDialog.value = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.apply {
            hide(WindowInsetsCompat.Type.systemBars()) // Hides both status and navigation bars
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        if (hasAllPermissions()) {
            hasRequiredPermissions.value = true
        } else {
            // Launch permission prompt ONCE on app launch
            permissionLauncher.launch(requiredPermissions)
        }

        setContent {
            GeoChitraTheme {
                AppNavigation(
                    hasPermission = hasRequiredPermissions.value
                )

                // Rationale Dialog shown after 1st denial
                if (showRationaleDialog.value) {
                    AlertDialog(
                        onDismissRequest = { },
                        title = { Text("Permissions Required") },
                        text = {
                            Text("GeoChitra requires Camera and Location permissions to function properly. Please grant permissions to continue.")
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                showRationaleDialog.value = false
                                permissionLauncher.launch(requiredPermissions)
                            }) {
                                Text("Try Again")
                            }
                        })
                }

                // Settings Dialog shown after 2nd denial
                if (showSettingsDialog.value) {
                    AlertDialog(
                        onDismissRequest = { },
                        title = { Text("Permission Denied") },
                        text = {
                            Text("Permissions were denied. Please allow Camera and Location permissions in App Settings to proceed.")
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                openAppSettings()
                            }) {
                                Text("Open Settings")
                            }
                        })
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (hasAllPermissions()) {
            hasRequiredPermissions.value = true
            showRationaleDialog.value = false
            showSettingsDialog.value = false
        }
    }

    private fun hasAllPermissions(): Boolean {
        return requiredPermissions.all { permission ->
            ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)
        )
        startActivity(intent)
    }
}