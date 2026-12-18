package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.domain.model.ServerLifecycleStatus
import com.example.ui.screens.AdminPinSetupScreen
import com.example.ui.screens.AuditLogScreen
import com.example.ui.screens.DisplayManagementScreen
import com.example.ui.screens.GameConsoleScreen
import com.example.ui.screens.PlayersScreen
import com.example.ui.screens.ServerDashboardScreen
import com.example.ui.screens.SettingsScreen
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
data object ServerRoute

@Serializable
data object GameRoute

@Serializable
data object PlayersRoute

@Serializable
data object AuditRoute

@Serializable
data object SettingsRoute

@Serializable
data object DisplaysRoute

private data class TopLevelDestination(
    val route: Any,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val TopLevelDestinations = listOf(
    TopLevelDestination(
        route = ServerRoute,
        labelRes = R.string.nav_server,
        selectedIcon = Icons.Filled.Dns,
        unselectedIcon = Icons.Outlined.Dns,
        testTag = "nav_server"
    ),
    TopLevelDestination(
        route = GameRoute,
        labelRes = R.string.nav_game,
        selectedIcon = Icons.Filled.GridView,
        unselectedIcon = Icons.Outlined.GridView,
        testTag = "nav_game"
    ),
    TopLevelDestination(
        route = PlayersRoute,
        labelRes = R.string.nav_players,
        selectedIcon = Icons.Filled.Groups,
        unselectedIcon = Icons.Outlined.Groups,
        testTag = "nav_players"
    ),
    TopLevelDestination(
        route = AuditRoute,
        labelRes = R.string.nav_audit,
        selectedIcon = Icons.AutoMirrored.Filled.ReceiptLong,
        unselectedIcon = Icons.AutoMirrored.Outlined.ReceiptLong,
        testTag = "nav_audit"
    ),
    TopLevelDestination(
        route = SettingsRoute,
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_settings"
    )
)

@Composable
fun BingoServerRoot(
    viewModel: MainViewModel,
    widthSizeClass: WindowWidthSizeClass
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    if (!uiState.isInitialized) {
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        }
        return
    }

    if (uiState.requiresPinSetup) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing
        ) { padding ->
            AdminPinSetupScreen(
                onSavePin = viewModel::configureInitialPin,
                modifier = Modifier.padding(padding)
            )
        }
        return
    }

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val useNavigationRail = widthSizeClass != WindowWidthSizeClass.Compact
    val calledSet = remember(uiState.calledNumbers) { uiState.calledNumbers.mapTo(HashSet()) { it.number } }

    fun navigateTo(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (!useNavigationRail) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    TopLevelDestinations.forEach { dest ->
                        val selected = currentDestination?.hasRoute(dest.route::class) == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = { navigateTo(dest.route) },
                            icon = {
                                NavIconWithBadge(
                                    dest = dest,
                                    selected = selected,
                                    connectedCount = uiState.connectedPlayerCount,
                                    pendingWinnerCount = uiState.pendingWinnerCount
                                )
                            },
                            label = { Text(stringResource(dest.labelRes)) },
                            modifier = Modifier.testTag(dest.testTag)
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (useNavigationRail) {
                NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                    TopLevelDestinations.forEach { dest ->
                        val selected = currentDestination?.hasRoute(dest.route::class) == true
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateTo(dest.route) },
                            icon = {
                                NavIconWithBadge(
                                    dest = dest,
                                    selected = selected,
                                    connectedCount = uiState.connectedPlayerCount,
                                    pendingWinnerCount = uiState.pendingWinnerCount
                                )
                            },
                            label = { Text(stringResource(dest.labelRes)) },
                            modifier = Modifier.testTag(dest.testTag)
                        )
                    }
                }
            }

            NavHost(
                navController = navController,
                startDestination = ServerRoute,
                modifier = Modifier.weight(1f).fillMaxSize()
            ) {
                composable<ServerRoute> {
                    ServerDashboardScreen(
                        uiState = uiState,
                        onStartServer = viewModel::startServer,
                        onStopServer = viewModel::stopServer,
                        onRefreshNetwork = viewModel::refreshNetwork,
                        onCreateNewLobby = viewModel::createNewLobby,
                        onRotateRoomCode = viewModel::rotateRoomCode,
                        onDismissRecoveryNotice = viewModel::dismissRecoveryNotice,
                        onOpenDisplayManager = { navController.navigate(DisplaysRoute) },
                        onShowMessage = { msg ->
                            coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                        }
                    )
                }

                composable<GameRoute> {
                    GameConsoleScreen(
                        uiState = uiState,
                        onCreateGame = viewModel::createGame,
                        onStartOrResumeGame = viewModel::startOrResumeGame,
                        onPauseGame = viewModel::pauseGame,
                        onFinishGame = viewModel::finishGame,
                        onCallNextRandom = viewModel::callNextRandomNumber,
                        onCallSpecificNumber = viewModel::callSpecificNumber,
                        onToggleAutoCaller = viewModel::toggleAutoCaller,
                        onSelectAutoInterval = viewModel::setAutoCallInterval,
                        onUpdateGamePatterns = viewModel::updateGamePatterns,
                        onCreateCustom75Pattern = viewModel::createCustom75Pattern,
                        onCreateCustom90Pattern = viewModel::createCustom90Pattern,
                        onDeleteCustomPattern = viewModel::deleteCustomPattern,
                        onConfirmWinner = viewModel::confirmWinner,
                        onOverrideWinner = viewModel::overrideWinner,
                        onToggleVoice = viewModel::toggleVoiceAnnouncements
                    )
                }

                composable<PlayersRoute> {
                    PlayersScreen(
                        players = uiState.players,
                        cards = uiState.cards,
                        winners = uiState.winners,
                        monitoringSnapshot = uiState.monitoringSnapshot,
                        calledNumbers = calledSet,
                        format = uiState.currentFormat,
                        maxCardsPerPlayer = uiState.currentGame?.maxCardsPerPlayer ?: uiState.settings.defaultMaxCardsPerPlayer,
                        gameCode = uiState.currentGame?.gameCode,
                        onAutoAssignToPlayer = viewModel::autoAssignCardsToPlayer,
                        onManualAssignToPlayer = viewModel::manualAssignCardToPlayer,
                        onAutoAssignAll = viewModel::autoAssignCardsToAll,
                        onVoidCard = viewModel::voidCard,
                        onRevokePlayer = viewModel::revokePlayer,
                        onConfirmWinner = viewModel::confirmWinner,
                        onOverrideWinner = viewModel::overrideWinner
                    )
                }

                composable<AuditRoute> {
                    AuditLogScreen(
                        logs = uiState.auditLogs,
                        selectedFilter = uiState.auditFilter,
                        onFilterChange = viewModel::setAuditFilter
                    )
                }

                composable<SettingsRoute> {
                    SettingsScreen(
                        settings = uiState.settings,
                        voiceState = uiState.voiceState,
                        databaseSummary = uiState.databaseSummary,
                        gameHistory = uiState.gameHistory,
                        onSaveSettings = viewModel::saveSettings,
                        onUpdatePin = viewModel::updateAdminPin,
                        onRevokeAllSessions = viewModel::revokeAllSessions,
                        onSetVoiceEnabled = viewModel::setVoiceEnabled,
                        onSetVoiceRate = viewModel::setVoiceSpeechRate,
                        onSetVoiceAnnounceWinners = viewModel::setVoiceAnnounceWinners,
                        onTestVoice = viewModel::testVoiceAnnouncement,
                        tvDisplaySettings = uiState.tvDisplaySettings,
                        onUpdateTvSettings = { transform -> viewModel.updateTvDisplaySettings(transform) },
                        onTestTvAnimation = viewModel::testTvAnimation,
                        onTestTvAnnouncement = viewModel::testTvAnnouncement,
                        onOpenDisplayManager = { navController.navigate(DisplaysRoute) },
                        onRefreshBackupSummary = viewModel::refreshHistoryAndSummary,
                        onExportBackup = viewModel::exportBackup,
                        onInspectBackupJson = viewModel::inspectBackupJson,
                        onConfirmRestoreBackup = viewModel::confirmRestoreBackup,
                        onShowMessage = { msg ->
                            coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                        }
                    )
                }

                composable<DisplaysRoute> {
                    DisplayManagementScreen(
                        displays = uiState.displays,
                        layouts = uiState.displayLayouts,
                        baseTvUrl = uiState.tvDisplayUrl,
                        activePort = uiState.activePort,
                        isServerRunning = uiState.runtimeState.status == ServerLifecycleStatus.RUNNING,
                        onNavigateBack = { navController.popBackStack() },
                        onCreateDisplaySlot = { name, mode, layoutId ->
                            viewModel.createDisplaySlot(name, mode, layoutId)
                        },
                        onSwitchDisplayMode = viewModel::switchDisplayMode,
                        onAssignLayoutToDisplay = viewModel::assignLayoutToDisplay,
                        onUpdatePerDisplaySettings = viewModel::updatePerDisplaySettings,
                        onRenameDisplay = viewModel::renameDisplay,
                        onDisconnectDisplay = viewModel::disconnectDisplay,
                        onTestDisplayEvent = viewModel::testDisplayEvent,
                        onSaveCustomLayout = viewModel::saveCustomDisplayLayout,
                        onDeleteCustomLayout = viewModel::deleteCustomDisplayLayout,
                        onShowMessage = { msg ->
                            coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun NavIconWithBadge(
    dest: TopLevelDestination,
    selected: Boolean,
    connectedCount: Int,
    pendingWinnerCount: Int
) {
    val icon = if (selected) dest.selectedIcon else dest.unselectedIcon
    val label = stringResource(dest.labelRes)
    when {
        dest.route == GameRoute && pendingWinnerCount > 0 -> {
            BadgedBox(
                badge = {
                    Badge(containerColor = MaterialTheme.colorScheme.tertiary) {
                        Text(pendingWinnerCount.toString())
                    }
                }
            ) {
                Icon(imageVector = icon, contentDescription = label)
            }
        }
        dest.route == PlayersRoute && connectedCount > 0 -> {
            BadgedBox(
                badge = {
                    Badge(containerColor = MaterialTheme.colorScheme.primary) {
                        Text(connectedCount.toString())
                    }
                }
            ) {
                Icon(imageVector = icon, contentDescription = label)
            }
        }
        else -> {
            Icon(imageVector = icon, contentDescription = label)
        }
    }
}
