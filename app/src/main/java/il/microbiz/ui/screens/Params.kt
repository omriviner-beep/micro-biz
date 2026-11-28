package il.microbiz.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import il.microbiz.data.AppException
import il.microbiz.data.Repository
import il.microbiz.domain.AllocationThreshold
import il.microbiz.domain.Money
import il.microbiz.domain.TaxBracket
import il.microbiz.domain.YearParams
import il.microbiz.ui.Banner
import il.microbiz.ui.Choice
import il.microbiz.ui.DateField
import il.microbiz.ui.Field
import il.microbiz.ui.Good
import il.microbiz.ui.Note
import il.microbiz.ui.Section
import il.microbiz.ui.Summary
import il.microbiz.ui.Warn
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate

private fun pct(v: BigDecimal) = v.movePointRight(2).stripTrailingZeros().toPlainString()
private fun parsePct(s: String): BigDecimal? = s.trim().toBigDecimalOrNull()?.movePointLeft(2)
private fun sh(v: Long) = Money.plain(v).removeSuffix(".00")

/**
 * עריכת הפרמטרים השנתיים. כשמתפרסמים ערכים חדשים (בדרך כלל בינואר) אפשר לעדכן אותם כאן,
 * בלי לחכות לגרסה חדשה של האפליקציה. השינויים נשמרים במסד הנתונים ונכללים בגיבוי.
 */
@Composable
fun ParamsScreen(repo: Repository, s: Summary, nav: NavHostController) {
    var year by remember { mutableStateOf(s.year) }
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf<YearParams?>(null) }
    LaunchedEffect(year) { loaded = repo.params(year) }
    val p = loaded ?: return Note("טוען…")
    val custom = s.paramOverrides.containsKey(year)

    // שדות הטופס, כטקסט (₪ שלמים או אחוזים)
    var cap by remember(p) { mutableStateOf(sh(p.turnoverCap)) }
    var flat by remember(p) { mutableStateOf(pct(p.flatExpenseRate)) }
    var vat by remember(p) { mutableStateOf(pct(p.vatRate)) }
    val lastAlloc = p.allocationThresholds.maxByOrNull { it.from }
    var allocAmount by remember(p) { mutableStateOf(lastAlloc?.let { sh(it.amount) } ?: "") }
    var allocFrom by remember(p) { mutableStateOf(lastAlloc?.from ?: LocalDate.of(year, 1, 1)) }
    var btlMin by remember(p) { mutableStateOf(sh(p.btlMinMonthlyAdvance)) }
    var btlMax by remember(p) { mutableStateOf(sh(p.btlMaxMonthlyAdvance)) }
    var avgWage by remember(p) { mutableStateOf(sh(p.avgMonthlyWage)) }
    var fullIncome by remember(p) { mutableStateOf(sh(p.btlFullIncome)) }
    var partialIncome by remember(p) { mutableStateOf(sh(p.btlPartialIncome)) }
    var floor by remember(p) { mutableStateOf(sh(p.btlNonWorkExemptFloor)) }
    var band by remember(p) { mutableStateOf(sh(p.btlNonWorkReducedBandTop)) }
    var reducedRate by remember(p) { mutableStateOf(pct(p.btlNonWorkReducedRate)) }
    var fullRate by remember(p) { mutableStateOf(pct(p.btlNonWorkFullRate)) }
    val tops = remember(p) { mutableStateListOf(*p.taxBrackets.map { b -> b.upToMonthly?.let(::sh) ?: "" }.toTypedArray()) }
    val rates = remember(p) { mutableStateListOf(*p.taxBrackets.map { pct(it.rate) }.toTypedArray()) }
    var verified by remember(p) { mutableStateOf(p.taxBracketsVerified) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }

    fun build(): YearParams? {
        fun money(t: String, name: String): Long = Money.parse(t) ?: run { error = "ערך לא תקין: $name"; throw IllegalStateException() }
        fun rate(t: String, name: String): BigDecimal = parsePct(t) ?: run { error = "ערך לא תקין: $name"; throw IllegalStateException() }
        return try {
            val alloc = Money.parse(allocAmount)
            YearParams(
                year = year,
                turnoverCap = money(cap, "תקרת מחזור"),
                flatExpenseRate = rate(flat, "ניכוי קבוע"),
                vatRate = rate(vat, "מע״מ"),
                allocationThresholds = p.allocationThresholds.filter { it.from.isBefore(allocFrom) } +
                    listOfNotNull(alloc?.let { AllocationThreshold(allocFrom, it) }),
                btlMinMonthlyAdvance = money(btlMin, "מקדמה מינימלית"),
                btlMaxMonthlyAdvance = money(btlMax, "מקדמה מקסימלית"),
                avgMonthlyWage = money(avgWage, "שכר ממוצע"),
                btlFullIncome = money(fullIncome, "הכנסה לתנאי מלא"),
                btlPartialIncome = money(partialIncome, "הכנסה לתנאי חלקי"),
                btlFullHours = p.btlFullHours,
                btlPartialHours = p.btlPartialHours,
                btlNonWorkExemptFloor = money(floor, "סף פטור"),
                btlNonWorkReducedBandTop = money(band, "מדרגה מופחתת"),
                btlNonWorkReducedRate = rate(reducedRate, "שיעור מופחת"),
                btlNonWorkFullRate = rate(fullRate, "שיעור מלא"),
                taxBrackets = tops.indices.map { i ->
                    TaxBracket(if (i == tops.lastIndex) null else money(tops[i], "תקרת מדרגה ${i + 1}"), rate(rates[i], "שיעור מדרגה ${i + 1}"))
                },
                taxBracketsVerified = verified,
            )
        } catch (e: IllegalStateException) { null }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("פרמטרים שנתיים", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Choice(listOf(s.year, s.year + 1), year, { it.toString() }) { year = it; saved = false; error = null }
        when {
            custom -> Note("לשנה זו נשמרו ערכים שעדכנת", Good)
            YearParams.isBuiltIn(year) -> Note("ערכים מובנים באפליקציה (נאספו בנובמבר 2026)")
            else -> Banner("אין עדיין ערכים לשנת $year. מוצגים הערכים של השנה הקודמת, ואפשר לעדכן אותם כשיתפרסמו.")
        }
        Section("מס הכנסה ומע״מ") {
            Field("תקרת מחזור לעסק זעיר ולעוסק פטור (₪)", cap, { cap = it }, number = true)
            Field("ניכוי קבוע במסלול זעיר (%)", flat, { flat = it }, number = true)
            Field("מע״מ (%)", vat, { vat = it }, number = true)
            Field("סף מספר הקצאה, לפני מע״מ (₪)", allocAmount, { allocAmount = it }, number = true)
            DateField("הסף בתוקף מ", allocFrom, { allocFrom = it }, max = LocalDate.of(year, 12, 31))
        }
        Section("ביטוח לאומי") {
            Field("מקדמה חודשית מינימלית (₪)", btlMin, { btlMin = it }, number = true)
            Field("מקדמה חודשית מקסימלית (₪)", btlMax, { btlMax = it }, number = true)
            Field("שכר ממוצע במשק (₪)", avgWage, { avgWage = it }, number = true)
            Field("תנאי עובד עצמאי: הכנסה מלאה (₪, 50% מהשכר הממוצע)", fullIncome, { fullIncome = it }, number = true)
            Field("תנאי עובד עצמאי: הכנסה עם 12 שעות (₪, 15%)", partialIncome, { partialIncome = it }, number = true)
            OutlinedButton(onClick = {
                Money.parse(avgWage)?.let { w -> fullIncome = sh(w / 2); partialIncome = sh(Money.percent(w, BigDecimal("0.15"))); floor = sh(w / 4) }
            }) { Text("חישוב מהשכר הממוצע") }
            Field("עצמאי שאינו עונה להגדרה: פטור עד (₪)", floor, { floor = it }, number = true)
            Field("מדרגה מופחתת עד (₪)", band, { band = it }, number = true)
            Field("שיעור במדרגה המופחתת (%)", reducedRate, { reducedRate = it }, number = true)
            Field("שיעור מעל המדרגה (%)", fullRate, { fullRate = it }, number = true)
        }
        Section("מדרגות מס הכנסה (חודשיות)") {
            tops.indices.forEach { i ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (i == tops.lastIndex) Text("מעל", Modifier.weight(1f))
                    else Field("עד (₪)", tops[i], { tops[i] = it }, Modifier.weight(1f), number = true)
                    Field("%", rates[i], { rates[i] = it }, Modifier.weight(0.6f), number = true)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("המדרגות אומתו מול רשות המסים", Modifier.weight(1f)); Switch(verified, { verified = it })
            }
            if (!verified) Note("כל עוד לא סומן, הערכת המס מציגה אזהרה", Warn)
        }
        error?.let { Banner(it) }
        if (saved) Banner("נשמר", Good)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                error = null; saved = false
                val built = build() ?: return@Button
                scope.launch {
                    try { repo.saveParams(built); loaded = repo.params(year); saved = true } catch (e: AppException) { error = e.message }
                }
            }) { Text("שמירה לשנת $year") }
            if (custom) TextButton(onClick = { scope.launch { repo.resetParams(year); loaded = repo.params(year); saved = false } }) { Text("חזרה לערכים המובנים") }
        }
        OutlinedButton(onClick = { nav.popBackStack() }, modifier = Modifier.fillMaxWidth()) { Text("חזרה") }
    }
}
