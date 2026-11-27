package il.microbiz.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import il.microbiz.data.AppException
import il.microbiz.data.PaymentEntity
import il.microbiz.data.PaymentKind
import il.microbiz.data.Repository
import il.microbiz.domain.Money
import il.microbiz.domain.VatPeriod
import il.microbiz.ui.Banner
import il.microbiz.ui.DateField
import il.microbiz.ui.Field
import il.microbiz.ui.Good
import il.microbiz.ui.KeyValue
import il.microbiz.ui.Note
import il.microbiz.ui.Summary
import il.microbiz.ui.Warn
import il.microbiz.ui.he
import kotlinx.coroutines.launch
import java.time.LocalDate

/** מעקב מקדמות לעובד עצמאי בביטוח לאומי: הכנסה מדווחת מול בפועל, ותשלומים. */
@Composable
fun BtlTrackingBlock(repo: Repository, s: Summary) {
    val b = s.business
    if (b.btlDeclaredMonthlyIncome > 0) {
        KeyValue("הכנסה חודשית שדווחה לביטוח לאומי", Money.format(b.btlDeclaredMonthlyIncome, false))
        val gap = s.btlGap
        if (gap != null) {
            val color = if (kotlin.math.abs(gap) > 15) Warn else Good
            KeyValue("פער מול בפועל", "${Money.LRM}${if (gap > 0) "+" else ""}$gap%", valueColor = color)
            if (kotlin.math.abs(gap) > 15) Note(
                if (gap > 0) "ההכנסה בפועל גבוהה ממה שדווח, ולכן צפוי חוב בסוף השנה. אפשר לעדכן את ההכנסה הצפויה באזור האישי בביטוח לאומי (פעם ברבעון)."
                else "ההכנסה בפועל נמוכה ממה שדווח, ולכן את/ה משלם/ת יותר מהנדרש. עדכון יקטין את המקדמות.",
                Warn,
            )
        }
    } else {
        Note("כדי להשוות להכנסה בפועל, הזן/י את ההכנסה שדווחה לביטוח לאומי ואת סכום המקדמה ב\"עוד › פרטי העסק\".")
    }
    if (b.btlMonthlyAdvance > 0) KeyValue("מקדמה חודשית", Money.format(b.btlMonthlyAdvance, false))
    PaymentsList(repo, s, PaymentKind.BTL, s.btlPayments, s.btlPaidYtd, b.btlMonthlyAdvance)
    if (s.btlMissingMonths.isNotEmpty()) Note("לא נרשם תשלום עבור: ${s.btlMissingMonths.joinToString(", ") { VatPeriod.monthName(it) }}", Warn)
}

/** רשימת תשלומים מסוג אחד, עם הוספה ומחיקה. */
@Composable
fun PaymentsList(repo: Repository, s: Summary, kind: PaymentKind, list: List<PaymentEntity>, paidYtd: Long, suggested: Long) {
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var amount by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var error by remember { mutableStateOf<String?>(null) }
    var toDelete by remember { mutableStateOf<PaymentEntity?>(null) }

    KeyValue("שולם ב-${s.year}", Money.format(paidYtd, false), bold = true)
    list.filter { it.date.year == s.year }.take(12).forEach { p ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${p.date.he()}${if (p.note.isNotBlank()) " · ${p.note}" else ""}", Modifier.weight(1f))
            Text(Money.format(p.amount, false))
            TextButton(onClick = { toDelete = p }) { Text("מחק") }
        }
    }
    if (adding) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Field("סכום ששולם", amount, { amount = it }, number = true)
        DateField("תאריך התשלום", date, { date = it })
        error?.let { Banner(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                scope.launch {
                    try { repo.addPayment(kind, date, Money.parse(amount)); adding = false; error = null } catch (e: AppException) { error = e.message }
                }
            }) { Text("שמירה") }
            OutlinedButton(onClick = { adding = false }) { Text("ביטול") }
        }
    } else OutlinedButton(onClick = {
        amount = if (suggested > 0) Money.plain(suggested) else ""
        date = LocalDate.now(); adding = true
    }) { Text("＋ רישום תשלום ${kind.label}") }

    toDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("מחיקת תשלום") },
            text = { Text("למחוק את התשלום מ-${p.date.he()} בסך ${Money.format(p.amount)}?") },
            confirmButton = { TextButton(onClick = { scope.launch { repo.deletePayment(p.id) }; toDelete = null }) { Text("מחיקה", color = Warn) } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("ביטול") } },
        )
    }
}
