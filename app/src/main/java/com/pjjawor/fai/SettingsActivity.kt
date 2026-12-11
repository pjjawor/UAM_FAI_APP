package com.pjjawor.fai

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ustawienia: połączenie z arkuszem (adres skryptu + klucz), zachowanie skanera, informacje. */
class SettingsActivity : Activity() {
    private lateinit var ui: Ui

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        Db.load(this)
        build()
    }

    override fun onResume() { super.onResume(); Updater.resume(this) }

    private fun build() {
        val root = ui.vbox().apply { setPadding(ui.dp(12), ui.dp(8), ui.dp(16), ui.dp(32)) }
        val bar = ui.hbox()
        bar.addView(FrameLayout(this).apply {
            contentDescription = "Wstecz"; background = ui.touchBg(Color.TRANSPARENT, 24)
            addView(ui.icon(R.drawable.ic_back, Ui.FG, 24).apply { layoutParams = FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER) })
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)))
        bar.addView(ui.title("Ustawienia").apply { textSize = 22f; setPadding(ui.dp(6), 0, 0, 0) }, ui.weight())
        root.addView(bar)
        val body = ui.vbox().apply { setPadding(ui.dp(4), 0, 0, 0) }
        root.addView(body)

        body.addView(ui.header("Połączenie z arkuszem"))
        val c = ui.card()
        c.addView(ui.text("Adres skryptu (aplikacja internetowa)", 13f, Ui.DIM))
        val url = ui.field("https://script.google.com/macros/s/…/exec", Prefs.url(this))
        c.addView(url, ui.lp(4))
        c.addView(ui.text("Klucz", 13f, Ui.DIM), ui.lp(10))
        val key = ui.field("z menu arkusza: FAI → Pokaż klucz", Prefs.key(this))
        c.addView(key, ui.lp(4))
        val status = ui.hint(if (Prefs.configured(this)) "Połączono. Baza: ${Db.items.size} pozycji." else "Niepołączono — aplikacja działa na danych w telefonie.")
        c.addView(status)
        c.addView(ui.button("Zapisz i sprawdź", primary = true) {
            val u = url.text.toString().trim(); val k = key.text.toString().trim()
            if (!u.startsWith("https://")) { status.text = "Adres musi zaczynać się od https://"; status.setTextColor(Ui.RED); return@button }
            status.text = "Sprawdzam…"; status.setTextColor(Ui.DIM)
            Thread {
                val err = Sync.test(this, u, k)
                runOnUiThread {
                    if (err == null) {
                        Prefs.set(this, "url", u); Prefs.set(this, "key", k)
                        status.text = "Połączono ✓ Pobieram bazę…"; status.setTextColor(Ui.GREEN)
                        Sync.refresh(this, force = true) { e -> status.text = e ?: "Połączono ✓ Baza: ${Db.items.size} pozycji"; status.setTextColor(if (e == null) Ui.GREEN else Ui.RED) }
                    } else { status.text = err; status.setTextColor(Ui.RED) }
                }
            }.start()
        }, ui.lp(12))
        c.addView(ui.explain("Adres i klucz są zapisane tylko w tym telefonie. Skąd je wziąć: w arkuszu menu FAI → „Pokaż klucz dla aplikacji”; adres to adres wdrożenia skryptu (Wdróż → Zarządzaj wdrożeniami → Aplikacja internetowa)."), ui.lp(6))
        body.addView(c)

        body.addView(ui.header("Skanowanie"))
        val s = ui.card()
        s.addView(Switch(this).apply {
            text = "Skan zaznacza „sprawdzono dziś”"; isChecked = Prefs.autoCheck(this@SettingsActivity); textSize = 16f; setTextColor(Ui.FG)
            minHeight = ui.dp(48)
            setOnCheckedChangeListener { _, v -> Prefs.set(this@SettingsActivity, "autoCheck", v) }
        })
        s.addView(ui.hint("Przy inwentaryzacji: każdy zeskanowany przedmiot dostaje datę sprawdzenia (lista „Sprawdzone dziś”)."))
        s.addView(ui.text("Nazwa tego telefonu (w dzienniku zmian)", 13f, Ui.DIM), ui.lp(12))
        val dev = ui.field("np. Telefon Piotra", Prefs.device(this))
        s.addView(dev, ui.lp(4))
        s.addView(ui.link("Zapisz nazwę") { Prefs.set(this, "device", dev.text.toString().trim()); Toaster.show(this, "Zapisano") }.apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL })
        body.addView(s)

        body.addView(ui.header("Dane"))
        val d = ui.card(6)
        d.addView(ui.row("", "Pobierz całą bazę od nowa", if (Db.syncedAt > 0) "Ostatnio: " + SimpleDateFormat("d MMM yyyy, HH:mm", Locale("pl")).format(Date(Db.syncedAt)) else "Jeszcze nie pobrano", null, {
            Sync.refresh(this, force = true) { e -> Toaster.show(this, e ?: "Pobrano ${Db.items.size} pozycji") }
        }))
        d.addView(ui.divider())
        d.addView(ui.row("", "Zmiany do wysłania", if (Queue.size() == 0) "Wszystko wysłane" else "${Queue.size()} — wyślą się, gdy będzie internet", null, {
            Sync.flushAsync(this); Toaster.show(this, "Wysyłam…")
        }))
        body.addView(d)

        body.addView(ui.header("Aplikacja"))
        val a = ui.card(6)
        a.addView(ui.row("", "Sprawdź aktualizacje", "Zainstalowana wersja ${Updater.currentName(this)} (${getString(R.string.build_sha)})", null, {
            Toaster.show(this, "Sprawdzam…")
            Updater.check(this, manual = true) { msg -> if (msg != null) Toaster.show(this, msg) }
        }))
        a.addView(ui.hint("Nowe wersje aplikacja sprawdza sama przy starcie (co kilka godzin) i proponuje instalację.").apply { setPadding(ui.dp(12), 0, ui.dp(12), ui.dp(8)) })
        body.addView(a)
        body.addView(ui.hint("UAM FAI · wersja ${Updater.currentName(this)} · ${getString(R.string.build_sha)} · dane: arkusz Google właściciela, kopia w pamięci telefonu.").apply { setPadding(ui.dp(4), ui.dp(18), 0, 0) })

        setContentView(ScrollView(this).apply { setBackgroundColor(Ui.BG); addView(root) })
    }
}
