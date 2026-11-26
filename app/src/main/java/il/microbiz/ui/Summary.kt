package il.microbiz.ui

import il.microbiz.data.BusinessEntity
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
) {
    val profile = business.profile
    val year = today.year
    val params = YearParams.forYear(year)
    private val lines = docs.map { it.line() }
    private val expenseLines = expenses.map { it.line() }
    private val opening = if (business.openingYear == year) business.openingTurnover else 0

    val ytd = Turnover.yearToDate(lines, profile, today, opening)
    val forecast = Turnover.forecast(ytd, today)
    val capShare = Turnover.capShare(ytd, params.turnoverCap)
    val forecastShare = Turnover.capShare(forecast, params.turnoverCap)
    val capLeft = params.turnoverCap - ytd
    val thisMonth = Turnover.sum(lines, profile, today.withDayOfMonth(1), today)
    val monthly = Turnover.monthly(lines, profile, year).toMutableList().also { m ->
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

    val taxEstimate: IncomeTax.Estimate = IncomeTax.estimate(
        businessTaxable = IncomeTax.businessTaxable(profile, forecast, expensesYtd, params),
        salaryAnnual = business.monthlySalary * 12,
        withheld = docs.filter { it.date.year == year }.sumOf { it.withholding },
        brackets = params.taxBrackets,
    )

    val pendingAllocations = docs.filter { it.allocationPending }
    val creditedIds: Set<Long> = docs.mapNotNull { it.creditForId }.toSet()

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
        pendingAllocations.forEach { add(Task("מספר הקצאה ל-${it.displayNumber}", it.clientName, true)) }
        if (capShare >= 0.8 || forecastShare >= 1.0) {
            val what = if (profile.isLicensed) "תצא/י מהמסלול הזעיר" else "תצטרך/י לעבור לעוסק מורשה"
            add(Task("המחזור מתקרב לתקרה", "${(capShare * 100).toInt()}% מהתקרה. מעבר לתקרה $what", true))
        }
        if (profile.btl.name == "NOT_MEETING_DEFINITION" && (btlTest.meetsDefinition || btlTest.incomeGap < params.btlFullIncome / 10)) {
            add(Task("מעמד בביטוח לאומי", "ההכנסה מתקרבת לתנאי עובד עצמאי. ייתכן שצריך להודיע לביטוח לאומי", true))
        }
    }
}
