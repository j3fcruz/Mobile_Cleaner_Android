package com.patronhubdevs.mobilecleaner.presentation

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.NavHostController
import com.patronhubdevs.mobilecleaner.MobileCleanerApp
import com.patronhubdevs.mobilecleaner.domain.model.AppSettings
import com.patronhubdevs.mobilecleaner.navigation.Destination
import com.patronhubdevs.mobilecleaner.permissions.StoragePermissionPolicy
import com.patronhubdevs.mobilecleaner.presentation.screens.AppsScreen
import com.patronhubdevs.mobilecleaner.presentation.screens.CleanerScreen
import com.patronhubdevs.mobilecleaner.presentation.screens.DashboardScreen
import com.patronhubdevs.mobilecleaner.presentation.screens.DuplicatesScreen
import com.patronhubdevs.mobilecleaner.presentation.screens.MonitorScreen
import com.patronhubdevs.mobilecleaner.presentation.screens.AboutScreen
import com.patronhubdevs.mobilecleaner.presentation.screens.SettingsScreen
import com.patronhubdevs.mobilecleaner.navigation.ABOUT_ROUTE
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import com.patronhubdevs.mobilecleaner.presentation.screens.StorageScreen
import com.patronhubdevs.mobilecleaner.presentation.theme.CleanerTheme
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.AppsViewModel
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.CleanerViewModel
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.DashboardViewModel
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.DuplicatesViewModel
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.MonitorViewModel
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.SettingsViewModel
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.StorageViewModel
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.ViewModelFactory
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as MobileCleanerApp).container
        val factory = ViewModelFactory(container)
        setContent {
            val settings by container.settingsRepository.settings.collectAsState(initial = AppSettings())
            CleanerTheme(settings.themeMode) {
                CleanerApp(container, factory)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CleanerApp(container: com.patronhubdevs.mobilecleaner.AppContainer, factory: ViewModelFactory) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val onAbout = route == ABOUT_ROUTE
    val current = if (onAbout) Destination.SETTINGS else Destination.entries.firstOrNull { it.route == route } ?: Destination.DASHBOARD
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val wide = LocalConfiguration.current.screenWidthDp >= 840

    // Media permission state is re-read on resume and after the request returns, so revocation is noticed.
    var mediaAccess by remember { mutableStateOf(container.permissionState.mediaAccess()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) mediaAccess = container.permissionState.mediaAccess() }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        mediaAccess = container.permissionState.mediaAccess()
    }
    val requestMedia = { permissionLauncher.launch(StoragePermissionPolicy.requestable(Build.VERSION.SDK_INT).toTypedArray()) }

    fun go(d: Destination) {
        nav.navigateTo(d)
        scope.launch { drawerState.close() }
    }

    val drawerContent: @Composable () -> Unit = {
        Text("PatronHubDevs Mobile Cleaner", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp))
        Destination.entries.forEach { d ->
            NavigationDrawerItem(
                label = { Text(d.title) },
                icon = { Icon(d.icon, contentDescription = null) },
                selected = d == current,
                onClick = { go(d) },
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
    }

    val body: @Composable () -> Unit = {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(if (onAbout) "About" else current.title) },
                    navigationIcon = {
                        if (onAbout) IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Settings") }
                        else if (!wide) IconButton(onClick = { scope.launch { drawerState.open() } }) { Icon(Icons.Filled.Menu, contentDescription = "Open navigation menu") }
                    },
                )
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                NavHost(nav, startDestination = Destination.DASHBOARD.route) {
                    composable(Destination.DASHBOARD.route) {
                        val vm: DashboardViewModel = viewModel(factory = factory)
                        DashboardScreen(
                            vm, mediaAccess, requestMedia,
                            onOpenCleaner = { go(Destination.CLEANER) }, onOpenStorage = { go(Destination.STORAGE) },
                            onOpenDuplicates = { go(Destination.DUPLICATES) }, onOpenApps = { go(Destination.APPS) },
                            onOpenSettings = { go(Destination.SETTINGS) },
                        )
                    }
                    composable(Destination.CLEANER.route) { CleanerScreen(viewModel<CleanerViewModel>(factory = factory), mediaAccess, requestMedia) }
                    composable(Destination.STORAGE.route) { StorageScreen(viewModel<StorageViewModel>(factory = factory), mediaAccess, requestMedia) }
                    composable(Destination.APPS.route) { AppsScreen(viewModel<AppsViewModel>(factory = factory)) }
                    composable(Destination.DUPLICATES.route) { DuplicatesScreen(viewModel<DuplicatesViewModel>(factory = factory), mediaAccess, requestMedia) }
                    composable(Destination.MONITOR.route) { MonitorScreen(viewModel<MonitorViewModel>(factory = factory)) }
                    composable(Destination.SETTINGS.route) { SettingsScreen(viewModel<SettingsViewModel>(factory = factory), onOpenAbout = { nav.navigate(ABOUT_ROUTE) }) }
                    composable(ABOUT_ROUTE) { AboutScreen() }
                }
            }
        }
    }

    if (wide) {
        PermanentNavigationDrawer(drawerContent = { PermanentDrawerSheet(Modifier.padding(0.dp)) { drawerContent() } }, content = body)
    } else {
        ModalNavigationDrawer(drawerState = drawerState, drawerContent = { ModalDrawerSheet { drawerContent() } }, content = body)
    }
}

private fun NavHostController.navigateTo(d: Destination) {
    navigate(d.route) {
        popUpTo(Destination.DASHBOARD.route) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
