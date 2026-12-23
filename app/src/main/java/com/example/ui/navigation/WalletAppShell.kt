package com.example.ui.navigation

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.core.model.DeviceCard
import com.example.core.model.WalletSettings
import com.example.di.WalletAppContainer
import com.example.hid.HidProbeState
import com.example.ui.components.GlassDockItem
import com.example.ui.components.LiquidGlassBottomDock
import com.example.ui.components.LiquidGlassNavigationRail
import com.example.ui.screens.auth.AuthenticationScreen
import com.example.ui.screens.auth.AuthenticationViewModel
import com.example.ui.screens.customize.CustomizeDeviceScreen
import com.example.ui.screens.customize.CustomizeDeviceViewModel
import com.example.ui.screens.details.DeviceDetailsScreen
import com.example.ui.screens.details.DeviceDetailsViewModel
import com.example.ui.screens.hid.HidProbeScreen
import com.example.ui.screens.hid.HidProbeViewModel
import com.example.ui.screens.history.HistoryScreen
import com.example.ui.screens.history.HistoryViewModel
import com.example.ui.screens.home.HomeScreen
import com.example.ui.screens.home.HomeViewModel
import com.example.ui.screens.pairing.AddDevicePairingScreen
import com.example.ui.screens.pairing.PairingViewModel
import com.example.ui.screens.security.SecurityScreen
import com.example.ui.screens.security.SecurityViewModel
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.screens.settings.SettingsViewModel

object NavRoutes {
  const val HOME = "home"
  const val ADD = "add"
  const val SECURITY = "security"
  const val HISTORY = "history"
  const val SETTINGS = "settings"
  const val HID_PROBE = "hid_probe"
  const val DETAILS = "details/{deviceId}"
  const val CUSTOMIZE =
    "customize?deviceId={deviceId}&pairedAddress={pairedAddress}&pairedName={pairedName}"
  const val AUTH = "auth?deviceId={deviceId}"

  fun detailsRoute(deviceId: String): String = "details/${Uri.encode(deviceId)}"

  fun customizeRoute(
    deviceId: String? = null,
    pairedAddress: String? = null,
    pairedName: String? = null,
  ): String {
    val params = buildList {
      if (!deviceId.isNullOrBlank()) add("deviceId=${Uri.encode(deviceId)}")
      if (!pairedAddress.isNullOrBlank()) add("pairedAddress=${Uri.encode(pairedAddress)}")
      if (!pairedName.isNullOrBlank()) add("pairedName=${Uri.encode(pairedName)}")
    }
    return if (params.isEmpty()) "customize" else "customize?${params.joinToString("&")}"
  }

  fun authRoute(deviceId: String? = null): String =
    if (deviceId.isNullOrBlank()) "auth"
    else "auth?deviceId=${Uri.encode(deviceId)}"
}

private val TopLevelTabs =
  listOf(
    GlassDockItem(NavRoutes.HOME, "Devices", Icons.Rounded.Home, Icons.Outlined.Home, "nav_tab_home"),
    GlassDockItem(
      NavRoutes.ADD,
      "Add",
      Icons.Rounded.AddCircle,
      Icons.Outlined.AddCircleOutline,
      "nav_tab_add",
    ),
    GlassDockItem(
      NavRoutes.SECURITY,
      "Security",
      Icons.Rounded.Shield,
      Icons.Outlined.Shield,
      "nav_tab_security",
    ),
    GlassDockItem(
      NavRoutes.HISTORY,
      "History",
      Icons.Rounded.History,
      Icons.Outlined.History,
      "nav_tab_history",
    ),
  )

@Composable
fun WalletAppShell(
  container: WalletAppContainer,
  settings: WalletSettings,
  initialStartRoute: String? = null,
) {
  val navController = rememberNavController()
  val backStackEntry by navController.currentBackStackEntryAsState()
  val currentDestination = backStackEntry?.destination
  val hidSnapshot by container.hidKeyboardPort.snapshot.collectAsStateWithLifecycle()
  val liveConnectedAddress =
    if (hidSnapshot.appRegistered && hidSnapshot.state == HidProbeState.CONNECTED) {
      hidSnapshot.connectedHostAddress
    } else {
      null
    }
  var pendingReconnectTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

  val showTopLevelChrome =
    currentDestination?.route in
      setOf(NavRoutes.HOME, NavRoutes.ADD, NavRoutes.SECURITY, NavRoutes.HISTORY)

  val selectedTabIndex =
    TopLevelTabs.indexOfFirst { tab ->
      currentDestination?.hierarchy?.any { it.route == tab.route } == true
    }.coerceAtLeast(0)

  fun navigateTopLevel(route: String) {
    navController.navigate(route) {
      popUpTo(navController.graph.findStartDestination().id) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  LaunchedEffect(initialStartRoute) {
    if (initialStartRoute == NavRoutes.ADD) {
      navigateTopLevel(NavRoutes.ADD)
    } else if (initialStartRoute?.startsWith("auth") == true) {
      navController.navigate(initialStartRoute) { launchSingleTop = true }
    }
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val useNavRail = maxWidth >= 840.dp

    // Full-bleed edge-to-edge layout: content scrolls underneath the floating Liquid Glass dock
    Box(
      modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)
    ) {
      Row(modifier = Modifier.fillMaxSize()) {
        if (showTopLevelChrome && useNavRail) {
          LiquidGlassNavigationRail(
            items = TopLevelTabs,
            selectedIndex = selectedTabIndex,
            onSelect = { tab -> navigateTopLevel(tab.route) },
          )
        }

        NavHost(
          navController = navController,
          startDestination = NavRoutes.HOME,
          modifier = Modifier.weight(1f).fillMaxSize(),
        ) {
          composable(NavRoutes.HOME) {
            val vm: HomeViewModel =
              viewModel(
                factory =
                  viewModelFactory {
                    initializer {
                      HomeViewModel(container.walletRepository, container.actionAuthorizer)
                    }
                  }
              )
            val uiState by vm.uiState.collectAsStateWithLifecycle()
            val isMutating by vm.isMutating.collectAsStateWithLifecycle()

            HomeScreen(
              uiState = uiState,
              isMutating = isMutating,
              settings = settings,
              connectedHostAddress = liveConnectedAddress,
              onRetry = vm::retryLoad,
              onOpenSettings = { navController.navigate(NavRoutes.SETTINGS) },
              onOpenAdd = { navigateTopLevel(NavRoutes.ADD) },
              onOpenDetails = { id -> navController.navigate(NavRoutes.detailsRoute(id)) },
              onOpenCustomize = { id -> navController.navigate(NavRoutes.customizeRoute(id)) },
              onOpenAuthenticate = { device: DeviceCard ->
                navController.navigate(NavRoutes.authRoute(device.id))
              },
              onMoveUp = vm::moveDeviceUp,
              onMoveDown = vm::moveDeviceDown,
              onRemoveDevice = vm::removeDevice,
            )
          }

          composable(NavRoutes.ADD) {
            val vm: PairingViewModel =
              viewModel(
                factory =
                  viewModelFactory {
                    initializer {
                      PairingViewModel(
                        hidPort = container.hidKeyboardPort,
                        savedStateHandle = createSavedStateHandle(),
                        diagnostics = container.diagnosticsRecorder,
                        savedDevicesFlow = container.walletRepository.devicesFlow,
                      )
                    }
                  }
              )
            val uiState by vm.uiState.collectAsStateWithLifecycle()
            LaunchedEffect(pendingReconnectTarget) {
              val target = pendingReconnectTarget ?: return@LaunchedEffect
              pendingReconnectTarget = null
              vm.reconnectHostByAddress(target.first, target.second)
            }
            AddDevicePairingScreen(
              uiState = uiState,
              requiredPermissions = vm.requiredPermissions(),
              onSelectMode = vm::setMode,
              onRefresh = vm::refreshEnvironment,
              onPause = vm::onPause,
              onSelectExistingHost = vm::selectExistingHost,
              onStartDiscovery = vm::startNewDiscovery,
              onStopDiscovery = vm::stopNewDiscovery,
              onPairNewHost = vm::pairNewHost,
              onRetryVerification = vm::retryVerification,
              onCancelVerification = vm::cancelVerification,
              onWaitForWindows = vm::waitForWindowsInitiatedConnection,
              onDismissFeedback = vm::clearFeedback,
              onHidVerified = { address, name ->
                navController.navigate(
                  NavRoutes.customizeRoute(pairedAddress = address, pairedName = name)
                )
              },
              onConsumeVerifiedHost = vm::consumeVerifiedHost,
            )
          }

          composable(NavRoutes.SECURITY) {
            val vm: SecurityViewModel =
              viewModel(
                factory =
                  viewModelFactory {
                    initializer {
                      SecurityViewModel(
                        repository = container.walletRepository,
                        actionAuthorizer = container.actionAuthorizer,
                        deviceAuthenticator = container.deviceAuthenticator,
                        credentialVaultPort = container.credentialVaultPort,
                        bleTransportPort = container.bleTransportPort,
                      )
                    }
                  }
              )
            val uiState by vm.uiState.collectAsStateWithLifecycle()
            SecurityScreen(
              uiState = uiState,
              onOpenHistory = { navigateTopLevel(NavRoutes.HISTORY) },
              onOpenSettings = { navController.navigate(NavRoutes.SETTINGS) },
              onOpenHidProbe = { navController.navigate(NavRoutes.HID_PROBE) },
            )
          }

          composable(NavRoutes.HISTORY) {
            val vm: HistoryViewModel =
              viewModel(
                factory =
                  viewModelFactory {
                    initializer {
                      HistoryViewModel(
                        repository = container.walletRepository,
                        savedStateHandle = createSavedStateHandle(),
                        diagnostics = container.diagnosticsRecorder,
                        capabilitiesProvider = { container.hidKeyboardPort.capabilitiesSnapshot() },
                        hidHistoryProvider = { container.hidKeyboardPort.snapshot.value.hidEventHistory },
                      )
                    }
                  }
              )
            val uiState by vm.uiState.collectAsStateWithLifecycle()
            HistoryScreen(
              uiState = uiState,
              onSelectSection = vm::setSection,
              onSelectFilter = vm::setFilter,
              onClearHistory = vm::clearHistoryOnly,
              onClearDiagnostics = vm::clearDiagnostics,
              onBuildDiagnosticReport = { vm.buildDiagnosticReportJson() },
            )
          }

          composable(NavRoutes.SETTINGS) {
            val vm: SettingsViewModel =
              viewModel(
                factory =
                  viewModelFactory {
                    initializer {
                      SettingsViewModel(
                        settingsRepository = container.settingsRepository,
                        walletRepository = container.walletRepository,
                        onThemeChanged = { container.refreshWidgets() },
                      )
                    }
                  }
              )
            val liveSettings by vm.settings.collectAsStateWithLifecycle()
            val isProcessing by vm.isProcessing.collectAsStateWithLifecycle()
            val feedback by vm.feedbackMessage.collectAsStateWithLifecycle()

            SettingsScreen(
              settings = liveSettings,
              isProcessing = isProcessing,
              feedbackMessage = feedback,
              onBack = { navController.popBackStack() },
              onSelectTheme = vm::setThemeMode,
              onToggleMotion = vm::setMotionEnabled,
              onChangeSensitivity = vm::setTiltSensitivity,
              onToggleHaptics = vm::setHapticsEnabled,
              onToggleBiometricActionAuth = vm::setBiometricActionAuthEnabled,
              onClearHistory = vm::clearHistoryOnly,
              onResetAllData = vm::resetAllData,
              onDismissFeedback = vm::clearFeedback,
            )
          }

          composable(
            route = NavRoutes.DETAILS,
            arguments = listOf(navArgument("deviceId") { type = NavType.StringType }),
          ) { entry ->
            val deviceId = remember(entry) { entry.arguments?.getString("deviceId").orEmpty() }
            val vm: DeviceDetailsViewModel =
              viewModel(
                factory =
                  viewModelFactory {
                    initializer {
                      DeviceDetailsViewModel(
                        deviceId = deviceId,
                        repository = container.walletRepository,
                        actionAuthorizer = container.actionAuthorizer,
                        credentialVaultPort = container.credentialVaultPort,
                      )
                    }
                  }
              )
            val uiState by vm.uiState.collectAsStateWithLifecycle()
            val deleted by vm.deleted.collectAsStateWithLifecycle()
            val isBusy by vm.isBusy.collectAsStateWithLifecycle()
            val feedback by vm.feedback.collectAsStateWithLifecycle()

            val detailsDevice = (uiState as? com.example.ui.screens.details.DetailsUiState.Ready)?.device
            val isDetailsLiveConnected =
              detailsDevice != null &&
                !detailsDevice.transportAddressReserved.isNullOrBlank() &&
                detailsDevice.transportAddressReserved == liveConnectedAddress

            DeviceDetailsScreen(
              uiState = uiState,
              deleted = deleted,
              isBusy = isBusy,
              feedbackMessage = feedback,
              isLiveConnected = isDetailsLiveConnected,
              onBack = { navController.popBackStack() },
              onOpenCustomize = { id -> navController.navigate(NavRoutes.customizeRoute(id)) },
              onOpenAuthenticate = { id -> navController.navigate(NavRoutes.authRoute(id)) },
              onConfirmRemove = vm::removeCurrentDevice,
              onOpenHidProbe = { navController.navigate(NavRoutes.HID_PROBE) },
              onReconnect = { address, name ->
                pendingReconnectTarget = address to name
                navigateTopLevel(NavRoutes.ADD)
              },
              onDismissFeedback = vm::clearFeedback,
            )
          }

          composable(NavRoutes.HID_PROBE) {
            val vm: HidProbeViewModel =
              viewModel(
                factory =
                  viewModelFactory {
                    initializer { HidProbeViewModel(container.hidKeyboardPort) }
                  }
              )
            val snapshot by vm.probeSnapshot.collectAsStateWithLifecycle()
            val customText by vm.customTestText.collectAsStateWithLifecycle()
            val customError by vm.customTextError.collectAsStateWithLifecycle()
            val feedback by vm.feedbackMessage.collectAsStateWithLifecycle()
            val isSending by vm.isSending.collectAsStateWithLifecycle()
            HidProbeScreen(
              snapshot = snapshot,
              customTestText = customText,
              customTextError = customError,
              feedbackMessage = feedback,
              isSending = isSending,
              requiredPermissions = vm.requiredPermissions(),
              onBack = { navController.popBackStack() },
              onRefresh = vm::refreshEnvironment,
              onStartProbe = vm::startProbe,
              onStopProbe = vm::stopProbe,
              onConnectHost = vm::connectHost,
              onDisconnectHost = vm::disconnectHost,
              onCustomTextChange = vm::onCustomTestTextChange,
              onSendPresetText = vm::sendPresetTestText,
              onSendCustomText = vm::sendCustomTestText,
              onSendSpecialKey = vm::sendSpecialKey,
              onDismissFeedback = vm::clearFeedback,
            )
          }

          composable(
            route = NavRoutes.CUSTOMIZE,
            arguments =
              listOf(
                navArgument("deviceId") {
                  type = NavType.StringType
                  nullable = true
                  defaultValue = null
                },
                navArgument("pairedAddress") {
                  type = NavType.StringType
                  nullable = true
                  defaultValue = null
                },
                navArgument("pairedName") {
                  type = NavType.StringType
                  nullable = true
                  defaultValue = null
                },
              ),
          ) { entry ->
            val deviceId = remember(entry) { entry.arguments?.getString("deviceId") }
            val pairedAddress = remember(entry) { entry.arguments?.getString("pairedAddress") }
            val pairedName = remember(entry) { entry.arguments?.getString("pairedName") }
            val vm: CustomizeDeviceViewModel =
              viewModel(
                factory =
                  viewModelFactory {
                    initializer {
                      CustomizeDeviceViewModel(
                        editingDeviceId = deviceId,
                        repository = container.walletRepository,
                        actionAuthorizer = container.actionAuthorizer,
                        savedStateHandle = createSavedStateHandle(),
                        pairedAddress = pairedAddress,
                        pairedName = pairedName,
                      )
                    }
                  }
              )
            val uiState by vm.uiState.collectAsStateWithLifecycle()
            CustomizeDeviceScreen(
              uiState = uiState,
              onBack = {
                if (uiState.savedSuccess && uiState.isVerifiedHidAdd) {
                  navigateTopLevel(NavRoutes.HOME)
                } else {
                  navController.popBackStack()
                }
              },
              onNameChange = vm::onNameChange,
              onSelectCategory = vm::onSelectCategory,
              onSelectIcon = vm::onSelectIcon,
              onSelectEmoji = vm::onSelectEmoji,
              onSave = vm::save,
            )
          }

          composable(
            route = NavRoutes.AUTH,
            arguments =
              listOf(
                navArgument("deviceId") {
                  type = NavType.StringType
                  nullable = true
                  defaultValue = null
                }
              ),
          ) { entry ->
            val deviceId = remember(entry) { entry.arguments?.getString("deviceId") }
            val vm: AuthenticationViewModel =
              viewModel(
                factory =
                  viewModelFactory {
                    initializer {
                      AuthenticationViewModel(
                        initialDeviceId = deviceId,
                        repository = container.walletRepository,
                        deviceAuthenticator = container.deviceAuthenticator,
                        actionAuthorizer = container.actionAuthorizer,
                      )
                    }
                  }
              )
            val flowState by vm.flowState.collectAsStateWithLifecycle()
            val devices by vm.availableDevices.collectAsStateWithLifecycle()
            AuthenticationScreen(
              flowState = flowState,
              availableDevices = devices,
              onBack = { navController.popBackStack() },
              onSelectDevice = vm::selectDevice,
              onOpenAddDevice = { navigateTopLevel(NavRoutes.ADD) },
              onRetry = vm::retryCurrent,
              onCancel = vm::cancelCurrent,
            )
          }
        }
      }

      // Expressive Floating Liquid Glass Bottom Navigation Dock
      if (showTopLevelChrome && !useNavRail) {
        LiquidGlassBottomDock(
          items = TopLevelTabs,
          selectedIndex = selectedTabIndex,
          onSelect = { tab -> navigateTopLevel(tab.route) },
          modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp),
        )
      }
    }
  }
}
