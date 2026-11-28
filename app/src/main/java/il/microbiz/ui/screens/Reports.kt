package il.microbiz.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import il.microbiz.data.Repository
import il.microbiz.domain.BtlStatus
import il.microbiz.domain.Money
import il.microbiz.domain.VatPeriod
import il.microbiz.ui.Accent
import il.microbiz.ui.Banner
import il.microbiz.ui.Good
import il.microbiz.ui.KeyValue
import il.microbiz.ui.Note
import il.microbiz.ui.Section
import il.microbiz.ui.Summary
import il.microbiz.ui.Teal
import il.microbiz.ui.Warn
import il.microbiz.ui.he
import il.microbiz.ui.shareFile
import il.microbiz.pdf.ReportPdf
import il.microbiz.pdf.Reports
import kotlinx.coroutines.launch

private const val TAX_PORTAL = "https://www.gov.il/he/departments/israel_tax_authority/govil-landing-page"

@Composable
fun ReportsScreen(repo: Repository, s: Summary) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val uri = LocalUriHandler.current
    var period by remember { mutableStateOf(VatPeriod.forDate(s.today).previous()) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("דוחות ${s.year}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        // R2: הכנסות לפי חודש
        Section("הכנסות לפי חודש (לפני מע״מ)") {
            MonthBars(s.monthly, s.today.monthValue)
            KeyValue("סה״כ עד היום", Money.format(s.ytd, false), bold = true)
            if (s.business.openingYear == s.year && s.business.openingTurnover > 0) Note("כולל יתרת פתיחה של ${Money.format(s.business.openingTurnover, false)} מלפני האפליקציה")
            KeyValue("צפי שנתי", Money.format(s.forecast, false))
            KeyValue("תקרה", Money.format(s.params.turnoverCap, false))
        }

        // R10: מע״מ דו-חודשי
        if (s.profile.isLicensed) Section("דוח מע״מ דו-חודשי") {
            val r = s.vatFor(period)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { period = period.previous() }) { Text("→") }
                Text(period.label, Modifier.weight(1f).padding(horizontal = 8.dp), fontWeight = FontWeight.Bold)
                OutlinedButton(enabled = period.start <= s.today, onClick = { if (period.next().start <= s.today) period = period.next() }) { Text("←") }
            }
            KeyValue("עסקאות חייבות", Money.format(r.salesNet))
            KeyValue("מע״מ עסקאות", Money.format(r.salesVat))
            KeyValue("תשומות שוטפות (לפני מע״מ)", Money.format(r.inputsNet))
            KeyValue("מע״מ תשומות שוטפות", Money.format(-r.inputsVat))
            KeyValue("מע״מ תשומות ציוד", Money.format(-r.equipmentVat))
            KeyValue(if (r.payable >= 0) "לתשלום" else "להחזר", Money.format(kotlin.math.abs(r.payable)), bold = true, valueColor = Accent)
            val open = !period.end.isBefore(s.today)
            Note(if (open) "טיוטה: התקופה עדיין פתוחה. מועד: ${period.due.he()}" else "מועד הדיווח והתשלום: ${period.due.he()} (בדיווח מקוון לרוב עד ה-19)")
            val filed = s.isFiled(period.key)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    clipboard.setText(AnnotatedString("עסקאות ${Money.plain(r.salesNet)}\nמע״מ עסקאות ${Money.plain(r.salesVat)}\nתשומות ${Money.plain(r.inputsVat)}\nציוד ${Money.plain(r.equipmentVat)}\nלתשלום ${Money.plain(r.payable)}"))
                }) { Text("העתק סכומים") }
                OutlinedButton(onClick = { uri.openUri(TAX_PORTAL) }) { Text("רשות המסים") }
            }
            Button(enabled = !open || filed, onClick = { scope.launch { repo.setFiled(period.key, !filed, r.payable) } }) {
                Text(if (filed) "✓ הוגש ושולם (לחץ לביטול)" else "סמן כהוגש ושולם")
            }
            OutlinedButton(onClick = {
                scope.launch { shareFile(context, ReportPdf.export(context.cacheDir, "vat-${period.key}", Reports.vat(s, period)), "application/pdf", subject = "דוח מע״מ ${period.label}") }
            }) { Text("דוח מע״מ לתקופה (PDF)") }
        }

        // R5: הצהרת עוסק פטור
        if (!s.profile.isLicensed && s.switchedThisYear == null) Section("נתונים להצהרת עוסק פטור") {
            KeyValue("מחזור עסקאות ${s.year} (צפי)", Money.format(s.forecast, false), bold = true)
            Note("מגישים עד 31 בינואר על השנה שעברה")
        }
        s.switchedThisYear?.let { d ->
            Section("מעבר מעמד במע״מ השנה") {
                KeyValue("תאריך המעבר", d.he())
                KeyValue("מחזור בתקופת הפטור", Money.format(s.exemptTurnoverYtd, false))
                KeyValue("מחזור אחרי המעבר", Money.format(s.ytd - s.exemptTurnoverYtd, false))
                KeyValue("סה״כ מחזור השנה", Money.format(s.ytd, false), bold = true)
                Note("תקרת המסלול הזעיר נבדקת על כל מחזור השנה, משני החלקים. איך לדווח למע״מ על תקופת הפטור כדאי לבדוק עם רואה חשבון.")
            }
        }

        // R6: דיווח מקוצר
        if (s.profile.isMicro) Section("נתונים לדיווח המקוצר (עד 31.3.${s.year + 1})") {
            KeyValue("מחזור שנתי (צפי)", Money.format(s.forecast, false))
            KeyValue("ניכוי קבוע 30%", Money.format(-s.taxEstimate.businessTaxable + s.forecast, false))
            KeyValue("הכנסה חייבת מהעסק", Money.format(s.taxEstimate.businessTaxable, false), bold = true)
            KeyValue("ניכוי במקור", Money.format(s.taxEstimate.withheld, false))
            if (s.profile.needsTaxCoordination) {
                if (s.business.taxCoordinationYear == s.year) Note("✓ תיאום מס ${s.year} סומן כבוצע", Good)
                else Banner("עם משכורת, הדיווח המקוצר אפשרי רק אחרי תיאום מס. בלעדיו צריך דוח שנתי מלא. אפשר לסמן ב\"עוד › פרטי העסק\".")
            }
        }

        // R12: הערכת מס עם משכורת
        if (s.profile.hasSalary) Section("הערכת מס: משכורת ועסק") {
            val e = s.taxEstimate
            KeyValue("משכורת שנתית", Money.format(e.salaryAnnual, false))
            KeyValue("הכנסה חייבת מהעסק (צפי)", Money.format(e.businessTaxable, false))
            KeyValue("מס נוסף בגלל העסק", Money.format(e.taxOnBusiness, false))
            KeyValue("נוכה במקור", Money.format(-e.withheld, false))
            KeyValue("הפרשה מומלצת לחודש", Money.format(e.monthlyProvision, false), bold = true, valueColor = Accent)
            if (s.business.monthlySalary == 0L) Banner("לא הוזנה משכורת. אפשר להזין ב\"עוד › פרטי העסק\".")
            if (!s.params.taxBracketsVerified) Note("מדרגות המס בחישוב הן לדוגמה ויש לאמת אותן לשנת ${s.year}. נקודות הזיכוי נוצלו במשכורת.", Warn)
        }

        // R11 / R7: ביטוח לאומי
        Section("ביטוח לאומי") {
            KeyValue("הכנסה חודשית ממוצעת מהעסק", Money.format(s.monthlyBusinessIncome, false))
            if (s.profile.btl == BtlStatus.NOT_MEETING_DEFINITION) {
                val t = s.btlTest
                KeyValue("שעות בשבוע", s.business.weeklyHours.toString())
                KeyValue("20 שעות בשבוע", if (t.meetsFullHours) "כן" else "לא")
                KeyValue("הכנסה של ${Money.format(s.params.btlFullIncome, false)}", if (t.meetsFullIncome) "כן" else "לא")
                KeyValue("12 שעות + ${Money.format(s.params.btlPartialIncome, false)}", if (t.meetsPartial) "כן" else "לא")
                if (t.meetsDefinition) Banner("לפי הנתונים את/ה עומד/ת בתנאי עובד עצמאי. ייתכן שצריך להודיע לביטוח לאומי.")
                else Note("חסרים ${Money.format(t.incomeGap, false)} בחודש${t.hoursGap?.let { " או $it שעות בשבוע" } ?: ""} עד תנאי עובד עצמאי")
                KeyValue("הערכת דמי ביטוח לחודש", if (s.profile.hasSalary) "עד ${Money.format(s.btlEstimate, false)}" else Money.format(s.btlEstimate, false), bold = true)
                if (s.profile.hasSalary) Note("לשכיר/ה המקורות חלוקים אם חל פטור, ולכן ייתכן שהסכום בפועל יהיה ₪0. המעמד והחיוב הסופיים נקבעים בביטוח לאומי.")
            } else {
                BtlTrackingBlock(repo, s)
                Note("מקדמה חודשית מינימלית ב-${s.year}: ${Money.format(s.params.btlMinMonthlyAdvance, false)}.")
            }
        }

        // מקדמות מס הכנסה (במסלול הרגיל, לפי דרישת פקיד השומה)
        if (!s.profile.isMicro) Section("מקדמות מס הכנסה") {
            PaymentsList(repo, s, il.microbiz.data.PaymentKind.TAX_ADVANCE, s.payments.filter { it.kind == il.microbiz.data.PaymentKind.TAX_ADVANCE }, s.taxAdvancesYtd, 0)
        }

        // R1 + R8: ייצוא
        Section("ייצוא") {
            Button(onClick = {
                scope.launch { shareFile(context, ReportPdf.export(context.cacheDir, "annual-${s.year}", Reports.annual(s)), "application/pdf", subject = "סיכום שנתי ${s.year}") }
            }, modifier = Modifier.fillMaxWidth()) { Text("סיכום שנתי לרואה חשבון (PDF)") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    scope.launch { shareFile(context, ReportPdf.export(context.cacheDir, "journal-${s.year}", Reports.journal(s)), "application/pdf", subject = "ספר תקבולים ${s.year}") }
                }) { Text("ספר תקבולים (PDF)") }
                OutlinedButton(onClick = { scope.launch { shareFile(context, repo.exportJournalCsv(), "text/csv", subject = "ספר תקבולים") } }) { Text("CSV") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { scope.launch { shareFile(context, repo.exportZip(), "application/zip", subject = "גיבוי Micro-Biz") } }) { Text("חבילה לרו״ח (ZIP)") }
            }
            Note("ה-ZIP כולל את מסד הנתונים, כל קובצי ה-PDF, ספר תקבולים, הוצאות וטביעות SHA-256. הוא משמש גם כגיבוי.")
        }
        Note("הנתונים להקלדה באתרי הרשויות. החישובים הם הערכה ואינם מחליפים ייעוץ של רואה חשבון.")
    }
}

@Composable
private fun MonthBars(values: List<Long>, currentMonth: Int) {
    val max = values.maxOrNull()?.takeIf { it > 0 } ?: 1
    Row(Modifier.fillMaxWidth().height(110.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        values.forEachIndexed { i, v ->
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth().fillMaxHeight((v.toFloat() / max).coerceAtLeast(0.01f))
                            .background(if (i + 1 == currentMonth) Accent else Teal, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)),
                    )
                }
                Text(VatPeriod.monthName(i + 1).trimEnd('׳'), fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}
