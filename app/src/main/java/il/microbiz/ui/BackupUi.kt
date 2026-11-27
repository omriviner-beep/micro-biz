package il.microbiz.ui

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import il.microbiz.BackupController
import il.microbiz.data.BackupInfo
import il.microbiz.data.Repository
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** מצב הגיבוי האוטומטי, בחירת קובץ יעד, גיבוי ידני ושחזור. */
@Composable
fun BackupSection(repo: Repository, backup: BackupController?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Section("גיבוי") {
        if (backup == null) {
            Button(onClick = { scope.launch { shareFile(context, repo.exportZip(), "application/zip", subject = "גיבוי Micro-Biz") } }) { Text("גבה עכשיו") }
            return@Section
        }
        val status by backup.status.collectAsState()
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let(backup::setTarget) }
        if (status.target == null) {
            Note("גיבוי אוטומטי שומר עותק של כל הנתונים בכל פעם שהאפליקציה נסגרת אחרי שינוי. מומלץ לבחור מיקום ב-Google Drive, כדי שהנתונים לא יאבדו אם הטלפון יאבד.")
            Button(onClick = { pick.launch("micro-biz-backup.zip") }) { Text("הפעלת גיבוי אוטומטי") }
        } else {
            KeyValue("גיבוי אוטומטי", "פעיל")
            KeyValue("גיבוי אחרון", status.lastAt?.let { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).format(Date(it)) } ?: "עוד לא")
            if (status.dirty) Note("יש שינויים שיגובו כשהאפליקציה תיסגר")
            status.lastError?.let { Banner("הגיבוי האחרון נכשל: $it. ייתכן שהקובץ נמחק או שההרשאה בוטלה. אפשר לבחור קובץ מחדש.") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { backup.backupNow() }) { Text("גבה עכשיו") }
                OutlinedButton(onClick = { pick.launch("micro-biz-backup.zip") }) { Text("שינוי מיקום") }
            }
        }
        OutlinedButton(onClick = { scope.launch { shareFile(context, repo.exportZip(), "application/zip", subject = "גיבוי Micro-Biz") } }) { Text("שליחת עותק (וואטסאפ, מייל)") }
        RestoreButton(backup, hasData = true)
    }
}

/** בחירת קובץ גיבוי, בדיקה שלו, אישור ושחזור. */
@Composable
fun RestoreButton(backup: BackupController, hasData: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var candidate by remember { mutableStateOf<Pair<File, BackupInfo>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            error = null
            try { candidate = backup.inspect(uri) } catch (e: Exception) { error = e.message }
        }
    }
    OutlinedButton(onClick = { open.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }) { Text("שחזור מגיבוי") }
    error?.let { Banner(it) }
    candidate?.let { (file, info) ->
        AlertDialog(
            onDismissRequest = { if (!busy) candidate = null },
            title = { Text("שחזור מגיבוי") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    KeyValue("עסק", info.businessName)
                    KeyValue("מספר עוסק", info.taxId)
                    KeyValue("מסמכים", info.documents.toString())
                    info.lastDocument?.let { KeyValue("מסמך אחרון", it.he()) }
                    KeyValue("קובצי PDF / תמונות", "${info.pdfs} / ${info.images}")
                    if (info.hashMismatches.isNotEmpty()) Banner("${info.hashMismatches.size} קבצים בגיבוי לא תואמים לטביעה שנשמרה. ייתכן שהקובץ פגום.")
                    if (hasData) Banner("כל הנתונים הנוכחיים בטלפון יוחלפו בתוכן הגיבוי. לפני כן יישמר עותק בטיחות של הנתונים הנוכחיים בתוך האפליקציה.")
                    Note("האפליקציה תופעל מחדש בסיום.")
                }
            },
            confirmButton = {
                Button(enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = Warn), onClick = {
                    busy = true
                    scope.launch {
                        try { backup.restoreAndRestart(file, context as Activity) } catch (e: Exception) { error = e.message; busy = false; candidate = null }
                    }
                }) { Text(if (busy) "משחזר…" else "שחזור") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { candidate = null }) { Text("ביטול") } },
        )
    }
}
