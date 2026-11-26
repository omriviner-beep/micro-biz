package il.microbiz.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CalculationsTest {
    private val p = YearParams.Y2026
    private val me = Profile.DEFAULT // זעיר + מורשה + שכיר
    private val exempt = me.copy(vat = VatStatus.EXEMPT)
    private fun d(m: Int, day: Int) = LocalDate.of(2026, m, day)

    @Test fun money_parse_and_format() {
        assertEquals(64_000L, Money.parse("640"))
        assertEquals(123_450L, Money.parse("1,234.5"))
        assertNull(Money.parse("-5"))
        assertNull(Money.parse("abc"))
        assertEquals("₪755.20", Money.format(75_520).removePrefix(Money.LRM))
        assertEquals("-₪1,415", Money.format(-141_500, decimals = false).removePrefix(Money.LRM))
    }

    @Test fun vat_on_net_and_from_gross() {
        assertEquals(11_520L, Vat.onNet(64_000, p.vatRate))       // 640 -> 115.20
        assertEquals(7_414L, Vat.fromGross(48_600, p.vatRate))    // 486 כולל -> 74.14
    }

    @Test fun allocation_rules() {
        val nov = d(11, 26)
        assertTrue(Allocation.isRequired(me, DocType.TAX_INVOICE, true, 650_000, nov, p))
        assertFalse("לקוח פרטי", Allocation.isRequired(me, DocType.TAX_INVOICE, false, 650_000, nov, p))
        assertFalse("מתחת לסף", Allocation.isRequired(me, DocType.TAX_INVOICE_RECEIPT, true, 240_000, nov, p))
        assertFalse("עוסק פטור", Allocation.isRequired(exempt, DocType.TAX_INVOICE, true, 650_000, nov, p))
        // לפני יוני 2026 הסף היה 10,000
        assertFalse(Allocation.isRequired(me, DocType.TAX_INVOICE, true, 650_000, d(3, 1), p))
        assertTrue(Allocation.isRequired(me, DocType.TAX_INVOICE, true, 1_100_000, d(3, 1), p))
    }

    @Test fun turnover_counts_invoices_minus_credits_not_receipts() {
        val docs = listOf(
            DocLine(DocType.TAX_INVOICE_RECEIPT, d(11, 1), 100_000, 18_000),
            DocLine(DocType.CREDIT_NOTE, d(11, 2), 30_000, 5_400),
            DocLine(DocType.RECEIPT, d(11, 3), 50_000, 0),
            DocLine(DocType.TAX_INVOICE, d(11, 4), 20_000, 3_600, cancelled = true),
        )
        assertEquals(70_000L, Turnover.yearToDate(docs, me, d(11, 26)))
        // אצל עוסק פטור רק הקבלה נספרת
        assertEquals(50_000L, Turnover.yearToDate(docs, exempt, d(11, 26)))
        assertEquals(170_000L, Turnover.yearToDate(docs, me, d(11, 26), opening = 100_000))
    }

    @Test fun forecast_is_linear() {
        assertEquals(36_500L, Turnover.forecast(18_300, LocalDate.of(2026, 7, 2))) // יום 183 מתוך 365
    }

    @Test fun vat_period_and_due_date() {
        val period = VatPeriod.forDate(d(11, 26))
        assertEquals(d(11, 1), period.start)
        assertEquals(d(12, 31), period.end)
        assertEquals(LocalDate.of(2027, 1, 15), period.due)
        assertEquals(d(9, 1), period.previous().start)
        assertEquals(d(11, 15), period.previous().due)
        assertEquals(LocalDate.of(2027, 1, 1), period.next().start)
    }

    @Test fun vat_report_with_credit_and_inputs() {
        val period = VatPeriod.forDate(d(9, 10))
        val docs = listOf(
            DocLine(DocType.TAX_INVOICE_RECEIPT, d(9, 5), 760_000, 136_800),
            DocLine(DocType.TAX_INVOICE, d(10, 5), 892_000, 160_560),
            DocLine(DocType.CREDIT_NOTE, d(10, 9), 45_000, 8_100),
            DocLine(DocType.TAX_INVOICE, d(11, 1), 999_999, 1),   // מחוץ לתקופה
        )
        val exp = listOf(ExpenseLine(d(9, 20), 288_000, Vat.fromGross(288_000, p.vatRate)))
        val r = VatReports.build(period, docs, exp)
        assertEquals(1_607_000L, r.salesNet)
        assertEquals(289_260L, r.salesVat)
        assertEquals(43_932L, r.inputsVat)
        assertEquals(289_260L - 43_932L, r.payable)
    }

    @Test fun income_tax_extra_from_business_over_salary() {
        val salary = Money.shekels(108_000)
        val business = IncomeTax.businessTaxable(me, Money.shekels(93_700), 0, p)
        assertEquals(Money.shekels(65_590), business)
        val e = IncomeTax.estimate(business, salary, Money.shekels(1_200), p.taxBrackets)
        assertEquals(1_235_480L, e.taxOnBusiness) // 14% על 12,720 ועוד 20% על 52,870
        assertEquals(1_115_480L, e.balance)
        assertEquals(92_957L, e.monthlyProvision)
    }

    @Test fun regular_track_uses_actual_expenses() {
        val regular = me.copy(track = IncomeTrack.REGULAR)
        assertEquals(Money.shekels(70_100), IncomeTax.businessTaxable(regular, Money.shekels(93_700), Money.shekels(23_600), p))
    }

    @Test fun btl_definition_and_estimate() {
        val t = Btl.definitionTest(10, Money.shekels(5_470), p)
        assertFalse(t.meetsDefinition)
        assertEquals(Money.shekels(1_415), t.incomeGap)
        assertEquals(2, t.hoursGap)
        assertTrue(Btl.definitionTest(12, Money.shekels(2_065), p).meetsDefinition)
        assertTrue(Btl.definitionTest(20, 0, p).meetsDefinition)
        assertEquals(24_519L, Btl.nonWorkEstimate(Money.shekels(5_470), p))
        assertEquals(0L, Btl.nonWorkEstimate(Money.shekels(3_000), p))
    }

    @Test fun document_validation() {
        val today = d(11, 26)
        assertNull(DocumentRules.validateNew(100, today, today, "דנה", "סדנה"))
        assertNotNull(DocumentRules.validateNew(100, today.plusDays(1), today, "דנה", "סדנה"))
        assertNotNull(DocumentRules.validateNew(0, today, today, "דנה", "סדנה"))
        assertNull(DocumentRules.validateCredit(45_000, 0, 45_000, "בוטל"))
        assertNotNull(DocumentRules.validateCredit(45_000, 10_000, 40_000, "בוטל"))
        assertNotNull(DocumentRules.validateCredit(45_000, 0, 10_000, " "))
    }
}
