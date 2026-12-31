package com.musely.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.musely.app.R
import com.musely.app.UpdateInfo
import com.musely.app.UpdateInstallState
import com.musely.app.UpdateStatus
import com.musely.app.formatUpdateByteProgress
import com.musely.app.ui.theme.LocalSpotlight

/** Headline for the update card, one per [UpdateStatus]. */
internal fun updateTitle(status: UpdateStatus): String = when (status) {
    is UpdateStatus.Available -> "Update available"
    is UpdateStatus.UpToDate -> "You're up to date"
    UpdateStatus.Checking -> "Checking for updates"
    is UpdateStatus.Error -> "Update check failed"
    UpdateStatus.Idle -> "App updates"
}

/** Richer headline for [UpdateCard] that accounts for active in-app install states. */
internal fun updateCardTitle(status: UpdateStatus, installState: UpdateInstallState): String = when (installState) {
    is UpdateInstallState.Downloading -> "Downloading update"
    is UpdateInstallState.Verifying -> "Verifying download"
    is UpdateInstallState.NeedsPermission -> "Permission needed"
    is UpdateInstallState.ReadyToInstall -> "Ready in installer"
    is UpdateInstallState.Error -> "Update failed"
    UpdateInstallState.Idle -> updateTitle(status)
}

/** Whether the floating Cadence-style update banner should be shown. */
internal fun shouldShowUpdateBanner(
    status: UpdateStatus,
    installState: UpdateInstallState,
    dismissedVersion: String?,
): Boolean {
    return when (installState) {
        is UpdateInstallState.Downloading,
        is UpdateInstallState.Verifying,
        -> true
        is UpdateInstallState.NeedsPermission -> dismissedVersion != installState.info.version
        is UpdateInstallState.ReadyToInstall -> dismissedVersion != installState.info.version
        is UpdateInstallState.Error -> dismissedVersion != installState.info.version
        UpdateInstallState.Idle ->
            status is UpdateStatus.Available && dismissedVersion != status.info.version
    }
}

/** Compact floating card modeled after Cadence's update banner, stacked above the Mini Player. */
@Composable
internal fun UpdateBanner(
    status: UpdateStatus,
    installState: UpdateInstallState,
    onStartUpdate: (UpdateInfo) -> Unit,
    onCancel: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onRetryInstall: (UpdateInfo, String) -> Unit,
    onDismiss: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val info = when (installState) {
        is UpdateInstallState.Downloading -> installState.info
        is UpdateInstallState.Verifying -> installState.info
        is UpdateInstallState.NeedsPermission -> installState.info
        is UpdateInstallState.ReadyToInstall -> installState.info
        is UpdateInstallState.Error -> installState.info
        UpdateInstallState.Idle -> (status as? UpdateStatus.Available)?.info ?: return
    }
    val colors = MaterialTheme.colorScheme
    val spotlight = LocalSpotlight.current

    val title = when (installState) {
        is UpdateInstallState.Downloading -> "Downloading Musely ${info.version}"
        is UpdateInstallState.Verifying -> "Verifying download…"
        is UpdateInstallState.NeedsPermission -> "One more step"
        is UpdateInstallState.ReadyToInstall -> "Finish in the installer"
        is UpdateInstallState.Error -> "Update didn't finish"
        UpdateInstallState.Idle -> "Musely ${info.version} is ready"
    }
    val body = when (installState) {
        is UpdateInstallState.Downloading -> formatUpdateByteProgress(installState.gotBytes, installState.totalBytes)
        is UpdateInstallState.Verifying -> "Checking SHA-256 checksum before installing."
        is UpdateInstallState.NeedsPermission -> "Allow Musely to install updates, then return — the installer opens automatically."
        is UpdateInstallState.ReadyToInstall -> "Tap Update in Android's installer. Your library and playlists stay safe."
        is UpdateInstallState.Error -> installState.message
        UpdateInstallState.Idle -> "Updates right inside the app and keeps all your data."
    }

    Surface(
        color = colors.surfaceContainerHigh,
        shape = MaterialTheme.shapes.large,
        shadowElevation = 6.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = colors.primaryContainer,
                    contentColor = colors.onPrimaryContainer,
                    modifier = Modifier.size(36.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(R.drawable.ic_update),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (installState is UpdateInstallState.Error) colors.error else colors.onSurfaceVariant,
                    )
                    when (installState) {
                        is UpdateInstallState.Downloading -> {
                            Spacer(Modifier.height(8.dp))
                            UpdateProgressBar(gotBytes = installState.gotBytes, totalBytes = installState.totalBytes)
                        }
                        is UpdateInstallState.Verifying -> {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(CircleShape),
                                color = colors.primary,
                                trackColor = colors.surfaceContainerHighest,
                            )
                        }
                        else -> Unit
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (installState) {
                    is UpdateInstallState.Downloading -> {
                        TextButton(onClick = onCancel) { Text("Cancel") }
                    }
                    is UpdateInstallState.Verifying -> {
                        Text(
                            text = "Almost ready",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                    is UpdateInstallState.NeedsPermission -> {
                        TextButton(onClick = { onDismiss(info.version) }) { Text("Later") }
                        Spacer(Modifier.width(4.dp))
                        Button(
                            onClick = onOpenPermissionSettings,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = spotlight.container,
                                contentColor = spotlight.content,
                            ),
                        ) { Text("Allow") }
                    }
                    is UpdateInstallState.ReadyToInstall -> {
                        TextButton(onClick = { onDismiss(info.version) }) { Text("OK") }
                        Spacer(Modifier.width(4.dp))
                        Button(
                            onClick = { onRetryInstall(info, installState.apkFileName) },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = spotlight.container,
                                contentColor = spotlight.content,
                            ),
                        ) { Text("Install") }
                    }
                    is UpdateInstallState.Error -> {
                        TextButton(onClick = { onDismiss(info.version) }) { Text("Later") }
                        Spacer(Modifier.width(4.dp))
                        Button(
                            onClick = { onStartUpdate(info) },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = spotlight.container,
                                contentColor = spotlight.content,
                            ),
                        ) { Text("Try again") }
                    }
                    UpdateInstallState.Idle -> {
                        TextButton(onClick = { onDismiss(info.version) }) { Text("Later") }
                        Spacer(Modifier.width(4.dp))
                        Button(
                            onClick = { onStartUpdate(info) },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = spotlight.container,
                                contentColor = spotlight.content,
                            ),
                        ) { Text("Update") }
                    }
                }
            }
        }
    }
}

/** Settings card showing the installed version, latest GitHub release, and in-app updater controls. */
@Composable
internal fun UpdateCard(
    installedVersion: String,
    status: UpdateStatus,
    installState: UpdateInstallState,
    onCheckAgain: () -> Unit,
    onStartUpdate: (UpdateInfo) -> Unit,
    onCancelUpdate: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onRetryInstall: (UpdateInfo, String) -> Unit,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val spotlight = LocalSpotlight.current
    Surface(
        color = colors.surfaceContainerHigh,
        shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_update),
                    contentDescription = null,
                    modifier = Modifier.size(26.dp),
                    tint = spotlight.container,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(updateCardTitle(status, installState), style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Installed: v$installedVersion",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            when (installState) {
                is UpdateInstallState.Downloading -> {
                    Text(
                        "Downloading Musely ${installState.info.version} (${formatUpdateByteProgress(installState.gotBytes, installState.totalBytes)})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    UpdateProgressBar(gotBytes = installState.gotBytes, totalBytes = installState.totalBytes)
                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(
                        onClick = onCancelUpdate,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Cancel download") }
                }

                is UpdateInstallState.Verifying -> {
                    Text(
                        "Checking SHA-256 checksum before installing…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(CircleShape),
                        color = colors.primary,
                        trackColor = colors.surfaceContainerHighest,
                    )
                }

                is UpdateInstallState.NeedsPermission -> {
                    Text(
                        "Allow Musely to install updates in Android Settings. When you return, the installer opens automatically.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    PrimaryActionButton(label = "Open install settings", onClick = onOpenPermissionSettings)
                    BrowserAndCheckRow(
                        info = installState.info,
                        onOpenUrl = onOpenUrl,
                        onCheckAgain = onCheckAgain,
                    )
                }

                is UpdateInstallState.ReadyToInstall -> {
                    Text(
                        "Android's installer is ready for Musely ${installState.info.version}. Your library, playlists, and settings stay intact.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    PrimaryActionButton(
                        label = "Open installer again",
                        onClick = { onRetryInstall(installState.info, installState.apkFileName) },
                    )
                    BrowserAndCheckRow(
                        info = installState.info,
                        onOpenUrl = onOpenUrl,
                        onCheckAgain = onCheckAgain,
                    )
                }

                is UpdateInstallState.Error -> {
                    Text(
                        installState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.error,
                    )
                    Spacer(Modifier.height(16.dp))
                    PrimaryActionButton(label = "Try again", onClick = { onStartUpdate(installState.info) })
                    BrowserAndCheckRow(
                        info = installState.info,
                        onOpenUrl = onOpenUrl,
                        onCheckAgain = onCheckAgain,
                    )
                }

                UpdateInstallState.Idle -> {
                    UpdateStatusBody(
                        status = status,
                        onCheckAgain = onCheckAgain,
                        onStartUpdate = onStartUpdate,
                        onOpenUrl = onOpenUrl,
                    )
                }
            }
        }
    }
}

@Composable
private fun UpdateStatusBody(
    status: UpdateStatus,
    onCheckAgain: () -> Unit,
    onStartUpdate: (UpdateInfo) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val spotlight = LocalSpotlight.current
    when (status) {
        UpdateStatus.Checking -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(vertical = 8.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = spotlight.container,
                )
                Text(
                    "Checking GitHub Releases…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        is UpdateStatus.Available -> {
            val info = status.info
            Surface(
                color = colors.surfaceContainerHighest,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        "Musely v${info.version}",
                        style = MaterialTheme.typography.titleMedium,
                        color = spotlight.container,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = info.releaseNotes.ifBlank { "A new version of Musely is ready to download." },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            PrimaryActionButton(label = "Update inside app", onClick = { onStartUpdate(info) })
            BrowserAndCheckRow(
                info = info,
                onOpenUrl = onOpenUrl,
                onCheckAgain = onCheckAgain,
                showReleaseNotes = true,
            )
        }

        is UpdateStatus.UpToDate -> {
            Text(
                "Musely v${status.currentVersion} is the latest release.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            OutlinedButton(
                onClick = onCheckAgain,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Check again")
            }
        }

        is UpdateStatus.Error -> {
            Text(
                status.message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.error,
            )
            Spacer(Modifier.height(16.dp))
            PrimaryActionButton(label = "Check again", onClick = onCheckAgain)
        }

        UpdateStatus.Idle -> PrimaryActionButton(label = "Check for updates", onClick = onCheckAgain)
    }
}

@Composable
private fun UpdateProgressBar(gotBytes: Long, totalBytes: Long) {
    val colors = MaterialTheme.colorScheme
    val barModifier = Modifier
        .fillMaxWidth()
        .height(6.dp)
        .clip(CircleShape)
    if (totalBytes > 0L) {
        val fraction = (gotBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        LinearProgressIndicator(
            progress = { fraction },
            modifier = barModifier,
            color = colors.primary,
            trackColor = colors.surfaceContainerHighest,
        )
    } else {
        LinearProgressIndicator(
            modifier = barModifier,
            color = colors.primary,
            trackColor = colors.surfaceContainerHighest,
        )
    }
}

@Composable
private fun BrowserAndCheckRow(
    info: UpdateInfo,
    onOpenUrl: (String) -> Unit,
    onCheckAgain: () -> Unit,
    showReleaseNotes: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        TextButton(onClick = { onOpenUrl(info.apkUrl) }) { Text("Open in browser") }
        if (showReleaseNotes && info.releaseUrl.isNotBlank()) {
            TextButton(onClick = { onOpenUrl(info.releaseUrl) }) { Text("Notes") }
        }
        TextButton(onClick = onCheckAgain) { Text("Check again") }
    }
}

@Composable
private fun PrimaryActionButton(label: String, onClick: () -> Unit) {
    val spotlight = LocalSpotlight.current
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = spotlight.container,
            contentColor = spotlight.content,
        ),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(label)
    }
}
