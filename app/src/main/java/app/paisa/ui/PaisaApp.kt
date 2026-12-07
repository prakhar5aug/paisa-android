package app.paisa.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import app.paisa.data.PlanStore
import app.paisa.data.SampleMode
import app.paisa.sms.SmsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController

/** Ledger from SMS, Dashboard for spending and budgets, Wealth for balances, savings and loans. */
private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    LEDGER("ledger", "Ledger", Icons.AutoMirrored.Outlined.ReceiptLong),
    DASHBOARD("dashboard", "Dashboard", Icons.Outlined.Dashboard),
    WEALTH("wealth", "Wealth", Icons.Outlined.AccountBalance),
    SETTINGS("settings", "Settings", Icons.Outlined.Settings),
}

@Composable
fun PaisaApp() {
    LastCrashDialog()
    val context = androidx.compose.ui.platform.LocalContext.current
    val sample = SampleMode.active
    // First run shows the setup steps. Phones that already have SMS or a sheet link skip them.
    var needsSetup by remember(sample) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(sample) {
        needsSetup = if (sample) false else withContext(Dispatchers.IO) {
            runCatching {
                val plan = PlanStore.real(context)
                val done = plan.setting(PlanStore.SETUP_DONE) != null
                val existing = !plan.setting(PlanStore.SYNC_URL).isNullOrBlank() || SmsStore.real(context).count() > 0
                if (!done && existing) plan.setSetting(PlanStore.SETUP_DONE, "1")
                !done && !existing
            }.getOrDefault(false)
        }
    }
    when (needsSetup) {
        null -> return
        true -> { SetupScreen(onDone = { needsSetup = false }); return }
        false -> Unit
    }
    key(sample) { MainTabs(sample) }
}

/** A strip at the top while sample data is shown, with the way back to the user's own data. */
@Composable
private fun SampleBanner() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Sample data: made-up numbers. Your own data is safe.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { scope.launch(Dispatchers.IO) { SampleMode.exit(context) } }) { Text("Exit") }
        }
    }
}

@Composable
private fun MainTabs(sample: Boolean) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route
    fun go(tab: Tab) = nav.navigate(tab.route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
    Scaffold(
        topBar = { if (sample) SampleBanner() },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = current == tab.route,
                        onClick = { go(tab) },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = Tab.LEDGER.route, modifier = Modifier.padding(padding)) {
            Tab.entries.forEach { tab ->
                composable(tab.route) {
                    when (tab) {
                        Tab.LEDGER -> LedgerScreen()
                        Tab.DASHBOARD -> DashboardScreen(onOpenLedger = { go(Tab.LEDGER) })
                        Tab.WEALTH -> WealthScreen()
                        Tab.SETTINGS -> SettingsScreen()
                    }
                }
            }
        }
    }
}

@Composable
fun LockedScreen(onUnlock: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.Lock, contentDescription = null)
        Text("Amanat is locked", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 16.dp))
        Button(onClick = onUnlock, modifier = Modifier.padding(top = 24.dp)) { Text("Unlock") }
    }
}

/** After a crash, offers to share the saved stack trace so it can be fixed. */
@Composable
private fun LastCrashDialog() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var trace by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(app.paisa.CrashLog.read(context)) }
    val text = trace ?: return
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { app.paisa.CrashLog.clear(context); trace = null },
        title = { Text("Amanat closed unexpectedly last time") },
        text = { Text("Share the error report so it can be fixed. It contains no SMS or amounts.") },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_SUBJECT, "Amanat error report")
                    putExtra(android.content.Intent.EXTRA_TEXT, text)
                }
                context.startActivity(android.content.Intent.createChooser(send, "Share error report"))
                app.paisa.CrashLog.clear(context)
                trace = null
            }) { Text("Share report") }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = { app.paisa.CrashLog.clear(context); trace = null }) { Text("Dismiss") }
        },
    )
}
