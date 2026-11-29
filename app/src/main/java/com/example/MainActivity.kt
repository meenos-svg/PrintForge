package com.example

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.StudioTab
import com.example.services.configureAppCheck
import com.example.ui.screens.DesignTabScreen
import com.example.ui.screens.PrinterTabScreen
import com.example.ui.screens.SliceTabScreen
import com.example.ui.theme.ForgeCharcoal
import com.example.ui.theme.ForgeSurface
import com.example.ui.theme.HotendOrange
import com.example.ui.theme.HotendOrangeContainer
import com.example.ui.theme.PrintForgeTheme
import com.example.viewmodel.StudioViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before any UI, ViewModel, or Firebase call
        configureAppCheck(this, intent)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        setContent {
            PrintForgeTheme {
                PrintForgeStudioApp()
            }
        }
    }
}

@Composable
fun PrintForgeStudioApp(
    viewModel: StudioViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    BackHandler(enabled = state.activeTab != StudioTab.DESIGN) {
        viewModel.selectTab(StudioTab.DESIGN)
    }

    // Pending byte payload for SAF CreateDocument exports (zero storage permissions required)
    var pendingStlPayload by remember { mutableStateOf<com.example.services.StlExportPayload?>(null) }
    var pendingGcodeBytes by remember { mutableStateOf<ByteArray?>(null) }

    val stlExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val payload = pendingStlPayload
        pendingStlPayload = null
        if (uri != null && payload != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(payload.bytes)
                }
            }.onSuccess {
                val status = if (payload.manifoldReport.isWatertight) "Watertight" else "CSG Mesh"
                viewModel.showBanner("Exported ${payload.filename} (${payload.bytes.size / 1024} KB • $status)")
            }.onFailure { err ->
                viewModel.showBanner("STL export failed: ${err.localizedMessage ?: "write error"}")
            }
        }
    }

    val gcodeExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val data = pendingGcodeBytes
        pendingGcodeBytes = null
        if (uri != null && data != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(data)
                }
            }.onSuccess {
                viewModel.showBanner("Saved G-Code (${data.size / 1024} KB)")
            }.onFailure { err ->
                viewModel.showBanner("G-Code save failed: ${err.localizedMessage ?: "write error"}")
            }
        }
    }

    LaunchedEffect(state.statusBanner) {
        val message = state.statusBanner
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            viewModel.clearBanner()
        }
    }

    Scaffold(
        containerColor = ForgeCharcoal,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            NavigationBar(
                containerColor = ForgeSurface,
                tonalElevation = 0.dp
            ) {
                val navItems = listOf(
                    Triple(StudioTab.DESIGN, stringResource(R.string.tab_design), Pair(Icons.Rounded.ViewInAr, Icons.Outlined.ViewInAr)),
                    Triple(StudioTab.SLICE, stringResource(R.string.tab_slice), Pair(Icons.Rounded.Layers, Icons.Outlined.Layers)),
                    Triple(StudioTab.PRINTER, stringResource(R.string.tab_printer), Pair(Icons.Rounded.Print, Icons.Outlined.Print))
                )
                navItems.forEach { (tab, label, icons) ->
                    val selected = state.activeTab == tab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { viewModel.selectTab(tab) },
                        icon = {
                            Icon(
                                imageVector = if (selected) icons.first else icons.second,
                                contentDescription = label
                            )
                        },
                        label = {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = HotendOrange,
                            selectedTextColor = HotendOrange,
                            indicatorColor = HotendOrangeContainer,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(innerPadding)
        ) {
            when (state.activeTab) {
                StudioTab.DESIGN -> DesignTabScreen(
                    state = state,
                    viewModel = viewModel,
                    onExportStlClick = {
                        val payload = viewModel.buildValidatedStlPayload()
                        if (payload == null) {
                            viewModel.showBanner("Add at least one solid part before exporting STL.")
                        } else {
                            pendingStlPayload = payload
                            stlExportLauncher.launch(payload.filename)
                        }
                    }
                )
                StudioTab.SLICE -> SliceTabScreen(
                    state = state,
                    viewModel = viewModel,
                    onSaveGcodeClick = {
                        val slice = state.sliceResult
                        if (slice != null) {
                            pendingGcodeBytes = slice.gcode.toByteArray(Charsets.UTF_8)
                            gcodeExportLauncher.launch(slice.jobName)
                        }
                    }
                )
                StudioTab.PRINTER -> PrinterTabScreen(
                    state = state,
                    viewModel = viewModel
                )
            }
        }
    }
}
