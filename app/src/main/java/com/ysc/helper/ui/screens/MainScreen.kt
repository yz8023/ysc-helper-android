package com.ysc.helper.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ysc.helper.viewmodel.AppTab
import com.ysc.helper.viewmodel.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onRequestCreateDocument: () -> Unit,
    onCopyToClipboard: (label: String, text: String) -> Unit
) {
    val activeTab by viewModel.activeTab.collectAsState()
    val isRunning by viewModel.isRunning.collectAsState()
    val progress by viewModel.progress.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val customSeeds by viewModel.customSeeds.collectAsState()
    val statistics by viewModel.statistics.collectAsState()
    val filteredTree by viewModel.filteredTree.collectAsState()
    val filterState by viewModel.filterState.collectAsState()
    val expandedNodeIds by viewModel.expandedNodeIds.collectAsState()
    val historyList by viewModel.historyList.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.snackbarEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "影视仓接口助手",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp
                        )
                        Text(
                            text = "原生正式版 · 多线程池并发探测 / 隐写解密 / SSRF防护",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(
                    selected = activeTab == AppTab.TASK,
                    onClick = { viewModel.selectTab(AppTab.TASK) },
                    icon = { Icon(Icons.Default.Radar, contentDescription = null) },
                    label = { Text("任务") }
                )
                NavigationBarItem(
                    selected = activeTab == AppTab.RESULT,
                    onClick = { viewModel.selectTab(AppTab.RESULT) },
                    icon = { Icon(Icons.Default.Assessment, contentDescription = null) },
                    label = { Text("结果") }
                )
                NavigationBarItem(
                    selected = activeTab == AppTab.HISTORY,
                    onClick = { viewModel.selectTab(AppTab.HISTORY) },
                    icon = { Icon(Icons.Default.History, contentDescription = null) },
                    label = { Text("历史") }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (activeTab) {
                AppTab.TASK -> TaskScreen(
                    isRunning = isRunning,
                    progress = progress,
                    telemetry = telemetry,
                    settings = settings,
                    customSeeds = customSeeds,
                    onStartFullScan = { viewModel.startScan(onlyCustomSeeds = false) },
                    onStartCustomOnlyScan = { viewModel.startScan(onlyCustomSeeds = true) },
                    onCancelScan = viewModel::cancelScan,
                    onUpdateSettings = viewModel::updateProbeSettings,
                    onAddCustomSeed = viewModel::addCustomSeedLine,
                    onRemoveCustomSeed = viewModel::removeCustomSeedLine
                )

                AppTab.RESULT -> ResultScreen(
                    statistics = statistics,
                    filteredTree = filteredTree,
                    filterState = filterState,
                    expandedNodeIds = expandedNodeIds,
                    onKeywordChange = viewModel::updateKeyword,
                    onKindFilterChange = viewModel::updateKindFilter,
                    onAvailFilterChange = viewModel::updateAvailabilityFilter,
                    onSpeedFilterChange = viewModel::updateSpeedFilter,
                    onToggleNodeExpand = viewModel::toggleNodeExpanded,
                    onExpandOrCollapseAll = viewModel::expandOrCollapseAll,
                    onExportSaveFile = onRequestCreateDocument,
                    onCopyConfigJson = {
                        val json = viewModel.getExportConfigJsonOrNull()
                        if (json != null) {
                            onCopyToClipboard("ysc_config", json)
                        }
                    },
                    onCopySingleUrl = { url ->
                        onCopyToClipboard("ysc_url", url)
                    }
                )

                AppTab.HISTORY -> HistoryScreen(
                    historyItems = historyList,
                    onRestore = viewModel::restoreHistory,
                    onDelete = viewModel::deleteHistory
                )
            }
        }
    }
}
