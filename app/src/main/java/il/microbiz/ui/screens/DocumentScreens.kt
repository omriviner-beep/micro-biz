package il.microbiz.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import il.microbiz.data.AppException
import il.microbiz.data.ClientEntity
import il.microbiz.data.DocStatus
import il.microbiz.data.DocumentDraft
import il.microbiz.data.Repository
import il.microbiz.domain.Allocation
import il.microbiz.domain.DocType
import il.microbiz.domain.Money
import il.microbiz.domain.PaymentMethod
import il.microbiz.domain.Vat
import il.microbiz.ui.Banner
import il.microbiz.ui.Choice
import il.microbiz.ui.DateField
import il.microbiz.ui.Field
import il.microbiz.ui.Good
import il.microbiz.ui.KeyValue
import il.microbiz.ui.Note
import il.microbiz.ui.Section
import il.microbiz.ui.Summary
import il.microbiz.ui.Warn
import il.microbiz.ui.he
import il.microbiz.ui.shareFile
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewDocumentScreen(repo: Repository, s: Summary, clients: List<ClientEntity>, nav: NavHostController, paysFor: Long? = null) {
    val types = s.profile.issuableTypes
    // קבלה על חשבונית מס קיימת: הלקוח, התיאור והיתרה ממולאים מהחשבונית.
    val invoice = paysFor?.let { id -> s.docs.firstOrNull { it.id == id } }
    val invoiceLeft = invoice?.let { s.remainingFor(it) } ?: 0L
    var type by rememberSaveable { mutableStateOf(if (invoice != null) DocType.RECEIPT else types.first()) }
    var clientName by rememberSaveable { mutableStateOf(invoice?.clientName ?: "") }
    var clientTaxId by rememberSaveable { mutableStateOf(invoice?.clientTaxId ?: "") }
    var clientIsBusiness by rememberSaveable { mutableStateOf(invoice?.clientIsBusiness ?: false) }
    var clientId by rememberSaveable { mutableStateOf(invoice?.clientId) }
    var description by rememberSaveable { mutableStateOf(invoice?.let { "תשלום עבור ${it.type.label} ${it.displayNumber}" } ?: "") }
    var amount by rememberSaveable { mutableStateOf(invoice?.let { Money.plain(invoiceLeft) } ?: "") }
    var method by rememberSaveable { mutableStateOf(PaymentMethod.BIT) }
    var reference by rememberSaveable { mutableStateOf("") }
    var withholding by rememberSaveable { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val net = Money.parse(amount)
    val vat = if (type.hasVat && net != null) Vat.onNet(net, s.params.vatRate) else 0L
    val needsAllocation = net != null && Allocation.isRequired(s.profile, type, clientIsBusiness, net, date, s.params)
    val hasPayment = type != DocType.TAX_INVOICE
    val matches = clients.filter { clientName.isNotBlank() && it.name.contains(clientName.trim()) && it.name != clientName }.take(5)
    // תיאור וסכום אחרונים של אותו לקוח חוזרים אוטומטית, כדי לחסוך הקלדה ללקוחות קבועים.
    fun pickClient(c: ClientEntity) {
        clientName = c.name; clientTaxId = c.taxId; clientIsBusiness = c.isBusiness; clientId = c.id; menu = false
        s.docs.firstOrNull { it.clientId == c.id && it.type != DocType.CREDIT_NOTE }?.let { last ->
            if (description.isBlank()) description = last.description
            if (amount.isBlank()) amount = Money.plain(last.net)
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("${type.label} חדשה", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        val next by produceState<Long?>(null, type, s.docs.size) { value = repo.nextNumber(type) }
        Note("מספר ${next?.toString()?.padStart(4, '0') ?: ""}")
        if (invoice != null) Banner("קבלה על ${invoice.type.label} ${invoice.displayNumber} · יתרה לתשלום ${Money.format(invoiceLeft)}", MaterialTheme.colorScheme.secondary)
        else if (types.size > 1) Choice(types, type, { it.label }) { type = it }

        ExposedDropdownMenuBox(expanded = menu && matches.isNotEmpty(), onExpandedChange = { menu = it }) {
            OutlinedTextField(
                clientName, { clientName = it; clientId = null; menu = true }, label = { Text("לקוח") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryEditable),
                trailingIcon = { if (matches.isNotEmpty()) ExposedDropdownMenuDefaults.TrailingIcon(menu) },
            )
            ExposedDropdownMenu(expanded = menu && matches.isNotEmpty(), onDismissRequest = { menu = false }) {
                matches.forEach { c -> DropdownMenuItem(text = { Text(c.name) }, onClick = { pickClient(c) }) }
            }
        }
        if (s.profile.isLicensed) {
            Choice(listOf(false, true), clientIsBusiness, { if (it) "הלקוח עוסק" else "לקוח פרטי" }) { clientIsBusiness = it }
            if (clientIsBusiness) Field("ע.מ./ח.פ. של הלקוח", clientTaxId, { clientTaxId = it.filter(Char::isDigit) }, number = true)
        }
        Field("תיאור", description, { description = it })
        Field(if (type.hasVat) "סכום לפני מע״מ" else "סכום", amount, { amount = it }, number = true)
        if (type.hasVat && net != null) Section {
            KeyValue("לפני מע״מ", Money.format(net))
            KeyValue("מע״מ ${s.params.vatRate.movePointRight(2).toInt()}%", Money.format(vat))
            KeyValue("סה״כ", Money.format(net + vat), bold = true)
        }
        if (hasPayment) {
            Text("אמצעי תשלום", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Choice(PaymentMethod.entries, method, { it.label }) { method = it }
            Field("אסמכתא (מס׳ העברה, צ׳ק, אישור)", reference, { reference = it })
        }
        if (clientIsBusiness) Field("ניכוי במקור (אם נוכה)", withholding, { withholding = it }, number = true)
        DateField(if (hasPayment) "תאריך התשלום" else "תאריך", date, { date = it })
        when {
            needsAllocation -> Banner("הלקוח עוסק והסכום מעל ${Money.format(s.params.allocationThresholdOn(date) ?: 0, false)} לפני מע״מ, ולכן יידרש מספר הקצאה. אחרי ההפקה תוכל/י להזין אותו במסך המסמך.")
            s.profile.isLicensed && net != null && clientIsBusiness -> Note("מתחת לסף מספר ההקצאה")
        }
        error?.let { Banner(it) }
        Button(
            enabled = !busy,
            onClick = {
                busy = true; error = null
                scope.launch {
                    try {
                        val doc = repo.issue(
                            DocumentDraft(type, date, clientId, clientName, clientTaxId, clientIsBusiness, description, net,
                                if (hasPayment) method else null, reference, Money.parse(withholding) ?: 0, paysForId = invoice?.id),
                        )
                        nav.popBackStack()
                        nav.navigate("doc/${doc.id}")
                    } catch (e: AppException) { error = e.message } catch (e: Exception) { error = "שגיאה בהפקה: ${e.message}" } finally { busy = false }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("הפק ${type.label}") }
        Note("אחרי ההפקה אי אפשר לערוך את המסמך. תיקון נעשה ב${if (s.profile.correctsWithCreditNote) "חשבונית זיכוי" else "ביטול עם סיבה"}.")
    }
}

@Composable
fun DocumentScreen(repo: Repository, s: Summary, id: Long, nav: NavHostController) {
    val doc by repo.document(id).collectAsState(initial = null)
    val credits by repo.creditsFor(id).collectAsState(initial = emptyList())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf<String?>(null) } // credit | cancel | allocation
    var amount by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val d = doc ?: return Note("טוען…")
    val original = (d.creditForId ?: d.paysForId)?.let { cid -> s.docs.firstOrNull { it.id == cid } }
    val payments = s.docs.filter { it.paysForId == d.id }
    val left = s.remainingFor(d)
    val creditedNet = credits.sumOf { it.net }
    val pdf = repo.pdfFile(d)

    fun run(block: suspend () -> Unit) = scope.launch {
        error = null
        try { block(); mode = null; amount = ""; text = "" } catch (e: AppException) { error = e.message } catch (e: Exception) { error = e.message }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("${d.type.label} ${d.displayNumber}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (d.status == DocStatus.CANCELLED) Banner("בוטל: ${d.cancelReason}")
        if (creditedNet > 0) Banner("זוכה בסך ${Money.format(creditedNet)} לפני מע״מ", Warn)
        if (d.allocationPending) Banner("ממתין למספר הקצאה")
        Section {
            KeyValue("תאריך", d.date.he())
            KeyValue("לקוח", d.clientName)
            if (d.clientTaxId.isNotBlank()) KeyValue("ע.מ. לקוח", d.clientTaxId)
            KeyValue("תיאור", d.description)
            if (original != null) KeyValue(if (d.type == DocType.CREDIT_NOTE) "מזכה את" else "עבור", "${original.type.label} ${original.displayNumber}")
            if (d.type.hasVat) {
                KeyValue("לפני מע״מ", Money.format(d.net))
                KeyValue("מע״מ ${d.vatRateBp / 100}%", Money.format(d.vat))
            }
            KeyValue("סה״כ", Money.format(d.total), bold = true)
            d.paymentMethod?.let { KeyValue("התקבל", it.label + if (d.reference.isNotBlank()) " · ${d.reference}" else "") }
            if (d.withholding > 0) KeyValue("ניכוי במקור", Money.format(d.withholding))
            d.allocationNo?.let { KeyValue("מספר הקצאה", it) }
            d.sha256?.let { Note("טביעת SHA-256: ${it.take(16)}…") }
        }
        if (d.type == DocType.TAX_INVOICE && d.status == DocStatus.ISSUED) Section("תשלום") {
            KeyValue("שולם", Money.format(payments.filter { it.status == DocStatus.ISSUED }.sumOf { it.total }))
            KeyValue("יתרה לתשלום", Money.format(left), bold = true, valueColor = if (left > 0) Warn else Good)
            payments.forEach { p -> DocRow(p) { nav.navigate("doc/${p.id}") } }
            if (left > 0) Button(onClick = { nav.navigate("doc/new?paysFor=${d.id}") }, modifier = Modifier.fillMaxWidth()) { Text("הפקת קבלה על תשלום") }
        }
        if (pdf != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { shareFile(context, pdf, "application/pdf", subject = "${d.type.label} ${d.displayNumber}") }) { Text("שיתוף") }
            OutlinedButton(onClick = { shareFile(context, pdf, "application/pdf", view = true) }) { Text("צפייה ב-PDF") }
        }

        if (d.allocationPending) Section("מספר הקצאה") {
            Note("1. העתק/י את הנתונים: חשבונית ${d.displayNumber}, ${d.date.he()}, לקוח ${d.clientTaxId}, לפני מע״מ ${Money.plain(d.net)}, מע״מ ${Money.plain(d.vat)}")
            Note("2. בקש/י מספר באזור האישי באתר רשות המסים (\"בקשה למספר הקצאה לחשבונית מס\")")
            Field("3. מספר ההקצאה שהתקבל", text, { text = it }, number = true)
            Button(onClick = { run { repo.setAllocation(d.id, text) } }) { Text("שמור והפק PDF מעודכן") }
        }

        val canCredit = d.type.hasVat && d.type != DocType.CREDIT_NOTE && d.status == DocStatus.ISSUED && creditedNet < d.net
        val canCancel = !d.type.hasVat && d.status == DocStatus.ISSUED && !s.profile.isLicensed
        when (mode) {
            "credit" -> Section("חשבונית זיכוי") {
                Note("תופק חשבונית זיכוי חדשה שמפנה ל-${d.displayNumber}. שני המסמכים נשארים בספרים.")
                Field("סכום הזיכוי לפני מע״מ (עד ${Money.plain(d.net - creditedNet)})", amount, { amount = it }, number = true)
                Field("סיבה", text, { text = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(colors = ButtonDefaults.buttonColors(containerColor = Warn), onClick = {
                        run { val c = repo.issueCredit(d.id, Money.parse(amount), text); nav.navigate("doc/${c.id}") }
                    }) { Text("הפק חשבונית זיכוי") }
                    TextButton(onClick = { mode = null }) { Text("ביטול") }
                }
            }
            "cancel" -> Section("ביטול קבלה") {
                Note("הקבלה תסומן \"בוטלה\" ותישאר ברצף. המספר לא ישמש שוב, והסכום יורד מהמחזור.")
                Field("סיבה", text, { text = it })
                Button(colors = ButtonDefaults.buttonColors(containerColor = Warn), onClick = { run { repo.cancel(d.id, text) } }) { Text("אישור ביטול") }
            }
            else -> {
                if (canCredit) OutlinedButton(onClick = { mode = "credit"; amount = Money.plain(d.net - creditedNet) }, modifier = Modifier.fillMaxWidth()) { Text("הפקת חשבונית זיכוי") }
                if (canCancel) OutlinedButton(onClick = { mode = "cancel" }, modifier = Modifier.fillMaxWidth()) { Text("ביטול קבלה") }
            }
        }
        if (credits.isNotEmpty()) Section("זיכויים") {
            credits.forEach { c -> DocRow(c) { nav.navigate("doc/${c.id}") } }
        }
        error?.let { Banner(it) }
        if (d.status == DocStatus.ISSUED && !d.allocationPending && creditedNet == 0L) Note("המסמך הופק ונשמר. אין אפשרות עריכה.", Good)
    }
}
