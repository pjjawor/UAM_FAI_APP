package com.pjjawor.fai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/** Sprzęt własny: numeracja, kody, wydanie / zwrot w telefonie i do arkusza, ekrany, etykiety PDF. Dane zmyślone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "xxhdpi")
class OwnTest {
    private val cols = listOf("numer", "stary", "nazwa", "osoba", "pole", "data", "wartosc", "ilosc", "miejsce", "status",
        "doKogo", "nrWniosku", "dataLikw", "notatki", "sprawdzono", "opinia", "zmieniono", "zrodlo")
    private val wlCols = listOf("nr", "nazwa", "kategoria", "kod", "serial", "opis", "miejsce", "uKogo", "pid", "wydano", "stan", "wycofany", "dodano", "zmieniono", "notatki")
    private val whCols = listOf("data", "nr", "nazwa", "osoba", "pid", "zwrot", "uwagi", "zrodlo")
    private val pracCols = listOf("id", "nazwa", "imie", "nazwisko", "tytul", "stanowisko", "stanowiskoDok", "zaklad", "pokoj", "telefon", "komorka", "email",
        "dyzurWydz", "dyzur1", "dyzur2", "status", "wykaz", "nrPrac")

    private fun wl(nr: String, nazwa: String, kat: String = "", kod: String = "", miejsce: String = "", u: String = "", pid: String = "", wydano: String = "", wycofany: Boolean = false) =
        JSONArray(listOf(nr, nazwa, kat, kod, "", "", miejsce, u, pid, wydano, "", wycofany, "2026-12-16 10:00", "", ""))

    private fun snapshot(script: Int = 7): JSONObject {
        val rows = JSONArray().put(JSONArray(listOf("PN/0201449", "", "Drukarka laserowa XL-100", "Kowalska Anna", "", "2008-06-30", 1583.01, 1, "sala 94", "", "", "", "", "", "", "", "", "")))
        return JSONObject().put("ok", true).put("version", 3).put("columns", JSONArray(cols)).put("rows", rows)
            .put("people", JSONArray(listOf("Kowalska Anna", "Nowak Jan"))).put("script", script)
            .put("pracCols", JSONArray(pracCols)).put("pracownicy", JSONArray().apply {
                put(JSONArray(listOf("P-0001", "Kowalska Anna", "Anna", "Kowalska", "dr hab.", "profesor uczelni", "", "Zakład Psychologii", "84", "", "", "", "", "", "", "aktywny", "Kowalska Anna", "")))
                put(JSONArray(listOf("P-0002", "Nowak Jan", "Jan", "Nowak", "mgr", "specjalista", "", "Biuro", "7.3", "", "", "", "", "", "", "aktywny", "Nowak Jan", "")))
            })
            .put("wlCols", JSONArray(wlCols)).put("wl", JSONArray().apply {
                put(wl("WPiK-1", "Przejściówka USB-C → HDMI", "Przejściówki", u = "Nowak Jan", pid = "P-0002", wydano = "2026-12-10"))
                put(wl("WPiK-2", "Przejściówka USB-C → HDMI", "Przejściówki", miejsce = "szafa 7.3"))
                put(wl("WPiK-10", "Laptop Dell Latitude 5490 z zasilaczem i torbą", "Laptopy", kod = "MOJ-77"))
                put(wl("WPiK-3", "Kabel HDMI 5 m", "Kable", wycofany = true))
            })
            .put("whCols", JSONArray(whCols)).put("wh", JSONArray().apply {
                put(JSONArray(listOf("2026-11-02 09:00", "WPiK-1", "Przejściówka USB-C → HDMI", "Kowalska Anna", "P-0001", "2026-11-05 14:00", "", "aplikacja")))
                put(JSONArray(listOf("2026-12-10 12:00", "WPiK-1", "Przejściówka USB-C → HDMI", "Nowak Jan", "P-0002", "", "na konferencję", "aplikacja")))
            })
            .put("wlPrefiks", "WPiK-")
    }

    @Before fun setUp() {
        Queue.clearForTest()
        Db.applySnapshot(snapshot(), null)
        Sync.transport = null
    }

    @Test fun numbersCodesAndSearch() {
        assertEquals(4, Db.own.size)
        assertEquals("WPiK-11", Db.nextOwnNr())
        assertEquals("WPiK-1", Db.ownByCode("wpik 1")?.nr)
        assertEquals("WPiK-10", Db.ownByCode("moj77")?.nr)
        assertNull(Db.ownByCode("PN/0201449"))
        assertTrue(Db.ownTaken("WPIK-2") && Db.ownTaken("MOJ-77") && !Db.ownTaken("WPiK-99"))
        assertEquals(listOf("WPiK-1", "WPiK-2"), Db.findOwn("przejsciowka").map { it.nr })
        assertEquals("WPiK-3", Db.findOwn("hdmi").last().nr)   // wycofany na końcu
        assertTrue(Db.ownSortKey("WPiK-2") < Db.ownSortKey("WPiK-10"))
        assertEquals(listOf("WPiK-1"), Db.profile("id:P-0002").ownHeld.map { it.nr })
        assertEquals(2, Db.ownHistOf("WPiK-1").size)
        assertEquals("Nowak Jan", Db.ownHistOf("WPiK-1").first().osoba)
        // inny przedrostek z arkusza; zera wiodące zostają
        Db.applySnapshot(snapshot().put("wlPrefiks", "W-").put("wl", JSONArray().put(wl("W-007", "x"))), null)
        assertEquals("W-008", Db.nextOwnNr())
    }

    @Test fun issueReturnOfflineThenSentOnce() {
        val app = RuntimeEnvironment.getApplication()
        Prefs.set(app, "url", "https://example.org/exec"); Prefs.set(app, "key", "k")
        val sent = ArrayList<JSONObject>()
        Sync.transport = { _, body ->
            if (body == null) snapshot().toString()
            else {
                val ops = JSONObject(body).getJSONArray("ops")
                val res = JSONArray()
                for (i in 0 until ops.length()) { val o = ops.getJSONObject(i); sent += o; res.put(JSONObject().put("id", o.getString("id")).put("ok", true)) }
                JSONObject().put("ok", true).put("results", res).toString()
            }
        }
        // bez sieci: zmiana od razu w telefonie
        Sync.transport = null; Prefs.set(app, "url", "")
        Sync.own(app, JSONObject().put("akcja", "wydaj").put("nr", "WPiK-2").put("osoba", "Kowalska Anna").put("pid", "P-0001"))
        val o = Db.ownByNr("WPiK-2")!!
        assertTrue(o.out); assertEquals("Kowalska Anna", o.uKogo); assertEquals("P-0001", o.pid)
        assertTrue(Db.ownHistOf("WPiK-2").first().open)
        Sync.own(app, JSONObject().put("akcja", "wydaj").put("nr", "MOJ-77").put("osoba", "Gość Spoza"))
        assertEquals("Gość Spoza", Db.ownByNr("WPiK-10")!!.uKogo)
        Sync.own(app, JSONObject().put("akcja", "zwrot").put("nr", "WPiK-1").put("miejsce", "pok. 7.3"))
        assertFalse(Db.ownByNr("WPiK-1")!!.out)
        assertEquals("pok. 7.3", Db.ownByNr("WPiK-1")!!.miejsce)
        assertFalse(Db.ownHistOf("WPiK-1").any { it.open })
        Sync.own(app, JSONObject().put("akcja", "dodaj").put("nr", Db.nextOwnNr()).put("nazwa", "Mysz"))
        assertNotNull(Db.ownByNr("WPiK-11"))
        assertEquals(4, Queue.size())
        // kolejka przetrwa odczyt z pliku (Op ↔ JSON)
        val back = Op.fromJson(Queue.all()[0].toJson("tel"))
        assertEquals("wydaj", back.wl?.optString("akcja"))
        assertTrue(Queue.all()[0].toJson("tel").has("wl") && !Queue.all()[0].toJson("tel").has("set"))
        // stary skrypt (6): sprzęt własny czeka w telefonie
        Db.applySnapshot(snapshot(6), null)
        Prefs.set(app, "url", "https://example.org/exec")
        Sync.transport = { _, body -> if (body == null) snapshot(6).toString() else { sent += JSONObject(body); JSONObject().put("ok", true).put("results", JSONArray()).toString() } }
        Sync.flush(app)
        assertTrue(sent.isEmpty()); assertEquals(4, Queue.size())
        // skrypt 7: wysyłka jeden raz, kolejka pusta; świeża baza nie gubi niewysłanych zmian (tu: wszystkie wysłane)
        Db.applySnapshot(snapshot(7), null)
        Sync.transport = { _, body ->
            if (body == null) snapshot().toString()
            else {
                val ops = JSONObject(body).getJSONArray("ops")
                val res = JSONArray()
                for (i in 0 until ops.length()) { val op = ops.getJSONObject(i); sent += op; res.put(JSONObject().put("id", op.getString("id")).put("ok", true).put("wl", JSONObject().put("nr", op.getJSONObject("wl").getString("nr")))) }
                JSONObject().put("ok", true).put("results", res).toString()
            }
        }
        Sync.flush(app)
        assertEquals(4, sent.size); assertEquals(0, Queue.size())
        assertEquals(listOf("wydaj", "wydaj", "zwrot", "dodaj"), sent.map { it.getJSONObject("wl").getString("akcja") })
        Prefs.set(app, "url", "")
        Sync.transport = null
    }

    @Test fun labelsPdf() {
        val app = RuntimeEnvironment.getApplication()
        val m = Labels.matrix("WPiK-1", Labels.Kind.QR)
        assertTrue(m.width in 21..29 && m.width == m.height)
        assertTrue(Labels.matrix("WPiK-1", Labels.Kind.BARCODE).width > 40)
        assertEquals(1, Labels.pages(24, 0)); assertEquals(2, Labels.pages(24, 1)); assertEquals(0, Labels.pages(0, 5))
        val p = android.graphics.Paint().apply { textSize = 7.5f }
        val lines = Labels.wrap("Laptop Dell Latitude 5490 z zasilaczem i torbą oraz myszą i podkładką", p, 60f, 2)
        assertEquals(2, lines.size); assertTrue(lines.last().endsWith("…"))
        val items = (1..30).map { Own(hashMapOf("nr" to "WPiK-$it", "nazwa" to if (it == 2) "Laptop Dell Latitude 5490 z zasilaczem, torbą i myszą bezprzewodową" else "Przejściówka USB-C → HDMI")) }
        for (k in Labels.Kind.values()) {
            // podgląd strony (Robolectric nie zapisuje PDF — rysunek ten sam co w PDF)
            val bmp = Bitmap.createBitmap(595 * 2, 842 * 2, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(android.graphics.Color.WHITE)
            val c = Canvas(bmp); c.scale(2f, 2f)
            Labels.drawPage(c, items.take(24 - 3), k, 3)
            val out = File("build/previews").apply { mkdirs() }
            FileOutputStream(File(out, "fai_own_labels_${k.name.lowercase()}.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            // PDF: na telefonie; w Robolectric PdfDocument bywa niedostępny
            try {
                val f = Labels.pdf(app, items, k, skip = 3)
                assertTrue(f.length() > 1000)
            } catch (e: IllegalStateException) { org.junit.Assume.assumeNoException(e) }
        }
    }

    @Test fun screens() {
        val app = RuntimeEnvironment.getApplication()
        Prefs.set(app, "url", ""); Prefs.set(app, "mode", Mode.CODE.name)
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val root = act.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        // ekran główny: wiersz sprzętu własnego tylko, gdy coś wydane
        assertTrue(texts(root).contains("Sprzęt własny — wydany"))
        // skan etykiety → karta przedmiotu własnego
        val search = find(root, android.widget.EditText::class.java)!!
        search.setText("WPiK-1")
        search.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val card = texts(root)
        assertTrue("karta: $card", card.contains("Przejściówka USB-C → HDMI") && card.contains("Oddane — przyjmij zwrot") && card.any { it.startsWith("Historia wydań") })
        save(root, "fai_own_card.png", 3000)
        // wydanie
        act.onBackPressed()
        val oo = MainActivity::class.java.getDeclaredMethod("openOwn", String::class.java); oo.isAccessible = true
        oo.invoke(act, "WPiK-2")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(texts(root).contains("Wydaj pracownikowi"))
        save(root, "fai_own_card_home.png")
        val io = MainActivity::class.java.getDeclaredMethod("issueOwn", Own::class.java, String::class.java); io.isAccessible = true
        io.invoke(act, Db.ownByNr("WPiK-2"), null)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val dlg = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog() as android.app.AlertDialog
        save(dlg.window!!.decorView.rootView, "fai_own_issue.png")
        find(dlg.window!!.decorView, android.widget.AutoCompleteTextView::class.java)!!.setText("Kowalska Anna")
        dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("Kowalska Anna", Db.ownByNr("WPiK-2")!!.uKogo)
        assertTrue(texts(root).contains("Oddane — przyjmij zwrot"))
        // lista
        val os = MainActivity::class.java.getDeclaredMethod("openStatus", String::class.java); os.isAccessible = true
        os.invoke(act, "@own")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val lst = texts(root)
        assertTrue("lista: $lst", lst.contains("+ Dodaj") && lst.contains("Etykiety do druku") && lst.any { it.startsWith("Wydane · 2") })
        save(root, "fai_own_list.png")
        // profil osoby: sekcja sprzętu własnego
        val op = MainActivity::class.java.getDeclaredMethod("openPerson", String::class.java, String::class.java); op.isAccessible = true
        op.invoke(act, "Kowalska Anna", "")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val prof = texts(root)
        assertTrue("profil: $prof", prof.any { it.startsWith("Sprzęt własny · 1") } && prof.contains("+ Wydaj tej osobie (skanuj etykietę)"))
        save(root, "fai_own_profile.png", 3000)
        // nowy przedmiot: numer podpowiada się sam
        val ao = MainActivity::class.java.getDeclaredMethod("addOwn", String::class.java); ao.isAccessible = true
        ao.invoke(act, *arrayOf<Any?>(null))
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val adlg = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog() as android.app.AlertDialog
        val aTxt = texts(adlg.window!!.decorView)
        assertTrue("dodaj: $aTxt", aTxt.contains("WPiK-11"))
        save(adlg.window!!.decorView.rootView, "fai_own_add.png", 3000)
        adlg.dismiss()
        // wyszukiwanie po nazwie pokazuje sprzęt własny osobno
        act.onBackPressed(); act.onBackPressed()
        val ld = MainActivity::class.java.getDeclaredMethod("labelsDialog", List::class.java); ld.isAccessible = true
        ld.invoke(act, *arrayOf<Any?>(null))
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val ldlg = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog() as android.app.AlertDialog
        save(ldlg.window!!.decorView.rootView, "fai_own_labels_dialog.png", 3000)
        ldlg.dismiss()
        Queue.clearForTest()
    }

    private fun save(root: View, name: String, h: Int = 2340) {
        val w = 1080
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); c.drawColor(Ui.BG); root.draw(c)
        val out = File("build/previews").apply { mkdirs() }
        FileOutputStream(File(out, name)).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun texts(v: View, out: MutableList<String> = ArrayList()): MutableList<String> {
        if (v is TextView) out += v.text.toString()
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
        return out
    }

    private fun <T : View> find(v: View, cls: Class<T>): T? {
        if (cls.isInstance(v)) return cls.cast(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), cls)?.let { return it }
        return null
    }
}
