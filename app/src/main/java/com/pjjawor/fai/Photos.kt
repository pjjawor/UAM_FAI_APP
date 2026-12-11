package com.pjjawor.fai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * Zdjęcia przedmiotów: kompresja w telefonie (WebP, dłuższy bok 1600 px — tabliczka znamionowa i numer inwentarzowy
 * zostają czytelne, a plik ma zwykle 80–250 KB zamiast 3–6 MB), kolejka w pamięci telefonu i wysyłka do arkusza.
 * Skrypt zapisuje plik na Dysku w folderze przedmiotu i wpisuje link do folderu w Bazie.
 */
object Photos {
    /** Dłuższy bok po zmniejszeniu. */
    const val MAX_EDGE = 1600
    /** Jakość WebP (0–100); przy dużym pliku schodzimy niżej, ale nie poniżej [MIN_QUALITY]. */
    const val QUALITY = 62
    const val MIN_QUALITY = 45
    /** Cel rozmiaru — powyżej próbujemy mocniej skompresować. */
    const val TARGET_BYTES = 260 * 1024

    class Pending(val id: String, val numer: String, val at: Long, val file: File, val size: Long)

    private fun dir(ctx: Context) = File(ctx.filesDir, "zdjecia").apply { mkdirs() }

    /** Zdjęcia czekające na wysłanie (najstarsze pierwsze). */
    fun pending(ctx: Context): List<Pending> = dir(ctx).listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { j ->
        try {
            val o = JSONObject(j.readText())
            val img = File(j.parentFile, o.getString("id") + ".webp")
            if (!img.exists()) { j.delete(); null } else Pending(o.getString("id"), o.getString("numer"), o.optLong("at"), img, img.length())
        } catch (_: Throwable) { null }
    }.sortedBy { it.at }

    fun pendingFor(ctx: Context, numer: String) = pending(ctx).filter { Text.code(it.numer) == Text.code(numer) }

    fun remove(ctx: Context, id: String) { File(dir(ctx), "$id.webp").delete(); File(dir(ctx), "$id.json").delete() }

    /** Kompresuje zdjęcie (z aparatu albo galerii) i dodaje do kolejki. Zwraca rozmiar pliku w bajtach. Wołać poza wątkiem głównym. */
    fun add(ctx: Context, numer: String, src: Uri): Long {
        val bytes = compress(ctx, src)
        val id = UUID.randomUUID().toString()
        val d = dir(ctx)
        File(d, "$id.webp").writeBytes(bytes)
        File(d, "$id.json").writeText(JSONObject().put("id", id).put("numer", numer).put("at", System.currentTimeMillis()).toString())
        return bytes.size.toLong()
    }

    fun compress(ctx: Context, src: Uri): ByteArray {
        val cr = ctx.contentResolver
        // 1) wymiary bez wczytywania całego obrazu
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(src).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalStateException("To nie jest zdjęcie")
        // 2) wczytanie zmniejszone o potęgę 2 (oszczędza pamięć), potem dokładne skalowanie
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_EDGE) sample *= 2
        val raw = cr.openInputStream(src).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: throw IllegalStateException("Nie udało się odczytać zdjęcia")
        val rotation = try {
            cr.openInputStream(src).use {
                when (ExifInterface(it!!).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90; ExifInterface.ORIENTATION_ROTATE_180 -> 180; ExifInterface.ORIENTATION_ROTATE_270 -> 270; else -> 0
                }
            }
        } catch (_: Throwable) { 0 }
        val scaled = fit(raw, rotation)
        try {
            var q = QUALITY
            var out = encode(scaled, q)
            while (out.size > TARGET_BYTES && q > MIN_QUALITY) { q -= 8; out = encode(scaled, maxOf(q, MIN_QUALITY)) }
            return out
        } finally { if (scaled !== raw) scaled.recycle(); raw.recycle() }
    }

    /** Skalowanie do [MAX_EDGE] i obrót wg EXIF w jednym kroku. */
    private fun fit(b: Bitmap, rotation: Int): Bitmap {
        val long = maxOf(b.width, b.height)
        val s = if (long > MAX_EDGE) MAX_EDGE.toFloat() / long else 1f
        if (s == 1f && rotation == 0) return b
        val m = Matrix().apply { postScale(s, s); if (rotation != 0) postRotate(rotation.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    @Suppress("DEPRECATION")
    private fun encode(b: Bitmap, q: Int): ByteArray {
        val fmt = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        return ByteArrayOutputStream().use { b.compress(fmt, q, it); it.toByteArray() }
    }

    /** Operacja dla skryptu arkusza: {id, numer, dev, foto:{numer, data, mime, at}}. */
    fun op(p: Pending, dev: String): JSONObject = JSONObject().put("id", p.id).put("numer", p.numer).put("dev", dev)
        .put("foto", JSONObject().put("numer", p.numer).put("mime", "image/webp").put("at", p.at)
            .put("data", Base64.encodeToString(p.file.readBytes(), Base64.NO_WRAP)))

    fun kb(n: Long) = if (n < 1024) "$n B" else "${(n + 512) / 1024} KB"
}
