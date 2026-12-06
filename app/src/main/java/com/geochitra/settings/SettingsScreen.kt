package com.geochitra.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.geochitra.R
import com.geochitra.camera.CameraPreferences
import com.geochitra.camera.PhotoQuality

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { CameraPreferences(context.applicationContext) }

    var recordAudio by remember { mutableStateOf(settings.recordAudio) }
    var photoQuality by remember { mutableStateOf(settings.photoQuality) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.ic_arrow_back),
                            contentDescription = "Back"
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            SectionHeader("Video")

            SwitchSetting(
                title = "Record audio",
                description = "Turn this off to record videos without sound.",
                checked = recordAudio,
                onCheckedChange = {
                    recordAudio = it
                    settings.recordAudio = it
                }
            )

            HorizontalDivider()

            SectionHeader("Photo Quality")

            Column(modifier = Modifier.selectableGroup()) {
                PhotoQuality.entries.forEach { option ->
                    RadioSetting(
                        title = option.title(),
                        description = option.description(),
                        selected = option == photoQuality,
                        onSelect = {
                            photoQuality = option
                            settings.photoQuality = option
                        }
                    )
                }
            }

            HorizontalDivider()

            SectionHeader("About")

            InfoSetting(
                title = stringResource(R.string.app_name),
                description = "Version ${appVersion(context)}\nStamps photos and videos with the date, time and location they were captured at."
            )

            LinkSetting(
                title = "Source code",
                description = AboutInfo.SOURCE_CODE_URL,
                onClick = { openLink(context, AboutInfo.SOURCE_CODE_URL) }
            )

            LinkSetting(
                title = "Author",
                description = AboutInfo.AUTHOR_NAME,
                onClick = { openLink(context, AboutInfo.AUTHOR_URL) }
            )

            LinkSetting(
                title = "Report an issue",
                description = AboutInfo.ISSUES_URL,
                onClick = { openLink(context, AboutInfo.ISSUES_URL) }
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)
    )
}

@Composable
private fun SwitchSetting(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SettingText(
            title = title,
            description = description,
            modifier = Modifier.weight(1f)
        )

        Spacer(modifier = Modifier.width(16.dp))

        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun RadioSetting(
    title: String,
    description: String,
    selected: Boolean,
    onSelect: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onSelect
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)

        Spacer(modifier = Modifier.width(16.dp))

        SettingText(title = title, description = description)
    }
}

@Composable
private fun LinkSetting(
    title: String,
    description: String,
    onClick: () -> Unit
) {
    SettingText(
        title = title,
        description = description,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    )
}

@Composable
private fun InfoSetting(title: String, description: String) {
    SettingText(
        title = title,
        description = description,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    )
}

@Composable
private fun SettingText(
    title: String,
    description: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge
        )

        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun PhotoQuality.title(): String = when (this) {
    PhotoQuality.STANDARD -> "Standard"
    PhotoQuality.HIGH -> "High"
    PhotoQuality.MAXIMUM -> "Maximum"
}

private fun PhotoQuality.description(): String = when (this) {
    PhotoQuality.STANDARD -> "Smallest files and the fastest to process"
    PhotoQuality.HIGH -> "Great quality at a moderate file size"
    PhotoQuality.MAXIMUM -> "Largest files and the slowest to process, with little visible gain over High"
}

@Suppress("DEPRECATION")
private fun appVersion(context: Context): String {
    return try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
    } catch (_: PackageManager.NameNotFoundException) {
        "unknown"
    }
}

private fun openLink(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No app available to open this link", Toast.LENGTH_SHORT).show()
    }
}
