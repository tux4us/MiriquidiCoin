package io.github.tux4us.miriquidicoin.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import io.github.tux4us.miriquidicoin.platform.AppIcon
import io.github.tux4us.miriquidicoin.platform.appIcon
import io.github.tux4us.miriquidicoin.ui.AppViewModel
import io.github.tux4us.miriquidicoin.ui.UiState
import io.github.tux4us.miriquidicoin.data.settings.SupportPrompt
import io.github.tux4us.miriquidicoin.platform.isDesktop
import io.github.tux4us.miriquidicoin.ui.components.GlassBackground
import io.github.tux4us.miriquidicoin.ui.components.SupportDialog
import io.github.tux4us.miriquidicoin.ui.screens.BtcDetailScreen
import io.github.tux4us.miriquidicoin.ui.screens.GainsScreen
import io.github.tux4us.miriquidicoin.ui.screens.MoreScreen
import io.github.tux4us.miriquidicoin.ui.screens.PortfolioScreen
import io.github.tux4us.miriquidicoin.ui.screens.SourcesScreen
import io.github.tux4us.miriquidicoin.ui.screens.TaxScreen
import io.github.tux4us.miriquidicoin.ui.screens.TransactionActions
import io.github.tux4us.miriquidicoin.ui.screens.TransactionsScreen
import io.github.tux4us.miriquidicoin.ui.theme.MqColors

object Routes {
    const val PORTFOLIO = "portfolio"
    const val TRANSACTIONS = "transactions"
    const val GAINS = "gains"
    const val TAX = "tax"
    const val MORE = "more"
    const val BTC_DETAIL = "btc_detail"
    const val SOURCES = "sources"
}

private data class Tab(val route: String, val label: String, val icon: AppIcon)

private val tabs = listOf(
    Tab(Routes.PORTFOLIO, "Portfolio", AppIcon.NAV_PORTFOLIO),
    Tab(Routes.TRANSACTIONS, "Transaktionen", AppIcon.NAV_TRANSACTIONS),
    Tab(Routes.GAINS, "G/V", AppIcon.NAV_GAINS),
    Tab(Routes.TAX, "Steuer", AppIcon.NAV_TAX),
    Tab(Routes.MORE, "Mehr", AppIcon.NAV_MORE),
)

@Composable
fun AppRoot(vm: AppViewModel, support: SupportPrompt) {
    val nav = rememberNavController()
    val state by vm.state.collectAsStateWithLifecycle()
    val year by vm.selectedYear.collectAsStateWithLifecycle()
    val message by vm.messages.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val intraday by vm.intraday.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { vm.onResume() }

    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.consumeMessage() }
    }

    GlassBackground {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MqColors.TextPrimary,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = { if (state is UiState.Ready) GlassBottomBar(nav) },
        ) { padding ->
            when (val s = state) {
                UiState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MqColors.Accent)
                }
                is UiState.Error -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text("Fehler: ${s.message}", color = MqColors.Loss)
                }
                is UiState.Ready -> Box(Modifier.padding(padding).then(DesktopWidth)) {
                  NavHost(nav, startDestination = Routes.PORTFOLIO) {
                    composable(Routes.PORTFOLIO) { PortfolioScreen(s.data, intraday, onNeedIntraday = { vm.loadIntraday(it) }, onRefreshPrices = { vm.syncPrices() }, onOpenBtc = { nav.navigate(Routes.BTC_DETAIL) }, onAddSource = { nav.navigate(Routes.SOURCES) }) }
                    composable(Routes.TRANSACTIONS) { TransactionsScreen(
                        s.data,
                        actions = TransactionActions(
                            confirmLink = vm::confirmLink,
                            confirmAll = vm::confirmAllLinks,
                            rejectLink = vm::rejectLink,
                            override = vm::setTypeOverride,
                            bulkOverride = vm::setTypeOverrides,
                            rematch = vm::rematch,
                            acknowledge = vm::setAcknowledged,
                        ),
                    ) }
                    composable(Routes.GAINS) { GainsScreen(s.data, year, vm::selectYear) }
                    composable(Routes.TAX) { TaxScreen(s.data, year, vm::selectYear, onExportCsv = vm::exportTaxCsv, onExportPdf = vm::exportPdf) }
                    composable(Routes.MORE) { MoreScreen(s.data, vm, onOpenSources = { nav.navigate(Routes.SOURCES) }) }
                    composable(Routes.BTC_DETAIL) { BtcDetailScreen(s.data, onBack = { nav.popBackStack() }) }
                    composable(Routes.SOURCES) { SourcesScreen(s.data, vm, onBack = { nav.popBackStack() }) }
                  }
                  busy?.let { BusyBanner(it, Modifier.align(Alignment.TopCenter)) }
                  // Buy-Me-a-Coffee-Hinweis: einmalig nach jedem Update
                  var showSupport by rememberSaveable { mutableStateOf(false) }
                  LaunchedEffect(Unit) { if (support.consumeShouldShow()) showSupport = true }
                  if (showSupport) SupportDialog(onDismiss = { showSupport = false })
                }
            }
        }
    }
}

/** Im breiten Desktop-Fenster bleibt der Inhalt gut lesbar in der Mitte; auf Android unverändert. */
private val DesktopWidth: Modifier =
    if (isDesktop) Modifier.fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 1040.dp) else Modifier

@Composable
private fun BusyBanner(text: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(MqColors.Background.copy(alpha = 0.92f))
            .border(1.dp, MqColors.Accent.copy(alpha = 0.5f), shape)
            .padding(12.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MqColors.TextPrimary, maxLines = 2)
        androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), color = MqColors.Accent, trackColor = MqColors.GlassFillStrong)
    }
}

@Composable
private fun GlassBottomBar(nav: NavHostController) {
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route
    val shape = RoundedCornerShape(26.dp)
    Row(
        Modifier
            .navigationBarsPadding()
            .then(DesktopWidth)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(MqColors.Background.copy(alpha = 0.72f))
            .background(MqColors.GlassFill)
            .border(1.dp, MqColors.GlassBorder, shape)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        for (tab in tabs) {
            val selected = current == tab.route || (tab.route == Routes.PORTFOLIO && current == Routes.BTC_DETAIL)
            val color = if (selected) MqColors.Accent else MqColors.TextTertiary
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable {
                        nav.navigate(tab.route) {
                            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(appIcon(tab.icon), contentDescription = tab.label, tint = color, modifier = Modifier.size(22.dp))
                Text(tab.label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
            }
        }
    }
}
