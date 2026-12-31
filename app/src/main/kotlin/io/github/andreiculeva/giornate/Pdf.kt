package io.github.andreiculeva.giornate

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.time.LocalDate

private const val W = 595
private const val H = 842
private const val M = 42f
private const val BOTTOM = H - 56f

/** The report on A4 pages. Materials are one figure in the totals, and also listed one by one when [each] is set. */
class Pdf(private val d: Data, private val t: Target, private val r: Report, private val period: String, private val each: Boolean) {
    private class Col(val title: String, val width: Float, val right: Boolean = false)

    private val ink = Color.rgb(24, 32, 34)
    private val dim = Color.rgb(96, 108, 110)
    private val brand = Color.rgb(14, 90, 94)
    private val line = Paint().apply { color = Color.rgb(205, 212, 212); strokeWidth = .7f }
    private lateinit var doc: PdfDocument
    private var page: PdfDocument.Page? = null
    private lateinit var c: Canvas
    private var y = 0f
    private var n = 0
    private var pages = 0

    fun write(to: File) {
        // First pass only counts the pages, for "1 di 3"
        layout(); doc.close(); pages = n
        layout()
        to.parentFile!!.mkdirs()
        to.outputStream().use(doc::writeTo)
        doc.close()
    }

    private fun paint(size: Float, color: Int = ink, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color
        typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun block(s: CharSequence, p: TextPaint, w: Float, right: Boolean = false) = StaticLayout.Builder
        .obtain(s, 0, s.length, p, w.toInt()).setAlignment(if (right) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL)
        .setIncludePad(false).build()

    private fun StaticLayout.at(x: Float, top: Float) { c.save(); c.translate(x, top); draw(c); c.restore() }

    private fun newPage() {
        endPage()
        page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, ++n).create())
        c = page!!.canvas
        y = M
    }

    private fun endPage() {
        val p = page ?: return
        val f = paint(8.5f, dim)
        c.drawText("Report del ${short(LocalDate.now())}", M, H - 30f, f)
        val s = "Pagina $n di $pages"
        c.drawText(s, W - M - f.measureText(s), H - 30f, f)
        doc.finishPage(p)
        page = null
    }

    private fun layout() {
        doc = PdfDocument(); n = 0
        newPage()
        header()
        works()
        materials()
        totals()
        endPage()
    }

    private fun header() {
        val half = (W - 2 * M) / 2 - 10
        val client = (t as? Target.OfClient)?.let { d.client(it.id) }
        val title = client?.name ?: (t as Target.OfPlace).name
        val me = with(d.me) { listOf(address, listOf(phone, email).filter { it.isNotBlank() }.joinToString("  ·  "), if (vat.isBlank()) "" else "P. IVA $vat", if (tax.isBlank()) "" else "C.F. $tax", if (iban.isBlank()) "" else "IBAN $iban") }.filter { it.isNotBlank() }.joinToString("\n")
        val logo = picture(d.me.logo)
        if (d.me.name.isNotBlank() || me.isNotEmpty() || logo != null) {
            val top = y
            var x = M
            if (logo != null) {
                val k = minOf(130f / logo.width, 64f / logo.height)
                c.drawBitmap(logo, null, RectF(M, top, M + logo.width * k, top + logo.height * k), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                x += logo.width * k + 16
                y += logo.height * k
            }
            var end = top
            if (d.me.name.isNotBlank()) { val a = block(d.me.name, paint(13f, ink, true), W - M - x); a.at(x, end); end += a.height + 2 }
            if (me.isNotEmpty()) { val b = block(me, paint(9.5f, dim), W - M - x); b.at(x, end); end += b.height }
            y = maxOf(y, end) + 14
            c.drawLine(M, y, W - M, y, line)
            y += 18
        }
        val a = block("Report ore e materiali", paint(22f, brand, true), W - 2 * M); a.at(M, y); y += a.height + 14
        val left = block(if (client != null) "Cliente" else "Luogo", paint(9f, dim), half); left.at(M, y)
        block("Periodo", paint(9f, dim), half).at(M + half + 20, y); y += left.height + 2
        val name = block(title, paint(13f, ink, true), half); name.at(M, y)
        val per = block(period, paint(13f, ink, true), half); per.at(M + half + 20, y)
        y += maxOf(name.height, per.height) + 2
        val info = client?.run { listOf(place, phone, email, if (vat.isBlank()) "" else "P. IVA / C.F. $vat") }.orEmpty().filter { it.isNotBlank() }.joinToString("\n")
        if (info.isNotEmpty()) { val b = block(info, paint(9.5f, dim), half); b.at(M, y); y += b.height }
        y += 20
    }

    private fun section(s: String) {
        if (y > BOTTOM - 80) newPage()
        val a = block(s, paint(13f, brand, true), W - 2 * M); a.at(M, y); y += a.height + 6
    }

    private fun head(cols: List<Col>) {
        var x = M
        cols.forEach { block(it.title, paint(8.5f, dim), it.width - 8, it.right).at(if (it.right) x + 8 else x, y); x += it.width }
        y += 14
        c.drawLine(M, y, W - M, y, line)
        y += 5
    }

    /** One table row. [sub] goes in small print under the text of the second column. */
    private fun row(cols: List<Col>, cells: List<String>, sub: String) {
        val p = paint(9.5f)
        val main = block(cells[1].ifBlank { "–" }, p, cols[1].width - 8)
        val small = if (sub.isEmpty()) null else block(sub, paint(8.5f, dim), cols[1].width - 8)
        val h = main.height + (small?.height ?: 0)
        // A very long note starts on a page of its own and is cut there rather than printed over the footer
        if (y + h > BOTTOM && y > M + 60) { newPage(); head(cols) }
        c.save(); c.clipRect(0f, 0f, W.toFloat(), BOTTOM + 8)
        var x = M
        cols.forEachIndexed { i, col ->
            if (i == 1) { main.at(x, y); small?.at(x, y + main.height) }
            else block(cells[i], p, col.width - 8, col.right).at(if (col.right) x + 8 else x, y)
            x += col.width
        }
        c.restore()
        y = minOf(y + h + 5, BOTTOM + 8)
        c.drawLine(M, y, W - M, y, line)
        y += 5
    }

    /** Client in a place report, place in a client report. */
    private fun other(client: Long?, place: String) = if (t is Target.OfClient) place else d.client(client)?.name.orEmpty()

    private fun works() {
        if (r.works.isEmpty()) return
        section("Lavoro")
        val cols = listOf(Col("Data", 66f), Col("Descrizione", 251f), Col("Ore", 58f, true), Col("Tariffa oraria", 66f, true), Col("Importo", 70f, true))
        head(cols)
        r.works.forEach { w ->
            row(cols, listOf(short(w.date), w.desc, hours(w.minutes), w.rate?.let(::euro) ?: "–", euro(w.cents)), listOf(other(w.clientId, w.place), times(w), if (w.paid != null) "Pagato" else "").filter { it.isNotBlank() }.joinToString("\n"))
        }
        y += 18
    }

    private fun materials() {
        if (!each || r.costs.isEmpty()) return
        section("Materiali")
        val cols = listOf(Col("Data", 66f), Col("Descrizione", 375f), Col("Importo", 70f, true))
        head(cols)
        r.costs.forEach { e -> row(cols, listOf(short(e.date), e.desc, euro(e.cents)), listOf(other(d.clientOf(e), d.placeOf(e)), if (d.isPaid(e)) "Pagato" else "").filter { it.isNotBlank() }.joinToString("\n")) }
        y += 18
    }

    private fun totals() {
        if (y + 155 > BOTTOM) newPage()
        val x = W - M - 250
        fun put(a: String, b: String, p: TextPaint, h: Float) { c.drawText(a, x, y, p); c.drawText(b, W - M - p.measureText(b), y, p); y += h }
        y += 12
        put("Ore totali", hours(r.minutes), paint(10.5f), 17f)
        put("Manodopera", euro(r.labour), paint(10.5f), 17f)
        if (r.costs.isNotEmpty()) put("Materiali", euro(r.materials), paint(10.5f), 17f)
        // The total may be rounded; by the user's choice the report doesn't mention it
        y -= 6
        c.drawLine(x, y, W - M, y, Paint().apply { color = brand; strokeWidth = 1.5f })
        y += 21
        put("Totale", euro(r.total), paint(15f, brand, true), 20f)
        if (r.due < r.total) {
            put("Già pagato", euro(r.total - r.due), paint(10.5f), 17f)
            put("Da pagare", euro(r.due), paint(10.5f, ink, true), 17f)
        }
    }
}
