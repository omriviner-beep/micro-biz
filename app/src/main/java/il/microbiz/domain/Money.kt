package il.microbiz.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** כל הסכומים באפליקציה נשמרים באגורות (Long), כדי שלא יהיו שגיאות עיגול של מספרים עשרוניים. */
object Money {
    private val symbols = DecimalFormatSymbols(Locale.US)
    private val withDecimals = DecimalFormat("#,##0.00", symbols)
    private val noDecimals = DecimalFormat("#,##0", symbols)

    /** "1,234.5" -> 123450. מחזיר null לקלט לא תקין או שלילי. */
    fun parse(text: String): Long? {
        val clean = text.replace(",", "").replace("₪", "").trim()
        if (clean.isEmpty()) return null
        val value = clean.toBigDecimalOrNull() ?: return null
        if (value.signum() < 0) return null
        return value.movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong()
    }

    /** סימן כיוון משמאל לימין, כדי שבטקסט עברי המינוס יופיע לפני הסכום ולא אחריו. */
    const val LRM = "\u200E"

    fun format(agorot: Long, decimals: Boolean = true): String {
        val fmt = if (decimals) withDecimals else noDecimals
        val abs = BigDecimal(kotlin.math.abs(agorot)).movePointLeft(2)
        val s = "₪" + fmt.format(abs)
        return LRM + if (agorot < 0) "-$s" else s
    }

    /** הצגה ללא סימן מטבע, לשדות קלט. */
    fun plain(agorot: Long): String = BigDecimal(agorot).movePointLeft(2).setScale(2).toPlainString()

    /** אחוז מסכום, מעוגל לאגורה הקרובה (חצי מעגלים למעלה). */
    fun percent(agorot: Long, rate: BigDecimal): Long =
        BigDecimal(agorot).multiply(rate).setScale(0, RoundingMode.HALF_UP).toLong()

    fun shekels(amount: Long): Long = amount * 100
}
