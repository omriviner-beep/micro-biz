package il.microbiz.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import il.microbiz.data.BusinessEntity
import il.microbiz.data.ClientEntity
import il.microbiz.data.Repository
import il.microbiz.domain.BtlStatus
import il.microbiz.domain.IncomeTrack
import il.microbiz.domain.Money
import il.microbiz.domain.Turnover
import il.microbiz.domain.VatStatus
import il.microbiz.AppLock
import il.microbiz.BackupController
import il.microbiz.ui.SecuritySection
import il.microbiz.ui.BackupSection
import il.microbiz.ui.Banner
import il.microbiz.ui.Choice
import il.microbiz.ui.Field
import il.microbiz.ui.KeyValue
import il.microbiz.ui.Note
import il.microbiz.ui.ProfileQuestions
import il.microbiz.ui.ProfileSummary
import il.microbiz.ui.Section
import il.microbiz.ui.Summary
import il.microbiz.ui.Warn
import il.microbiz.ui.shareFile
import il.microbiz.pdf.ReportPdf
import il.microbiz.pdf.Reports
import kotlinx.coroutines.launch

@Composable
fun MoreScreen(repo: Repository, s: Summary, nav: NavHostController, backup: BackupController? = null, lock: AppLock? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("עוד", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Section {
            Link("פרטי העסק ומעמד") { nav.navigate("business") }
            HorizontalDivider()
            Link("לקוחות") { nav.navigate("clients") }
            HorizontalDivider()
            Link("מדריך למשתמש (PDF)") {
                // המדריך ארוז באפליקציה. מעתיקים אותו לתיקייה זמנית כדי לפתוח באפליקציית PDF.
                scope.launch {
                    val f = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        java.io.File(context.cacheDir, "exports/micro-biz-user-guide.pdf").also { out ->
                            out.parentFile?.mkdirs()
                            context.assets.open("user-guide.pdf").use { input -> out.outputStream().use { input.copyTo(it) } }
                        }
                    }
                    shareFile(context, f, "application/pdf", view = true)
                }
            }
        }
        Section("פרמטרים לשנת ${s.year}") {
            KeyValue("תקרת מחזור", Money.format(s.params.turnoverCap, false))
            KeyValue("ניכוי קבוע במסלול זעיר", "${s.params.flatExpenseRate.movePointRight(2).toInt()}%")
            KeyValue("מע״מ", "${s.params.vatRate.movePointRight(2).toInt()}%")
            KeyValue("סף מספר הקצאה היום", s.params.allocationThresholdOn(s.today)?.let { Money.format(it, false) } ?: "-")
            KeyValue("מקדמת ביטוח לאומי מינ׳ / מקס׳", "${Money.format(s.params.btlMinMonthlyAdvance, false)} / ${Money.format(s.params.btlMaxMonthlyAdvance, false)}")
            KeyValue("תנאי עובד עצמאי (הכנסה)", "${Money.format(s.params.btlFullIncome, false)} או ${s.params.btlPartialHours} ש׳ + ${Money.format(s.params.btlPartialIncome, false)}")
            if (s.paramOverrides.containsKey(s.year)) Note("הערכים עודכנו על ידך", il.microbiz.ui.Good)
            else Note("הערכים נאספו בנובמבר 2026 ממקורות שחלקם לא רשמיים. יש לאמת מול רשות המסים וביטוח לאומי.", Warn)
            OutlinedButton(onClick = { nav.navigate("params") }) { Text("עדכון פרמטרים") }
        }
        BackupSection(repo, backup)
        SecuritySection(lock)
        Section("פרטיות") {
            PRIVACY_POINTS.forEach { Note("• $it") }
        }
        Section("אודות") {
            Note("Micro-Biz ${il.microbiz.BuildConfig.VERSION_NAME}")
            Note("האפליקציה אינה קשורה לרשות המסים, למע״מ או לביטוח לאומי, ואינה מגישה דיווחים בשמך. החישובים הם הערכה ואינם מחליפים ייעוץ של רואה חשבון או יועץ מס.")
            Note("האפליקציה אינה רשומה ברשות המסים כתוכנה לניהול חשבונות, ומיועדת לשימוש אישי.")
        }
    }
}

@Composable
private fun Link(text: String, onClick: () -> Unit) =
    Text(text, Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), fontWeight = FontWeight.SemiBold)

@Composable
fun BusinessScreen(repo: Repository, b: BusinessEntity, nav: NavHostController, s: Summary? = null) {
    var name by rememberSaveable { mutableStateOf(b.name) }
    var address by rememberSaveable { mutableStateOf(b.address) }
    var phone by rememberSaveable { mutableStateOf(b.phone) }
    var email by rememberSaveable { mutableStateOf(b.email) }
    var vat by rememberSaveable { mutableStateOf(b.vatStatus) }
    var track by rememberSaveable { mutableStateOf(b.incomeTrack) }
    var btl by rememberSaveable { mutableStateOf(b.btlStatus) }
    var salary by rememberSaveable { mutableStateOf(b.hasSalary) }
    var salaryAmount by rememberSaveable { mutableStateOf(if (b.monthlySalary > 0) Money.plain(b.monthlySalary) else "") }
    var hours by rememberSaveable { mutableStateOf(b.weeklyHours.takeIf { it > 0 }?.toString() ?: "") }
    var btlDeclared by rememberSaveable { mutableStateOf(if (b.btlDeclaredMonthlyIncome > 0) Money.plain(b.btlDeclaredMonthlyIncome) else "") }
    var btlAdvance by rememberSaveable { mutableStateOf(if (b.btlMonthlyAdvance > 0) Money.plain(b.btlMonthlyAdvance) else "") }
    var switchFrom by remember { mutableStateOf(java.time.LocalDate.now()) }
    var switchFirstNo by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val year = java.time.LocalDate.now().year
    var coordinated by rememberSaveable { mutableStateOf(b.taxCoordinationYear == year) }
    val scope = rememberCoroutineScope()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("פרטי העסק", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Section {
            Field("שם העסק", name, { name = it })
            KeyValue("מספר עוסק", b.taxId)
            Note("מספר העוסק מודפס על כל המסמכים ולכן לא ניתן לשינוי.")
            Field("כתובת", address, { address = it })
            Field("טלפון", phone, { phone = it })
            Field("מייל", email, { email = it })
        }
        ProfileQuestions(track, { track = it }, vat, { vat = it }, btl, { btl = it }, hours, { hours = it }, vatChangeWarning = vat != b.vatStatus)
        if (vat != b.vatStatus) Section("מעבר ל${vat.label}") {
            Note("מסמכים שהופקו לפני תאריך המעבר נשארים כמו שהם ונספרים לפי המעמד הקודם. מכאן והלאה יופקו ${if (vat == VatStatus.LICENSED) "חשבוניות מס" else "קבלות"}.")
            il.microbiz.ui.DateField("המעבר בתוקף מ", switchFrom, { switchFrom = it })
            val mainType = b.copy(vatStatus = vat).profile.issuableTypes.first()
            Field("מספר ה${mainType.label} הראשונה (אם כבר הוצאת בפנקס)", switchFirstNo, { switchFirstNo = it.filter(Char::isDigit) }, number = true)
        }
        s?.vatHistory?.changes?.takeIf { it.size > 1 }?.let { changes ->
            Section("היסטוריית מעמד במע״מ") {
                changes.sortedBy { it.first }.forEachIndexed { i, (from, st) ->
                    KeyValue(if (i == 0) "מעמד מקורי" else "מ-${from.format(il.microbiz.ui.dateFmt)}", st.label)
                }
            }
        }
        ProfileSummary(il.microbiz.domain.Profile(vat, track, btl, salary))
        if (btl == BtlStatus.SELF_EMPLOYED) Section("מקדמות ביטוח לאומי") {
            Note("מופיעים בהודעת המקדמות מביטוח לאומי או באזור האישי באתר")
            Field("הכנסה חודשית שדווחה לביטוח לאומי", btlDeclared, { btlDeclared = it }, number = true)
            Field("מקדמה חודשית", btlAdvance, { btlAdvance = it }, number = true)
        }
        Section("משכורת ותיאום מס") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("עובד/ת גם כשכיר/ה", Modifier.weight(1f)); Switch(salary, { salary = it })
            }
            if (salary) {
                Field("משכורת ברוטו לחודש", salaryAmount, { salaryAmount = it }, number = true)
                if (track == IncomeTrack.MICRO) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("ביצעתי תיאום מס לשנת $year", Modifier.weight(1f)); Switch(coordinated, { coordinated = it })
                }
            }
        }
        error?.let { Banner(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                scope.launch {
                    try {
                        if (vat != b.vatStatus) repo.changeVatStatus(vat, switchFrom, switchFirstNo.toLongOrNull())
                    } catch (e: il.microbiz.data.AppException) { error = e.message; return@launch }
                    repo.saveBusiness(
                        b.copy(
                            name = name.trim().ifBlank { b.name }, address = address.trim(), phone = phone.trim(), email = email.trim(),
                            vatStatus = vat, incomeTrack = track, btlStatus = btl, hasSalary = salary,
                            monthlySalary = if (salary) Money.parse(salaryAmount) ?: 0 else 0, weeklyHours = hours.toIntOrNull() ?: 0,
                            btlDeclaredMonthlyIncome = Money.parse(btlDeclared) ?: 0, btlMonthlyAdvance = Money.parse(btlAdvance) ?: 0,
                            taxCoordinationYear = if (salary && coordinated) year else b.taxCoordinationYear?.takeIf { it != year },
                        ),
                    )
                    nav.popBackStack()
                }
            }) { Text("שמירה") }
            OutlinedButton(onClick = { nav.popBackStack() }) { Text("ביטול") }
        }
    }
}

@Composable
fun ClientsScreen(repo: Repository, s: Summary, clients: List<ClientEntity>, nav: NavHostController) {
    var editing by remember { mutableStateOf<ClientEntity?>(null) }
    val scope = rememberCoroutineScope()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("לקוחות", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Button(onClick = { editing = ClientEntity(name = "") }) { Text("＋ לקוח חדש") }
        editing?.let { c ->
            var name by remember(c) { mutableStateOf(c.name) }
            var taxId by remember(c) { mutableStateOf(c.taxId) }
            var phone by remember(c) { mutableStateOf(c.phone) }
            var email by remember(c) { mutableStateOf(c.email) }
            var business by remember(c) { mutableStateOf(c.isBusiness) }
            var relative by remember(c) { mutableStateOf(c.isRelative) }
            Section(if (c.id == 0L) "לקוח חדש" else "עריכת לקוח") {
                Field("שם", name, { name = it })
                Field("ע.מ./ח.פ./ת.ז.", taxId, { taxId = it.filter(Char::isDigit) }, number = true)
                Field("טלפון", phone, { phone = it })
                Field("מייל", email, { email = it })
                Row(verticalAlignment = Alignment.CenterVertically) { Text("הלקוח עוסק", Modifier.weight(1f)); Switch(business, { business = it }) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("קרוב משפחה", Modifier.weight(1f)); Switch(relative, { relative = it }) }
                Note("עריכה כאן לא משנה מסמכים שכבר הופקו.")
                if (c.id != 0L) {
                    val ctx = LocalContext.current
                    OutlinedButton(onClick = {
                        scope.launch { shareFile(ctx, ReportPdf.export(ctx.cacheDir, "client-${c.id}-${s.year}", Reports.client(s, c)), "application/pdf", subject = "כרטסת ${c.name}") }
                    }) { Text("כרטסת לקוח ${s.year} (PDF)") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = name.isNotBlank(), onClick = {
                        scope.launch { repo.saveClient(c.copy(name = name.trim(), taxId = taxId, phone = phone.trim(), email = email.trim(), isBusiness = business, isRelative = relative)); editing = null }
                    }) { Text("שמירה") }
                    OutlinedButton(onClick = { editing = null }) { Text("ביטול") }
                }
            }
        }
        val yearDocs = s.docs.filter { it.date.year == s.year && s.counts(it) }
        clients.forEach { c ->
            val income = yearDocs.filter { it.clientId == c.id }.sumOf { if (it.type.name == "CREDIT_NOTE") -it.net else it.net }
            val share = Turnover.capShare(income, s.ytd.coerceAtLeast(1))
            Column(Modifier.fillMaxWidth().clickable { editing = c }.padding(vertical = 6.dp)) {
                Row { Text(c.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Text(Money.format(income, false)) }
                Note("${"%.1f".format(share * 100)}% מהמחזור${if (c.isBusiness) " · עוסק" else ""}${if (c.isRelative) " · קרוב משפחה" else ""}")
                if (c.isRelative && share > 0.25 && s.profile.isMicro) Note("הכנסה מקרוב משפחה מעל 25% עלולה לפגוע בזכאות לעסק זעיר", Warn)
            }
            HorizontalDivider()
        }
    }
}

/** מדיניות הפרטיות בתוך האפליקציה. הנוסח המלא נמצא ב-docs/privacy-policy.md. */
val PRIVACY_POINTS = listOf(
    "כל הנתונים (פרטי העסק, לקוחות, מסמכים, הוצאות) נשמרים רק במכשיר שלך.",
    "לאפליקציה אין הרשאת אינטרנט. היא לא שולחת נתונים לשום שרת, ואין בה פרסומות, אנליטיקה או מעקב.",
    "מידע יוצא מהמכשיר רק כשאת/ה בוחר/ת לשתף מסמך או גיבוי, ורק לאפליקציה שבחרת (למשל וואטסאפ או מייל).",
    "מחיקת האפליקציה או ניקוי הנתונים שלה מוחקים את כל המידע. כדאי לשמור גיבוי לפני כן, כי החוק מחייב לשמור מסמכים 7 שנים.",
)
