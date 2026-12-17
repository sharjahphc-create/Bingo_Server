package com.example.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.local.entity.GameEntity
import com.example.domain.model.BingoFormat
import com.example.domain.model.NetworkInfo
import com.example.domain.model.ServerLifecycleStatus
import com.example.domain.model.ServerRuntimeState
import com.example.domain.model.TvDisplayMode
import com.example.network.QrCodeGenerator
import com.example.ui.MainUiState
import com.example.ui.theme.BingoServerTheme
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun ServerDashboardScreen(
    uiState: MainUiState,
    onStartServer: () -> Unit,
    onStopServer: () -> Unit,
    onRefreshNetwork: () -> Unit,
    onCreateNewLobby: () -> Unit,
    onRotateRoomCode: () -> Unit,
    onDismissRecoveryNotice: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val copiedMessage = stringResource(R.string.snackbar_url_copied)
    val tvCopiedMessage = stringResource(R.string.snackbar_tv_url_copied)

    var showExpandedQr by remember { mutableStateOf(false) }
    var showTvQr by remember { mutableStateOf(false) }
    var showFullscreenTv by remember { mutableStateOf(false) }
    var showCastGuide by remember { mutableStateOf(false) }
    var showRotateCodeConfirm by remember { mutableStateOf(false) }
    var notificationGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationGranted = granted
    }

    val isRunning = uiState.runtimeState.status == ServerLifecycleStatus.RUNNING
    val isStarting = uiState.runtimeState.status == ServerLifecycleStatus.STARTING
    val joinUrl = uiState.joinUrl
    val tvUrl = uiState.tvDisplayUrl
    val qrBitmap: Bitmap? = remember(joinUrl, isRunning) {
        if (isRunning && !joinUrl.isNullOrBlank()) {
            QrCodeGenerator.generate(joinUrl, sizePx = 560)
        } else {
            null
        }
    }
    val tvQrBitmap: Bitmap? = remember(tvUrl, isRunning) {
        if (isRunning && !tvUrl.isNullOrBlank()) {
            QrCodeGenerator.generate(tvUrl, sizePx = 560)
        } else {
            null
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // 1. Primary Host Status Control Header
            ServerControlHero(
                serverName = uiState.settings.serverName,
                runtimeState = uiState.runtimeState,
                game = uiState.currentGame,
                onStartServer = onStartServer,
                onStopServer = onStopServer,
                onCreateNewLobby = onCreateNewLobby
            )

            // Phase 6: Interrupted Game Fault Recovery Banner
            val recoveryMessage = uiState.recoveredActiveGameNotice
            AnimatedVisibility(visible = !recoveryMessage.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("recovered_game_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Restore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.recovery_banner_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = recoveryMessage.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        TextButton(
                            onClick = onDismissRecoveryNotice,
                            modifier = Modifier.testTag("dismiss_recovery_banner_button")
                        ) {
                            Text(stringResource(R.string.action_dismiss))
                        }
                    }
                }
            }

            // Optional Android 13+ notification permission prompt
            AnimatedVisibility(visible = !notificationGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Notifications,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = stringResource(R.string.notification_permission_banner),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            modifier = Modifier.testTag("allow_notifications_button")
                        ) {
                            Text(stringResource(R.string.action_allow_notifications))
                        }
                    }
                }
            }

            // 2. Live Key Metrics Strip (divided single row — crisp editorial telemetry)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    MetricCell(
                        label = stringResource(R.string.metric_connected_players),
                        value = uiState.connectedPlayerCount.toString(),
                        highlight = uiState.connectedPlayerCount > 0,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCell(
                        label = stringResource(R.string.metric_registered_players),
                        value = uiState.registeredPlayerCount.toString(),
                        highlight = false,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCell(
                        label = stringResource(R.string.metric_active_sessions),
                        value = uiState.activeSessionCount.toString(),
                        highlight = false,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCell(
                        label = stringResource(R.string.metric_card_limit),
                        value = (uiState.currentGame?.maxCardsPerPlayer ?: uiState.settings.defaultMaxCardsPerPlayer).toString(),
                        highlight = false,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 2b. Simple TV Display & Screen Cast Controls
            TvDisplayCastCard(
                isRunning = isRunning,
                tvMode = uiState.tvDisplaySettings.mode,
                onShowTvView = { showFullscreenTv = true },
                onCastScreen = {
                    if (!launchCastSettings(context)) {
                        showCastGuide = true
                    }
                }
            )

            // 3. Network & Connection Details Section
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.label_connection_details),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    IconButton(
                        onClick = onRefreshNetwork,
                        modifier = Modifier.testTag("refresh_network_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.cd_refresh_network),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        NetworkKeyValueRow(
                            label = stringResource(R.string.label_network_type),
                            value = uiState.networkInfo.transportLabel,
                            leadingIcon = if (uiState.networkInfo.isAvailable) Icons.Outlined.Wifi else Icons.Outlined.WifiOff,
                            accentError = !uiState.networkInfo.isAvailable
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 10.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        NetworkKeyValueRow(
                            label = stringResource(R.string.label_local_ip),
                            value = uiState.networkInfo.ipAddress ?: "Not detected",
                            monospace = true
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 10.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        NetworkKeyValueRow(
                            label = stringResource(R.string.label_port),
                            value = uiState.activePort.toString(),
                            monospace = true
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 10.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.label_game_code),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = uiState.currentGame?.gameCode ?: "------",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Medium
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.testTag("room_code_value")
                                )
                                if (uiState.currentGame != null) {
                                    TextButton(
                                        onClick = { showRotateCodeConfirm = true },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.testTag("rotate_room_code_button")
                                    ) {
                                        Text(
                                            text = stringResource(R.string.action_rotate_code),
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    }
                                }
                            }
                        }

                        if (joinUrl != null) {
                            Spacer(modifier = Modifier.height(14.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = joinUrl,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Medium
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f).testTag("server_join_url_text")
                                    )
                                    IconButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(joinUrl))
                                            onShowMessage(copiedMessage)
                                        },
                                        modifier = Modifier.testTag("copy_url_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.ContentCopy,
                                            contentDescription = stringResource(R.string.cd_copy_url),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }

                            if (tvUrl != null) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Tv,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = stringResource(R.string.label_tv_display),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = tvUrl,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = JetBrainsMonoFontFamily,
                                                    fontWeight = FontWeight.Medium
                                                ),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.testTag("tv_display_url_text")
                                            )
                                        }
                                        if (tvQrBitmap != null) {
                                            IconButton(
                                                onClick = { showTvQr = true },
                                                modifier = Modifier.testTag("open_tv_qr_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.QrCode2,
                                                    contentDescription = stringResource(R.string.cd_tv_qr),
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                if (!launchCastSettings(context)) {
                                                    showCastGuide = true
                                                }
                                            },
                                            modifier = Modifier.testTag("cast_screen_shortcut_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Cast,
                                                contentDescription = stringResource(R.string.cd_cast_screen),
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                clipboard.setText(AnnotatedString(tvUrl))
                                                onShowMessage(tvCopiedMessage)
                                            },
                                            modifier = Modifier.testTag("copy_tv_url_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.ContentCopy,
                                                contentDescription = stringResource(R.string.cd_copy_tv_url),
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Spacer(modifier = Modifier.height(12.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.WarningAmber,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.network_offline_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. QR Code Join Panel
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.label_qr_join),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.label_qr_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (qrBitmap != null) {
                            IconButton(
                                onClick = { showExpandedQr = true },
                                modifier = Modifier.testTag("expand_qr_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Fullscreen,
                                    contentDescription = stringResource(R.string.cd_expand_qr),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    if (qrBitmap != null) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                color = Color.White,
                                shape = MaterialTheme.shapes.medium,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = stringResource(R.string.cd_qr_code),
                                    modifier = Modifier
                                        .padding(12.dp)
                                        .size(216.dp)
                                        .testTag("qr_code_image")
                                )
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    MaterialTheme.colorScheme.surfaceVariant,
                                    MaterialTheme.shapes.medium
                                )
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.QrCode2,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(36.dp)
                                )
                                Text(
                                    text = if (isStarting) "Starting server..." else stringResource(R.string.label_qr_unavailable),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    if (showExpandedQr && qrBitmap != null && joinUrl != null) {
        Dialog(onDismissRequest = { showExpandedQr = false }) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = uiState.settings.serverName,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(
                        color = Color.White,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = stringResource(R.string.cd_qr_code),
                            modifier = Modifier.padding(12.dp).size(260.dp)
                        )
                    }
                    Text(
                        text = joinUrl,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { showExpandedQr = false },
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text(stringResource(R.string.action_close))
                    }
                }
            }
        }
    }

    if (showTvQr && tvQrBitmap != null && tvUrl != null) {
        Dialog(onDismissRequest = { showTvQr = false }) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = stringResource(R.string.dialog_tv_qr_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.label_tv_display_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        color = Color.White,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Image(
                            bitmap = tvQrBitmap.asImageBitmap(),
                            contentDescription = stringResource(R.string.cd_tv_qr),
                            modifier = Modifier.padding(12.dp).size(240.dp)
                        )
                    }
                    Text(
                        text = tvUrl,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { showTvQr = false },
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text(stringResource(R.string.action_close))
                    }
                }
            }
        }
    }

    if (showFullscreenTv && isRunning) {
        FullscreenTvDisplayDialog(
            tvLoopbackUrl = "http://127.0.0.1:${uiState.activePort}/tv",
            onDismiss = { showFullscreenTv = false }
        )
    }

    if (showCastGuide) {
        AlertDialog(
            onDismissRequest = { showCastGuide = false },
            title = { Text(stringResource(R.string.dialog_cast_guide_title)) },
            text = {
                Text(
                    text = stringResource(R.string.dialog_cast_guide_body),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                if (isRunning) {
                    TextButton(
                        onClick = {
                            showCastGuide = false
                            showFullscreenTv = true
                        },
                        modifier = Modifier.testTag("cast_guide_show_tv_button")
                    ) {
                        Text(stringResource(R.string.action_show_tv_view))
                    }
                } else {
                    TextButton(onClick = { showCastGuide = false }) {
                        Text(stringResource(R.string.action_close))
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showCastGuide = false
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                ) {
                    Text(stringResource(R.string.action_open_settings))
                }
            }
        )
    }

    if (showRotateCodeConfirm) {
        AlertDialog(
            onDismissRequest = { showRotateCodeConfirm = false },
            title = { Text(stringResource(R.string.dialog_rotate_code_title)) },
            text = {
                Text(
                    text = stringResource(R.string.dialog_rotate_code_body),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRotateCodeConfirm = false
                        onRotateRoomCode()
                    },
                    modifier = Modifier.testTag("confirm_rotate_code_button")
                ) {
                    Text(
                        text = stringResource(R.string.action_confirm_rotate_code),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showRotateCodeConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun TvDisplayCastCard(
    isRunning: Boolean,
    tvMode: TvDisplayMode,
    onShowTvView: () -> Unit,
    onCastScreen: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tv,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.label_tv_cast_section),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = CircleShape
                ) {
                    Text(
                        text = stringResource(R.string.label_tv_mode_badge, tvMode.label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            Text(
                text = stringResource(R.string.label_tv_cast_simple_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = onShowTvView,
                    enabled = isRunning,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("show_tv_view_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tv,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_show_tv_view))
                }

                OutlinedButton(
                    onClick = onCastScreen,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("cast_screen_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Cast,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_cast_screen))
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun FullscreenTvDisplayDialog(
    tvLoopbackUrl: String,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler(onBack = onDismiss)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        keepScreenOn = true
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = false
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.cacheMode = WebSettings.LOAD_NO_CACHE
                        webViewClient = WebViewClient()
                        loadUrl(tvLoopbackUrl)
                    }
                },
                onRelease = { webView ->
                    webView.stopLoading()
                    webView.destroy()
                },
                modifier = Modifier.fillMaxSize()
            )

            Surface(
                color = Color.Black.copy(alpha = 0.65f),
                shape = CircleShape,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(12.dp)
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("close_tv_view_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.cd_close_tv_view),
                        tint = Color.White
                    )
                }
            }
        }
    }
}

private fun launchCastSettings(context: Context): Boolean {
    val actions = listOf(
        Settings.ACTION_CAST_SETTINGS,
        "android.settings.WIFI_DISPLAY_SETTINGS",
        "com.samsung.wfd.LAUNCH_WFD_PICKER_DLG"
    )
    for (action in actions) {
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolves = runCatching {
            intent.resolveActivity(context.packageManager) != null
        }.getOrDefault(false)
        if (resolves) {
            val started = runCatching { context.startActivity(intent) }.isSuccess
            if (started) return true
        }
    }
    return false
}

@Composable
private fun ServerControlHero(
    serverName: String,
    runtimeState: ServerRuntimeState,
    game: GameEntity?,
    onStartServer: () -> Unit,
    onStopServer: () -> Unit,
    onCreateNewLobby: () -> Unit
) {
    val isRunning = runtimeState.status == ServerLifecycleStatus.RUNNING
    val isStarting = runtimeState.status == ServerLifecycleStatus.STARTING
    val isError = runtimeState.status == ServerLifecycleStatus.ERROR

    val statusText = when (runtimeState.status) {
        ServerLifecycleStatus.RUNNING -> stringResource(R.string.server_status_running)
        ServerLifecycleStatus.STARTING -> stringResource(R.string.server_status_starting)
        ServerLifecycleStatus.ERROR -> stringResource(R.string.server_status_error)
        ServerLifecycleStatus.STOPPED -> stringResource(R.string.server_status_stopped)
    }

    val badgeContainer = when (runtimeState.status) {
        ServerLifecycleStatus.RUNNING -> MaterialTheme.colorScheme.primaryContainer
        ServerLifecycleStatus.STARTING -> MaterialTheme.colorScheme.tertiaryContainer
        ServerLifecycleStatus.ERROR -> MaterialTheme.colorScheme.errorContainer
        ServerLifecycleStatus.STOPPED -> MaterialTheme.colorScheme.surfaceVariant
    }

    val badgeContent = when (runtimeState.status) {
        ServerLifecycleStatus.RUNNING -> MaterialTheme.colorScheme.onPrimaryContainer
        ServerLifecycleStatus.STARTING -> MaterialTheme.colorScheme.onTertiaryContainer
        ServerLifecycleStatus.ERROR -> MaterialTheme.colorScheme.onErrorContainer
        ServerLifecycleStatus.STOPPED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(
            width = if (isRunning) 1.5.dp else 1.dp,
            color = if (isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = serverName,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val formatLabel = BingoFormat.fromStored(game?.bingoFormat ?: "BALL_75").label
                    Text(
                        text = "Local Bingo Host • $formatLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    color = badgeContainer,
                    shape = CircleShape,
                    modifier = Modifier.testTag("server_status_badge")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(badgeContent)
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelMedium,
                            color = badgeContent
                        )
                    }
                }
            }

            if (isError && !runtimeState.errorMessage.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = runtimeState.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isRunning) {
                    Button(
                        onClick = onStopServer,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("stop_server_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Stop,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.action_stop_server))
                    }
                } else {
                    Button(
                        onClick = onStartServer,
                        enabled = !isStarting,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("start_server_button")
                    ) {
                        if (isStarting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.action_start_server))
                    }
                }

                OutlinedButton(
                    onClick = onCreateNewLobby,
                    modifier = Modifier
                        .height(50.dp)
                        .testTag("new_lobby_button")
                ) {
                    Text(stringResource(R.string.action_new_lobby))
                }
            }
        }
    }
}

@Composable
private fun MetricCell(
    label: String,
    value: String,
    highlight: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun NetworkKeyValueRow(
    label: String,
    value: String,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    monospace: Boolean = false,
    accentError: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (accentError) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = value,
            style = if (monospace) {
                MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Medium
                )
            } else {
                MaterialTheme.typography.titleSmall
            },
            color = if (accentError) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ServerDashboardPreview() {
    BingoServerTheme {
        ServerDashboardScreen(
            uiState = MainUiState(
                isInitialized = true,
                currentGame = GameEntity(
                    gameId = "g1",
                    gameCode = "K7M4P9",
                    title = "Local Bingo Host Lobby",
                    bingoFormat = "BALL_75",
                    maxCardsPerPlayer = 4,
                    status = "WAITING",
                    createdAt = 0L,
                    updatedAt = 0L
                ),
                runtimeState = ServerRuntimeState(
                    status = ServerLifecycleStatus.RUNNING,
                    port = 8080
                ),
                networkInfo = NetworkInfo("192.168.1.42", "Wi-Fi LAN", true, "wlan0")
            ),
            onStartServer = {},
            onStopServer = {},
            onRefreshNetwork = {},
            onCreateNewLobby = {},
            onRotateRoomCode = {},
            onDismissRecoveryNotice = {},
            onShowMessage = {}
        )
    }
}
