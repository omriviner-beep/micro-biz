package il.microbiz.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import il.microbiz.domain.BtlStatus
import il.microbiz.domain.DocType
import il.microbiz.domain.IncomeTrack
import il.microbiz.domain.PaymentMethod
import il.microbiz.domain.VatHistory
import il.microbiz.domain.VatStatus
import il.microbiz.pdf.PdfWriter
import il.microbiz.ui.Summary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase5Test {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private fun d(m: Int, day: Int) = LocalDate.of(2026, m, day)
    private val today = d(11, 26)

    @Test fun history_answers_status_by_date() {
        val h = VatHistory(listOf(LocalDate.of(2000, 1, 1) to VatStatus.EXEMPT, d(9, 1) to VatStatus.LICENSED), VatStatus.LICENSED)
        assertEquals(VatStatus.EXEMPT, h.statusOn(d(8, 31)))
        assertEquals(VatStatus.LICENSED, h.statusOn(d(9, 1)))
        assertEquals(d(9, 1), h.lastChange)
        assertEquals(VatStatus.EXEMPT, VatHistory(emptyList(), VatStatus.EXEMPT).statusOn(d(1, 1)))
        assertNull(VatHistory(emptyList(), VatStatus.EXEMPT).lastChange)
    }

    @Test fun switching_from_exempt_to_licensed_mid_year() = runBlocking {
        val dir = File(ctx.filesDir, "p5-${System.nanoTime()}").apply { mkdirs() }
        val db = AppDatabase.atPath(ctx, File(dir, AppDatabase.NAME).path)
        val repo = Repository(db, File(dir, "f"), File(dir, "c"), File(dir, AppDatabase.NAME), PdfWriter { f, _, _, _ -> f.parentFile?.mkdirs(); f.writeText("x") })
        repo.completeOnboarding(
            BusinessEntity(name = "עסק", taxId = "301234567", address = "", phone = "", email = "", vatStatus = VatStatus.EXEMPT,
                incomeTrack = IncomeTrack.MICRO, btlStatus = BtlStatus.SELF_EMPLOYED, hasSalary = false, openingYear = 2026),
            firstNumber = 1,
        )
        fun draft(type: DocType, date: LocalDate, net: Long, paysFor: Long? = null) =
            DocumentDraft(type, date, null, "לקוח", "", false, "עבודה", net, PaymentMethod.CASH, "", paysForId = paysFor)
        repo.issue(draft(DocType.RECEIPT, d(3, 10), 5_000_000), today)   // 50,000 כפטור
        repo.issue(draft(DocType.RECEIPT, d(8, 20), 7_500_000), today)   // 75,000 כפטור: עבר את התקרה

        try { repo.changeVatStatus(VatStatus.LICENSED, d(8, 1), today = today); fail("מוקדם מהמסמך האחרון") } catch (e: AppException) { }
        try { repo.changeVatStatus(VatStatus.LICENSED, today.plusDays(1), today = today); fail("עתידי") } catch (e: AppException) { }
        try { repo.changeVatStatus(VatStatus.EXEMPT, d(9, 1), today = today); fail("אותו מעמד") } catch (e: AppException) { }

        repo.changeVatStatus(VatStatus.LICENSED, d(9, 1), firstNumber = 50, today = today)
        val tir = repo.issue(draft(DocType.TAX_INVOICE_RECEIPT, d(9, 10), 1_000_000), today) // 10,000 כמורשה
        assertEquals("המספור של המסמך הראשי ממשיך מהפנקס", 50L, tir.number)
        assertEquals(180_000L, tir.vat)
        val inv = repo.issue(draft(DocType.TAX_INVOICE, d(9, 15), 1_000_000), today)        // עוד 10,000
        assertEquals(1L, inv.number)
        repo.issue(draft(DocType.RECEIPT, d(10, 1), 1_180_000, paysFor = inv.id), today)   // תשלום: לא מחזור
        try { repo.issue(draft(DocType.RECEIPT, d(10, 2), 100_000), today) } catch (e: AppException) { }

        val s = Summary(repo.business.first()!!, repo.documents.first(), emptyList(), emptyList(), today, vatChanges = repo.vatHistory.first())
        assertEquals("קבלות הפטור + שתי חשבוניות המורשה, בלי קבלת התשלום", 14_500_000L, s.ytd)
        assertEquals(12_500_000L, s.exemptTurnoverYtd)
        assertEquals(d(9, 1), s.switchedThisYear)
        assertTrue(s.profile.isLicensed)
        assertEquals(listOf(DocType.TAX_INVOICE_RECEIPT, DocType.TAX_INVOICE, DocType.RECEIPT), s.profile.issuableTypes)
        db.close()
    }

    @Test fun migration_from_v4_adds_history_table() {
        val dir = File(ctx.filesDir, "m4-${System.nanoTime()}").apply { mkdirs() }
        val dbFile = File(dir, AppDatabase.NAME)
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { raw ->
            javaClass.classLoader!!.getResource("schema-v4.sql").readText().split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach(raw::execSQL)
            raw.execSQL("""INSERT INTO business VALUES (1,'ישן','301234567','','','','EXEMPT','MICRO','SELF_EMPLOYED',0,0,0,0,2026,NULL,0,0)""")
            raw.execSQL("INSERT INTO year_params VALUES (2027, '{}')")
            raw.version = 4
        }
        val db = AppDatabase.atPath(ctx, dbFile.path)
        runBlocking {
            assertEquals(VatStatus.EXEMPT, db.business().get()!!.vatStatus)
            assertEquals(0, db.vatStatus().all().size)
            db.vatStatus().insert(VatStatusEntity(fromDate = today, status = VatStatus.LICENSED))
            assertEquals(1, db.vatStatus().all().size)
        }
        db.close()
    }
}
