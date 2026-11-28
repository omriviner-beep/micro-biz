package il.microbiz.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** תוכן של דוח: רצף בלוקים שמנוע העימוד מחלק לעמודי A4. */
sealed interface Block
data class Heading(val text: String) : Block
data class KV(val label: String, val value: String, val bold: Boolean = false) : Block
data class Para(val text: String, val muted: Boolean = true) : Block
data class Col(val title: String, val weight: Float, val numeric: Boolean = false)
data class Table(val columns: List<Col>, val rows: List<List<String>>, val footer: List<String>? = null) : Block
data object Gap : Block

data class Report(val title: String, val subtitle: String, val owner: String, val blocks: List<Block>)

/**
 * מנוע עימוד לדוחות בעברית, מימין לשמאל. מצייר על Canvas, ולכן אותו קוד מפיק PDF
 * ותמונות (לבדיקות). טבלאות מחולקות בין עמודים, וכותרת הטבלה חוזרת בכל עמוד.
 */
object ReportPdf {
    const val W = 595
    const val H = 842
    private const val M = 40f
    private const val FOOTER = 28f
    private val ink = Color.rgb(0x13, 0x24, 0x2e)
    private val mute = Color.rgb(0x5a, 0x6a, 0x72)
    private val rule = Color.rgb(0xd9, 0xdc, 0xcd)
    private val band = Color.rgb(0xee, 0xf3, 0xf5)
    private val fmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    fun write(target: File, report: Report) {
        val pdf = PdfDocument()
        var page: PdfDocument.Page? = null
        render(report, newPage = { n ->
            page = pdf.startPage(PdfDocument.PageInfo.Builder(W, H, n).create())
            page!!.canvas
        }, endPage = { pdf.finishPage(page) })
        target.parentFile?.mkdirs()
        target.outputStream().use(pdf::writeTo)
        pdf.close()
    }

    /** כתיבה לתיקיית הייצוא הזמנית, לשיתוף. */
    suspend fun export(cacheDir: File, name: String, report: Report): File = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        File(cacheDir, "exports/$name.pdf").also { write(it, report) }
    }

    /** אותם עמודים כתמונות (לבדיקות ולתצוגה מקדימה). */
    fun toBitmaps(report: Report, scale: Float = 2f): List<Bitmap> {
        val pages = mutableListOf<Bitmap>()
        render(report, newPage = {
            val bmp = Bitmap.createBitmap((W * scale).toInt(), (H * scale).toInt(), Bitmap.Config.ARGB_8888)
            pages += bmp
            Canvas(bmp).apply { scale(scale, scale) }
        }, endPage = {})
        return pages
    }

    private fun paint(size: Float, bold: Boolean = false, color: Int = ink) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color
        typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun layout(text: String, p: TextPaint, width: Int, alignRight: Boolean = true): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, p, width.coerceAtLeast(10))
            .setAlignment(if (alignRight) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE)
            .setTextDirection(TextDirectionHeuristics.RTL)
            .build()

    private fun StaticLayout.drawAt(c: Canvas, x: Float, y: Float) { c.save(); c.translate(x, y); draw(c); c.restore() }

    fun render(report: Report, newPage: (Int) -> Canvas, endPage: () -> Unit) {
        val contentW = (W - 2 * M).toInt()
        var pageNo = 0
        lateinit var c: Canvas
        var y = 0f
        val bottom = H - M - FOOTER

        fun footer() {
            val text = "${report.title} · עמוד $pageNo · הופק ב-Micro-Biz ${LocalDate.now().format(fmt)}"
            layout(text, paint(8f, color = mute), contentW).drawAt(c, M, H - M - 10f)
        }
        fun startPage(first: Boolean) {
            if (pageNo > 0) { footer(); endPage() }
            pageNo++
            c = newPage(pageNo)
            c.drawColor(Color.WHITE)
            y = M
            if (first) {
                y += layout(report.owner, paint(10f, color = mute), contentW).also { it.drawAt(c, M, y) }.height + 2
                y += layout(report.title, paint(18f, bold = true), contentW).also { it.drawAt(c, M, y) }.height + 2
                y += layout(report.subtitle, paint(11f), contentW).also { it.drawAt(c, M, y) }.height + 8
                c.drawRect(M, y, W - M, y + 2f, Paint().apply { color = ink })
                y += 12
            } else {
                y += layout("${report.title} · ${report.subtitle} (המשך)", paint(9f, color = mute), contentW).also { it.drawAt(c, M, y) }.height + 8
            }
        }
        fun ensure(h: Float) { if (y + h > bottom) startPage(false) }

        startPage(true)
        for (b in report.blocks) when (b) {
            is Heading -> {
                val l = layout(b.text, paint(13f, bold = true), contentW)
                ensure(l.height + 30f) // כותרת לא נשארת לבד בתחתית עמוד
                y += 6
                l.drawAt(c, M, y); y += l.height + 4
            }
            is KV -> {
                val p = paint(10.5f, bold = b.bold)
                val left = layout(b.value, p, contentW / 3, alignRight = false)
                val right = layout(b.label, p, contentW * 2 / 3 - 8)
                val h = maxOf(left.height, right.height).toFloat()
                ensure(h + 4)
                right.drawAt(c, M + contentW / 3 + 8, y)
                left.drawAt(c, M, y)
                y += h + 2
                c.drawRect(M, y, W - M, y + 0.5f, Paint().apply { color = rule }); y += 3
            }
            is Para -> {
                val l = layout(b.text, paint(9.5f, color = if (b.muted) mute else ink), contentW)
                ensure(l.height + 4f); l.drawAt(c, M, y); y += l.height + 4
            }
            Gap -> y += 8
            is Table -> drawTable(b, contentW, { c }, { y }, { y = it }, ::ensure, ::startPage)
        }
        footer(); endPage()
    }

    private fun drawTable(
        t: Table, contentW: Int, canvas: () -> Canvas, getY: () -> Float, setY: (Float) -> Unit,
        ensure: (Float) -> Unit, startPage: (Boolean) -> Unit,
    ) {
        val total = t.columns.sumOf { it.weight.toDouble() }.toFloat()
        val widths = t.columns.map { contentW * it.weight / total }
        val pad = 3f
        // עמודה ראשונה בצד ימין (קריאה מימין לשמאל)
        val xs = widths.runningFold(W - M) { x, w -> x - w }
        fun rowLayouts(cells: List<String>, p: TextPaint) = cells.mapIndexed { i, s ->
            layout(s, p, (widths[i] - 2 * pad).toInt(), alignRight = !t.columns[i].numeric)
        }
        fun drawRow(ls: List<StaticLayout>, background: Int?) {
            val h = ls.maxOf { it.height } + 2 * pad
            val c = canvas(); val y = getY()
            background?.let { c.drawRect(M, y, W - M, y + h, Paint().apply { color = it }) }
            ls.forEachIndexed { i, l -> l.drawAt(c, xs[i + 1] + pad, y + pad) }
            c.drawRect(M, y + h, W - M, y + h + 0.5f, Paint().apply { color = rule })
            setY(y + h + 0.5f)
        }
        val headPaint = paint(9f, bold = true, color = mute)
        val bodyPaint = paint(9f)
        fun header() = drawRow(rowLayouts(t.columns.map { it.title }, headPaint), band)
        val headH = rowLayouts(t.columns.map { it.title }, headPaint).maxOf { it.height } + 2 * pad
        ensure(headH * 2.5f)
        header()
        for (row in t.rows) {
            val ls = rowLayouts(row, bodyPaint)
            val h = ls.maxOf { it.height } + 2 * pad
            val before = getY()
            ensure(h)
            if (getY() < before) header() // עמוד חדש: כותרת הטבלה חוזרת
            drawRow(ls, null)
        }
        t.footer?.let {
            val ls = rowLayouts(it, paint(9f, bold = true))
            ensure(ls.maxOf { l -> l.height } + 2 * pad)
            drawRow(ls, band)
        }
        setY(getY() + 6)
    }
}
