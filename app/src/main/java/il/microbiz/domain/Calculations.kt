package il.microbiz.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** ייצוג מינימלי של מסמך לצורך חישובים, בלי תלות במסד הנתונים. */
data class DocLine(
    val type: DocType,
    val date: LocalDate,
    val net: Long,
    val vat: Long,
    val cancelled: Boolean = false,
)

data class ExpenseLine(
    val date: LocalDate,
    val gross: Long,
    val vat: Long,
    val isEquipment: Boolean = false,
)

object Vat {
    /** מע״מ על סכום לפני מע״מ. */
    fun onNet(net: Long, rate: BigDecimal): Long = Money.percent(net, rate)

    /** חילוץ מע״מ מסכום כולל (לחשבוניות ספקים). */
    fun fromGross(gross: Long, rate: BigDecimal): Long =
        BigDecimal(gross).multiply(rate).divide(BigDecimal.ONE + rate, 0, RoundingMode.HALF_UP).toLong()
}

object Allocation {
    /**
     * מספר הקצאה נדרש רק לעוסק מורשה, בחשבונית מס ללקוח שהוא עוסק, כשהסכום לפני מע״מ עובר את הסף.
     * חשבונית לאדם פרטי לא צריכה מספר הקצאה גם מעל הסף.
     */
    fun isRequired(profile: Profile, type: DocType, clientIsBusiness: Boolean, net: Long, date: LocalDate, params: YearParams): Boolean {
        if (!profile.isLicensed || !clientIsBusiness) return false
        if (type != DocType.TAX_INVOICE && type != DocType.TAX_INVOICE_RECEIPT) return false
        val threshold = params.allocationThresholdOn(date) ?: return false
        return net > threshold
    }
}

object Turnover {
    /**
     * מחזור עסקאות לפני מע״מ בטווח תאריכים. חשבונית זיכוי מקטינה את המחזור.
     * [vatOn] נותן את המעמד במע״מ בכל תאריך (למקרה של מעבר באמצע שנה).
     */
    fun sum(docs: List<DocLine>, profile: Profile, from: LocalDate, to: LocalDate, vatOn: (LocalDate) -> VatStatus = { profile.vat }): Long =
        docs.filter { !it.cancelled && Profile.countsAsTurnover(it.type, vatOn(it.date)) && !it.date.isBefore(from) && !it.date.isAfter(to) }
            .sumOf { if (it.type == DocType.CREDIT_NOTE) -it.net else it.net }

    fun yearToDate(docs: List<DocLine>, profile: Profile, today: LocalDate, opening: Long = 0, vatOn: (LocalDate) -> VatStatus = { profile.vat }): Long =
        opening + sum(docs, profile, today.withDayOfYear(1), today, vatOn)

    /** צפי שנתי לינארי לפי קצב ההכנסות עד היום. */
    fun forecast(ytd: Long, today: LocalDate): Long {
        val day = today.dayOfYear.toLong()
        val days = today.lengthOfYear().toLong()
        return BigDecimal(ytd).multiply(BigDecimal(days)).divide(BigDecimal(day), 0, RoundingMode.HALF_UP).toLong()
    }

    fun monthly(docs: List<DocLine>, profile: Profile, year: Int, vatOn: (LocalDate) -> VatStatus = { profile.vat }): List<Long> = (1..12).map { m ->
        val start = LocalDate.of(year, m, 1)
        sum(docs, profile, start, start.plusMonths(1).minusDays(1), vatOn)
    }

    /** חלק מהתקרה, בין 0 ל-1 ומעלה. */
    fun capShare(amount: Long, cap: Long): Double = if (cap == 0L) 0.0 else amount.toDouble() / cap
}

data class VatPeriod(val start: LocalDate, val end: LocalDate) {
    /** מועד הדיווח והתשלום: ה-15 בחודש שאחרי סוף התקופה. */
    val due: LocalDate get() = end.plusMonths(1).withDayOfMonth(15)
    val key: String get() = "VAT-${start.year}-${"%02d".format(start.monthValue)}"
    val label: String get() = "${monthName(start.monthValue)}–${monthName(end.monthValue)} ${start.year}"

    fun previous(): VatPeriod = forDate(start.minusDays(1), monthsLength())
    fun next(): VatPeriod = forDate(end.plusDays(1), monthsLength())
    private fun monthsLength() = (ChronoUnit.MONTHS.between(start, end.plusDays(1))).toInt()

    companion object {
        /** תקופה דו-חודשית: ינו׳–פבר׳, מרץ–אפר׳ וכן הלאה. */
        fun forDate(date: LocalDate, months: Int = 2): VatPeriod {
            val firstMonth = ((date.monthValue - 1) / months) * months + 1
            val start = LocalDate.of(date.year, firstMonth, 1)
            return VatPeriod(start, start.plusMonths(months.toLong()).minusDays(1))
        }

        fun monthName(m: Int) = listOf("ינו׳", "פבר׳", "מרץ", "אפר׳", "מאי", "יוני", "יולי", "אוג׳", "ספט׳", "אוק׳", "נוב׳", "דצמ׳")[m - 1]
    }
}

data class VatReport(
    val period: VatPeriod,
    val salesNet: Long,
    val salesVat: Long,
    val inputsNet: Long,
    val inputsVat: Long,
    val equipmentVat: Long,
) {
    /** חיובי: לתשלום. שלילי: החזר. */
    val payable: Long get() = salesVat - inputsVat - equipmentVat
}

object VatReports {
    fun build(period: VatPeriod, docs: List<DocLine>, expenses: List<ExpenseLine>): VatReport {
        val inPeriod = { d: LocalDate -> !d.isBefore(period.start) && !d.isAfter(period.end) }
        val sales = docs.filter { !it.cancelled && it.type.hasVat && inPeriod(it.date) }
        val sign = { d: DocLine -> if (d.type == DocType.CREDIT_NOTE) -1 else 1 }
        val exp = expenses.filter { inPeriod(it.date) }
        val regular = exp.filter { !it.isEquipment }
        val equipment = exp.filter { it.isEquipment }
        return VatReport(
            period = period,
            salesNet = sales.sumOf { it.net * sign(it) },
            salesVat = sales.sumOf { it.vat * sign(it) },
            inputsNet = regular.sumOf { it.gross - it.vat },
            inputsVat = regular.sumOf { it.vat },
            equipmentVat = equipment.sumOf { it.vat },
        )
    }
}

object IncomeTax {
    /** מס שנתי לפי מדרגות חודשיות (מוכפלות ב-12), לפני נקודות זיכוי. */
    fun annualTax(annualIncome: Long, brackets: List<TaxBracket>): Long {
        var tax = BigDecimal.ZERO
        var lower = 0L
        for (b in brackets) {
            val upper = b.upToMonthly?.times(12) ?: Long.MAX_VALUE
            if (annualIncome <= lower) break
            val slice = minOf(annualIncome, upper) - lower
            tax += BigDecimal(slice).multiply(b.rate)
            lower = upper
        }
        return tax.setScale(0, RoundingMode.HALF_UP).toLong()
    }

    /** הכנסה חייבת מהעסק: 70% מהמחזור במסלול זעיר, או מחזור פחות הוצאות במסלול הרגיל. */
    fun businessTaxable(profile: Profile, turnover: Long, actualExpenses: Long, params: YearParams): Long =
        if (profile.isMicro) turnover - Money.percent(turnover, params.flatExpenseRate)
        else maxOf(0, turnover - actualExpenses)

    data class Estimate(
        val businessTaxable: Long,
        val salaryAnnual: Long,
        val taxOnBusiness: Long,
        val withheld: Long,
        val balance: Long,
        val monthlyProvision: Long,
    )

    /**
     * כמה מס נוסף נוצר בגלל העסק. ההכנסה מהעסק מתווספת מעל המשכורת, ולכן המס עליה הוא
     * ההפרש בין המס על (משכורת + עסק) לבין המס על המשכורת לבדה. נקודות הזיכוי נוצלו במשכורת.
     */
    fun estimate(businessTaxable: Long, salaryAnnual: Long, withheld: Long, brackets: List<TaxBracket>): Estimate {
        val extra = annualTax(salaryAnnual + businessTaxable, brackets) - annualTax(salaryAnnual, brackets)
        val balance = maxOf(0, extra - withheld)
        return Estimate(businessTaxable, salaryAnnual, extra, withheld, balance, (balance + 11) / 12)
    }
}

object Btl {
    data class DefinitionTest(
        val meetsFullHours: Boolean,
        val meetsFullIncome: Boolean,
        val meetsPartial: Boolean,
        /** כמה חסר בחודש עד תנאי ההכנסה המלא. */
        val incomeGap: Long,
        /** כמה שעות חסרות עד תנאי ה-12 שעות (אם תנאי ההכנסה החלקי מתקיים). */
        val hoursGap: Int?,
    ) {
        val meetsDefinition get() = meetsFullHours || meetsFullIncome || meetsPartial
    }

    /** תנאי "עובד עצמאי": 20 שעות, או הכנסה של 50% מהשכר הממוצע, או 12 שעות יחד עם 15% מהשכר הממוצע. */
    fun definitionTest(weeklyHours: Int, monthlyIncome: Long, p: YearParams): DefinitionTest {
        val partialIncomeOk = monthlyIncome >= p.btlPartialIncome
        return DefinitionTest(
            meetsFullHours = weeklyHours >= p.btlFullHours,
            meetsFullIncome = monthlyIncome >= p.btlFullIncome,
            meetsPartial = weeklyHours >= p.btlPartialHours && partialIncomeOk,
            incomeGap = maxOf(0, p.btlFullIncome - monthlyIncome),
            hoursGap = if (partialIncomeOk) maxOf(0, p.btlPartialHours - weeklyHours) else null,
        )
    }

    /** הערכת דמי ביטוח חודשיים על הכנסה שלא מעבודה (עצמאי שאינו עונה להגדרה). */
    fun nonWorkEstimate(monthlyIncome: Long, p: YearParams): Long {
        val reduced = (minOf(monthlyIncome, p.btlNonWorkReducedBandTop) - p.btlNonWorkExemptFloor).coerceAtLeast(0)
        val full = (monthlyIncome - p.btlNonWorkReducedBandTop).coerceAtLeast(0)
        return Money.percent(reduced, p.btlNonWorkReducedRate) + Money.percent(full, p.btlNonWorkFullRate)
    }
}

object Payments {
    /** יתרה לתשלום בחשבונית מס: הסכום הכולל, פחות חשבוניות זיכוי, פחות קבלות שכבר הופקו עליה. */
    fun remaining(invoiceTotal: Long, creditedTotal: Long, paidTotal: Long): Long =
        (invoiceTotal - creditedTotal - paidTotal).coerceAtLeast(0)
}

object BtlTracking {
    /**
     * פער בין ההכנסה בפועל להכנסה שדווחה לביטוח לאומי, באחוזים (חיובי = מרוויח/ה יותר ממה שדווח).
     * null כשלא דווחה הכנסה.
     */
    fun gapPercent(actualMonthly: Long, declaredMonthly: Long): Int? =
        if (declaredMonthly <= 0) null else kotlin.math.round((actualMonthly - declaredMonthly) * 100.0 / declaredMonthly).toInt()

    /** פער של יותר מ-15% לכל כיוון: כדאי לעדכן את ביטוח לאומי, כדי לא להגיע לחוב או לתשלום יתר בסוף השנה. */
    fun shouldUpdate(gap: Int?): Boolean = gap != null && kotlin.math.abs(gap) > 15

    /** החודשים בשנה הנוכחית (עד החודש הקודם) שלא נרשם בהם תשלום מקדמה. */
    fun monthsWithoutPayment(paidDates: List<LocalDate>, today: LocalDate, since: LocalDate): List<Int> {
        val paid = paidDates.filter { it.year == today.year }.map { it.monthValue }.toSet()
        val first = if (since.year == today.year) since.monthValue else 1
        return (first until today.monthValue).filter { it !in paid }
    }
}

object DocumentRules {
    sealed interface Problem { val message: String }
    data class Invalid(override val message: String) : Problem

    fun validateNew(net: Long?, date: LocalDate, today: LocalDate, clientName: String, description: String): Problem? = when {
        net == null || net <= 0 -> Invalid("יש להזין סכום חיובי")
        date.isAfter(today) -> Invalid("אי אפשר להפיק מסמך בתאריך עתידי")
        clientName.isBlank() -> Invalid("יש לבחור או להזין לקוח")
        description.isBlank() -> Invalid("יש להזין תיאור")
        else -> null
    }

    /** קבלה על חשבונית מס לא יכולה לעלות על היתרה לתשלום. */
    fun validatePayment(remaining: Long, amount: Long?): Problem? = when {
        remaining <= 0 -> Invalid("החשבונית כבר שולמה במלואה")
        amount == null || amount <= 0 -> Invalid("יש להזין סכום חיובי")
        amount > remaining -> Invalid("הסכום גבוה מהיתרה לתשלום (${Money.format(remaining)})")
        else -> null
    }

    /** חשבונית זיכוי לא יכולה לעלות על מה שנשאר במסמך המקורי אחרי זיכויים קודמים. */
    fun validateCredit(originalNet: Long, alreadyCredited: Long, creditNet: Long?, reason: String): Problem? = when {
        creditNet == null || creditNet <= 0 -> Invalid("יש להזין סכום זיכוי חיובי")
        creditNet > originalNet - alreadyCredited -> Invalid("הזיכוי גבוה מהיתרה במסמך המקורי (${Money.format(originalNet - alreadyCredited)})")
        reason.isBlank() -> Invalid("חובה לציין סיבה")
        else -> null
    }
}
