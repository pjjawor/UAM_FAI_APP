package com.pjjawor.fai

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.oned.Code128Writer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.File

/**
 * Etykiety sprzętu własnego: PDF A4 do druku na arkuszu naklejek 3 × 8 (70 × 37 mm — typowy format biurowy).
 * Na etykiecie: kod QR (albo kreskowy Code 128) z numerem, numer dużą czcionką i nazwa. Skaner w aplikacji czyta oba rodzaje.
 */
object Labels {
    enum class Kind(val label: String) { QR("Kod QR"), BARCODE("Kod kreskowy") }

    const val COLS = 3
    const val ROWS = 8
    const val PER_PAGE = COLS * ROWS
    private const val MM = 72f / 25.4f
    private const val PAGE_W = 595
    private const val PAGE_H = 842

    /** Macierz kodu (bez marginesu) — QR albo Code 128. */
    fun matrix(text: String, kind: Kind): BitMatrix = when (kind) {
        Kind.QR -> QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.CHARACTER_SET to "UTF-8"))
        Kind.BARCODE -> Code128Writer().encode(text, BarcodeFormat.CODE_128, 0, 1, mapOf(EncodeHintType.MARGIN to 0))
    }

    /** Ile stron zajmie [n] etykiet, gdy [skip] pierwszych naklejek arkusza jest już zużytych. */
    fun pages(n: Int, skip: Int) = if (n <= 0) 0 else (skip % PER_PAGE + n + PER_PAGE - 1) / PER_PAGE

    /** Tworzy PDF w pamięci podręcznej aplikacji i zwraca plik. */
    fun pdf(ctx: Context, items: List<Own>, kind: Kind, skip: Int = 0): File {
        val doc = PdfDocument()
        var rest = items
        var slot = skip.coerceAtLeast(0) % PER_PAGE
        var pageNo = 0
        while (rest.isNotEmpty()) {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, ++pageNo).create())
            val n = minOf(rest.size, PER_PAGE - slot)
            drawPage(page.canvas, rest.take(n), kind, slot)
            doc.finishPage(page)
            rest = rest.drop(n)
            slot = 0
        }
        val dir = File(ctx.cacheDir, "etykiety").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val f = File(dir, "etykiety_" + java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.ROOT).format(java.util.Date()) + ".pdf")
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return f
    }

    /** Rysuje etykiety na stronie A4 (w punktach PDF, 595 × 842), zaczynając od naklejki [startSlot]. */
    fun drawPage(c: Canvas, items: List<Own>, kind: Kind, startSlot: Int = 0) {
        val lw = 70f * MM; val lh = 37f * MM
        val mx = (PAGE_W - COLS * lw) / 2f; val my = (PAGE_H - ROWS * lh) / 2f
        val ink = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL; isAntiAlias = false }
        val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; typeface = Typeface.DEFAULT_BOLD }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 7.5f }
        val tiny = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.DKGRAY; textSize = 6f }
        for ((i, o) in items.withIndex()) {
            val slot = startSlot + i
            if (slot >= PER_PAGE) break
            val x = mx + (slot % COLS) * lw
            val y = my + (slot / COLS) * lh
            val pad = 3f * MM
            val m = matrix(o.nr, kind)
            if (kind == Kind.QR) {
                // margines ciszy wokół kodu QR: brzeg naklejki + 1,5 mm
                val q = pad + 1.5f * MM
                val s = lh - 2 * q
                val cell = s / m.width
                for (yy in 0 until m.height) for (xx in 0 until m.width) if (m[xx, yy])
                    c.drawRect(x + q + xx * cell, y + q + yy * cell, x + q + (xx + 1) * cell + 0.05f, y + q + (yy + 1) * cell + 0.05f, ink)
                val tx = x + q + s + 2.5f * MM
                val tw = x + lw - pad - tx
                fitText(big, o.nr, tw, 16f)
                c.drawText(o.nr, tx, y + pad + 14f, big)
                var ty = y + pad + 27f
                for (line in wrap(o.nazwa, small, tw, 4)) { c.drawText(line, tx, ty, small); ty += 9f }
                c.drawText("WPiK UAM", tx, y + lh - pad, tiny)
            } else {
                val bw = lw - 2 * pad
                val bh = lh * 0.45f
                val unit = bw / m.width
                var xx = 0
                while (xx < m.width) {
                    if (m[xx, 0]) { var e = xx; while (e < m.width && m[e, 0]) e++; c.drawRect(x + pad + xx * unit, y + pad, x + pad + e * unit, y + pad + bh, ink); xx = e } else xx++
                }
                fitText(big, o.nr, bw, 13f)
                c.drawText(o.nr, x + pad, y + pad + bh + 13f, big)
                var ty = y + pad + bh + 23f
                for (l in wrap(o.nazwa, small, bw, 2)) { c.drawText(l, x + pad, ty, small); ty += 9f }
            }
        }
    }

    private fun fitText(p: Paint, s: String, w: Float, max: Float) {
        p.textSize = max
        while (p.textSize > 6f && p.measureText(s) > w) p.textSize -= 0.5f
    }

    /** Zawija tekst do [max] linii o szerokości [w]; ostatnia z wielokropkiem, gdy się nie mieści. */
    fun wrap(s: String, p: Paint, w: Float, max: Int): List<String> {
        val out = ArrayList<String>()
        var line = ""
        val words = s.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        var i = 0
        while (i < words.size && out.size < max) {
            val t = if (line.isEmpty()) words[i] else "$line ${words[i]}"
            if (p.measureText(t) <= w) { line = t; i++ }
            else if (line.isEmpty()) { var k = words[i].length; while (k > 1 && p.measureText(words[i].take(k)) > w) k--; out += words[i].take(k); i++ }
            else { out += line; line = "" }
        }
        if (line.isNotEmpty() && out.size < max) out += line
        if (i < words.size && out.isNotEmpty()) {
            var last = out.last()
            while (last.isNotEmpty() && p.measureText("$last…") > w) last = last.dropLast(1)
            out[out.size - 1] = "$last…"
        }
        return out
    }
}
