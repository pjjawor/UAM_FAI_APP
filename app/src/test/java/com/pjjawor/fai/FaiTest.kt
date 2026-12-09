package com.pjjawor.fai

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

/**
 * Logika bazy (wyszukiwanie w 4 trybach, reguły statusów), wymiana z arkuszem (atrapa serwera)
 * i podglądy ekranów. Dane są zmyślone — w publicznym repozytorium nie ma prawdziwego wykazu.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "xxhdpi")
class FaiTest {

    private val cols = listOf("numer", "stary", "nazwa", "osoba", "pole", "data", "wartosc", "ilosc", "miejsce", "status",
        "doKogo", "nrWniosku", "dataLikw", "notatki", "sprawdzono", "opinia", "zmieniono", "zrodlo")

    private fun row(numer: String, stary: String, nazwa: String, osoba: String, data: String, wartosc: Double, miejsce: String = "", status: String = "", nr: String = ""): JSONArray =
        JSONArray(listOf(numer, stary, nazwa, osoba, "00000-0000000000", data, wartosc, 1, miejsce, status, "", nr, "", "", "", "", "", ""))

    /** Zmyślona baza w formacie odpowiedzi „snapshot” skryptu. */
    private fun snapshot(): JSONObject {
        val rows = JSONArray()
        rows.put(row("PN/0201449", "DRUKR-000101", "Drukarka laserowa XL-100", "Kowalska Anna", "2008-06-30", 1583.01, "sala 94", Status.DISPOSE))
        rows.put(row("PN/0332076", "", "Notebook Alfa 14 i5/16GB/512GB", "Nowak Jan", "2021-01-26", 4601.18, "pokój 7.3"))
        rows.put(row("PN/0332077", "", "Notebook Alfa 14 i5/16GB/512GB", "Nowak Jan", "2021-01-26", 4601.18))
        rows.put(row("40/004296", "491-14838", "Laptop Beta 13", "Wiśniewska Łucja", "2010-03-04", 5177.19, "sala A", Status.DISPOSING, "00697/26/A"))
        for (i in 0 until 30) rows.put(row("PN/00879%02d".format(i), "KRZZY", "Krzesło konferencyjne", if (i % 2 == 0) "Nowak Jan" else "Kowalska Anna", "2003-12-31", 204.96, if (i < 10) "sala 94" else ""))
        rows.put(row("PN/0284516", "KMPTR", "Komputer stacjonarny PC3", "Kowalska Anna", "2015-08-21", 2395.75, "", Status.MOVE))
        rows.put(row("PN/0046084", "BIURK-000714", "BIURKO Z DOSTAWKĄ", "Żółkiewski Łukasz", "2005-12-31", 549.0, "pokój 7.3", Status.DISPOSED))
        return JSONObject().put("ok", true).put("version", 7).put("columns", JSONArray(cols))
            .put("fixed", JSONArray(listOf("stary", "nazwa", "osoba", "pole", "data", "wartosc", "ilosc")))
            .put("rows", rows).put("people", JSONArray(listOf("Kowalska Anna", "Nowak Jan", "Wiśniewska Łucja", "Żółkiewski Łukasz")))
            .put("places", JSONArray(listOf("pokój 7.3", "sala 94", "sala A")))
    }

    @Before fun setUp() {
        Queue.clearForTest()
        Sync.transport = null
        Db.applySnapshot(snapshot(), null)
    }

    // ---------- baza i wyszukiwanie ----------

    @Test fun codeSearchExactNormalizedAndDigitsOnly() {
        assertEquals("PN/0201449", Db.findCode("PN/0201449").exact.single().numer)
        assertEquals("PN/0201449", Db.findCode("pn 0201449").exact.single().numer)
        assertEquals("PN/0201449", Db.findCode("0201449").exact.single().numer)           // sam numer bez „PN/”
        assertEquals("40/004296", Db.findCode("491-14838").exact.single().numer)          // stary numer
        val grp = Db.findCode("krzzy")
        assertTrue("stary numer grupy", grp.viaOld && grp.exact.size == 30)
        val part = Db.findCode("03320")
        assertTrue(part.exact.isEmpty() && part.partial.size == 2)
    }

    @Test fun searchModesIgnoreCaseAndPolishLetters() {
        assertEquals(2, Db.search(Mode.NAME, "notebook alfa").size)
        assertEquals(1, Db.search(Mode.NAME, "biurko dostawka").size)                    // „DOSTAWKĄ” bez ogonka
        assertEquals(1, Db.search(Mode.PERSON, "lukasz").size)                             // „Łukasz”
        assertEquals(1, Db.search(Mode.PERSON, "lucja").size)
        assertTrue(Db.search(Mode.PERSON, "nowak").all { it.osoba == "Nowak Jan" })
        assertEquals(10 + 1, Db.search(Mode.PLACE, "sala 94").size)
        assertEquals(listOf("Wiśniewska Łucja"), Db.suggest(Mode.PERSON, "wisn"))
        assertEquals("30 pozycji · 6 148,80 zł", Db.summary(Db.search(Mode.NAME, "krzesło")))
        assertEquals("1 583,01 zł", Text.money(1583.01))
        assertEquals("pozycji", Db.plural(12, "pozycja", "pozycje", "pozycji"))
        assertEquals("pozycje", Db.plural(22, "pozycja", "pozycje", "pozycji"))
    }

    @Test fun localRulesMatchSheetScript() {
        // nr wniosku → w likwidacji; usunięcie nr → z powrotem do likwidacji
        Db.applyLocal(Op("a", "PN/0201449", mapOf("nrWniosku" to "01/26/A")))
        assertEquals(Status.DISPOSING, Db.byNumer("PN/0201449")!!.status)
        Db.applyLocal(Op("b", "PN/0201449", mapOf("nrWniosku" to "")))
        assertEquals(Status.DISPOSE, Db.byNumer("PN/0201449")!!.status)
        // zmiana miejsca użytkowania: przekazano → osoba na stanie się zmienia
        Db.applyLocal(Op("c", "PN/0284516", mapOf("status" to Status.MOVE, "doKogo" to "Nowak Jan")))
        Db.applyLocal(Op("d", "PN/0284516", mapOf("zrealizujZM" to "true")))
        val pc = Db.byNumer("PN/0284516")!!
        assertEquals("Nowak Jan", pc.osoba); assertEquals("", pc.status); assertEquals("", pc["doKogo"])
        // nowa pozycja
        Db.applyLocal(Op("e", "NOWY-1", emptyMap(), add = mapOf("nazwa" to "Router", "osoba" to "Nowak Jan")))
        assertEquals("1", Db.byNumer("NOWY-1")!!["ilosc"])
        // JSON kolejki: w obie strony
        val op = Op("x", "PN/1", mapOf("zrealizujZM" to "true", "miejsce" to "s. 1"), confirmFixed = true)
        val j = op.toJson("tel")
        assertEquals(true, j.getJSONObject("set").get("zrealizujZM"))
        val back = Op.fromJson(j)
        assertEquals("s. 1", back.set["miejsce"]); assertTrue(back.confirmFixed)
    }

    // ---------- wymiana z arkuszem (atrapa serwera) ----------

    @Test fun pushSendsOpsOnceAndAppliesServerRow() {
        val app = RuntimeEnvironment.getApplication()
        Prefs.set(app, "url", "https://script.google.com/macros/s/TEST/exec"); Prefs.set(app, "key", "K")
        val sent = ArrayList<JSONObject>()
        Sync.transport = { url, body ->
            when {
                body != null -> {
                    val o = JSONObject(body); sent += o
                    assertEquals("K", o.getString("key"))
                    val res = JSONArray()
                    val ops = o.getJSONArray("ops")
                    for (i in 0 until ops.length()) {
                        val op = ops.getJSONObject(i)
                        if (op.getString("numer") == "NIE-MA") res.put(JSONObject().put("id", op.getString("id")).put("ok", false).put("error", "Nie ma w bazie"))
                        else res.put(JSONObject().put("id", op.getString("id")).put("ok", true)
                            .put("row", row(op.getString("numer"), "DRUKR-000101", "Drukarka laserowa XL-100", "Kowalska Anna", "2008-06-30", 1583.01, op.getJSONObject("set").optString("miejsce", "sala 94"), Status.DISPOSE)))
                    }
                    JSONObject().put("ok", true).put("version", 8).put("results", res).toString()
                }
                url.contains("action=ping") -> JSONObject().put("ok", true).put("version", 7).toString()
                else -> snapshot().toString()
            }
        }
        Sync.push(app, "PN/0201449", mapOf("miejsce" to "magazyn"))
        assertEquals("zmiana widoczna od razu", "magazyn", Db.byNumer("PN/0201449")!!.miejsce)
        Sync.flush(app)
        assertEquals(1, sent.size)
        assertEquals(0, Queue.size())
        assertEquals("magazyn", Db.byNumer("PN/0201449")!!.miejsce)
        // odrzucona zmiana: usunięta z kolejki, zgłoszona, baza odświeżona
        Sync.push(app, "NIE-MA", mapOf("miejsce" to "x"))
        Sync.flush(app)
        assertEquals(0, Queue.size())
        assertTrue(Sync.rejected.any { it.contains("NIE-MA") })
    }

    // ---------- ekrany ----------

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

    @Test fun screens() {
        val app = RuntimeEnvironment.getApplication()
        Prefs.set(app, "url", ""); Prefs.set(app, "mode", Mode.CODE.name); Prefs.set(app, "scale", 100)
        val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val act = ctl.get()
        val root = act.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val home = texts(root)
        assertTrue(home.contains("Numer") && home.contains("Nazwa") && home.contains("Osoba") && home.contains("Miejsce"))
        assertTrue(home.any { it.startsWith("Do likwidacji") })
        save(root, "fai_home.png")

        // skan / wpisanie kodu → od razu karta
        val search = find(root, EditText::class.java)!!
        search.setText("0201449")
        search.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val card = texts(root)
        assertTrue("karta: $card", card.contains("Drukarka laserowa XL-100") && card.contains("Dane z wykazu") && card.any { it.contains("Kowalska Anna") })
        assertTrue(card.contains("Do likwidacji"))
        save(root, "fai_item.png", 4200)

        // tryb Nazwa: lista wyników
        val modeTabs = ArrayList<View>()
        fun collect(v: View) { if (v.contentDescription?.startsWith("Szukaj: ") == true) modeTabs += v; if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i)) }
        collect(root)
        assertEquals(4, modeTabs.size)
        modeTabs[1].performClick()
        search.setText("krzesło")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400))
        val lv = find(root, ListView::class.java)!!
        assertEquals(View.VISIBLE, lv.visibility)
        assertEquals(30, lv.adapter.count - 1)
        save(root, "fai_list_100.png")
        Prefs.set(app, "scale", 50)
        // skala 50%: przebudowa przez ponowne wyszukanie
        val f = MainActivity::class.java.getDeclaredField("scale"); f.isAccessible = true; f.setInt(act, 50)
        (lv.adapter as android.widget.HeaderViewListAdapter).wrappedAdapter.let { (it as android.widget.BaseAdapter).notifyDataSetChanged() }
        save(root, "fai_list_50.png")

        // tryb Osoba z podpowiedziami
        modeTabs[2].performClick()
        search.setText("now")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400))
        assertTrue(texts(root).contains("Nowak Jan"))
        save(root, "fai_person.png")

        // ostrzeżenie: stary numer grupy
        modeTabs[0].performClick()
        search.setText("KRZZY")
        search.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(texts(root).any { it.contains("numer grupy") })
        save(root, "fai_group_warning.png")

        val set = Robolectric.buildActivity(SettingsActivity::class.java, Intent(app, SettingsActivity::class.java)).setup().get()
        val sroot = set.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        assertTrue(texts(sroot).contains("Połączenie z arkuszem"))
        save(sroot, "fai_settings.png")
        assertNotNull(Db.byNumer("PN/0201449"))
        assertFalse(Db.items.isEmpty())
    }
}
