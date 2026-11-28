package il.microbiz.pdf

import il.microbiz.data.ClientEntity
import il.microbiz.data.DocStatus
import il.microbiz.data.DocumentEntity
import il.microbiz.data.ExpenseCategory
import il.microbiz.domain.BtlStatus
import il.microbiz.domain.DocType
import il.microbiz.domain.Money
import il.microbiz.domain.VatPeriod
import il.microbiz.ui.Summary
import il.microbiz.ui.he
import java.time.LocalDate

/** הדוחות לרואה החשבון. כולם נבנים מאותו Summary שהמסכים מציגים, כך שהמספרים זהים. */
object Reports {
    private fun m(v: Long) = Money.format(v)
    private fun m0(v: Long) = Money.format(v, decimals = false)
    private fun owner(s: Summary) = "${s.business.name} · ${s.business.vatStatus.label} ${s.business.taxId}"
    private fun signed(d: DocumentEntity, v: Long) = if (d.type == DocType.CREDIT_NOTE) -v else v

    private val docColumns = listOf(
        Col("סוג", 1.5f), Col("מס׳", 0.8f), Col("תאריך", 1.2f), Col("לקוח", 2.2f),
        Col("לפני מע״מ", 1.3f, numeric = true), Col("מע״מ", 1.1f, numeric = true), Col("סה״כ", 1.3f, numeric = true),
    )
    private fun docRow(d: DocumentEntity) = listOf(
        d.type.label + if (d.status == DocStatus.CANCELLED) " (בוטל)" else "",
        d.displayNumber, d.date.he(), d.clientName,
        m(signed(d, d.net)), m(signed(d, d.vat)), m(signed(d, d.total)),
    )

    /** R10: דוח מע״מ לתקופה, עם פירוט המסמכים וחשבוניות הספקים שנכללו בו. */
    fun vat(s: Summary, period: VatPeriod): Report {
        val r = s.vatFor(period)
        val inPeriod = { d: LocalDate -> !d.isBefore(period.start) && !d.isAfter(period.end) }
        val docs = s.docs.filter { it.type.hasVat && it.status == DocStatus.ISSUED && inPeriod(it.date) }.sortedWith(compareBy({ it.date }, { it.number }))
        val exp = s.expenses.filter { inPeriod(it.date) }.sortedBy { it.date }
        val filed = s.filings.firstOrNull { it.key == period.key }
        return Report(
            "דוח מע״מ", "${period.label} · מועד דיווח ${period.due.he()}", owner(s),
            listOf(
                KV("עסקאות חייבות (לפני מע״מ)", m(r.salesNet)),
                KV("מע״מ עסקאות", m(r.salesVat)),
                KV("תשומות שוטפות (לפני מע״מ)", m(r.inputsNet)),
                KV("מע״מ תשומות שוטפות", m(r.inputsVat)),
                KV("מע״מ תשומות ציוד", m(r.equipmentVat)),
                KV(if (r.payable >= 0) "מע״מ לתשלום" else "מע״מ להחזר", m(kotlin.math.abs(r.payable)), bold = true),
                Para(if (filed != null) "סומן כהוגש ושולם" else if (!period.end.isBefore(s.today)) "טיוטה: התקופה עדיין פתוחה" else "לא סומן כהוגש"),
                Heading("מסמכי מכירה (${docs.size})"),
                Table(docColumns, docs.map(::docRow), listOf("סה״כ", "", "", "", m(r.salesNet), m(r.salesVat), m(r.salesNet + r.salesVat))),
                Heading("חשבוניות ספקים (${exp.size})"),
                Table(
                    listOf(Col("תאריך", 1.2f), Col("ספק", 2.4f), Col("מס׳ מסמך", 1.2f), Col("קטגוריה", 1.4f), Col("סכום כולל", 1.3f, true), Col("מע״מ", 1.1f, true)),
                    exp.map { listOf(it.date.he(), it.supplier, it.docNo, it.category.label, m(it.gross), m(it.vat)) },
                    listOf("סה״כ", "", "", "", m(exp.sumOf { it.gross }), m(exp.sumOf { it.vat })),
                ),
            ),
        )
    }

    /** R1: ספר תקבולים לשנה, כולל מסמכים שבוטלו או זוכו. */
    fun journal(s: Summary, year: Int = s.year): Report {
        val docs = s.docs.filter { it.date.year == year }.sortedWith(compareBy({ it.type.ordinal }, { it.number }))
        val byId = s.docs.associateBy { it.id }
        val rows = docs.map { d ->
            docRow(d) + listOf(
                listOfNotNull(
                    d.paymentMethod?.label,
                    d.allocationNo?.let { "הקצאה $it" },
                    (d.creditForId ?: d.paysForId)?.let { byId[it] }?.let { (if (d.type == DocType.CREDIT_NOTE) "מזכה " else "עבור ") + it.displayNumber },
                    d.cancelReason?.let { "בוטל: $it" },
                ).joinToString(" · "),
            )
        }
        val issued = docs.filter { it.status == DocStatus.ISSUED }
        val columns = listOf(
            Col("סוג", 2.1f), Col("מס׳", 0.8f), Col("תאריך", 1.3f), Col("לקוח", 1.9f),
            Col("לפני מע״מ", 1.3f, true), Col("מע״מ", 1.1f, true), Col("סה״כ", 1.3f, true), Col("הערות", 1.8f),
        )
        val footer = listOf("סה״כ (ללא מבוטלים)", "", "", "", m(issued.sumOf { signed(it, it.net) }), m(issued.sumOf { signed(it, it.vat) }), m(issued.sumOf { signed(it, it.total) }), "")
        return Report(
            "ספר תקבולים", "שנת $year · ${docs.size} מסמכים", owner(s),
            listOf(Table(columns, rows, footer)) +
                Para("מסמכים שבוטלו או זוכו מופיעים ברצף המספור. חשבונית זיכוי מוצגת בסכום שלילי."),
        )
    }

    /** R3: כרטסת לקוח לשנה. */
    fun client(s: Summary, c: ClientEntity, year: Int = s.year): Report {
        val docs = s.docs.filter { it.clientId == c.id && it.date.year == year }.sortedBy { it.date }
        val turnover = docs.filter { s.counts(it) }.sumOf { signed(it, it.net) }
        return Report(
            "כרטסת לקוח: ${c.name}", "שנת $year", owner(s),
            listOfNotNull(
                c.taxId.takeIf { it.isNotBlank() }?.let { KV("ע.מ./ח.פ.", it) },
                c.phone.takeIf { it.isNotBlank() }?.let { KV("טלפון", it) },
                KV("הכנסות מהלקוח (לפני מע״מ)", m(turnover), bold = true),
                KV("חלק מהמחזור", "%.1f%%".format(if (s.ytd > 0) turnover * 100.0 / s.ytd else 0.0)),
                Gap,
                Table(docColumns, docs.map(::docRow)),
            ),
        )
    }

    /** סיכום שנתי: כל מה שרואה חשבון צריך כדי להכין את הדיווחים, בדוח אחד. */
    fun annual(s: Summary): Report {
        val p = s.profile
        val blocks = mutableListOf<Block>()
        blocks += Heading("מעמד")
        blocks += KV("מס הכנסה", p.track.label)
        blocks += KV("מע״מ", p.vat.label)
        blocks += KV("ביטוח לאומי", p.btl.label)
        blocks += KV("שכיר/ה במקביל", if (p.hasSalary) "כן" else "לא")
        s.switchedThisYear?.let { d ->
            blocks += KV("מעבר ל${p.vat.label}", d.he(), bold = true)
            blocks += KV("מחזור בתקופת הפטור", m0(s.exemptTurnoverYtd))
            blocks += KV("מחזור אחרי המעבר", m0(s.ytd - s.exemptTurnoverYtd))
        }

        blocks += Heading("מחזור")
        blocks += Table(
            listOf(Col("חודש", 1f), Col("מחזור לפני מע״מ", 1.5f, true)),
            s.monthly.mapIndexed { i, v -> listOf(VatPeriod.monthName(i + 1), m0(v)) }.take(s.today.monthValue),
            listOf("סה״כ", m0(s.monthly.sum())),
        )
        if (s.business.openingYear == s.year && s.business.openingTurnover > 0) blocks += KV("יתרת פתיחה מלפני האפליקציה", m0(s.business.openingTurnover))
        blocks += KV("מחזור עד היום", m0(s.ytd), bold = true)
        blocks += KV("צפי שנתי", m0(s.forecast))
        blocks += KV("תקרה", "${m0(s.params.turnoverCap)} (${"%.1f".format(s.capShare * 100)}%)")

        if (p.isLicensed) {
            blocks += Heading("מע״מ לפי תקופות")
            val periods = generateSequence(VatPeriod.forDate(LocalDate.of(s.year, 1, 1))) { it.next() }.takeWhile { !it.start.isAfter(s.today) }.toList()
            blocks += Table(
                listOf(Col("תקופה", 1.6f), Col("עסקאות", 1.3f, true), Col("מע״מ עסקאות", 1.3f, true), Col("מע״מ תשומות", 1.3f, true), Col("לתשלום", 1.2f, true), Col("סטטוס", 1.1f)),
                periods.map { per ->
                    val r = s.vatFor(per)
                    listOf(per.label, m0(r.salesNet), m0(r.salesVat), m0(r.inputsVat + r.equipmentVat), m0(r.payable), if (s.isFiled(per.key)) "הוגש" else if (!per.end.isBefore(s.today)) "פתוחה" else "לא סומן")
                },
            )
        }

        blocks += Heading("הוצאות לפי קטגוריה")
        val yearExp = s.expenses.filter { it.date.year == s.year }
        blocks += Table(
            listOf(Col("קטגוריה", 2f), Col("מסמכים", 0.8f, true), Col("לפני מע״מ", 1.3f, true), Col("מע״מ תשומות", 1.3f, true)),
            ExpenseCategory.entries.mapNotNull { cat ->
                val list = yearExp.filter { it.category == cat }
                if (list.isEmpty()) null else listOf(cat.label, list.size.toString(), m0(list.sumOf { it.gross - it.vat }), m0(list.sumOf { it.vat }))
            },
            listOf("סה״כ", yearExp.size.toString(), m0(s.expensesYtd), m0(yearExp.sumOf { it.vat })),
        )

        blocks += Heading(if (p.isMicro) "נתונים לדיווח המקוצר" else "נתונים לדוח השנתי")
        blocks += KV("מחזור שנתי (צפי)", m0(s.forecast))
        if (p.isMicro) blocks += KV("ניכוי קבוע 30%", m0(s.forecast - s.taxEstimate.businessTaxable))
        else blocks += KV("הוצאות בפועל", m0(s.expensesYtd))
        blocks += KV("הכנסה חייבת מהעסק", m0(s.taxEstimate.businessTaxable), bold = true)
        blocks += KV("ניכוי במקור", m0(s.taxEstimate.withheld))
        if (!p.isMicro) blocks += KV("מקדמות מס הכנסה ששולמו", m0(s.taxAdvancesYtd))
        if (p.needsTaxCoordination) blocks += KV("תיאום מס ${s.year}", if (s.business.taxCoordinationYear == s.year) "בוצע" else "לא סומן")
        if (p.hasSalary) {
            blocks += KV("משכורת שנתית (הערכה)", m0(s.taxEstimate.salaryAnnual))
            blocks += KV("מס נוסף משוער בגלל העסק", m0(s.taxEstimate.taxOnBusiness))
        }

        blocks += Heading("ביטוח לאומי")
        blocks += KV("הכנסה חודשית ממוצעת מהעסק", m0(s.monthlyBusinessIncome))
        if (p.btl == BtlStatus.SELF_EMPLOYED) {
            if (s.business.btlDeclaredMonthlyIncome > 0) blocks += KV("הכנסה שדווחה לביטוח לאומי", m0(s.business.btlDeclaredMonthlyIncome))
            blocks += KV("מקדמות ששולמו השנה", m0(s.btlPaidYtd))
        } else {
            blocks += KV("שעות בשבוע", s.business.weeklyHours.toString())
            blocks += KV("עומד/ת בתנאי עובד עצמאי", if (s.btlTest.meetsDefinition) "כן" else "לא")
        }

        if (s.openInvoices.isNotEmpty()) {
            blocks += Heading("חשבוניות שלא שולמו")
            blocks += Table(
                listOf(Col("מס׳", 0.8f), Col("תאריך", 1.2f), Col("לקוח", 2.4f), Col("יתרה", 1.3f, true)),
                s.openInvoices.map { (d, left) -> listOf(d.displayNumber, d.date.he(), d.clientName, m(left)) },
            )
        }
        blocks += Gap
        blocks += Para("החישובים הם הערכה לפי הנתונים שהוזנו באפליקציה ואינם מחליפים בדיקה של רואה חשבון.")
        return Report("סיכום שנתי", "שנת ${s.year} · נכון ל-${s.today.he()}", owner(s), blocks)
    }
}
