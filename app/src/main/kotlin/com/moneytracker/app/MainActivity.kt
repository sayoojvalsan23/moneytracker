package com.moneytracker.app

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moneytracker.app.ui.MoneyTrackerViewModel
import com.moneytracker.app.ui.screens.InsightsScreen
import com.moneytracker.app.ui.screens.OverviewScreen
import com.moneytracker.app.ui.screens.TransactionsScreen
import com.moneytracker.app.ui.theme.MoneyTrackerTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MoneyTrackerTheme {
                MoneyTrackerRoot()
            }
        }
    }
}

@Composable
private fun MoneyTrackerRoot(vm: MoneyTrackerViewModel = viewModel()) {
    val context = LocalContext.current
    val state by vm.uiState.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }

    var hasSmsPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.READ_SMS] == true
        hasSmsPermission = granted
        if (granted) {
            vm.scanAllSmsInbox()
        }
    }

    LaunchedEffect(state.statusBanner) {
        val msg = state.statusBanner
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            vm.dismissBanner()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.Dashboard, contentDescription = "Overview") },
                    label = { Text("Overview") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.AutoMirrored.Rounded.ReceiptLong, contentDescription = "Ledger") },
                    label = { Text("Ledger") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = "Insights") },
                    label = { Text("Insights") }
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when (selectedTab) {
                0 -> OverviewScreen(
                    state = state,
                    hasSmsPermission = hasSmsPermission,
                    onRequestScanSms = {
                        if (hasSmsPermission) {
                            vm.scanAllSmsInbox()
                        } else {
                            val perms = buildList {
                                add(Manifest.permission.READ_SMS)
                                add(Manifest.permission.RECEIVE_SMS)
                                if (Build.VERSION.SDK_INT >= 33) {
                                    add(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }.toTypedArray()
                            permissionLauncher.launch(perms)
                        }
                    },
                    onStartCalibration = vm::startFiveSmsCalibration,
                    onAnswerCalibration = vm::answerCalibration,
                    onSkipCalibration = vm::skipCalibration,
                    onSelectMonth = vm::selectMonth,
                    onLoadSampleData = { vm.loadSampleIciciData() },
                    onCategoryClick = { cat ->
                        vm.setCategoryFilter(cat)
                        selectedTab = 1
                    }
                )

                1 -> TransactionsScreen(
                    state = state,
                    onSearchChange = vm::setSearchQuery,
                    onBankFilter = vm::setBankFilter,
                    onTypeFilter = vm::setTypeFilter,
                    onCategoryFilter = vm::setCategoryFilter,
                    onClearMonthFilter = { vm.selectMonth(null) },
                    onUpdateCategory = vm::updateCategory,
                    onTeachModel = vm::teachModelFeedback
                )

                2 -> InsightsScreen(
                    state = state,
                    onRerunAgents = vm::rerunAgentAnalysis,
                    onResolveDelta = vm::resolveDelta,
                    onAskQuestion = vm::askLedger
                )
            }
        }
    }
}
