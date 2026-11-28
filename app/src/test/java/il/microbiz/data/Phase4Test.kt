package il.microbiz.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import il.microbiz.domain.BtlStatus
import il.microbiz.domain.DocType
import il.microbiz.domain.IncomeTrack
import il.microbiz.domain.Money
import il.microbiz.domain.PaymentMethod
import il.microbiz.domain.TaxBracket
import il.microbiz.domain.VatPeriod
import il.microbiz.domain.VatStatus
import il.microbiz.domain.YearParams
import il.microbiz.pdf.KV
import il.microbiz.pdf.ReportPdf
import il.microbiz.pdf.Reports
import il.microbiz.pdf.Table
import il.microbiz.pdf.PdfWriter
import il.microbiz.ui.Summary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase4Test {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val today = LocalDate.of(2026, 11, 26)
    private val business = BusinessEntity(
        name = "עסק", taxId = "301234567", address = "", phone = "", email = "", vatStatus = VatStatus.LICENSED,
        incomeTrack = IncomeTrack.MICRO, btlStatus = BtlStatus.SELF_EMPLOYED, hasSalary = false, openingYear = 2026,
    )

    private fun repo(): Pair<AppDatabase, Repository> {
        val dir = File(ctx.filesDir, "p4-${System.nanoTime()}").apply { mkdirs() }
        val db = AppDatabase.atPath(ctx, File(dir, AppDatabase.NAME).path)
        return db to Repository(db, File(dir, "f"), File(dir, "c"), File(dir, AppDatabase.NAME), PdfWriter { f, _, _, _ -> f.parentFile?.mkdirs(); f.writeText("x") })
    }

    @Test fun params_json_round_trip_and_validation() {
        val p = YearParams.Y2026
        assertEquals(p, YearParamsJson.fromJson(YearParamsJson.toJson(p)))
        assertNull(YearParamsJson.validate(p))
        assertNotNull(YearParamsJson.validate(p.copy(turnoverCap = 0)))
        assertNotNull(YearParamsJson.validate(p.copy(vatRate = BigDecimal("0.5"))))
        assertNotNull("המדרגה האחרונה בלי תקרה", YearParamsJson.validate(p.copy(taxBrackets = listOf(TaxBracket(100, BigDecimal("0.1"))))))
        assertNotNull("מדרגות עולות", YearParamsJson.validate(p.copy(taxBrackets = listOf(TaxBracket(200, BigDecimal("0.1")), TaxBracket(100, BigDecimal("0.2")), TaxBracket(null, BigDecimal("0.3"))))))
    }

    @Test fun unknown_year_falls_back_and_raises_task() {
        val y27 = YearParams.forYear(2027)
        assertEquals(2027, y27.year)
        assertEquals(YearParams.Y2026.turnoverCap, y27.turnoverCap)
        assertFalse(YearParams.isKnown(2027))
        val jan = LocalDate.of(2027, 1, 10)
        val s = Summary(business, emptyList(), emptyList(), emptyList(), jan)
        assertTrue(s.tasks.any { it.title == "פרמטרים לשנת 2027 חסרים" })
        val fixed = Summary(business, emptyList(), emptyList(), emptyList(), jan, paramOverrides = mapOf(2027 to y27.copy(turnoverCap = Money.shekels(125_000))))
        assertFalse(fixed.tasks.any { it.title.startsWith("פרמטרים") })
        assertEquals(Money.shekels(125_000), fixed.params.turnoverCap)
        // בדצמבר: תזכורת להכין את השנה הבאה
        assertTrue(Summary(business, emptyList(), emptyList(), emptyList(), LocalDate.of(2026, 12, 5)).tasks.any { it.title == "הכנת פרמטרים לשנת 2027" })
    }

    @Test fun saved_params_drive_new_invoices() = runBlocking {
        val (db, repo) = repo()
        repo.completeOnboarding(business, 1)
        repo.saveParams(YearParams.Y2026.copy(vatRate = BigDecimal("0.17")))
        val doc = repo.issue(DocumentDraft(DocType.TAX_INVOICE_RECEIPT, today, null, "דנה", "", false, "סדנה", 100_000, PaymentMethod.BIT, ""), today)
        assertEquals(17_000L, doc.vat)
        assertEquals(1700, doc.vatRateBp)
        try { repo.saveParams(YearParams.Y2026.copy(turnoverCap = -1)); fail() } catch (e: AppException) { }
        repo.resetParams(2026)
        assertEquals(BigDecimal("0.18"), repo.params(2026).vatRate)
        db.close()
    }

    @Test fun report_numbers_match_the_summary() = runBlocking {
        val (db, repo) = repo()
        repo.completeOnboarding(business, 1)
        repeat(30) { i ->
            repo.issue(DocumentDraft(DocType.TAX_INVOICE_RECEIPT, LocalDate.of(2026, 11, 1 + i % 25), null, "לקוח ${i % 4}", "", false, "עבודה", 10_000L * (i + 1), PaymentMethod.CASH, ""), today)
        }
        repo.addExpense(LocalDate.of(2026, 11, 3), "ספק", "1", 11_800, 1_800, ExpenseCategory.MATERIALS, today)
        val s = Summary(repo.business.first()!!, repo.documents.first(), repo.expenses.first(), emptyList(), today)
        val period = VatPeriod.forDate(today)
        val report = Reports.vat(s, period)
        val kv = report.blocks.filterIsInstance<KV>().associate { it.label to it.value }
        assertEquals(Money.format(s.vatFor(period).salesVat), kv["מע״מ עסקאות"])
        assertEquals(Money.format(s.vatFor(period).payable), kv["מע״מ לתשלום"])
        val salesTable = report.blocks.filterIsInstance<Table>().first()
        assertEquals(30, salesTable.rows.size)
        val journal = Reports.journal(s)
        assertEquals(Money.format(s.ytd), (journal.blocks.first() as Table).footer!![4])
        assertTrue("עימוד לכמה עמודים", ReportPdf.toBitmaps(journal, 0.5f).size >= 1)
        db.close()
    }

    @Test fun migration_from_v3_adds_params_table() {
        val dir = File(ctx.filesDir, "m3-${System.nanoTime()}").apply { mkdirs() }
        val dbFile = File(dir, AppDatabase.NAME)
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { raw ->
            javaClass.classLoader!!.getResource("schema-v3.sql").readText().split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach(raw::execSQL)
            raw.execSQL("""INSERT INTO business VALUES (1,'ישן','301234567','','','','LICENSED','MICRO','SELF_EMPLOYED',0,0,0,0,2026,NULL,460000,41200)""")
            raw.execSQL("INSERT INTO payment (kind,date,amount,note) VALUES ('BTL',${today.toEpochDay()},41200,'')")
            raw.version = 3
        }
        val db = AppDatabase.atPath(ctx, dbFile.path)
        runBlocking {
            assertEquals(41_200L, db.business().get()!!.btlMonthlyAdvance)
            assertEquals(1, db.payments().all().size)
            db.yearParams().save(YearParamsEntity(2027, YearParamsJson.toJson(YearParams.forYear(2027))))
            assertNotNull(db.yearParams().get(2027))
        }
        db.close()
    }
}
