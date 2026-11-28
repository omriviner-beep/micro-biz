package il.microbiz.domain

import java.math.BigDecimal
import java.time.LocalDate

/** מדרגת מס חודשית: הכנסה עד [upToMonthly] באגורות (null = ללא תקרה) בשיעור [rate]. */
data class TaxBracket(val upToMonthly: Long?, val rate: BigDecimal)

/** סף מספר הקצאה שחל מתאריך מסוים (סכום לפני מע״מ, באגורות). */
data class AllocationThreshold(val from: LocalDate, val amount: Long)

/**
 * ערכים שמשתנים משנה לשנה. הם מרוכזים כאן ולא מפוזרים בקוד, כדי שעדכון שנתי יהיה במקום אחד.
 * מקור הנתונים: מחקר נובמבר 2026. יש לאמת מול רשות המסים וביטוח לאומי לפני הסתמכות.
 */
data class YearParams(
    val year: Int,
    /** תקרת מחזור לעסק זעיר ולעוסק פטור. */
    val turnoverCap: Long,
    /** ניכוי הוצאות קבוע במסלול זעיר. */
    val flatExpenseRate: BigDecimal,
    val vatRate: BigDecimal,
    val allocationThresholds: List<AllocationThreshold>,
    /** ביטוח לאומי לעובד עצמאי. */
    val btlMinMonthlyAdvance: Long,
    val btlMaxMonthlyAdvance: Long,
    /** שכר ממוצע במשק, בסיס לתנאי ההגדרה של עובד עצמאי. */
    val avgMonthlyWage: Long,
    /** תנאי עובד עצמאי: הכנסה מלאה (50% מהשכר הממוצע), הכנסה חלקית (15%), שעות. */
    val btlFullIncome: Long,
    val btlPartialIncome: Long,
    val btlFullHours: Int,
    val btlPartialHours: Int,
    /** עצמאי שאינו עונה להגדרה: פטור עד, מדרגה מופחתת עד, ושיעורים (ביטוח לאומי + בריאות). */
    val btlNonWorkExemptFloor: Long,
    val btlNonWorkReducedBandTop: Long,
    val btlNonWorkReducedRate: BigDecimal,
    val btlNonWorkFullRate: BigDecimal,
    /** מדרגות מס הכנסה חודשיות. לבדוק שהן של השנה הנכונה. */
    val taxBrackets: List<TaxBracket>,
    val taxBracketsVerified: Boolean,
) {
    fun allocationThresholdOn(date: LocalDate): Long? =
        allocationThresholds.filter { !it.from.isAfter(date) }.maxByOrNull { it.from }?.amount

    companion object {
        private fun s(shekels: Long) = shekels * 100

        val Y2026 = YearParams(
            year = 2026,
            turnoverCap = s(122_833),
            flatExpenseRate = BigDecimal("0.30"),
            vatRate = BigDecimal("0.18"),
            allocationThresholds = listOf(
                AllocationThreshold(LocalDate.of(2025, 1, 1), s(20_000)),
                AllocationThreshold(LocalDate.of(2026, 1, 1), s(10_000)),
                AllocationThreshold(LocalDate.of(2026, 6, 1), s(5_000)),
            ),
            btlMinMonthlyAdvance = s(265),
            btlMaxMonthlyAdvance = s(8_550),
            avgMonthlyWage = s(13_770),
            btlFullIncome = s(6_885),
            btlPartialIncome = s(2_065),
            btlFullHours = 20,
            btlPartialHours = 12,
            btlNonWorkExemptFloor = s(3_442),
            btlNonWorkReducedBandTop = s(7_703),
            btlNonWorkReducedRate = BigDecimal("0.1209"),
            btlNonWorkFullRate = BigDecimal("0.1217"),
            // מדרגות לדוגמה (ערכי 2025). taxBracketsVerified=false מציג אזהרה במסכים.
            taxBrackets = listOf(
                TaxBracket(s(7_010), BigDecimal("0.10")),
                TaxBracket(s(10_060), BigDecimal("0.14")),
                TaxBracket(s(16_150), BigDecimal("0.20")),
                TaxBracket(s(22_440), BigDecimal("0.31")),
                TaxBracket(s(46_690), BigDecimal("0.35")),
                TaxBracket(null, BigDecimal("0.47")),
            ),
            taxBracketsVerified = false,
        )

        private val builtIn = mapOf(2026 to Y2026)

        /**
         * פרמטרים לשנה: קודם מה שהמשתמש עדכן, אחר כך הערכים המובנים, ולשנה לא מוכרת
         * הערכים של השנה האחרונה הידועה (והמסכים מציגים אזהרה).
         */
        fun forYear(year: Int, overrides: Map<Int, YearParams> = emptyMap()): YearParams =
            overrides[year] ?: builtIn[year] ?: (overrides + builtIn).maxBy { it.key }.value.copy(year = year)

        fun isKnown(year: Int, overrides: Map<Int, YearParams> = emptyMap()) = overrides.containsKey(year) || builtIn.containsKey(year)
        fun isBuiltIn(year: Int) = builtIn.containsKey(year)
    }
}
