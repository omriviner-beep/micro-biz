package il.microbiz.ui

import il.microbiz.BackupStatus
import il.microbiz.data.BusinessEntity
import il.microbiz.data.VatStatusEntity
import il.microbiz.domain.Profile
import il.microbiz.domain.VatHistory
import il.microbiz.domain.VatStatus
import il.microbiz.data.PaymentEntity
import il.microbiz.data.PaymentKind
import il.microbiz.domain.BtlStatus
import il.microbiz.domain.BtlTracking
import il.microbiz.data.DocStatus
import il.microbiz.domain.DocType
import il.microbiz.domain.Payments
import il.microbiz.data.DocumentEntity
import il.microbiz.data.ExpenseEntity
import il.microbiz.data.FilingEntity
import il.microbiz.domain.Btl
import il.microbiz.domain.IncomeTax
import il.microbiz.domain.Money
import il.microbiz.domain.Turnover
import il.microbiz.domain.VatPeriod
import il.microbiz.domain.VatReport
import il.microbiz.domain.VatReports
import il.microbiz.domain.YearParams
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class Task(val title: String, val detail: String, val urgent: Boolean)

/** כל המספרים שהמסכים מציגים, מחושבים ממסמכים והוצאות בלבד. */
class Summary(
    val business: BusinessEntity,
    val docs: List<DocumentEntity>,
    val expenses: List<ExpenseEntity>,
    val filings: List<FilingEntity>,
    val today: LocalDate = LocalDate.now(),
    val backup: BackupStatus = BackupStatus(null, null, null, false),
    val payments: List<PaymentEntity> = emptyList(),
    val paramOverrides: Map<Int, YearParams> = emptyMap(),
    val vatChanges: List<VatStatusEntity> = emptyList(),
) {
    val profile = business.profile
    val year = today.year
    val params = YearParams.forYear(year, paramOverrides)
    val paramsKnown = YearParams.isKnown(year, paramOverrides)
    val nextYearKnown = YearParams.isKnown(year + 1, paramOverrides)
    private val lines = docs.map { it.line() }
    private val expenseLines = expenses.map { it.line() }
    private val opening = if (business.openingYear == year) business.openingTurnover else 0

    /** המעמד במע״מ בכל תאריך (למעבר מפטור למורשה באמצע שנה). */
    val vatHistory = VatHistory(vatChanges.map { it.fromDate to it.status }, business.vatStatus)
    private val vatOn: (LocalDate) -> VatStatus = vatHistory::statusOn
    /** האם מסמך נכנס למחזור, לפי המעמד בתאריך שבו הופק. */
    fun counts(d: DocumentEntity): Boolean = d.status == DocStatus.ISSUED && Profile.countsAsTurnover(d.type, vatOn(d.date))
    val switchedThisYear: LocalDate? = vatHistory.lastChange?.takeIf { it.year == year }

    val ytd = Turnover.yearToDate(lines, profile, today, opening, vatOn)
    val forecast = Turnover.forecast(ytd, today)
    val capShare = Turnover.capShare(ytd, params.turnoverCap)
    val forecastShare = Turnover.capShare(forecast, params.turnoverCap)
    val capLeft = params.turnoverCap - ytd
    val thisMonth = Turnover.sum(lines, profile, today.withDayOfMonth(1), today, vatOn)
    /** מחזור השנה בתקופה שבה העסק היה פטור (להצהרה השנתית למע״מ). */
    val exemptTurnoverYtd: Long =
        docs.filter { it.date.year == year && counts(it) && vatOn(it.date) == VatStatus.EXEMPT }.sumOf { it.net } +
            (if (vatOn(today.withDayOfYear(1)) == VatStatus.EXEMPT) opening else 0)
    val monthly = Turnover.monthly(lines, profile, year, vatOn).toMutableList().also { m ->
        // יתרת הפתיחה מהאשף לא שייכת לחודש מסוים, ולכן לא נכנסת לגרף.
        m.indices.filter { it > today.monthValue - 1 }.forEach { m[it] = 0 }
    }

    val expensesYtd = expenses.filter { it.date.year == year }.sumOf { it.gross - it.vat }
    val flatDeduction = Money.percent(ytd, params.flatExpenseRate)

    val currentVat: VatReport = VatReports.build(VatPeriod.forDate(today), lines, expenseLines)
    val previousVat: VatReport = VatReports.build(VatPeriod.forDate(today).previous(), lines, expenseLines)
    fun vatFor(period: VatPeriod) = VatReports.build(period, lines, expenseLines)
    fun isFiled(key: String) = filings.any { it.key == key }

    /** הכנסה חודשית ממוצעת מהעסק, כפי שביטוח לאומי והמס רואים אותה. */
    val monthlyBusinessIncome: Long = run {
        val taxable = IncomeTax.businessTaxable(profile, ytd, expensesYtd, params)
        taxable / today.monthValue.coerceAtLeast(1)
    }
    val btlTest = Btl.definitionTest(business.weeklyHours, monthlyBusinessIncome, params)
    val btlEstimate = Btl.nonWorkEstimate(monthlyBusinessIncome, params)

    // מעקב תשלומים
    val btlPayments = payments.filter { it.kind == PaymentKind.BTL }
    val btlPaidYtd = btlPayments.filter { it.date.year == year }.sumOf { it.amount }
    val btlGap: Int? = BtlTracking.gapPercent(monthlyBusinessIncome, business.btlDeclaredMonthlyIncome)
    // הבדיקה מתחילה מהתשלום הראשון שנרשם השנה, כדי לא לסמן חודשים מלפני תחילת השימוש באפליקציה.
    val btlMissingMonths: List<Int> = run {
        val first = btlPayments.filter { it.date.year == year }.minOfOrNull { it.date }
        if (business.btlMonthlyAdvance <= 0 || first == null) emptyList()
        else BtlTracking.monthsWithoutPayment(btlPayments.map { it.date }, today, first.withDayOfMonth(1))
    }
    val taxAdvancesYtd = payments.filter { it.kind == PaymentKind.TAX_ADVANCE && it.date.year == year }.sumOf { it.amount }

    val taxEstimate: IncomeTax.Estimate = IncomeTax.estimate(
        businessTaxable = IncomeTax.businessTaxable(profile, forecast, expensesYtd, params),
        salaryAnnual = business.monthlySalary * 12,
        withheld = docs.filter { it.date.year == year }.sumOf { it.withholding },
        brackets = params.taxBrackets,
    )

    val pendingAllocations = docs.filter { it.allocationPending }
    val creditedIds: Set<Long> = docs.mapNotNull { it.creditForId }.toSet()

    /** יתרה לתשלום בחשבונית מס (0 לכל מסמך אחר). */
    fun remainingFor(d: DocumentEntity): Long =
        if (d.type != DocType.TAX_INVOICE || d.status != DocStatus.ISSUED) 0
        else Payments.remaining(
            d.total,
            docs.filter { it.creditForId == d.id }.sumOf { it.total },
            docs.filter { it.paysForId == d.id && it.status == DocStatus.ISSUED }.sumOf { it.total },
        )

    val openInvoices: List<Pair<DocumentEntity, Long>> =
        docs.filter { it.type == DocType.TAX_INVOICE }.map { it to remainingFor(it) }.filter { it.second > 0 }

    val tasks: List<Task> = buildList {
        val prev = VatPeriod.forDate(today).previous()
        if (profile.isLicensed && !isFiled(prev.key)) {
            val days = ChronoUnit.DAYS.between(today, prev.due)
            add(Task("דיווח מע״מ ${prev.label}", if (days >= 0) "עד ${prev.due.he()}, בעוד $days ימים" else "המועד ${prev.due.he()} עבר", days <= 7))
        }
        val cur = VatPeriod.forDate(today)
        if (profile.isLicensed && ChronoUnit.DAYS.between(today, cur.due) <= 30) {
            add(Task("דיווח מע״מ ${cur.label}", "עד ${cur.due.he()}", false))
        }
        if (!profile.isLicensed && today.monthValue == 1 && !isFiled("VATDECL-${year - 1}")) {
            add(Task("הצהרת עוסק פטור ${year - 1}", "עד 31.01.$year", true))
        }
        if (profile.isMicro && today.monthValue <= 3 && !isFiled("SHORT-${year - 1}")) {
            add(Task("דיווח מקוצר ${year - 1}", "עד 31.03.$year", today.monthValue == 3))
        }
        if (profile.needsTaxCoordination && business.taxCoordinationYear != year) {
            add(Task("תיאום מס $year", "בלי תיאום מס יידרש דוח שנתי מלא במקום הדיווח המקוצר", today.monthValue == 1 || today.monthValue >= 11))
        }
        when {
            backup.lastError != null -> add(Task("הגיבוי האוטומטי נכשל", "${backup.lastError}. אפשר לבחור קובץ גיבוי מחדש ב\"עוד\"", true))
            backup.target == null && docs.isNotEmpty() ->
                add(Task("לא הוגדר גיבוי אוטומטי", "הנתונים נשמרים רק בטלפון. מומלץ לבחור קובץ גיבוי ב-Google Drive (עוד › גיבוי)", true))
            backup.dirty && backup.lastAt != null && System.currentTimeMillis() - backup.lastAt > 3 * 86_400_000L ->
                add(Task("לא בוצע גיבוי ${(System.currentTimeMillis() - backup.lastAt) / 86_400_000L} ימים", "פתח/י את \"עוד › גיבוי\" ולחץ/י \"גבה עכשיו\"", true))
        }
        if (!paramsKnown) add(Task("פרמטרים לשנת $year חסרים", "האפליקציה משתמשת בערכים של שנה קודמת (תקרה, מע״מ, מדרגות). אפשר לעדכן ב\"עוד › פרמטרים\"", true))
        else if (today.monthValue == 12 && !nextYearKnown) add(Task("הכנת פרמטרים לשנת ${year + 1}", "כשהערכים החדשים יפורסמו, אפשר לעדכן אותם ב\"עוד › פרמטרים\"", false))
        pendingAllocations.forEach { add(Task("מספר הקצאה ל-${it.displayNumber}", it.clientName, true)) }
        openInvoices.filter { ChronoUnit.DAYS.between(it.first.date, today) > 30 }.forEach { (inv, left) ->
            add(Task("חשבונית ${inv.displayNumber} לא שולמה", "${inv.clientName} · יתרה ${Money.format(left, false)} · ${ChronoUnit.DAYS.between(inv.date, today)} ימים", false))
        }
        if (!profile.isLicensed && capShare >= 1.0) {
            add(Task("עברת את תקרת עוסק פטור", "צריך לפתוח תיק עוסק מורשה ברשות המסים. אחרי האישור, עדכן/י ב\"עוד › פרטי העסק\" את המעבר עם התאריך", true))
        } else if (capShare >= 0.8 || forecastShare >= 1.0) {
            val what = if (profile.isLicensed) "תצא/י מהמסלול הזעיר" else "תצטרך/י לעבור לעוסק מורשה"
            add(Task("המחזור מתקרב לתקרה", "${(capShare * 100).toInt()}% מהתקרה. מעבר לתקרה $what", true))
        }
        if (profile.btl == BtlStatus.SELF_EMPLOYED && BtlTracking.shouldUpdate(btlGap)) {
            val dir = if (btlGap!! > 0) "גבוהה" else "נמוכה"
            add(Task("עדכון הכנסה בביטוח לאומי", "ההכנסה בפועל $dir ב-${kotlin.math.abs(btlGap)}% ממה שדווח. עדכון ימנע חוב או תשלום יתר בסוף השנה", false))
        }
        if (btlMissingMonths.isNotEmpty()) {
            add(Task("מקדמות ביטוח לאומי", "לא נרשם תשלום עבור ${btlMissingMonths.joinToString(", ") { VatPeriod.monthName(it) }}", false))
        }
        if (profile.btl.name == "NOT_MEETING_DEFINITION" && (btlTest.meetsDefinition || btlTest.incomeGap < params.btlFullIncome / 10)) {
            add(Task("מעמד בביטוח לאומי", "ההכנסה מתקרבת לתנאי עובד עצמאי. ייתכן שצריך להודיע לביטוח לאומי", true))
        }
    }
}
