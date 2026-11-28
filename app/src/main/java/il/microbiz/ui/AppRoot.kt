package il.microbiz.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import il.microbiz.data.Repository
import il.microbiz.ui.screens.BusinessScreen
import il.microbiz.ui.screens.ClientsScreen
import il.microbiz.ui.screens.DocumentScreen
import il.microbiz.ui.screens.DocumentsScreen
import il.microbiz.ui.screens.ExpensesScreen
import il.microbiz.ui.screens.HomeScreen
import il.microbiz.ui.screens.MoreScreen
import il.microbiz.ui.screens.NewDocumentScreen
import il.microbiz.ui.screens.OnboardingScreen
import il.microbiz.ui.screens.ParamsScreen
import il.microbiz.ui.screens.ReportsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import il.microbiz.data.YearParamsJson
import kotlinx.coroutines.flow.flowOf
import il.microbiz.AppLock
import il.microbiz.BackupController
import il.microbiz.BackupStatus
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

private data class Tab(val route: String, val label: String, val glyph: String)
private val tabs = listOf(
    Tab("home", "בית", "⌂"), Tab("docs", "מסמכים", "₪"), Tab("expenses", "הוצאות", "−"),
    Tab("reports", "דוחות", "▤"), Tab("more", "עוד", "⋯"),
)

private data class Records(
    val business: il.microbiz.data.BusinessEntity?,
    val docs: List<il.microbiz.data.DocumentEntity>,
    val expenses: List<il.microbiz.data.ExpenseEntity>,
    val vat: List<il.microbiz.data.VatStatusEntity>,
)

/** null = עדיין טוען. Missing = לא בוצעה הקמה. */
private sealed interface Boot {
    data object Loading : Boot
    data object Missing : Boot
    data class Ready(val summary: Summary) : Boot
}

@Composable
fun AppRoot(repo: Repository, backup: BackupController? = null, lock: AppLock? = null) = MicroBizTheme {
    val boot by produceState<Boot>(Boot.Loading, repo) {
        // החישובים רצים ברקע, והעדכון למסך תמיד על ה-thread הראשי.
        withContext(Dispatchers.Main.immediate) {
            val backupFlow = backup?.status ?: flowOf(BackupStatus(null, null, null, false))
            val records = combine(repo.business, repo.documents, repo.expenses, repo.vatHistory) { b, d, e, v -> Records(b, d, e, v) }
            val extras = combine(repo.filings, repo.payments, backupFlow) { f, p, bs -> Triple(f, p, bs) }
            val overrides = repo.yearParams.map { list -> list.associate { it.year to YearParamsJson.fromJson(it.json) } }
            combine(records, extras, overrides) { r, (f, p, bs), o ->
                if (r.business == null) Boot.Missing
                else Boot.Ready(Summary(r.business, r.docs, r.expenses, f, backup = bs, payments = p, paramOverrides = o, vatChanges = r.vat))
            }.flowOn(Dispatchers.Default).collect { value = it }
        }
    }
    when (val s = boot) {
        Boot.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        Boot.Missing -> OnboardingScreen(repo, backup)
        is Boot.Ready -> Main(repo, s.summary, backup, lock)
    }
}

@Composable
private fun Main(repo: Repository, summary: Summary, backup: BackupController?, lock: AppLock?) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val clients by repo.clients.collectAsState(initial = emptyList())
    Scaffold(
        bottomBar = {
            if (tabs.any { it.route == route }) NavigationBar {
                tabs.forEach { t ->
                    NavigationBarItem(
                        selected = route == t.route,
                        onClick = { nav.navigate(t.route) { popUpTo("home"); launchSingleTop = true } },
                        icon = { Text(t.glyph) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { pad ->
        NavHost(nav, startDestination = "home", modifier = Modifier.padding(pad).consumeWindowInsets(pad).imePadding()) {
            composable("home") { HomeScreen(summary, nav) }
            composable("docs") { DocumentsScreen(summary, nav) }
            composable("expenses") { ExpensesScreen(repo, summary) }
            composable("reports") { ReportsScreen(repo, summary) }
            composable("more") { MoreScreen(repo, summary, nav, backup, lock) }
            composable("doc/new?paysFor={paysFor}", arguments = listOf(navArgument("paysFor") { type = NavType.LongType; defaultValue = -1L })) {
                NewDocumentScreen(repo, summary, clients, nav, paysFor = it.arguments?.getLong("paysFor")?.takeIf { id -> id > 0 })
            }
            composable("doc/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                DocumentScreen(repo, summary, it.arguments!!.getLong("id"), nav)
            }
            composable("clients") { ClientsScreen(repo, summary, clients, nav) }
            composable("params") { ParamsScreen(repo, summary, nav) }
            composable("business") { BusinessScreen(repo, summary.business, nav, summary) }
        }
    }
}

fun NavHostController.openDoc(id: Long) = navigate("doc/$id")
