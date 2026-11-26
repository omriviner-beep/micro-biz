package il.microbiz.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import il.microbiz.domain.BtlStatus
import il.microbiz.domain.DocType
import il.microbiz.domain.IncomeTrack
import il.microbiz.domain.PaymentMethod
import il.microbiz.domain.VatStatus
import il.microbiz.pdf.PdfWriter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private lateinit var dir: File
    private val today = LocalDate.of(2026, 11, 26)

    @Before fun setUp() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.inMemory(ctx)
        dir = File(ctx.filesDir, "t-${System.nanoTime()}").apply { mkdirs() }
        // Robolectric לא מממש PdfDocument, ולכן בבדיקה ה"PDF" הוא קובץ טקסט עם אותם נתונים.
        val fakePdf = PdfWriter { f, _, d, _ -> f.parentFile?.mkdirs(); f.writeText("%PDF-fake ${d.type} ${d.number} ${d.net} ${d.allocationNo}".padEnd(600)) }
        repo = Repository(db, dir, File(dir, "cache"), File(dir, "db"), fakePdf)
        repo.completeOnboarding(
            BusinessEntity(
                name = "סטודיו לדוגמה", taxId = "301234567", address = "הגפן 4, חיפה", phone = "050-5550148", email = "",
                vatStatus = VatStatus.LICENSED, incomeTrack = IncomeTrack.MICRO, btlStatus = BtlStatus.SELF_EMPLOYED,
                hasSalary = true, monthlySalary = 900_000, openingYear = 2026,
            ),
            firstNumber = 101,
        )
    }

    @After fun tearDown() = db.close()

    private fun draft(net: Long?, business: Boolean = false, type: DocType = DocType.TAX_INVOICE_RECEIPT, client: String = "דנה לוי") =
        DocumentDraft(type, today, null, client, if (business) "514567890" else "", business, "סדנת אובניים", net, PaymentMethod.BIT, "55102")

    @Test fun numbering_continues_from_wizard_and_is_per_type() = runTest {
        val a = repo.issue(draft(64_000), today)
        val b = repo.issue(draft(38_000, client = "גל ברק"), today)
        val inv = repo.issue(draft(10_000, type = DocType.TAX_INVOICE), today)
        assertEquals(101L, a.number)
        assertEquals(102L, b.number)
        assertEquals(1L, inv.number)
        assertEquals(11_520L, a.vat)
        assertEquals("חשבונית מס בלי תשלום לא שומרת אמצעי תשלום", null, inv.paymentMethod)
    }

    @Test fun pdf_is_written_with_hash() = runTest {
        val a = repo.issue(draft(64_000), today)
        val saved = db.documents().get(a.id)!!
        assertNotNull(saved.pdfPath)
        assertTrue(File(saved.pdfPath!!).length() > 500)
        assertEquals(64, saved.sha256!!.length)
    }

    @Test fun clients_are_created_once() = runTest {
        repo.issue(draft(64_000), today)
        repo.issue(draft(20_000), today)
        assertEquals(1, repo.clients.first().size)
    }

    @Test fun issued_documents_cannot_change_or_be_deleted() = runTest {
        val a = repo.issue(draft(64_000), today)
        try {
            db.openHelper.writableDatabase.execSQL("UPDATE document SET net = 1 WHERE id = ${a.id}")
            fail("update should be blocked")
        } catch (e: Exception) { assertTrue(e.message!!.contains("immutable")) }
        try {
            db.openHelper.writableDatabase.execSQL("DELETE FROM document WHERE id = ${a.id}")
            fail("delete should be blocked")
        } catch (e: Exception) { assertTrue(e.message!!.contains("cannot be deleted")) }
        assertEquals(64_000L, db.documents().get(a.id)!!.net)
    }

    @Test fun credit_note_refers_to_original_and_is_capped() = runTest {
        val a = repo.issue(draft(45_000, client = "רוני"), today)
        val c = repo.issueCredit(a.id, 45_000, "הסדנה בוטלה", today)
        assertEquals(DocType.CREDIT_NOTE, c.type)
        assertEquals(1L, c.number)
        assertEquals(a.id, c.creditForId)
        assertEquals(8_100L, c.vat)
        try { repo.issueCredit(a.id, 1, "שוב", today); fail() } catch (e: AppException) { assertTrue(e.message!!.contains("גבוה")) }
        // המקור לא השתנה
        assertEquals(45_000L, db.documents().get(a.id)!!.net)
    }

    @Test fun allocation_flag_and_entry() = runTest {
        val big = repo.issue(draft(650_000, business = true, type = DocType.TAX_INVOICE), today)
        assertTrue(big.allocationRequired)
        assertTrue(db.documents().get(big.id)!!.allocationPending)
        repo.setAllocation(big.id, "123456789")
        val after = db.documents().get(big.id)!!
        assertFalse(after.allocationPending)
        assertTrue(after.pdfPath!!.endsWith("-alloc.pdf"))
        try { repo.setAllocation(big.id, "987654321"); fail() } catch (e: AppException) { }
        val small = repo.issue(draft(240_000, business = true), today)
        assertFalse(small.allocationRequired)
    }

    @Test fun licensed_cannot_cancel_tax_invoice_and_rejects_future_date() = runTest {
        val a = repo.issue(draft(10_000), today)
        try { repo.cancel(a.id, "טעות"); fail() } catch (e: AppException) { assertTrue(e.message!!.contains("זיכוי")) }
        try { repo.issue(draft(10_000).copy(date = today.plusDays(1)), today); fail() } catch (e: AppException) { }
    }

    @Test fun backup_zip_contains_db_pdfs_and_hashes() = runTest {
        repo.issue(draft(64_000), today)
        val csv = repo.exportJournalCsv().readText()
        assertTrue(csv.contains("חשבונית מס קבלה,0101"))
        val names = ZipFile(repo.exportZip()).use { z -> z.entries().toList().map { it.name } }
        assertTrue(names.containsAll(listOf("journal.csv", "expenses.csv", "hashes.txt")))
        assertTrue(names.any { it.startsWith("docs/") && it.endsWith(".pdf") })
    }
}
