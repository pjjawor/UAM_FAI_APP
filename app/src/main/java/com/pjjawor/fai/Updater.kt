package com.pjjawor.fai

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Aktualizacje z poziomu aplikacji. CI przy każdym buildzie z main publikuje w wydaniu „latest” obok UAM_FAI.apk
 * plik version.json (versionCode = numer przebiegu CI, rozmiar i SHA-256 APK). Aplikacja porównuje go ze swoim
 * versionCode, pyta, pobiera APK do pamięci podręcznej, sprawdza SHA-256 i otwiera instalator Androida.
 */
object Updater {
    const val BASE = "https://github.com/pjjawor/UAM_FAI_APP/releases/download/latest/"
    private const val EVERY_MS = 6 * 3600_000L

    data class Info(val code: Long, val name: String, val sha: String, val notes: String, val size: Long, val sha256: String)

    /** Atrapa sieci w testach: zwraca treść version.json. */
    var transport: ((String) -> String)? = null

    fun parse(json: String): Info? = try {
        val o = JSONObject(json)
        Info(o.getLong("versionCode"), o.optString("versionName"), o.optString("sha"), o.optString("notes"),
            o.optLong("size", -1), o.optString("sha256").lowercase())
    } catch (_: Throwable) { null }

    fun currentCode(ctx: Context): Long = try {
        PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(ctx.packageName, 0))
    } catch (_: Throwable) { 0 }

    fun currentName(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    } catch (_: Throwable) { "?" }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var checking = false
    private var dialogOpen = false
    /** Pobrany APK czekający na zgodę „Instalowanie nieznanych aplikacji”. */
    private var pending: File? = null

    private fun dir(ctx: Context) = File(ctx.cacheDir, "update")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("fai", Context.MODE_PRIVATE)

    /**
     * Sprawdza, czy jest nowsza wersja. Automatycznie (manual = false) co najwyżej raz na 6 godzin i bez komunikatów o błędach;
     * ręcznie (z ustawień) zawsze, z odpowiedzią przez [done] (null = jest aktualizacja i pokazano okno).
     */
    fun check(act: Activity, manual: Boolean = false, done: ((String?) -> Unit)? = null) {
        val p = prefs(act)
        if (!manual && System.currentTimeMillis() - p.getLong("updCheck", 0) < EVERY_MS) return
        if (checking) return
        checking = true
        Thread {
            val info = try { parse(fetchText(BASE + "version.json")) } catch (_: Throwable) { null }
            main.post {
                checking = false
                if (info != null) p.edit().putLong("updCheck", System.currentTimeMillis()).apply()
                val cur = currentCode(act)
                when {
                    info == null -> done?.invoke("Nie udało się sprawdzić (brak internetu?)")
                    info.code <= cur -> { dir(act).deleteRecursively(); done?.invoke("Masz najnowszą wersję (${currentName(act)})") }
                    act.isFinishing -> done?.invoke(null)
                    else -> { offer(act, info); done?.invoke(null) }
                }
            }
        }.start()
    }

    private fun mb(b: Long) = if (b > 0) String.format(java.util.Locale("pl"), " (%.1f MB)", b / 1048576.0) else ""

    private fun offer(act: Activity, info: Info) {
        if (dialogOpen) return
        dialogOpen = true
        val msg = buildString {
            append("Dostępna jest nowa wersja aplikacji: ${info.name.ifBlank { info.code.toString() }}")
            append("\nTwoja wersja: ${currentName(act)}")
            if (info.notes.isNotBlank()) append("\n\nCo nowego:\n${info.notes}")
            append("\n\nPobrać i zainstalować teraz${mb(info.size)}? Dane i ustawienia zostaną.")
        }
        AlertDialog.Builder(act).setTitle("Aktualizacja").setMessage(msg)
            .setPositiveButton("Aktualizuj") { _, _ -> download(act, info) }
            .setNegativeButton("Później", null)
            .setOnDismissListener { dialogOpen = false }
            .show()
    }

    private fun download(act: Activity, info: Info) {
        val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; isIndeterminate = info.size <= 0 }
        val label = TextView(act).apply { textSize = 14f; text = "Łączę…" }
        val pad = (20 * act.resources.displayMetrics.density).toInt()
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0); addView(bar); addView(label) }
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val dlg = AlertDialog.Builder(act).setTitle("Pobieram aktualizację").setView(box).setCancelable(false)
            .setNegativeButton("Anuluj") { _, _ -> stop.set(true) }.show()
        Thread {
            val d = dir(act); d.deleteRecursively(); d.mkdirs()
            val f = File(d, "UAM_FAI.apk")
            val err: String? = try {
                val c = open(BASE + "UAM_FAI.apk")
                val total = if (info.size > 0) info.size else c.contentLengthLong
                val md = MessageDigest.getInstance("SHA-256")
                var got = 0L; var last = -1
                c.inputStream.use { inp -> f.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (!stop.get()) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); md.update(buf, 0, n); got += n
                        val pct = if (total > 0) (got * 100 / total).toInt() else -1
                        if (pct != last) { last = pct; main.post { if (pct >= 0) bar.progress = pct; label.text = "${got / 1024} KB" + (if (total > 0) " z ${total / 1024} KB" else "") } }
                    }
                } }
                val hex = md.digest().joinToString("") { "%02x".format(it) }
                when {
                    stop.get() -> "anulowano"
                    info.sha256.isNotBlank() && hex != info.sha256 ->
                        "Pobrany plik nie zgadza się z opublikowanym (być może właśnie trwa publikacja nowej wersji). Spróbuj za kilka minut."
                    else -> null
                }
            } catch (t: Throwable) { "Nie udało się pobrać: " + (t.message ?: t.javaClass.simpleName) }
            main.post {
                if (dlg.isShowing) dlg.dismiss()
                when {
                    err == "anulowano" -> f.delete()
                    err != null -> { f.delete(); if (!act.isFinishing) AlertDialog.Builder(act).setTitle("Aktualizacja").setMessage(err).setPositiveButton("OK", null).show() }
                    else -> install(act, f)
                }
            }
        }.start()
    }

    private fun install(act: Activity, f: File) {
        if (!act.packageManager.canRequestPackageInstalls()) {
            pending = f
            AlertDialog.Builder(act).setTitle("Potrzebna jednorazowa zgoda")
                .setMessage("Android musi pozwolić aplikacji UAM FAI instalować jej własne aktualizacje.\n\nNa następnym ekranie włącz „Zezwalaj z tego źródła”, a potem wróć strzałką do aplikacji — instalacja ruszy sama.")
                .setPositiveButton("Dalej") { _, _ ->
                    act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.packageName)))
                }
                .setNegativeButton("Anuluj") { _, _ -> pending = null }
                .show()
            return
        }
        pending = null
        val uri = FileProvider.getUriForFile(act, act.packageName + ".updates", f)
        act.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Po powrocie z ekranu zgody: jeśli zgodę dano, instalujemy pobrany plik. */
    fun resume(act: Activity) {
        val f = pending ?: return
        if (!f.exists()) { pending = null; return }
        if (act.packageManager.canRequestPackageInstalls()) install(act, f)
    }

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 60_000
        c.instanceFollowRedirects = true   // github.com → serwer plików GitHuba
        c.useCaches = false
        val code = c.responseCode
        if (code !in 200..299) throw IllegalStateException("HTTP $code")
        return c
    }

    private fun fetchText(url: String): String {
        transport?.let { return it(url) }
        return open(url).inputStream.bufferedReader().use { it.readText() }
    }
}
