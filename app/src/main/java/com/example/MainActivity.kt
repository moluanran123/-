package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.overlay.FloatingPilotBridge
import com.example.ui.AppTab
import com.example.ui.LocalPilotViewModel
import com.example.ui.screens.ConsoleScreen
import com.example.ui.screens.HardwareLabScreen
import com.example.ui.screens.SandboxScreen
import com.example.ui.screens.VisionQaScreen
import com.example.ui.theme.LocalPilotTheme
import kotlinx.serialization.Serializable

@Serializable
sealed interface PilotRoute {
    @Serializable
    data object Console : PilotRoute

    @Serializable
    data object Vision : PilotRoute

    @Serializable
    data object Sandbox : PilotRoute

    @Serializable
    data object Hardware : PilotRoute
}

private data class NavTabSpec(
    val tab: AppTab,
    val route: PilotRoute,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LocalPilotTheme(darkTheme = true) {
                LocalPilotApp()
            }
        }
    }
}

@Composable
fun LocalPilotApp(
    viewModel: LocalPilotViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val speechState by viewModel.speechState.collectAsStateWithLifecycle()
    val isFloatingRunning by FloatingPilotBridge.isOverlayRunning.collectAsStateWithLifecycle()
    val floatingContinuous by FloatingPilotBridge.continuousMode.collectAsStateWithLifecycle()
    val floatingAudioDucking by FloatingPilotBridge.audioDuckingEnabled.collectAsStateWithLifecycle()
    val floatingRequireWakeWord by FloatingPilotBridge.requireWakeWord.collectAsStateWithLifecycle()
    val floatingShortVideoFilter by FloatingPilotBridge.shortVideoFilter.collectAsStateWithLifecycle()
    val floatingTranscript by FloatingPilotBridge.liveTranscript.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination

    val tabs = listOf(
        NavTabSpec(
            tab = AppTab.CONSOLE,
            route = PilotRoute.Console,
            label = "主控台",
            selectedIcon = Icons.Filled.Mic,
            unselectedIcon = Icons.Outlined.Mic,
            testTag = "nav_tab_console"
        ),
        NavTabSpec(
            tab = AppTab.VISION,
            route = PilotRoute.Vision,
            label = "视觉问答",
            selectedIcon = Icons.Filled.Visibility,
            unselectedIcon = Icons.Outlined.Visibility,
            testTag = "nav_tab_vision"
        ),
        NavTabSpec(
            tab = AppTab.SANDBOX,
            route = PilotRoute.Sandbox,
            label = "布局沙盒",
            selectedIcon = Icons.Filled.AccountTree,
            unselectedIcon = Icons.Outlined.AccountTree,
            testTag = "nav_tab_sandbox"
        ),
        NavTabSpec(
            tab = AppTab.HARDWARE,
            route = PilotRoute.Hardware,
            label = "硬件评估",
            selectedIcon = Icons.Filled.Memory,
            unselectedIcon = Icons.Outlined.Memory,
            testTag = "nav_tab_hardware"
        )
    )

    fun navigateToTab(route: PilotRoute) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(uiState.navigationRequest) {
        val target = uiState.navigationRequest ?: return@LaunchedEffect
        val targetRoute = tabs.firstOrNull { it.tab == target }?.route
        if (targetRoute != null) {
            navigateToTab(targetRoute)
        }
        viewModel.consumeNavigationRequest()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 680.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        tabs.forEach { spec ->
                            val selected = currentDest?.hasRoute(spec.route::class) == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTab(spec.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) spec.selectedIcon else spec.unselectedIcon,
                                        contentDescription = spec.label
                                    )
                                },
                                label = { Text(spec.label) },
                                modifier = Modifier.testTag(spec.testTag)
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
                if (useRail) {
                    NavigationRail {
                        tabs.forEach { spec ->
                            val selected = currentDest?.hasRoute(spec.route::class) == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToTab(spec.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) spec.selectedIcon else spec.unselectedIcon,
                                        contentDescription = spec.label
                                    )
                                },
                                label = { Text(spec.label) },
                                modifier = Modifier.testTag(spec.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = PilotRoute.Console,
                    modifier = Modifier.weight(1f)
                ) {
                    composable<PilotRoute.Console> {
                        ConsoleScreen(
                            uiState = uiState,
                            speechState = speechState,
                            onDeviceSttSupported = viewModel.isOnDeviceSttSupported(),
                            isFloatingRunning = isFloatingRunning,
                            floatingContinuousMode = floatingContinuous,
                            floatingAudioDucking = floatingAudioDucking,
                            floatingRequireWakeWord = floatingRequireWakeWord,
                            floatingShortVideoFilter = floatingShortVideoFilter,
                            floatingTranscript = floatingTranscript,
                            onToggleFloatingContinuous = viewModel::setFloatingContinuousMode,
                            onToggleAudioDucking = viewModel::setFloatingAudioDucking,
                            onToggleWakeWord = viewModel::setFloatingWakeWord,
                            onToggleShortVideoFilter = viewModel::setFloatingShortVideoFilter,
                            onToggleBluetoothProtect = viewModel::toggleBluetoothProtect,
                            onToggleThermalSaver = viewModel::toggleThermalSaver,
                            onToggleCloudEnabled = viewModel::toggleCloudFallback,
                            onToggleCloudVision = viewModel::toggleCloudVision,
                            onToggleCloudPrivacy = viewModel::toggleCloudPrivacyRedaction,
                            onSaveCloudConfig = viewModel::saveCloudConfig,
                            onTestCloudConnection = viewModel::testCloudConnection,
                            onClearCustomCloudKey = viewModel::clearCustomCloudKey,
                            onToggleGuiGrounding = viewModel::toggleGuiGrounding,
                            onSaveGuiConfig = viewModel::saveGuiConfig,
                            onTestGuiConnection = viewModel::testGuiConnection,
                            onClearCustomGuiKey = viewModel::clearCustomGuiKey,
                            onToggleAsrFallback = viewModel::toggleAsrFallback,
                            onTogglePreferCloudAsr = viewModel::togglePreferCloudAsr,
                            onSaveAsrConfig = viewModel::saveAsrConfig,
                            onClearCustomAsrKey = viewModel::clearCustomAsrKey,
                            onTogglePreferLocalAsr = viewModel::togglePreferLocalOfflineAsr,
                            onSelectLocalAsrMirror = viewModel::selectLocalAsrMirror,
                            onDownloadLocalAsr = viewModel::downloadLocalOfflineAsrModel,
                            onCancelLocalAsrDownload = viewModel::cancelLocalAsrDownload,
                            onImportLocalAsrFiles = viewModel::importLocalOfflineAsrFiles,
                            onDeleteLocalAsrModel = viewModel::deleteLocalOfflineAsrModel,
                            onCommandInputChanged = viewModel::updateCommandInput,
                            onStartVoice = viewModel::startVoiceRecognition,
                            onStopAll = { viewModel.stopAllPendingActions(userTriggered = true) },
                            onSubmitCommand = { viewModel.submitCommand(it) },
                            onToggleBuffer = viewModel::togglePreDispatchBuffer,
                            onConfirmPending = viewModel::confirmPendingAction,
                            onCancelPending = viewModel::cancelPendingConfirmation,
                            onClearLogs = viewModel::clearExecutionLogs
                        )
                    }
                    composable<PilotRoute.Vision> {
                        VisionQaScreen(
                            uiState = uiState,
                            onQueryChanged = viewModel::updateVisionQuery,
                            onLoadSampleMenu = { viewModel.loadSampleMenuAndAnalyze() },
                            onPhotoPicked = { uri -> viewModel.analyzePhotoUri(uri) },
                            onPhotoCaptured = { bmp -> viewModel.analyzeCapturedBitmap(bmp) },
                            onAskQuestion = { q -> viewModel.askQuestionOnCurrentImage(q) },
                            onLocateGuiElement = { q -> viewModel.locateGuiOnCurrentImage(q) },
                            onConsumeCameraSignal = viewModel::consumeCameraLaunchSignal
                        )
                    }
                    composable<PilotRoute.Sandbox> {
                        SandboxScreen(
                            uiState = uiState,
                            onSearchChanged = viewModel::updateSandboxSearch,
                            onCategorySelected = viewModel::selectSandboxCategory,
                            onDishClicked = viewModel::clickSandboxDish,
                            onAttemptCheckout = viewModel::attemptSandboxCheckout,
                            onResetSandbox = viewModel::resetSandboxCart,
                            onExecuteSandboxCommand = viewModel::executeSandboxCommand,
                            onSelectAnomalyMode = viewModel::setSandboxAnomalyMode,
                            onDismissPopup = viewModel::dismissSandboxPopup,
                            onConfirmPending = viewModel::confirmPendingAction,
                            onCancelPending = viewModel::cancelPendingConfirmation
                        )
                    }
                    composable<PilotRoute.Hardware> {
                        HardwareLabScreen(
                            uiState = uiState,
                            onRefreshSpecs = viewModel::refreshDeviceSpecs,
                            onRunBenchmark = viewModel::runMicroBenchmark,
                            onClearCache = viewModel::clearAppCacheAndRefresh
                        )
                    }
                }
            }
        }
    }
}
