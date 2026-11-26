package il.microbiz.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import il.microbiz.data.AppException
import il.microbiz.data.ExpenseCategory
import il.microbiz.data.Repository
import il.microbiz.domain.Money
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
import il.microbiz.ui.he
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun ExpensesScreen(repo: Repository, s: Summary) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf<ExpenseCategory?>(null) }
    val scope = rememberCoroutineScope()
    val list = s.expenses.filter { filter == null || it.category == filter }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("הוצאות", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Note(
                when {
                    s.profile.isLicensed -> "מע״מ התשומות מכל חשבונית ספק מקוזז בדיווח הדו-חודשי. במס הכנסה מנוכים 30% קבוע."
                    s.profile.isMicro -> "במסלול זעיר הרישום לא חובה. הוא עוזר לבדוק אם ניכוי של 30% משתלם."
                    else -> "במסלול הרגיל ההוצאות מוכרות לפי בפועל, ולכן הרישום ושמירת המסמכים חובה."
                },
            )
        }
        if (s.profile.isMicro) item {
            Section("השוואת מסלול") {
                KeyValue("ניכוי 30% מהמחזור", Money.format(s.flatDeduction, false))
                KeyValue("הוצאות בפועל השנה (לפני מע״מ)", Money.format(s.expensesYtd, false))
                val diff = s.flatDeduction - s.expensesYtd
                if (diff >= 0) Note("המסלול הזעיר משתלם לך ב-${Money.format(diff, false)}", Good)
                else Note("ההוצאות בפועל עברו את 30%. כדאי לבדוק עם רואה חשבון אם המסלול הרגיל משתלם יותר.")
            }
        }
        item {
            if (adding) AddExpense(repo, s) { adding = false }
            else Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text("＋ הוצאה חדשה") }
        }
        item { Choice(listOf<ExpenseCategory?>(null) + ExpenseCategory.entries, filter, { it?.label ?: "הכול" }) { filter = it } }
        item { Note("${list.size} הוצאות · ${Money.format(list.sumOf { it.gross }, false)} כולל מע״מ · מע״מ תשומות ${Money.format(list.sumOf { it.vat }, false)}") }
        items(list, key = { it.id }) { e ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(e.supplier, fontWeight = FontWeight.SemiBold)
                    Note("${e.date.he()} · ${e.category.label}${if (e.docNo.isNotBlank()) " · ${e.docNo}" else ""}")
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(Money.format(e.gross), fontWeight = FontWeight.Bold)
                    if (e.vat > 0) Note("מע״מ ${Money.format(e.vat)}")
                }
                TextButton(onClick = { scope.launch { repo.deleteExpense(e.id) } }) { Text("מחק") }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun AddExpense(repo: Repository, s: Summary, onDone: () -> Unit) {
    var supplier by rememberSaveable { mutableStateOf("") }
    var docNo by rememberSaveable { mutableStateOf("") }
    var gross by rememberSaveable { mutableStateOf("") }
    var vatText by rememberSaveable { mutableStateOf("") }
    var vatTouched by rememberSaveable { mutableStateOf(false) }
    var category by rememberSaveable { mutableStateOf(ExpenseCategory.MATERIALS) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val grossValue = Money.parse(gross)
    // ברירת המחדל: חילוץ 18% מהסכום הכולל. אפשר לתקן ידנית (למשל ספק פטור, בלי מע״מ).
    val autoVat = if (s.profile.isLicensed && grossValue != null) Vat.fromGross(grossValue, s.params.vatRate) else 0L
    Section("הוצאה חדשה") {
        Field("ספק", supplier, { supplier = it })
        Field("מס׳ חשבונית ספק", docNo, { docNo = it })
        Field("סכום כולל", gross, { gross = it }, number = true)
        if (s.profile.isLicensed) {
            Field("מע״מ תשומות", if (vatTouched) vatText else if (grossValue != null) Money.plain(autoVat) else "", { vatText = it; vatTouched = true }, number = true)
            Note("ספק פטור או קבלה בלי מע״מ? הזן/י 0")
        }
        Choice(ExpenseCategory.entries, category, { it.label }) { category = it }
        if (category == ExpenseCategory.EQUIPMENT && s.profile.isLicensed) Note("מע״מ על ציוד מדווח בשורה נפרדת (תשומות ציוד)")
        DateField("תאריך", date, { date = it })
        error?.let { Banner(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                scope.launch {
                    try {
                        val v = if (!s.profile.isLicensed) 0L else if (vatTouched) Money.parse(vatText) ?: 0L else autoVat
                        repo.addExpense(date, supplier, docNo, grossValue, v, category)
                        onDone()
                    } catch (e: AppException) { error = e.message }
                }
            }) { Text("שמירה") }
            OutlinedButton(onClick = onDone) { Text("ביטול") }
        }
    }
}
