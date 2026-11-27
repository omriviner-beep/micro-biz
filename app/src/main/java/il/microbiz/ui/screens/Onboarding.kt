package il.microbiz.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import il.microbiz.data.BusinessEntity
import il.microbiz.data.Repository
import il.microbiz.domain.BtlStatus
import il.microbiz.domain.IncomeTrack
import il.microbiz.domain.Money
import il.microbiz.domain.Profile
import il.microbiz.domain.VatStatus
import il.microbiz.BackupController
import il.microbiz.ui.Banner
import il.microbiz.ui.RestoreButton
import il.microbiz.ui.Choice
import il.microbiz.ui.Field
import il.microbiz.ui.Good
import il.microbiz.ui.Note
import il.microbiz.ui.Section
import il.microbiz.ui.Warn
import kotlinx.coroutines.launch
import java.time.LocalDate

/** אשף הקמה בארבעה שלבים: פרטי העסק, מעמד, זכאות, מספור. */
@Composable
fun OnboardingScreen(repo: Repository, backup: BackupController? = null) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    var name by rememberSaveable { mutableStateOf("") }
    var taxId by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var vat by rememberSaveable { mutableStateOf(Profile.DEFAULT.vat) }
    var track by rememberSaveable { mutableStateOf(Profile.DEFAULT.track) }
    var btl by rememberSaveable { mutableStateOf(Profile.DEFAULT.btl) }
    var salary by rememberSaveable { mutableStateOf(true) }
    var salaryAmount by rememberSaveable { mutableStateOf("") }
    var hours by rememberSaveable { mutableStateOf("") }
    val answers = remember { mutableStateOf(mapOf<Int, Boolean>()) }
    var firstNo by rememberSaveable { mutableStateOf("1") }
    var opening by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val questions = listOf("מעסיק/ה עובדים?", "שולט/ת בחברה?", "נותן/ת שירות למעסיק קודם?", "יותר מ-25% מההכנסות מקרוב משפחה?")
    val steps = if (track == IncomeTrack.MICRO) 4 else 3
    val shown = if (track != IncomeTrack.MICRO && step >= 2) step + 1 else step

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("ברוך הבא ל-Micro-Biz", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            LinearProgressIndicator(progress = { (step + 1f) / steps }, modifier = Modifier.fillMaxWidth().height(4.dp))
            Note("שלב ${step + 1} מתוך $steps")
            if (step == 0 && backup != null) Section {
                Note("עברת לטלפון חדש או התקנת מחדש? אפשר לשחזר את כל הנתונים מקובץ גיבוי.")
                RestoreButton(backup, hasData = false)
            }
            when (shown) {
                0 -> Section("פרטי העסק") {
                    Note("מופיעים בראש כל מסמך")
                    Field("שם העסק כפי שיופיע במסמכים", name, { name = it })
                    Field("מספר עוסק (ת״ז)", taxId, { taxId = it.filter(Char::isDigit) }, number = true)
                    Field("כתובת", address, { address = it })
                    Field("טלפון", phone, { phone = it })
                    Field("מייל", email, { email = it })
                }
                1 -> {
                    Section("מול מע״מ") { Choice(VatStatus.entries, vat, { it.label }) { vat = it } }
                    Section("מול מס הכנסה") { Choice(IncomeTrack.entries, track, { it.label }) { track = it } }
                    Section("מול ביטוח לאומי") {
                        Choice(BtlStatus.entries, btl, { it.label }) { btl = it }
                        Note("עובד עצמאי: 20 שעות בשבוע, או הכנסה של ₪6,885 בחודש, או 12 שעות והכנסה של ₪2,065 (2026)")
                        Field("שעות עבודה בעסק בשבוע (ממוצע)", hours, { hours = it.filter(Char::isDigit) }, number = true)
                    }
                    Section("משכורת") {
                        Choice(listOf(true, false), salary, { if (it) "עובד/ת גם כשכיר/ה" else "לא שכיר/ה" }) { salary = it }
                        if (salary) Field("משכורת ברוטו לחודש (להערכת המס)", salaryAmount, { salaryAmount = it }, number = true)
                    }
                    val p = Profile(vat, track, btl, salary)
                    Banner(
                        buildString {
                            append(if (p.isLicensed) "חשבוניות מס · מע״מ דו-חודשי עד ה-15" else "קבלות בלבד · הצהרת מע״מ עד 31.1")
                            append(if (p.isMicro) " · דיווח מקוצר עד 31.3" else " · דוח שנתי מלא")
                            if (p.needsTaxCoordination) append(" · תיאום מס בכל ינואר")
                        },
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                2 -> Section("בדיקת זכאות לעסק זעיר") {
                    questions.forEachIndexed { i, q ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(q, Modifier.weight(1f))
                            Choice(listOf(true, false), answers.value[i], { if (it) "כן" else "לא" }) { answers.value = answers.value + (i to it) }
                        }
                    }
                    when {
                        answers.value.values.any { it } -> Banner("תשובת \"כן\" עלולה לבטל את הזכאות למסלול עסק זעיר. כדאי לבדוק עם רואה חשבון.")
                        answers.value.size == questions.size -> Banner("עומד/ת בתנאי עסק זעיר", Good)
                    }
                }
                3 -> Section("מספור ויתרת פתיחה") {
                    Field("מספר ${Profile(vat, track, btl, salary).issuableTypes.first().label} הבא", firstNo, { firstNo = it.filter(Char::isDigit) }, number = true)
                    Note("אם כבר הוצאת מסמכים השנה בפנקס או בתוכנה אחרת, המספור ימשיך מכאן. אחרי השמירה אי אפשר לשנות אותו.")
                    Field("מחזור ${LocalDate.now().year} עד היום מחוץ לאפליקציה, לפני מע״מ", opening, { opening = it }, number = true)
                    Note("כדי שמד התקרה יהיה מדויק מהיום הראשון")
                }
            }
            error?.let { Banner(it, Warn) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (step > 0) OutlinedButton(onClick = { step-- }) { Text("חזרה") }
                Button(onClick = {
                    error = null
                    if (shown == 0 && (name.isBlank() || taxId.length !in 8..9)) { error = "יש למלא שם עסק ומספר עוסק (8–9 ספרות)"; return@Button }
                    if (step < steps - 1) { step++; return@Button }
                    val first = firstNo.toLongOrNull()?.takeIf { it > 0 }
                    if (first == null) { error = "מספר מסמך לא תקין"; return@Button }
                    val b = BusinessEntity(
                        name = name.trim(), taxId = taxId, address = address.trim(), phone = phone.trim(), email = email.trim(),
                        vatStatus = vat, incomeTrack = track, btlStatus = btl, hasSalary = salary,
                        monthlySalary = if (salary) Money.parse(salaryAmount) ?: 0 else 0,
                        weeklyHours = hours.toIntOrNull() ?: 0,
                        openingTurnover = Money.parse(opening) ?: 0, openingYear = LocalDate.now().year,
                    )
                    scope.launch { repo.completeOnboarding(b, first) }
                }) { Text(if (step < steps - 1) "המשך" else "סיום") }
            }
        }
    }
}
