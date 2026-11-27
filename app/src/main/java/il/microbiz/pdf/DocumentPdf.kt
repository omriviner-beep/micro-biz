package il.microbiz.pdf

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import il.microbiz.data.BusinessEntity
import il.microbiz.data.DocumentEntity
import il.microbiz.domain.DocType
import il.microbiz.domain.Money
import java.io.File
import java.security.MessageDigest
import java.time.format.DateTimeFormatter

fun interface PdfWriter {
    fun write(target: File, business: BusinessEntity, doc: DocumentEntity, original: DocumentEntity?)
}

/** מפיק PDF של מסמך בעברית, מימין לשמאל, בגודל A4. */
object DocumentPdf : PdfWriter {
    const val PAGE_W = 595
    const val PAGE_H = 842
    private const val W = 595
    private const val H = 842
    private const val M = 48f
    private val dateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    private val ink = Color.rgb(0x13, 0x24, 0x2e)
    private val mute = Color.rgb(0x5a, 0x6a, 0x72)
    private val rule = Color.rgb(0xd9, 0xdc, 0xcd)

    override fun write(target: File, business: BusinessEntity, doc: DocumentEntity, original: DocumentEntity?) {
        val pdf = PdfDocument()
        val page = pdf.startPage(PdfDocument.PageInfo.Builder(W, H, 1).create())
        draw(page.canvas, business, doc, original)
        pdf.finishPage(page)
        target.parentFile?.mkdirs()
        target.outputStream().use(pdf::writeTo)
        pdf.close()
    }

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun paint(size: Float, bold: Boolean = false, color: Int = ink) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    /** כותב טקסט בתוך רוחב התוכן. right=true מיישר לימין (תחילת השורה בעברית). מחזיר את הגובה. */
    private fun text(c: Canvas, s: String, y: Float, p: TextPaint, right: Boolean = true): Float {
        val width = (W - 2 * M).toInt()
        val layout = StaticLayout.Builder.obtain(s, 0, s.length, p, width)
            .setAlignment(if (right) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE)
            .setTextDirection(TextDirectionHeuristics.RTL)
            .build()
        c.save()
        c.translate(M, y)
        layout.draw(c)
        c.restore()
        return layout.height.toFloat()
    }

    /** שורה עם תווית מימין וסכום משמאל. */
    private fun row(c: Canvas, label: String, value: String, y: Float, p: TextPaint): Float {
        text(c, label, y, p, right = true)
        return text(c, value, y, p, right = false)
    }

    private fun line(c: Canvas, y: Float, width: Float = 1f, color: Int = rule) {
        c.drawRect(M, y, W - M, y + width, Paint().apply { this.color = color })
    }

    /** ציור העמוד. ציבורי כדי שאפשר יהיה לצייר אותו גם לתמונה (תצוגה מקדימה ובדיקות). */
    fun draw(c: Canvas, b: BusinessEntity, d: DocumentEntity, original: DocumentEntity?) {
        c.drawColor(Color.WHITE)
        val body = paint(12f)
        val small = paint(10f, color = mute)
        val strong = paint(12f, bold = true)
        var y = M

        y += text(c, b.name, y, paint(20f, bold = true)) + 4
        y += text(c, "${b.vatStatus.label} ${b.taxId}", y, body) + 2
        val contact = listOf(b.address, b.phone, b.email).filter { it.isNotBlank() }.joinToString(" · ")
        if (contact.isNotBlank()) y += text(c, contact, y, small)
        y += 16
        line(c, y, 2f, ink)
        y += 14

        text(c, "${d.type.label} מס׳ ${d.displayNumber}", y, paint(17f, bold = true))
        y += text(c, "מקור", y, paint(12f, bold = true), right = false) + 6
        y += row(c, "תאריך", d.date.format(dateFmt), y, body) + 4
        val client = d.clientName + if (d.clientTaxId.isNotBlank()) " · ע.מ./ת.ז. ${d.clientTaxId}" else ""
        y += row(c, "לכבוד", client, y, body) + 4
        if (original != null) {
            val label = if (d.type == DocType.CREDIT_NOTE) "מזכה את" else "עבור"
            y += row(c, label, "${original.type.label} ${original.displayNumber} מ-${original.date.format(dateFmt)}", y, body) + 4
        }
        if (!d.allocationNo.isNullOrBlank()) y += row(c, "מספר הקצאה", d.allocationNo, y, body) + 4
        y += 12

        line(c, y)
        y += 8
        y += row(c, "תיאור", "סכום", y, paint(11f, bold = true, color = mute)) + 6
        y += row(c, d.description, Money.format(d.net), y, body) + 8
        line(c, y)
        y += 10

        if (d.type.hasVat) {
            y += row(c, "סה״כ לפני מע״מ", Money.format(d.net), y, body) + 4
            y += row(c, "מע״מ ${d.vatRateBp / 100}%", Money.format(d.vat), y, body) + 4
        }
        line(c, y, 2f, ink)
        y += 8
        y += row(c, if (d.type == DocType.CREDIT_NOTE) "סה״כ זיכוי" else "סה״כ לתשלום", Money.format(d.total), y, paint(15f, bold = true)) + 16

        if (d.paymentMethod != null) {
            val ref = if (d.reference.isNotBlank()) " · אסמכתא ${d.reference}" else ""
            y += row(c, "התקבל", "${d.paymentMethod.label}$ref", y, strong) + 4
        }
        if (d.withholding > 0) y += row(c, "ניכוי במקור", Money.format(d.withholding), y, body) + 4
        if (!d.type.hasVat && b.vatStatus.name == "EXEMPT") {
            y += text(c, "עוסק פטור, לא נגבה מע״מ", y, small) + 4
        }

        text(c, "מסמך ממוחשב · הופק ב-Micro-Biz", (H - M - 14), small)
    }
}
