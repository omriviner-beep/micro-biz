package il.microbiz.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasScrollAction
import androidx.test.core.app.ApplicationProvider
import il.microbiz.data.AppDatabase
import il.microbiz.data.BusinessEntity
import il.microbiz.data.DocumentDraft
import il.microbiz.data.ExpenseCategory
import il.microbiz.data.Repository
import il.microbiz.domain.BtlStatus
import il.microbiz.domain.DocType
import il.microbiz.domain.IncomeTrack
import il.microbiz.domain.PaymentMethod
import il.microbiz.domain.VatStatus
import il.microbiz.pdf.DocumentPdf
import il.microbiz.pdf.PdfWriter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

/**
 * מצלם את המסכים עם נתוני דוגמה, כדי לבדוק את הממשק בלי מכשיר.
 * התמונות נשמרות ב-app/build/screenshots.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h900dp-xhdpi")
class ScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val out = File("build/screenshots").apply { mkdirs() }
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    private val business = BusinessEntity(
        name = "נועה כהן, סטודיו לקרמיקה", taxId = "301234567", address = "הגפן 4, חיפה", phone = "050-5550148", email = "",
        vatStatus = VatStatus.LICENSED, incomeTrack = IncomeTrack.MICRO, btlStatus = BtlStatus.NOT_MEETING_DEFINITION,
        hasSalary = true, monthlySalary = 900_000, weeklyHours = 10, openingTurnover = 0, openingYear = LocalDate.now().year,
    )

    private fun shot(name: String) {
        compose.waitForIdle()
        val v = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tab(label: String) {
        compose.onAllNodesWithText(label).onFirst().performClick()
        compose.waitForIdle()
    }

    private fun seed(): Repository {
        val db = AppDatabase.inMemory(ctx)
        val dir = File(ctx.filesDir, "s-${System.nanoTime()}")
        val fake = PdfWriter { f, _, _, _ -> f.parentFile?.mkdirs(); f.writeText("pdf") }
        val repo = Repository(db, dir, File(dir, "c"), File(dir, "db"), fake)
        val today = LocalDate.now()
        runBlocking {
            repo.completeOnboarding(business, 101)
            val clients = listOf("דנה לוי" to "סדנת אובניים, 2 משתתפים", "גל ברק" to "סדנת ערב", "שירה נחום" to "סדנה פרטית", "יעל דהן" to "כלי בהזמנה")
            // כ-8,000 ש״ח בחודש מתחילת השנה ועד היום
            var n = 0
            for (m in 1..today.monthValue) {
                for (k in 0 until 4) {
                    val day = minOf(3 + k * 7, if (m == today.monthValue) today.dayOfMonth else 28)
                    val (c, desc) = clients[(n++) % clients.size]
                    val net = listOf(150_000L, 180_000L, 210_000L, 260_000L)[(m + k) % 4]
                    repo.issue(DocumentDraft(DocType.TAX_INVOICE_RECEIPT, LocalDate.of(today.year, m, day), null, c, "", false, desc, net, PaymentMethod.entries[(m + k) % 4], "", 0), today)
                }
            }
            val credited = repo.issue(DocumentDraft(DocType.TAX_INVOICE_RECEIPT, today.minusDays(6), null, "רוני אבוטבול", "", false, "סדנה", 45_000, PaymentMethod.BIT, "77120"), today)
            repo.issueCredit(credited.id, 45_000, "הסדנה בוטלה והתשלום הוחזר", today)
            repo.issue(DocumentDraft(DocType.TAX_INVOICE, today, null, "סטודיו אורן בע״מ", "514567890", true, "סדרת 40 ספלים ממותגים", 650_000, null, ""), today)
            repo.addExpense(today.minusDays(1), "חומרי קרמיקה בע״מ", "55120", 48_600, 7_414, ExpenseCategory.MATERIALS, today)
            repo.addExpense(today.minusDays(14), "תנור – תיקון", "8812", 115_000, 17_542, ExpenseCategory.EQUIPMENT, today)
            repo.addExpense(today.minusDays(23), "פרסום אינסטגרם", "", 20_000, 3_051, ExpenseCategory.MARKETING, today)
        }
        return repo
    }

    @Test fun main_screens() {
        val repo = seed()
        compose.setContent { AppRoot(repo) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("משימות").fetchSemanticsNodes().isNotEmpty() }
        shot("1-home")
        tab("מסמכים"); shot("2-documents")
        compose.onAllNodesWithText("סטודיו אורן בע״מ", substring = true).onFirst().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("מספר הקצאה").fetchSemanticsNodes().isNotEmpty() }
        shot("3-document-allocation")
    }

    @Test fun tabs() {
        val repo = seed()
        val backup = il.microbiz.BackupController(ctx, { repo }, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), File(ctx.filesDir, "x.db"))
        compose.setContent { AppRoot(repo, backup) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("משימות").fetchSemanticsNodes().isNotEmpty() }
        tab("עוד"); shot("10-more")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("שחזור מגיבוי"))
        shot("11-more-backup")
        tab("הוצאות"); shot("5-expenses")
        tab("דוחות"); shot("6-reports-top")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("הערכת מס: משכורת ועסק"))
        shot("7-reports-tax")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("ייצוא"))
        shot("8-reports-btl")
    }

    @Test fun btl_tracking_and_lock() {
        val repo = seed()
        runBlocking {
            repo.saveBusiness(business.copy(btlStatus = BtlStatus.SELF_EMPLOYED, btlDeclaredMonthlyIncome = 460_000, btlMonthlyAdvance = 41_200))
            listOf(8, 9, 10).forEach { m -> repo.addPayment(il.microbiz.data.PaymentKind.BTL, LocalDate.of(LocalDate.now().year, m, 15), 41_200) }
        }
        compose.setContent { AppRoot(repo) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("משימות").fetchSemanticsNodes().isNotEmpty() }
        tab("דוחות")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("＋ רישום תשלום ביטוח לאומי"))
        shot("12-btl-tracking")
    }

    @Test fun params_screen() {
        val repo = seed()
        compose.setContent { AppRoot(repo) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("משימות").fetchSemanticsNodes().isNotEmpty() }
        tab("עוד")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("עדכון פרמטרים"))
        compose.onNodeWithText("עדכון פרמטרים").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("מדרגות מס הכנסה (חודשיות)").fetchSemanticsNodes().isNotEmpty() }
        shot("14-params")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("המדרגות אומתו מול רשות המסים"))
        shot("15-params-brackets")
    }

    @Test fun lock_screen() {
        compose.setContent { MicroBizTheme { LockScreen(onUnlock = {}) } }
        shot("13-lock")
    }

    @Test fun new_document() {
        val repo = seed()
        compose.setContent { AppRoot(repo) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("משימות").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("＋ מסמך חדש").performClick()
        compose.waitForIdle()
        shot("4-new-document")
    }

    @Test fun onboarding() {
        val db = AppDatabase.inMemory(ctx)
        val dir = File(ctx.filesDir, "o-${System.nanoTime()}")
        val repo = Repository(db, dir, File(dir, "c"), File(dir, "db"))
        compose.setContent { AppRoot(repo) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("ברוך הבא ל-Micro-Biz").fetchSemanticsNodes().isNotEmpty() }
        shot("0-onboarding-1")
        compose.onNodeWithText("שם העסק כפי שיופיע במסמכים").performTextInput("סטודיו לדוגמה")
        compose.onNodeWithText("מספר עוסק (ת״ז)").performTextInput("301234567")
        compose.onNodeWithText("המשך").performClick()
        compose.waitForIdle()
        shot("0-onboarding-2-profile")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("שעות עבודה בעסק בשבוע (ממוצע)"))
        shot("0-onboarding-2-profile-b")
    }

    /** דוחות ה-PDF לרואה החשבון, כתמונות. בודק גם שעימוד לכמה עמודים עובד. */
    @Test fun report_pdfs() {
        val repo = seed()
        val summary = runBlocking {
            Summary(repo.business.first()!!, repo.documents.first(), repo.expenses.first(), repo.filings.first(), payments = repo.payments.first())
        }
        val client = runBlocking { repo.clients.first() }.first { it.name == "דנה לוי" }
        val reports = mapOf(
            "r-vat" to il.microbiz.pdf.Reports.vat(summary, il.microbiz.domain.VatPeriod.forDate(LocalDate.now())),
            "r-journal" to il.microbiz.pdf.Reports.journal(summary),
            "r-client" to il.microbiz.pdf.Reports.client(summary, client),
            "r-annual" to il.microbiz.pdf.Reports.annual(summary),
        )
        val counts = reports.mapValues { (name, r) ->
            val pages = il.microbiz.pdf.ReportPdf.toBitmaps(r, 1.5f)
            pages.forEachIndexed { i, bmp -> File(out, "$name-${i + 1}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            pages.size
        }
        println("PAGES $counts")
        org.junit.Assert.assertTrue("ספר תקבולים עם עשרות מסמכים נפרש על כמה עמודים", counts["r-journal"]!! >= 2)
    }

    /** ה-PDF עצמו: אותו קוד ציור, על תמונה במקום על דף PDF. */
    @Test fun invoice_page() {
        val repo = seed()
        val all = runBlocking { repo.documents.first() }
        val doc = all.first { it.type == DocType.TAX_INVOICE_RECEIPT }
        val credit = all.first { it.type == DocType.CREDIT_NOTE }
        val original = all.first { it.id == credit.creditForId }
        for ((name, d, o) in listOf(Triple("9-invoice", doc, null), Triple("9-credit-note", credit, original))) {
            val bmp = Bitmap.createBitmap(DocumentPdf.PAGE_W * 2, DocumentPdf.PAGE_H * 2, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.scale(2f, 2f)
            DocumentPdf.draw(c, business, d, o)
            File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
