package il.microbiz.data

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

data class BackupInfo(
    val businessName: String,
    val taxId: String,
    val documents: Int,
    val lastDocument: LocalDate?,
    val pdfs: Int,
    val images: Int,
    /** קבצים שהטביעה שלהם לא תואמת ל-hashes.txt (קובץ פגום או ששונה). */
    val hashMismatches: List<String>,
)

class BackupException(message: String) : Exception(message)

/**
 * יצירה, בדיקה ושחזור של קובץ גיבוי. הגיבוי הוא ZIP עם מסד הנתונים, קובצי ה-PDF,
 * תמונות ההוצאות, קובצי CSV לקריאה, וטביעות SHA-256 של כל הקבצים.
 */
object Backup {
    const val DB_ENTRY = AppDatabase.NAME
    private val dataDirs = listOf("docs", "expenses")

    /** רק שמות כאלה מותרים בתוך הגיבוי. כך קובץ זדוני לא יכול לכתוב מחוץ לתיקיות האפליקציה. */
    private val allowed = Regex("""^(microbiz\.db|journal\.csv|expenses\.csv|payments\.csv|hashes\.txt|(docs|expenses)/[A-Za-z0-9._-]+\.(pdf|jpg))$""")

    fun write(out: File, dbFile: File, filesDir: File, journalCsv: String, expensesCsv: String, paymentsCsv: String = "") {
        out.parentFile?.mkdirs()
        ZipOutputStream(out.outputStream()).use { zip ->
            fun put(name: String, bytes: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
            if (dbFile.exists()) put(DB_ENTRY, dbFile.readBytes())
            put("journal.csv", ("﻿" + journalCsv).toByteArray())
            put("expenses.csv", ("\uFEFF" + expensesCsv).toByteArray())
            put("payments.csv", ("\uFEFF" + paymentsCsv).toByteArray())
            val hashes = StringBuilder()
            dataDirs.forEach { dir ->
                File(filesDir, dir).listFiles()?.filter { it.isFile && allowed.matches("$dir/${it.name}") }?.sortedBy { it.name }?.forEach { f ->
                    val bytes = f.readBytes()
                    put("$dir/${f.name}", bytes)
                    hashes.append(sha256(bytes)).append("  ").append(dir).append('/').append(f.name).append('\n')
                }
            }
            put("hashes.txt", hashes.toString().toByteArray())
        }
    }

    /** בודק קובץ גיבוי בלי לשנות דבר במכשיר. זורק BackupException אם הקובץ לא תקין. */
    fun inspect(zipFile: File, workDir: File): BackupInfo {
        workDir.mkdirs()
        val tmpDb = File(workDir, "inspect-${System.nanoTime()}.db")
        try {
            ZipFile(zipFile).use { zip ->
                val names = zip.entries().toList().map { it.name }
                names.firstOrNull { !allowed.matches(it) }?.let { throw BackupException("הקובץ מכיל רכיב לא צפוי ($it), ולכן הוא לא גיבוי של Micro-Biz") }
                val dbEntry = zip.getEntry(DB_ENTRY) ?: throw BackupException("זה לא קובץ גיבוי של Micro-Biz (חסר מסד נתונים)")
                zip.getInputStream(dbEntry).use { input -> tmpDb.outputStream().use { input.copyTo(it) } }

                val expected = zip.getEntry("hashes.txt")?.let { e -> zip.getInputStream(e).bufferedReader().readLines() }
                    ?.mapNotNull { line -> line.split("  ", limit = 2).takeIf { it.size == 2 }?.let { it[1] to it[0] } }?.toMap() ?: emptyMap()
                val mismatches = names.filter { it.startsWith("docs/") || it.startsWith("expenses/") }.filter { name ->
                    val actual = zip.getInputStream(zip.getEntry(name)).use { sha256(it.readBytes()) }
                    expected[name] != actual
                }

                val db = try {
                    SQLiteDatabase.openDatabase(tmpDb.path, null, SQLiteDatabase.OPEN_READONLY)
                } catch (e: Exception) { throw BackupException("מסד הנתונים בגיבוי פגום") }
                return db.use {
                    val (name, taxId) = it.rawQuery("SELECT name, taxId FROM business WHERE id = 1", null).use { c ->
                        if (!c.moveToFirst()) throw BackupException("בגיבוי אין פרטי עסק")
                        c.getString(0) to c.getString(1)
                    }
                    val (count, last) = it.rawQuery("SELECT COUNT(*), MAX(date) FROM document", null).use { c ->
                        c.moveToFirst(); c.getInt(0) to (if (c.isNull(1)) null else LocalDate.ofEpochDay(c.getLong(1)))
                    }
                    BackupInfo(name, taxId, count, last, names.count { n -> n.startsWith("docs/") }, names.count { n -> n.startsWith("expenses/") }, mismatches)
                }
            }
        } catch (e: BackupException) {
            throw e
        } catch (e: Exception) {
            throw BackupException("לא ניתן לקרוא את הקובץ: ${e.message}")
        } finally {
            tmpDb.delete()
            File(tmpDb.path + "-journal").delete()
        }
    }

    /**
     * מחליף את כל הנתונים במכשיר בתוכן הגיבוי. יש לקרוא ל-[inspect] קודם, ולסגור את מסד הנתונים לפני כן.
     * אחרי השחזור צריך להפעיל את האפליקציה מחדש.
     */
    fun restore(zipFile: File, dbFile: File, filesDir: File) {
        ZipFile(zipFile).use { zip ->
            val entries = zip.entries().toList()
            entries.firstOrNull { !allowed.matches(it.name) }?.let { throw BackupException("רכיב לא צפוי: ${it.name}") }
            if (zip.getEntry(DB_ENTRY) == null) throw BackupException("חסר מסד נתונים")
            listOf("", "-wal", "-shm", "-journal").forEach { File(dbFile.path + it).delete() }
            dbFile.parentFile?.mkdirs()
            dataDirs.forEach { File(filesDir, it).deleteRecursively() }
            entries.filter { it.name == DB_ENTRY || dataDirs.any { d -> it.name.startsWith("$d/") } }.forEach { e ->
                val target = if (e.name == DB_ENTRY) dbFile else File(filesDir, e.name)
                target.parentFile?.mkdirs()
                zip.getInputStream(e).use { input -> target.outputStream().use { input.copyTo(it) } }
            }
        }
    }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
