package il.microbiz.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import il.microbiz.data.DocStatus
import il.microbiz.data.DocumentEntity
import il.microbiz.domain.DocType
import il.microbiz.domain.Money
import il.microbiz.ui.Accent
import il.microbiz.ui.Choice
import il.microbiz.ui.KeyValue
import il.microbiz.ui.Meter
import il.microbiz.ui.Note
import il.microbiz.ui.Pill
import il.microbiz.ui.Section
import il.microbiz.ui.Summary
import il.microbiz.ui.Warn
import il.microbiz.ui.he
import il.microbiz.ui.openDoc

@Composable
fun HomeScreen(s: Summary, nav: NavHostController) {
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(s.business.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Note("${s.profile.vat.label} · ${s.profile.track.label}${if (s.profile.hasSalary) " · שכיר/ה במקביל" else ""}")
            Section {
                Note("מחזור ${s.year} עד היום, לפני מע״מ")
                Text(Money.format(s.ytd, decimals = false), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
                Meter(s.capShare)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Note("${"%.1f".format(s.capShare * 100)}% מהתקרה")
                    Note("נותרו ${Money.format(s.capLeft, false)}")
                }
            }
            Section {
                KeyValue("החודש", Money.format(s.thisMonth, false))
                KeyValue("צפי לסוף השנה", Money.format(s.forecast, false), bold = true)
                if (s.profile.isLicensed) KeyValue("מע״מ לתקופה הנוכחית עד היום", Money.format(s.currentVat.payable, false))
                if (s.profile.hasSalary) KeyValue("הפרשה מומלצת למס בחודש", Money.format(s.taxEstimate.monthlyProvision, false))
            }
            Section("משימות") {
                if (s.tasks.isEmpty()) Note("אין משימות פתוחות")
                s.tasks.forEach { t ->
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(t.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            if (t.urgent) Pill("דחוף", Warn)
                        }
                        Note(t.detail)
                    }
                }
            }
            Section("אחרונים") {
                if (s.docs.isEmpty()) Note("עוד לא הופקו מסמכים")
                s.docs.take(4).forEach { DocRow(it, it.id in s.creditedIds) { nav.openDoc(it.id) } }
            }
            Box(Modifier.padding(bottom = 72.dp))
        }
        ExtendedFloatingActionButton(
            onClick = { nav.navigate("doc/new") }, containerColor = Accent, contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomStart).padding(16.dp),
        ) { Text("＋ מסמך חדש") }
    }
}

@Composable
fun DocRow(d: DocumentEntity, credited: Boolean = false, unpaid: Long = 0, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${d.displayNumber} · ${d.clientName}", fontWeight = FontWeight.SemiBold)
            Note("${d.date.he()} · ${d.type.label}${d.paymentMethod?.let { " · ${it.label}" } ?: ""}")
        }
        when {
            d.status == DocStatus.CANCELLED -> Pill("בוטל", MaterialTheme.colorScheme.outline)
            d.allocationPending -> Pill("ממתין להקצאה", Warn)
            credited -> Pill("זוכתה", MaterialTheme.colorScheme.outline)
            unpaid > 0 -> Pill("לתשלום ${Money.format(unpaid, false)}", Warn)
            else -> Text(
                Money.format(if (d.type == DocType.CREDIT_NOTE) -d.total else d.total, false),
                fontWeight = FontWeight.Bold,
                color = if (d.type == DocType.CREDIT_NOTE) Warn else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

private enum class DocFilter(val label: String) { MONTH("החודש"), YEAR("השנה"), ALL("הכול"), OPEN("לא שולמו"), PENDING("ממתינים להקצאה") }

@Composable
fun DocumentsScreen(s: Summary, nav: NavHostController) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(DocFilter.YEAR) }
    val list = s.docs.filter { d ->
        when (filter) {
            DocFilter.MONTH -> d.date.year == s.today.year && d.date.month == s.today.month
            DocFilter.YEAR -> d.date.year == s.today.year
            DocFilter.ALL -> true
            DocFilter.OPEN -> s.remainingFor(d) > 0
            DocFilter.PENDING -> d.allocationPending
        }
    }.filter { d ->
        query.isBlank() || d.clientName.contains(query.trim()) || d.displayNumber.contains(query.trim()) || d.description.contains(query.trim()) ||
            Money.plain(d.total).startsWith(query.trim())
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                Text("מסמכים", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                OutlinedTextField(query, { query = it }, label = { Text("חיפוש לפי לקוח, מספר, סכום") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Choice(DocFilter.entries, filter, { it.label }) { filter = it }
                val sum = list.filter { it.status == DocStatus.ISSUED && s.profile.countsAsTurnover(it.type) }
                    .sumOf { if (it.type == DocType.CREDIT_NOTE) -it.net else it.net }
                Note("${list.size} מסמכים · מחזור לפני מע״מ: ${Money.format(sum, false)}")
            }
            if (list.isEmpty()) item { Note("אין מסמכים להצגה") }
            items(list, key = { it.id }) { d ->
                DocRow(d, d.id in s.creditedIds, s.remainingFor(d)) { nav.openDoc(d.id) }
                HorizontalDivider()
            }
        }
        ExtendedFloatingActionButton(
            onClick = { nav.navigate("doc/new") }, containerColor = Accent, contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomStart).padding(16.dp),
        ) { Text("＋ מסמך חדש") }
    }
}

