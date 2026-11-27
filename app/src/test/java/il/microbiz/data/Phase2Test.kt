package il.microbiz.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import il.microbiz.domain.BtlStatus
import il.microbiz.domain.DocType
import il.microbiz.domain.DocumentRules
import il.microbiz.domain.IncomeTrack
import il.microbiz.domain.PaymentMethod
import il.microbiz.domain.Payments
import il.microbiz.domain.VatStatus
import il.microbiz.pdf.PdfWriter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase2Test {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val today = LocalDate.of(2026, 11, 26)
    private val fakePdf = PdfWriter { f, _, d, _ -> f.parentFile?.mkdirs(); f.writeText("%PDF-fake ${d.type} ${d.number}".padEnd(400)) }
    private val business = BusinessEntity(
        name = "סטודיו לדוגמה", taxId = "301234567", address = "", phone = "", email = "",
        vatStatus = VatStatus.LICENSED, incomeTrack = IncomeTrack.MICRO, btlStatus = BtlStatus.SELF_EMPLOYED, hasSalary = true, openingYear = 2026,
    )

    /** מסד נתונים אמיתי בקובץ (לא בזיכרון), כמו באפליקציה. */
    private class Env(val dir: File, val dbFile: File, val db: AppDatabase, val repo: Repository)

    private fun env(name: String, changes: () -> Unit = {}): Env {
        val dir = File(ctx.filesDir, "$name-${System.nanoTime()}").apply { mkdirs() }
        val dbFile = File(dir, "db/${AppDatabase.NAME}").apply { parentFile?.mkdirs() }
        val db = AppDatabase.atPath(ctx, dbFile.path)
        return Env(dir, dbFile, db, Repository(db, File(dir, "files"), File(dir, "cache"), dbFile, fakePdf, changes))
    }

    private fun invoiceDraft(net: Long) = DocumentDraft(DocType.TAX_INVOICE, today, null, "סטודיו אורן בע״מ", "514567890", true, "ספלים", net, null, "")

    @Test fun payments_domain() {
        assertEquals(500L, Payments.remaining(1_180, 180, 500))
        assertEquals(0L, Payments.remaining(1_000, 0, 1_200))
        assertNull(DocumentRules.validatePayment(1_000, 1_000))
        assertNotNull(DocumentRules.validatePayment(1_000, 1_001))
        assertNotNull(DocumentRules.validatePayment(0, 10))
    }

    @Test fun receipts_close_a_tax_invoice() = runBlocking {
        val e = env("pay")
        e.repo.completeOnboarding(business, 1)
        val inv = e.repo.issue(invoiceDraft(100_000), today)                 // 1,180 כולל מע״מ
        assertEquals(118_000L, e.repo.remainingFor(inv))
        fun receipt(amount: Long, type: DocType = DocType.RECEIPT) =
            DocumentDraft(type, today, inv.clientId, inv.clientName, inv.clientTaxId, true, "תשלום", amount, PaymentMethod.TRANSFER, "991", paysForId = inv.id)
        val r1 = e.repo.issue(receipt(50_000), today)
        assertEquals(inv.id, r1.paysForId)
        assertEquals(0L, r1.vat)
        assertEquals(68_000L, e.repo.remainingFor(inv))
        try { e.repo.issue(receipt(70_000), today); fail("overpayment") } catch (x: AppException) { assertTrue(x.message!!.contains("גבוה")) }
        try { e.repo.issue(receipt(10_000, DocType.TAX_INVOICE_RECEIPT), today); fail("type") } catch (x: AppException) { }
        e.repo.issue(receipt(68_000), today)
        assertEquals(0L, e.repo.remainingFor(inv))
        // קבלה של עוסק מורשה לא נכנסת למחזור, רק החשבונית
        val docs = e.repo.documents.first()
        assertEquals(100_000L, docs.filter { business.profile.countsAsTurnover(it.type) }.sumOf { it.net })
        e.db.close()
    }

    @Test fun backup_round_trip_restores_everything() = runBlocking {
        var changes = 0
        val a = env("a") { changes++ }
        a.repo.completeOnboarding(business, 101)
        val inv = a.repo.issue(invoiceDraft(650_000), today)
        a.repo.setAllocation(inv.id, "123456789")
        File(a.repo.expensesDir, "exp-1.jpg").writeBytes(ByteArray(2048) { it.toByte() })
        a.repo.addExpense(today, "חומרי קרמיקה", "55120", 48_600, 7_414, ExpenseCategory.MATERIALS, today, File(a.repo.expensesDir, "exp-1.jpg").path)
        assertTrue("onDataChanged נקרא", changes >= 3)
        val zip = a.repo.exportZip()
        a.db.close()

        val info = Backup.inspect(zip, File(a.dir, "work"))
        assertEquals("סטודיו לדוגמה", info.businessName)
        assertEquals(1, info.documents)
        assertEquals(1, info.images)
        assertTrue(info.pdfs >= 2)
        assertTrue(info.hashMismatches.isEmpty())

        // שחזור לטלפון "חדש"
        val dir = File(ctx.filesDir, "b-${System.nanoTime()}")
        val dbFile = File(dir, "db/${AppDatabase.NAME}")
        Backup.restore(zip, dbFile, File(dir, "files"))
        val db = AppDatabase.atPath(ctx, dbFile.path)
        val repo = Repository(db, File(dir, "files"), File(dir, "cache"), dbFile, fakePdf)
        val docs = repo.documents.first()
        assertEquals(1, docs.size)
        assertEquals("123456789", docs[0].allocationNo)
        assertNotNull("ה-PDF נמצא לפי שם גם בנתיב חדש", repo.pdfFile(docs[0]))
        assertNotNull(repo.imageFile(repo.expenses.first().single()))
        // המספור ממשיך מהגיבוי
        assertEquals(2L, repo.nextNumber(DocType.TAX_INVOICE))
        db.close()
    }

    @Test fun malicious_or_tampered_backups_are_detected() {
        val dir = File(ctx.filesDir, "evil-${System.nanoTime()}").apply { mkdirs() }
        val evil = File(dir, "evil.zip")
        ZipOutputStream(evil.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("microbiz.db")); z.write(ByteArray(10)); z.closeEntry()
            z.putNextEntry(ZipEntry("docs/../../shared_prefs/x.xml")); z.write(ByteArray(10)); z.closeEntry()
        }
        try { Backup.inspect(evil, dir); fail() } catch (e: BackupException) { assertTrue(e.message!!.contains("לא צפוי")) }
        try { Backup.restore(evil, File(dir, "db"), dir); fail() } catch (e: BackupException) { }
        assertTrue(!File(ctx.filesDir.parentFile, "shared_prefs/x.xml").exists())

        val notBackup = File(dir, "other.zip")
        ZipOutputStream(notBackup.outputStream()).use { z -> z.putNextEntry(ZipEntry("journal.csv")); z.write(ByteArray(3)); z.closeEntry() }
        try { Backup.inspect(notBackup, dir); fail() } catch (e: BackupException) { assertTrue(e.message!!.contains("חסר מסד נתונים")) }

        // קובץ PDF ששונה אחרי הגיבוי מזוהה לפי הטביעה
        val good = runBlocking {
            val e = env("t")
            e.repo.completeOnboarding(business, 1)
            e.repo.issue(invoiceDraft(10_000), today)
            e.repo.exportZip().also { e.db.close() }
        }
        val tampered = File(dir, "tampered.zip")
        ZipFile(good).use { src ->
            ZipOutputStream(tampered.outputStream()).use { out ->
                src.entries().toList().forEach { en ->
                    out.putNextEntry(ZipEntry(en.name))
                    val bytes = src.getInputStream(en).readBytes()
                    out.write(if (en.name.startsWith("docs/")) bytes.reversedArray() else bytes)
                    out.closeEntry()
                }
            }
        }
        assertEquals(1, Backup.inspect(tampered, dir).hashMismatches.size)
    }

    @Test fun migration_from_v1_keeps_documents() = runBlocking {
        val dir = File(ctx.filesDir, "mig-${System.nanoTime()}").apply { mkdirs() }
        val dbFile = File(dir, AppDatabase.NAME)
        // מסד נתונים במבנה של גרסה 1.0.0, עם מסמך אחד
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { raw ->
            javaClass.classLoader!!.getResource("schema-v1.sql").readText().split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach(raw::execSQL)
            raw.execSQL("""INSERT INTO business VALUES (1,'ישן','301234567','','','','LICENSED','MICRO','SELF_EMPLOYED',1,0,0,0,2026,NULL)""")
            raw.execSQL("""INSERT INTO document (type,number,date,clientId,clientName,clientTaxId,clientIsBusiness,description,net,vat,vatRateBp,paymentMethod,reference,withholding,creditForId,allocationRequired,allocationNo,status,cancelReason,pdfPath,sha256,createdAt)
                VALUES ('TAX_INVOICE_RECEIPT',7,${today.toEpochDay()},NULL,'דנה','',0,'סדנה',64000,11520,1800,'BIT','',0,NULL,0,NULL,'ISSUED',NULL,NULL,NULL,0)""")
            raw.version = 1
        }
        val db = AppDatabase.atPath(ctx, dbFile.path)
        val docs = db.documents().all()
        assertEquals(1, docs.size)
        assertEquals(7L, docs[0].number)
        assertNull(docs[0].paysForId)
        // הטריגר המעודכן מגן גם על העמודה החדשה
        try { db.openHelper.writableDatabase.execSQL("UPDATE document SET paysForId = 5"); fail() } catch (e: Exception) { assertTrue(e.message!!.contains("immutable")) }
        db.close()
    }
}
