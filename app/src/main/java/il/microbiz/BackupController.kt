package il.microbiz

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import il.microbiz.data.Backup
import il.microbiz.data.BackupInfo
import il.microbiz.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.system.exitProcess

data class BackupStatus(
    /** הקובץ שאליו נכתב הגיבוי האוטומטי (למשל קובץ ב-Google Drive). null = לא הוגדר. */
    val target: String?,
    val lastAt: Long?,
    val lastError: String?,
    /** יש שינויים שעוד לא גובו. */
    val dirty: Boolean,
)

/**
 * גיבוי אוטומטי לקובץ שהמשתמש בחר (דרך בוחר הקבצים של אנדרואיד, כולל Google Drive),
 * ושחזור מגיבוי. לא נדרשת שום הרשאה: אפליקציית הקבצים או Drive מטפלות בהעלאה.
 * הגיבוי רץ כשהאפליקציה יוצאת לרקע, אם היו שינויים או שעברו 24 שעות.
 */
class BackupController(
    private val context: Context,
    private val repoProvider: () -> Repository,
    private val scope: CoroutineScope,
    private val dbFile: File,
) {
    private val prefs = context.getSharedPreferences("backup", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val _status = MutableStateFlow(read())
    val status: StateFlow<BackupStatus> = _status

    private fun read() = BackupStatus(
        target = prefs.getString("target", null),
        lastAt = prefs.getLong("lastAt", 0).takeIf { it > 0 },
        lastError = prefs.getString("lastError", null),
        dirty = prefs.getBoolean("dirty", false),
    )

    private fun update(block: android.content.SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(block).apply()
        _status.value = read()
    }

    fun markDirty() { if (!_status.value.dirty) update { putBoolean("dirty", true) } }

    /** שמירת הקובץ שנבחר (עם הרשאה קבועה לכתוב אליו), וגיבוי ראשון מיד. */
    fun setTarget(uri: Uri) {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        update { putString("target", uri.toString()); remove("lastError") }
        backupNow()
    }

    fun clearTarget() = update { remove("target"); remove("lastError") }

    fun autoIfNeeded() {
        val s = _status.value
        if (s.target == null) return
        val stale = s.lastAt == null || System.currentTimeMillis() - s.lastAt > 24 * 3600_000L
        if (s.dirty || stale) backupNow()
    }

    fun backupNow() = scope.launch {
        mutex.withLock {
            val target = _status.value.target ?: return@withLock
            try {
                val zip = repoProvider().exportZip()
                context.contentResolver.openOutputStream(Uri.parse(target), "wt")?.use { out -> zip.inputStream().use { it.copyTo(out) } }
                    ?: error("לא ניתן לפתוח את קובץ היעד")
                update { putLong("lastAt", System.currentTimeMillis()); putBoolean("dirty", false); remove("lastError") }
            } catch (e: Exception) {
                update { putString("lastError", e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    /** מעתיק את הקובץ שנבחר לתיקייה זמנית ובודק אותו. לא משנה דבר. */
    suspend fun inspect(uri: Uri): Pair<File, BackupInfo> = withContext(Dispatchers.IO) {
        val copy = File(context.cacheDir, "restore/candidate.zip").apply { parentFile?.mkdirs() }
        context.contentResolver.openInputStream(uri)?.use { input -> copy.outputStream().use { input.copyTo(it) } }
            ?: throw il.microbiz.data.BackupException("לא ניתן לקרוא את הקובץ")
        copy to Backup.inspect(copy, File(context.cacheDir, "restore"))
    }

    /**
     * שחזור: שומר קודם עותק בטיחות של הנתונים הנוכחיים (אם יש מסמכים), סוגר את מסד הנתונים,
     * מחליף את הקבצים ומפעיל את האפליקציה מחדש.
     */
    suspend fun restoreAndRestart(zip: File, activity: Activity) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val repo = repoProvider()
                if (repo.documentCount() > 0) {
                    val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                    repo.exportZip(File(context.filesDir, "pre-restore/before-restore-$stamp.zip"))
                }
                repo.close()
                Backup.restore(zip, dbFile, context.filesDir)
                zip.delete()
                // אחרי שחזור, הגיבוי האוטומטי יכתוב את הנתונים המשוחזרים ביציאה הבאה לרקע.
                prefs.edit().putBoolean("dirty", true).commit()
            }
        }
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)!!
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity.startActivity(intent)
        activity.finishAffinity()
        exitProcess(0)
    }
}
