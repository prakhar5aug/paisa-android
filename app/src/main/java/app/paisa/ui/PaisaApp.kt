package app.paisa.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController

private enum class Tab(val route: String, val label: String, val icon: ImageVector, val emptyText: String) {
    HOME("home", "Home", Icons.Outlined.Home,
        "This month's spend, income and savings rate will show here once your first SMS or statement is added."),
    LEDGER("ledger", "Ledger", Icons.AutoMirrored.Outlined.ReceiptLong,
        "No transactions yet. Bank and card SMS will start appearing here in the next update."),
    BUDGET("budget", "Budget", Icons.Outlined.PieChart,
        "Your monthly budgets and yearly policies will be set up here."),
    WEALTH("wealth", "Wealth", Icons.Outlined.AccountBalance,
        "Bank balances, investments, EPF, NPS, PPF and loans will add up here."),
    SETTINGS("settings", "Settings", Icons.Outlined.Settings,
        "Sources, rules and household members will be managed here."),
}

@Composable
fun PaisaApp() {
    LastCrashDialog()
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route
    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = current == tab.route,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = Tab.HOME.route, modifier = Modifier.padding(padding)) {
            Tab.entries.forEach { tab ->
                composable(tab.route) {
                    when (tab) {
                        Tab.HOME -> HomeScreen()
                        Tab.LEDGER -> LedgerScreen()
                        Tab.BUDGET -> BudgetScreen()
                        Tab.SETTINGS -> SettingsScreen()
                        else -> EmptyState(tab.label, tab.emptyText)
                    }
                }
            }
        }
    }
}

/** No sample data: every screen starts empty and says what will fill it. */
@Composable
private fun EmptyState(title: String, text: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp),
        )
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
        Text("Paisa is locked", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 16.dp))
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
        title = { Text("Paisa closed unexpectedly last time") },
        text = { Text("Share the error report so it can be fixed. It contains no SMS or amounts.") },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_SUBJECT, "Paisa error report")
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
