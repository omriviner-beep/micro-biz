package il.microbiz.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import il.microbiz.AppLock
import il.microbiz.LockPrefs
import il.microbiz.domain.BtlStatus
import il.microbiz.domain.BtlTracking
import il.microbiz.domain.IncomeTrack
import il.microbiz.domain.VatStatus
import il.microbiz.pdf.PdfWriter
import il.microbiz.ui.Summary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase3Test {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val today = LocalDate.of(2026, 11, 26)

    @Test fun btl_gap_and_missing_months() {
        assertEquals(19, BtlTracking.gapPercent(547_000, 460_000))
        assertEquals(-20, BtlTracking.gapPercent(400_000, 500_000))
        assertNull(BtlTracking.gapPercent(400_000, 0))
        assertTrue(BtlTracking.shouldUpdate(19))
        assertFalse(BtlTracking.shouldUpdate(15))
        assertFalse(BtlTracking.shouldUpdate(null))
        val paid = listOf(1, 2, 3, 5, 6, 7, 8, 9, 10).map { LocalDate.of(2026, it, 15) } + LocalDate.of(2025, 4, 15)
        // נובמבר עוד לא נבדק (החודש הנוכחי). אפריל חסר.
        assertEquals(listOf(4), BtlTracking.monthsWithoutPayment(paid, today, LocalDate.of(2026, 1, 1)))
        // עסק שנפתח באוגוסט נבדק רק מאוגוסט
        assertEquals(listOf(8, 9, 10), BtlTracking.monthsWithoutPayment(emptyList(), today, LocalDate.of(2026, 8, 1)))
    }

    private class MemPrefs(override var enabled: Boolean) : LockPrefs

    @Test fun lock_relocks_only_after_timeout() {
        val lock = AppLock(MemPrefs(true), timeoutMs = 60_000)
        assertTrue("נעול בהפעלה", lock.locked.value)
        lock.onStart(0); lock.unlock()
        assertFalse(lock.locked.value)
        lock.onStop(1_000); lock.onStart(30_000)
        assertFalse("חצי דקה ברקע (למשל שליחה בוואטסאפ) לא נועלת", lock.locked.value)
        lock.onStop(40_000); lock.onStart(101_000)
        assertTrue("יותר מדקה ברקע נועלת", lock.locked.value)
        lock.setEnabled(false)
        assertFalse(lock.locked.value)
        lock.onStop(0); lock.onStart(999_999)
        assertFalse("כבויה לא ננעלת", lock.locked.value)
        assertFalse(AppLock(MemPrefs(false)).locked.value)
    }

    @Test fun payments_are_saved_validated_and_backed_up() = runBlocking {
        val dir = File(ctx.filesDir, "p3-${System.nanoTime()}").apply { mkdirs() }
        val dbFile = File(dir, AppDatabase.NAME)
        var changes = 0
        val db = AppDatabase.atPath(ctx, dbFile.path)
        val repo = Repository(db, File(dir, "files"), File(dir, "cache"), dbFile, PdfWriter { f, _, _, _ -> f.parentFile?.mkdirs(); f.writeText("x") }) { changes++ }
        val business = BusinessEntity(
            name = "עסק", taxId = "301234567", address = "", phone = "", email = "", vatStatus = VatStatus.LICENSED,
            incomeTrack = IncomeTrack.MICRO, btlStatus = BtlStatus.SELF_EMPLOYED, hasSalary = false, openingYear = 2026,
            btlDeclaredMonthlyIncome = 460_000, btlMonthlyAdvance = 41_200,
        )
        repo.completeOnboarding(business, 1)
        repo.addPayment(PaymentKind.BTL, LocalDate.of(2026, 10, 15), 41_200, today = today)
        repo.addPayment(PaymentKind.BTL, LocalDate.of(2026, 8, 15), 41_200, today = today)
        try { repo.addPayment(PaymentKind.BTL, today.plusDays(1), 41_200, today = today); fail() } catch (e: AppException) { }
        try { repo.addPayment(PaymentKind.BTL, today, null, today = today); fail() } catch (e: AppException) { }
        assertEquals(2, changes)
        val payments = repo.payments.first()
        assertEquals(2, payments.size)

        val s = Summary(repo.business.first()!!, emptyList(), emptyList(), emptyList(), today, payments = payments)
        assertEquals(82_400L, s.btlPaidYtd)
        // הבדיקה מתחילה מאוגוסט (התשלום הראשון שנרשם), ולכן רק ספטמבר חסר
        assertEquals(listOf(9), s.btlMissingMonths)
        assertTrue(s.tasks.any { it.title == "מקדמות ביטוח לאומי" })

        val names = ZipFile(repo.exportZip()).use { z -> z.entries().toList().map { it.name } }
        assertTrue("payments.csv" in names)
        db.close()
    }

    @Test fun migration_from_v2_adds_payments_and_keeps_data() {
        val dir = File(ctx.filesDir, "m2-${System.nanoTime()}").apply { mkdirs() }
        val dbFile = File(dir, AppDatabase.NAME)
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { raw ->
            javaClass.classLoader!!.getResource("schema-v2.sql").readText().split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach(raw::execSQL)
            raw.execSQL("""INSERT INTO business VALUES (1,'ישן','301234567','','','','LICENSED','MICRO','SELF_EMPLOYED',1,900000,10,0,2026,2026)""")
            raw.version = 2
        }
        val db = AppDatabase.atPath(ctx, dbFile.path)
        runBlocking {
            val b = db.business().get()!!
            assertEquals("ישן", b.name)
            assertEquals(900_000L, b.monthlySalary)
            assertEquals(0L, b.btlDeclaredMonthlyIncome)
            db.payments().insert(PaymentEntity(kind = PaymentKind.BTL, date = today, amount = 100))
            assertEquals(1, db.payments().all().size)
        }
        db.close()
    }
}
