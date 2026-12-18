package com.wisdomose.journalbuddy.ui.main

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.data.UuidV7
import com.wisdomose.journalbuddy.data.sync.Syncer
import com.wisdomose.journalbuddy.ui.accounts.AccountDetailScreen
import com.wisdomose.journalbuddy.ui.accounts.AccountsScreen
import com.wisdomose.journalbuddy.ui.analytics.AnalyticsScreen
import com.wisdomose.journalbuddy.ui.appContainer
import com.wisdomose.journalbuddy.ui.calendar.CalendarScreen
import com.wisdomose.journalbuddy.ui.compare.CompareScreen
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.dashboard.DashboardScreen
import com.wisdomose.journalbuddy.ui.log.LogTradeSheet
import com.wisdomose.journalbuddy.ui.more.FolderScreen
import com.wisdomose.journalbuddy.ui.more.MoreScreen
import com.wisdomose.journalbuddy.ui.navigation.rememberNavMotion
import com.wisdomose.journalbuddy.ui.playbook.PlaybookScreen
import com.wisdomose.journalbuddy.ui.playbook.SetupScreen
import com.wisdomose.journalbuddy.ui.playbook.VariantScreen
import com.wisdomose.journalbuddy.ui.reports.ReportScreen
import com.wisdomose.journalbuddy.ui.reports.ReportsScreen
import com.wisdomose.journalbuddy.ui.review.DailyReviewScreen
import com.wisdomose.journalbuddy.ui.search.SearchScreen
import com.wisdomose.journalbuddy.ui.settings.ChangePasswordScreen
import com.wisdomose.journalbuddy.ui.settings.SecurityScreen
import com.wisdomose.journalbuddy.ui.settings.SettingsScreen
import com.wisdomose.journalbuddy.ui.theme.JbColors
import com.wisdomose.journalbuddy.ui.trade.TradeDetailScreen
import com.wisdomose.journalbuddy.ui.trades.TradesScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.serialization.Serializable

// The signed-in app's routes, inside [MainShell]'s own NavHost. Strings only: no enum arguments to keep.
@Serializable data object DashboardRoute
@Serializable data object TradesRoute
@Serializable data object CalendarRoute
@Serializable data object MoreRoute
@Serializable data class TradeRoute(val id: String)
@Serializable data object AccountsRoute
@Serializable data class AccountRoute(val id: String)
@Serializable data object SettingsRoute
@Serializable data object SecurityRoute
@Serializable data object ChangePasswordRoute
@Serializable data class FolderRoute(val id: String)
/** A day's review; [date] is the trading day, YYYY-MM-DD. */
@Serializable data class ReviewRoute(val date: String)
@Serializable data object AnalyticsRoute
@Serializable data object SearchRoute
@Serializable data object PlaybookRoute
@Serializable data class SetupRoute(val id: String)
@Serializable data class VariantRoute(val setupId: String, val variantId: String)
/** Compare: [items] as `ComparePick.encode` writes them; [pick] opens the picker first; [setupId] leads in it. */
@Serializable data class CompareRoute(val items: String = "", val pick: Boolean = false, val setupId: String = "")
@Serializable data object ReportsRoute
@Serializable data class ReportRoute(val id: String)

/**
 * What Log trade is opened for: a new trade, an edit, or a copy of one as a new trade. [opening] tells two
 * openings apart, so each gets its own form.
 */
data class LogTradeRequest(val editId: String? = null, val copyOf: String? = null, val opening: String = UuidV7.new()) {
    companion object {
        /** Keeps the open sheet through rotation and other configuration changes. */
        val Saver: Saver<LogTradeRequest?, Any> = listSaver(
            save = { r -> if (r == null) emptyList() else listOf(r.opening, r.editId.orEmpty(), r.copyOf.orEmpty()) },
            restore = { v -> if (v.size < 3) null else LogTradeRequest(v[1].ifEmpty { null }, v[2].ifEmpty { null }, v[0]) },
        )
    }
}

/**
 * Holds the form of each open Log trade sheet outside the composition, so it lives through rotation; a
 * sheet's form is cleared when the sheet closes, and all of them when the signed-in app goes away.
 */
class SheetForms : ViewModel() {
    private val stores = mutableMapOf<String, ViewModelStore>()

    fun owner(key: String): ViewModelStoreOwner {
        val store = stores.getOrPut(key) { ViewModelStore() }
        return object : ViewModelStoreOwner { override val viewModelStore = store }
    }

    fun clear(key: String) {
        stores.remove(key)?.clear()
    }

    override fun onCleared() {
        stores.values.forEach { it.clear() }
        stores.clear()
    }
}

/** Things any signed-in screen can ask of the shell. */
class ShellActions(
    val logTrade: (LogTradeRequest) -> Unit,
    val openTrade: (String) -> Unit,
    val signedOut: () -> Unit,
    val addPasskey: () -> Unit,
)

val LocalShell = staticCompositionLocalOf<ShellActions> { error("no shell") }

private enum class Tab(@DrawableRes val icon: Int, val label: Int, val route: Any) {
    Home(JbIcons.layoutGrid, R.string.tab_home, DashboardRoute),
    Trades(JbIcons.list, R.string.tab_trades, TradesRoute),
    Calendar(JbIcons.calendar, R.string.tab_calendar, CalendarRoute),
    More(JbIcons.menu, R.string.tab_more, MoreRoute),
}

private fun NavDestination.isTabRoot() =
    hasRoute(DashboardRoute::class) || hasRoute(TradesRoute::class) || hasRoute(CalendarRoute::class) || hasRoute(MoreRoute::class)

/**
 * The signed-in app (PLAN.md §8): four tabs and Log trade in the middle of the tab bar, as the frames have
 * it. Starts the sync work too: a sync when it opens, every [Syncer.FOREGROUND_INTERVAL_MILLIS] while it
 * is in front, and when the connection comes back (PLAN.md §9).
 */
@Composable
fun MainShell(onSignedOut: () -> Unit, onAddPasskey: () -> Unit) {
    val container = appContainer()
    val nav = rememberNavController()
    var logTrade by rememberSaveable(stateSaver = LogTradeRequest.Saver) { mutableStateOf<LogTradeRequest?>(null) }
    val forms = viewModel { SheetForms() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(Unit) {
        container.syncer.checkOwner { container.wipeJournal() }
        container.syncer.kick()
    }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                container.syncer.syncNow()
                delay(Syncer.FOREGROUND_INTERVAL_MILLIS)
            }
        }
    }
    LaunchedEffect(Unit) {
        container.network.online.drop(1).distinctUntilChanged().filter { it }.collect {
            container.syncer.syncNow()
            container.syncer.kick()
        }
    }

    val actions = remember {
        ShellActions(
            logTrade = { logTrade = it },
            openTrade = { nav.navigate(TradeRoute(it)) },
            signedOut = onSignedOut,
            addPasskey = onAddPasskey,
        )
    }
    val entry by nav.currentBackStackEntryAsState()
    val destination = entry?.destination
    val stack by nav.currentBackStack.collectAsState()
    // The tab a pushed screen belongs to: the last tab root under it.
    val activeTab = stack.lastOrNull { it.destination.isTabRoot() }?.destination?.let { d -> Tab.entries.firstOrNull { d.hasRoute(it.route::class) } } ?: Tab.Home

    CompositionLocalProvider(LocalShell provides actions) {
        Column(Modifier.fillMaxSize().background(JbColors.rail)) {
            Box(Modifier.weight(1f)) { ShellNavHost(nav) }
            // Trade detail and Daily review have their own foot instead of the tab bar, as their frames do.
            if (destination?.hasRoute(TradeRoute::class) != true && destination?.hasRoute(ReviewRoute::class) != true) {
                TabBar(activeTab, onTab = { nav.goTab(it.route) }, onLogTrade = { logTrade = LogTradeRequest() })
            }
        }
        logTrade?.let { request ->
            // Each opening gets its own form, kept through rotation and cleared when the sheet closes.
            val owner = remember(request.opening) { forms.owner(request.opening) }
            val close = { forms.clear(request.opening); logTrade = null }
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                LogTradeSheet(request, onDismiss = close, onSaved = close)
            }
        }
    }
}

private fun NavHostController.goTab(route: Any) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
private fun ShellNavHost(nav: NavHostController) {
    val motion = rememberNavMotion(nav) { it.isTabRoot() }
    NavHost(
        nav,
        startDestination = DashboardRoute,
        enterTransition = motion.enter,
        exitTransition = motion.exit,
        popEnterTransition = motion.popEnter,
        popExitTransition = motion.popExit,
        predictivePopEnterTransition = motion.predictivePopEnter,
        predictivePopExitTransition = motion.predictivePopExit,
    ) {
        val back: () -> Unit = { nav.popBackStack() }
        composable<DashboardRoute> {
            DashboardScreen(
                onSeeAll = { nav.goTab(TradesRoute) },
                onAccounts = { nav.navigate(AccountsRoute) },
                onSearch = { nav.navigate(SearchRoute) },
            )
        }
        composable<TradesRoute> { TradesScreen() }
        composable<CalendarRoute> { CalendarScreen(onReview = { nav.navigate(ReviewRoute(it.toString())) }) }
        composable<ReviewRoute> { DailyReviewScreen(java.time.LocalDate.parse(it.toRoute<ReviewRoute>().date), onBack = back) }
        composable<MoreRoute> {
            MoreScreen(
                onAccounts = { nav.navigate(AccountsRoute) },
                onSettings = { nav.navigate(SettingsRoute) },
                onFolder = { nav.navigate(FolderRoute(it)) },
                onAnalytics = { nav.navigate(AnalyticsRoute) },
                onPlaybook = { nav.navigate(PlaybookRoute) },
                onCompare = { nav.navigate(CompareRoute(pick = true)) },
                onSearch = { nav.navigate(SearchRoute) },
                onReports = { nav.navigate(ReportsRoute) },
            )
        }
        composable<ReportsRoute> { ReportsScreen(onBack = back, onReport = { nav.navigate(ReportRoute(it)) }) }
        composable<ReportRoute> { ReportScreen(it.toRoute<ReportRoute>().id, onBack = back) }
        composable<SearchRoute> { SearchScreen(onBack = back, onReview = { nav.navigate(ReviewRoute(it)) }) }
        composable<AnalyticsRoute> { AnalyticsScreen(onBack = back) }
        composable<PlaybookRoute> {
            PlaybookScreen(onBack = back, onSetup = { nav.navigate(SetupRoute(it)) }, onCompare = { nav.navigate(CompareRoute(pick = true)) })
        }
        composable<SetupRoute> {
            val id = it.toRoute<SetupRoute>().id
            SetupScreen(
                id, onBack = back, onVariant = { variant -> nav.navigate(VariantRoute(id, variant)) },
                onCompare = { items -> nav.navigate(CompareRoute(items, pick = items.isEmpty(), setupId = id)) },
            )
        }
        composable<CompareRoute> {
            val route = it.toRoute<CompareRoute>()
            CompareScreen(route.items, route.pick, onBack = back, firstSetup = route.setupId.ifEmpty { null })
        }
        composable<VariantRoute> {
            val route = it.toRoute<VariantRoute>()
            VariantScreen(route.setupId, route.variantId, onBack = back)
        }
        composable<TradeRoute> { TradeDetailScreen(it.toRoute<TradeRoute>().id, onBack = back) }
        composable<AccountsRoute> { AccountsScreen(onBack = back, onAccount = { id -> nav.navigate(AccountRoute(id)) }) }
        composable<AccountRoute> { AccountDetailScreen(it.toRoute<AccountRoute>().id, onBack = back) }
        composable<SettingsRoute> { SettingsScreen(onBack = back, onSecurity = { nav.navigate(SecurityRoute) }, onChangePassword = { nav.navigate(ChangePasswordRoute) }) }
        composable<SecurityRoute> { SecurityScreen(onBack = back, onChangePassword = { nav.navigate(ChangePasswordRoute) }) }
        composable<ChangePasswordRoute> { ChangePasswordScreen(onBack = back) }
        composable<FolderRoute> { FolderScreen(it.toRoute<FolderRoute>().id, onBack = back) }
    }
}

/** Tab bar p=[8,8,24,8]: tabs 60 wide (icon 20, label 11), Log trade a 48 black circle in the middle. */
@Composable
private fun TabBar(activeTab: Tab, onTab: (Tab) -> Unit, onLogTrade: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(JbColors.app)) {
        com.wisdomose.journalbuddy.ui.components.Divider()
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val tabs = Tab.entries
            tabs.forEachIndexed { i, tab ->
                if (i == 2) {
                    Box(
                        Modifier.size(48.dp).background(JbColors.black, CircleShape).clickable(role = Role.Button, onClick = onLogTrade).testTag("tab-log-trade"),
                        contentAlignment = Alignment.Center,
                    ) { LucideIcon(JbIcons.plus, JbColors.onBlack, 22.dp, stringResource(R.string.tab_log_trade)) }
                }
                val active = tab == activeTab
                val color = if (active) JbColors.text else JbColors.dim
                Column(
                    Modifier.width(60.dp).clickable(role = Role.Tab) { onTab(tab) }.testTag("tab-${tab.name.lowercase()}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    LucideIcon(tab.icon, color, 20.dp)
                    Text(stringResource(tab.label), style = text(11, if (active) FontWeight.Medium else FontWeight.Normal, color))
                }
            }
        }
    }
}
