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
        rows.put(row("PN/0350001", "", "Monitor 24 Gamma", "Zieliński Piotr", "2022-05-10", 899.0, "pokój 12"))
        rows.put(row("PN/0350002", "", "Stacja dokująca Delta", "Zieliński Piotr", "2022-05-10", 650.0, "pokój 12"))
        rows.put(row("PN/0350003", "", "Projektor Epsilon", "Lewandowski Marek", "2019-09-01", 2100.0, "sala 94"))
        rows.put(row("PN/0046084", "BIURK-000714", "BIURKO Z DOSTAWKĄ", "Żółkiewski Łukasz", "2005-12-31", 549.0, "pokój 7.3", Status.DISPOSED))
        return JSONObject().put("ok", true).put("version", 7).put("columns", JSONArray(cols))
            .put("fixed", JSONArray(listOf("stary", "nazwa", "osoba", "pole", "data", "wartosc", "ilosc")))
            .put("rows", rows).put("people", JSONArray(listOf("Kowalska Anna", "Nowak Jan", "Wiśniewska Łucja", "Żółkiewski Łukasz")))
            .put("places", JSONArray(listOf("pokój 7.3", "sala 94", "sala A")))
            .put("script", 3).put("rewersMax", 6).put("ja", "Nowak Jan")
            .put("pracCols", JSONArray(pracCols)).put("pracownicy", JSONArray().apply {
                put(JSONArray(listOf("P-0001", "Kowalska Anna", "Anna", "Kowalska", "dr hab.", "profesor uczelni", "", "Zakład Psychologii", "84", "61 829 00 01", "", "anna.kowalska@example.org", "", "pon. 10–11", "", "aktywny", "Kowalska Anna", "")))
                put(JSONArray(listOf("P-0002", "Nowak Jan", "Jan", "Nowak", "mgr", "specjalista", "", "Biuro", "7.3", "", "600 100 200", "jan.nowak@example.org", "", "", "", "aktywny", "Nowak Jan", "")))
                put(JSONArray(listOf("P-0003", "Wiśniewska Łucja", "Łucja", "Wiśniewska", "", "adiunkt", "", "Zakład B", "12", "", "", "", "wt. 12–13", "śr. 9–10", "", "aktywny", "", "")))
                put(JSONArray(listOf("P-0004", "Zieliński Piotr", "Piotr", "Zieliński", "dr", "asystent", "", "Zakład B", "12", "", "", "", "", "", "", "brak na liście", "Zieliński Piotr", "")))
            })
            .put("rewersyCols", JSONArray(loanCols)).put("rewersy", JSONArray().apply {
                put(JSONArray(listOf("R/2026/001", "2026-06-01", "PN/0332077", "Notebook Alfa 14 i5/16GB/512GB", "", 4601.18, "Jan Nowak", "P-0002", "praca zdalna", "2026-12-01", "PO TERMINIE", false, "", "https://example.org/r1.pdf", "2026-06-01 10:00", "")))
                put(JSONArray(listOf("R/2026/002", "2026-02-01", "PN/0201449", "Drukarka laserowa XL-100", "", 1583.01, "Anna Kowalska", "P-0001", "", "2026-08-01", "zwrócony", true, "2026-07-30", "", "2026-02-01 10:00", "")))
            })
            .put("umowyCols", JSONArray(umowaCols)).put("umowy", JSONArray().apply {
                put(JSONArray(listOf("U/2026/001", "2026-10-08", "PN/0332076", "Notebook Alfa 14 i5/16GB/512GB", "SN123", 4601.18, "Ewa Studencka", "123456", "600 000 000", "", "2026-10-08", "2027-01-08", false, "", "https://example.org/u1", "https://example.org/u1.pdf", "z oprogramowaniem i zasilaczem", "")))
                put(JSONArray(listOf("U/2026/002", "2026-03-01", "PN/0332077", "Notebook Alfa 14 i5/16GB/512GB", "", 4601.18, "Adam Studencki", "", "", "", "2026-03-01", "2026-06-01", true, "2026-05-30", "", "", "", "")))
            })
            .put("umowaMiesiace", 3).put("umowaWyposazenie", "z oprogramowaniem i zasilaczem").put("umowaStan", "jest nowy, kompletny i sprawny")
    }

    private val pracCols = listOf("id", "nazwa", "imie", "nazwisko", "tytul", "stanowisko", "stanowiskoDok", "zaklad", "pokoj", "telefon", "komorka", "email",
        "dyzurWydz", "dyzur1", "dyzur2", "status", "wykaz", "nrPrac")
    private val umowaCols = listOf("nr", "data", "numer", "nazwa", "serial", "wartosc", "student", "album", "tel", "email", "od", "do", "zwrocono", "zwrotData", "doc", "pdf", "wyposazenie", "uwagi")
    private val loanCols = listOf("nr", "data", "numer", "nazwa", "serial", "wartosc", "osoba", "pid", "uzasad", "zwrotPlan", "stan", "zwrocono", "zwrotData", "pdf", "utworzono", "uwagi")

    @Before fun setUp() {
        Queue.clearForTest()
        Sync.transport = null
        Updater.transport = { "{}" }   // bez sieci: brak informacji o wersji = brak okna aktualizacji
        Db.applySnapshot(snapshot(), null)
    }

    // ---------- aktualizacje ----------

    @Test fun updateInfoParsing() {
        val i = Updater.parse("""{"versionCode":42,"versionName":"1.42","sha":"abc1234","notes":"Poprawki","size":5242880,"sha256":"ABCDEF"}""")!!
        assertEquals(42L, i.code); assertEquals("1.42", i.name); assertEquals("abcdef", i.sha256); assertEquals(5242880L, i.size)
        assertEquals(null, Updater.parse("{}"))
        assertEquals(null, Updater.parse("<html>"))
    }

    @Test fun newerVersionShowsUpdatePrompt() {
        Updater.transport = { url ->
            assertTrue(url, url.endsWith("/releases/download/latest/version.json"))
            """{"versionCode":2000000000,"versionName":"1.999","notes":"Nowa funkcja","size":1048576,"sha256":""}"""
        }
        val act = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        var answer: String? = "brak"
        Updater.check(act, manual = true) { answer = it }
        val main = Shadows.shadowOf(android.os.Looper.getMainLooper())
        repeat(100) { if (answer == "brak") { Thread.sleep(20); main.idle() } }
        assertEquals(null, answer)
        val dlg = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull(dlg)
        val msg = Shadows.shadowOf(dlg).message.toString()
        assertTrue(msg, msg.contains("1.999") && msg.contains("Nowa funkcja"))
        dlg.dismiss()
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
        assertEquals(10 + 2, Db.search(Mode.PLACE, "sala 94").size)                      // krzesła + drukarka + projektor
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

    // ---------- osoby i rewersy: jedno nazwisko = jeden profil ----------

    @Test fun oneProfileWhereverTheNameComesFrom() {
        assertEquals(4, Db.persons.size); assertEquals(2, Db.loans.size)
        // nazwisko z wykazu, „Imię Nazwisko” z rewersu, ID z rewersu — ten sam klucz profilu
        val k = Db.personKey("Nowak Jan")
        assertEquals("id:P-0002", k)
        assertEquals(k, Db.personKey("Jan Nowak"))
        assertEquals(k, Db.personKey("cokolwiek", "P-0002"))
        assertEquals("id:P-0003", Db.personKey("Wiśniewska Łucja"))                       // bez nazwy w wykazie, ale ta sama osoba
        assertEquals("Żółkiewski Łukasz", Db.personKey("Żółkiewski Łukasz"))             // brak w Pracownikach → samo nazwisko
        val pr = Db.profile(k)
        assertEquals("7.3", pr.person!!["pokoj"])
        assertEquals(Db.items.count { it.osoba == "Nowak Jan" }, pr.own.size)
        assertEquals(listOf("R/2026/001"), pr.loans.map { it.nr })
        // przekazywane do osoby: zmiana miejsca z „do kogo”
        Db.applyLocal(Op("m", "PN/0284516", mapOf("status" to Status.MOVE, "doKogo" to "Nowak Jan")))
        assertEquals(listOf("PN/0284516"), Db.profile(k).incoming.map { it.numer })
        val ghost = Db.profile("Żółkiewski Łukasz")
        assertEquals(null, ghost.person); assertEquals(1, ghost.own.size)
        // tryb Osoba: osoby pasujące do zapytania
        assertEquals(listOf("id:P-0002"), Db.findPersons("nowak"))
        assertEquals(listOf("Żółkiewski Łukasz"), Db.findPersons("zolk"))
    }

    @Test fun equipmentOfPeopleOffTheEmployeeList() {
        // na liście: brak ostrzeżenia
        assertEquals(null, Db.offReason("Nowak Jan"))
        assertEquals(null, Db.offReason("Jan Nowak", "P-0002"))
        // zniknął z importowanej listy / nazwisko z wykazu bez pary
        assertEquals("brak na liście", Db.offReason("Zieliński Piotr"))
        assertEquals(OFF_UNLINKED, Db.offReason("Lewandowski Marek"))
        val off = Db.offList()
        // Żółkiewski ma tylko zlikwidowany sprzęt → nie ma go na liście; najpierw „brak na liście”, potem „nie powiązano”
        assertEquals(listOf("id:P-0004", "Lewandowski Marek"), off.map { it.key })
        assertEquals(2, off[0].items.size); assertEquals(listOf("PN/0350003"), off[1].items.map { it.numer })
        // aktywny rewers osoby, której zabrakło na liście
        Db.setPersons(Db.persons.map { if (it.id == "P-0002") Person(it.f + ("status" to "nieaktywny")) else it })
        val jan = Db.offList().first { it.key == "id:P-0002" }
        assertEquals("nieaktywny", jan.reason); assertEquals(listOf("R/2026/001"), jan.loans.map { it.nr })
        // bez bazy Pracownicy (stary skrypt) nic nie ostrzega
        Db.setPersons(emptyList())
        assertTrue(Db.offList().isEmpty()); assertEquals(null, Db.offReason("Lewandowski Marek"))
    }

    @Test fun liquidationMailForHolder() {
        assertEquals("1 środek trwały", Mail.srodki(1)); assertEquals("3 środki trwałe", Mail.srodki(3))
        assertEquals("5 środków trwałych", Mail.srodki(5)); assertEquals("12 środków trwałych", Mail.srodki(12)); assertEquals("22 środki trwałe", Mail.srodki(22))
        // odbiorca z bazy Pracownicy, podpis „Imię Nazwisko” z „Ja”
        assertEquals("anna.kowalska@example.org", Mail.emailOf("Kowalska Anna"))
        assertEquals("", Mail.emailOf("Lewandowski Marek"))
        assertEquals("Jan Nowak", Mail.signature())
        val one = Mail.likwidacja(listOf(Db.byNumer("PN/0201449")!!), Mail.emailOf("Kowalska Anna"), Mail.signature())
        assertEquals("Prośba o wniosek o likwidację w AMURAP — PN/0201449", one.subject)
        assertTrue(one.body.contains("wniosku o likwidację środka trwałego:\n\n• PN/0201449 — Drukarka laserowa XL-100 (stary nr: DRUKR-000101)\n"))
        assertTrue(one.body.endsWith("Z poważaniem,\nJan Nowak\n"))
        Db.applyLocal(Op("d1", "PN/0284516", mapOf("status" to Status.DISPOSE)))
        val dispose = Db.profile(Db.personKey("Kowalska Anna")).own.filter { it.status == Status.DISPOSE }
        val two = Mail.likwidacja(dispose, "a@b.pl", "")
        assertEquals("Prośba o wniosek o likwidację w AMURAP — 2 środki trwałe", two.subject)
        assertTrue(two.body.contains("następujących środków trwałych:"))
        assertEquals(2, two.body.lines().count { it.startsWith("• ") })
        val uri = Mail.mailto(two)
        assertTrue(uri.startsWith("mailto:a@b.pl?subject=Pro%C5%9Bba%20o%20wniosek"))
        assertFalse(uri.contains("+"))
        // szablon z Ustawień arkusza (snapshot, skrypt v5): pola, nieznane pole zostaje, CRLF → LF
        Db.applySnapshot(snapshot().put("script", 5).put("mailTemat", "Likwidacja: {numery}").put("mailTresc", "Dzień dobry {osoba},\r\n{ile}:\n{lista}\n{xyz}\n{podpis}"), null)
        val t = Mail.likwidacja(listOf(Db.byNumer("PN/0201449")!!), "a@b.pl", "Jan Nowak", Mail.nameOf("Kowalska Anna"))
        assertEquals("Likwidacja: PN/0201449", t.subject)
        assertEquals("Dzień dobry Anna Kowalska,\n1 środek trwały:\n• PN/0201449 — Drukarka laserowa XL-100 (stary nr: DRUKR-000101)\n{xyz}\nJan Nowak\n", t.body)
        Db.applySnapshot(snapshot(), null)
        // link na karcie przedmiotu i w profilu (grupa „Do likwidacji”)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.javaClass.getDeclaredMethod("openItem", String::class.java).apply { isAccessible = true }.invoke(a, "PN/0201449")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(texts(a.window.decorView).contains("✉ Mail z prośbą o wniosek w AMURAP"))
    }

    @Test fun loanStatesAndReturnOp() {
        val l1 = Db.loanByNr("R/2026/001")!!
        assertEquals(Loan.State.OVERDUE, l1.state("2026-12-10"))
        assertEquals(Loan.State.SOON, l1.state("2026-11-20"))
        assertEquals(Loan.State.ACTIVE, l1.state("2026-09-01"))
        assertEquals(Loan.State.RETURNED, Db.loanByNr("R/2026/002")!!.state("2026-12-10"))
        assertEquals("R/2026/001", Db.loansOf("pn 0332077").single().nr)
        val op = Op("z", l1.numer, emptyMap(), zwrot = l1.nr)
        val back = Op.fromJson(op.toJson("tel"))
        assertEquals("R/2026/001", back.zwrot); assertFalse(back.cofnij)
        assertFalse(op.toJson("").has("set"))
        Db.applyLocal(back)
        assertTrue(l1.returned)
        assertEquals("01.12.2026", Text.date("2026-12-01"))
        assertTrue(Text.samePerson("Kowalska Anna", "Anna Kowalska")); assertFalse(Text.samePerson("Kowalska Anna", "Kowalska Ewa"))
    }

    @Test fun studentLoansStatesReturnOpAndPesel() {
        val u = Db.umowaByNr("U/2026/001")!!
        assertEquals(Loan.State.SOON, u.state("2026-12-30"))
        assertEquals(Loan.State.OVERDUE, u.state("2027-01-09"))
        assertEquals(Loan.State.RETURNED, Db.umowaByNr("U/2026/002")!!.state("2026-12-10"))
        assertEquals("U/2026/001", Db.umowyOf("PN 0332076").single().nr)
        assertEquals(3, Db.umowaMiesiace)
        val op = Op("u", u.numer, emptyMap(), zwrot = u.nr, umowa = true)
        val js = op.toJson("tel")
        assertTrue(js.has("umowaZwrot") && !js.has("zwrot"))
        val back = Op.fromJson(js)
        assertTrue(back.umowa); assertEquals("U/2026/001", back.zwrot)
        Db.applyLocal(back)
        assertTrue(u.returned)
        assertFalse(Db.loanByNr("R/2026/001")!!.returned)   // rewers nietknięty
        assertTrue(peselOk("44051401359")); assertFalse(peselOk("44051401358")); assertFalse(peselOk("4405140135"))
    }

    @Test fun markForStudentLoanOfflineAndReplacedByContract() {
        Queue.clearForTest()
        val numer = "PN/0350003"
        assertNull(Db.umowaPending(numer))
        val op = Op("m", numer, emptyMap(), oznacz = true)
        val js = op.toJson("tel")
        assertTrue(js.has("umowaOznacz") && !js.has("set") && !js.has("umowaZwrot"))
        assertEquals(numer, js.getJSONObject("umowaOznacz").getString("numer"))
        val back = Op.fromJson(js)
        assertEquals(true, back.oznacz); assertFalse(back.cofnij); assertNull(back.zwrot)
        Db.applyLocal(back)
        val p = Db.umowaPending(numer)!!
        assertTrue(p.pending && !p.active)
        assertEquals("Projektor Epsilon", p["nazwa"].take(17))
        // oznaczenie nie jest aktywną umową
        assertNull(Db.umowyOf(numer).firstOrNull { it.active })
        assertEquals(p, Db.umowyOf(numer).first())
        // drugie oznaczenie — dalej jedno
        Db.applyLocal(back)
        assertEquals(1, Db.umowyOf(numer).size)
        // umowa z arkusza zastępuje oznaczenie
        Db.applyServerUmowa(JSONObject().put("nr", "U/2026/009").put("numer", numer).put("student", "Ola").put("zwrocono", false))
        assertNull(Db.umowaPending(numer))
        assertEquals("U/2026/009", Db.umowyOf(numer).single().nr)
        // usunięcie oznaczenia (z serwera i lokalnie)
        Db.applyServerUmowa(JSONObject().put("nr", "").put("numer", "PN/0332077").put("nazwa", "x"))
        assertNotNull(Db.umowaPending("PN 0332077"))
        Db.applyServerUmowa(JSONObject().put("nr", "").put("numer", "PN/0332077").put("usunieto", true))
        assertNull(Db.umowaPending("PN/0332077"))
        Db.applyLocal(Op("m2", "PN/0201449", emptyMap(), oznacz = true))
        val undo = Op.fromJson(Op("m3", "PN/0201449", emptyMap(), cofnij = true, oznacz = true).toJson("tel"))
        assertTrue(undo.cofnij)
        Db.applyLocal(undo)
        assertNull(Db.umowaPending("PN/0201449"))
        // snapshot: wiersz bez numeru umowy, ale z numerem środka = oznaczenie
        Db.applySnapshot(snapshot().put("script", 8).also { o -> o.getJSONArray("umowy").put(JSONArray(listOf("", "", "PN/0350003", "Projektor Epsilon", "", 1000, "", "", "", "", "", "", false, "", "", "", "", ""))) }, null)
        assertNotNull(Db.umowaPending("PN/0350003"))
        assertEquals(3, Db.umowy.size)
    }

    @Test fun createStudentLoanSendsOnceAndKeepsNoPersonalData() {
        val app = RuntimeEnvironment.getApplication()
        Prefs.set(app, "url", "https://script.google.com/macros/s/TEST/exec"); Prefs.set(app, "key", "K")
        val sent = ArrayList<JSONObject>()
        Sync.transport = { url, body ->
            if (body != null) {
                val o = JSONObject(body); sent += o
                val op = o.getJSONArray("ops").getJSONObject(0)
                val r = op.getJSONObject("umowa")
                JSONObject().put("ok", true).put("version", 9).put("results", JSONArray().put(JSONObject().put("id", op.getString("id")).put("ok", true)
                    .put("umowa", JSONObject().put("nr", "U/2026/003").put("numer", r.getString("numer")).put("student", r.getString("student"))
                        .put("data", "2026-12-16").put("od", "2026-12-16").put("do", "2027-03-16").put("zwrocono", false).put("pdf", "https://example.org/u3.pdf")))).toString()
            } else if (url.contains("action=ping")) JSONObject().put("ok", true).put("version", 9).toString()
            else JSONObject(snapshot().toString()).put("version", 9).put("script", 6).toString()
        }
        var got: Umowa? = null; var err: String? = "?"
        val req = JSONObject().put("numer", "PN/0350003").put("student", "Jan Testowy").put("pesel", "44051401359").put("adres", "ul. Próbna 1, Poznań").put("miesiace", 3)
        Sync.createUmowa(app, "op-u", req) { u, e -> got = u; err = e }
        val t0 = System.currentTimeMillis()
        while (got == null && err == "?" && System.currentTimeMillis() - t0 < 5000) { Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(20) }
        assertEquals(null, err)
        assertEquals(1, sent.size)
        assertEquals("44051401359", sent[0].getJSONArray("ops").getJSONObject(0).getJSONObject("umowa").getString("pesel"))
        // odświeżony snapshot nie ma U/2026/003, ale umowa z odpowiedzi zostaje dopisana
        assertEquals("U/2026/003", got?.nr ?: Db.umowaByNr("U/2026/003")?.nr ?: "brak")
        // w telefonie (plik bazy, kolejka) nie ma PESEL ani adresu
        val stored = java.io.File(app.filesDir, "baza.json").takeIf { it.exists() }?.readText().orEmpty() + java.io.File(app.filesDir, "kolejka.json").takeIf { it.exists() }?.readText().orEmpty()
        assertFalse(stored.contains("44051401359")); assertFalse(stored.contains("Próbna"))
    }

    @Test fun createLoanSendsOnceWithPersonId() {
        val app = RuntimeEnvironment.getApplication()
        Prefs.set(app, "url", "https://script.google.com/macros/s/TEST/exec"); Prefs.set(app, "key", "K")
        val sent = ArrayList<JSONObject>()
        Sync.transport = { url, body ->
            if (body != null) {
                val o = JSONObject(body); sent += o
                val op = o.getJSONArray("ops").getJSONObject(0)
                val r = op.getJSONObject("rewers")
                JSONObject().put("ok", true).put("version", 9).put("results", JSONArray().put(JSONObject().put("id", op.getString("id")).put("ok", true)
                    .put("loan", JSONObject().put("nr", "R/2026/003").put("numer", r.getString("numer")).put("osoba", "Łucja Wiśniewska").put("pid", r.getString("pid"))
                        .put("data", "2026-12-10").put("zwrotPlan", "2027-03-10").put("zwrocono", false)))).toString()
            } else if (url.contains("action=ping")) JSONObject().put("ok", true).put("version", 9).toString()
            else JSONObject(snapshot().toString()).put("version", 9).toString()
        }
        var got: Loan? = null; var err: String? = "?"
        Sync.createLoan(app, "op-1", JSONObject().put("numer", "PN/0332076").put("pid", "P-0003").put("miesiace", 3)) { l, e -> got = l; err = e }
        val t0 = System.currentTimeMillis()
        while (got == null && err == "?" && System.currentTimeMillis() - t0 < 5000) { Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(20) }
        assertEquals(null, err)
        assertEquals(1, sent.size)
        assertEquals("op-1", sent[0].getJSONArray("ops").getJSONObject(0).getString("id"))
        assertEquals("R/2026/003", got!!.nr)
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

    // ---------- zdjęcia ----------
    @Test fun photoIsSmallReadableWebpAndUploadsOnce() {
        val app = RuntimeEnvironment.getApplication()
        Prefs.set(app, "url", "https://script.google.com/macros/s/TEST/exec"); Prefs.set(app, "key", "K")
        Photos.pending(app).forEach { Photos.remove(app, it.id) }
        // „zdjęcie z aparatu”: 4000×3000 JPEG z drobnym tekstem i szumem
        val src = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        val c = Canvas(src)
        val rnd = java.util.Random(1)
        val p = android.graphics.Paint().apply { isAntiAlias = true }
        for (i in 0 until 4000) { p.color = 0xFF000000.toInt() or rnd.nextInt(0xFFFFFF); c.drawCircle(rnd.nextFloat() * 4000, rnd.nextFloat() * 3000, 6 + rnd.nextFloat() * 40, p) }
        p.color = android.graphics.Color.BLACK; p.textSize = 90f
        c.drawText("PN/0201449  S/N 5CG1234XYZ", 200f, 1500f, p)
        val jpg = File(app.cacheDir, "test_aparat.jpg")
        FileOutputStream(jpg).use { src.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        val size = Photos.add(app, "PN/0201449", android.net.Uri.fromFile(jpg))
        assertTrue("rozmiar $size (jpg ${jpg.length()})", size in 1..(400 * 1024) && size < jpg.length() / 3)
        val pend = Photos.pendingFor(app, "PN/0201449")
        assertEquals(1, pend.size)
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(pend[0].file.path, o)
        assertEquals(1600, maxOf(o.outWidth, o.outHeight))
        assertEquals("image/webp", o.outMimeType)
        // stary skrypt (v3) nie zna zdjęć → zdjęcie czeka w telefonie
        Db.applySnapshot(snapshot().put("script", 3), null)
        val sent = ArrayList<JSONObject>()
        Sync.transport = { _, body ->
            val op = JSONObject(body!!).getJSONArray("ops").getJSONObject(0); sent += op
            val r = JSONArray(listOf("PN/0201449", "DRUKR-000101", "Drukarka laserowa XL-100", "Kowalska Anna", "00000-0000000000", "2008-06-30", 1583.01, 1, "sala 94", Status.DISPOSE, "", "", "", "", "", "", "", "", "", "https://drive.google.com/drive/folders/X", 1))
            JSONObject().put("ok", true).put("version", 9).put("results", JSONArray().put(JSONObject().put("id", op.getString("id")).put("ok", true)
                .put("foto", JSONObject().put("plik", "PN-0201449_Drukarka_2026-12-11_01.webp").put("n", 1)).put("row", r))).toString()
        }
        Sync.flushPhotos(app)
        assertEquals(0, sent.size); assertEquals(1, Photos.pending(app).size)
        // skrypt v4: wysyłka, link do folderu w bazie, kolejka pusta
        Db.applySnapshot(snapshot().put("script", 4).put("columns", JSONArray(cols + listOf("serial", "zdjecia", "zdjeciaN"))), null)
        Sync.flushPhotos(app)
        assertEquals(1, sent.size)
        val foto = sent[0].getJSONObject("foto")
        assertEquals("PN/0201449", foto.getString("numer")); assertEquals("image/webp", foto.getString("mime"))
        assertEquals(size.toInt(), android.util.Base64.decode(foto.getString("data"), 0).size)
        assertEquals(0, Photos.pending(app).size)
        assertEquals("https://drive.google.com/drive/folders/X", Db.byNumer("PN/0201449")!!["zdjecia"])
        assertEquals("1", Db.byNumer("PN/0201449")!!["zdjeciaN"])
        Sync.flushPhotos(app)
        assertEquals("nic nie wysyła drugi raz", 1, sent.size)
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
        assertTrue(home.any { it.startsWith("Do likwidacji") } && home.contains("Inne listy") && !home.contains("Zlikwidowane"))
        save(root, "fai_home.png")

        // skan / wpisanie kodu → od razu karta
        val search = find(root, EditText::class.java)!!
        search.setText("0201449")
        search.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val card = texts(root)
        assertTrue("karta: $card", card.contains("Drukarka laserowa XL-100") && card.contains("Dane z wykazu") && card.any { it.contains("Kowalska Anna") })
        assertTrue(card.contains("Do likwidacji"))
        assertTrue("sekcja zdjęć: $card", card.contains("Zdjęcia") && card.contains("📷 Zrób zdjęcie") && card.contains("Z galerii"))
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

        // profil osoby z wyszukiwania „Osoba”: karta osoby nad wynikami → profil (pokój, dyżur, sprzęt, rewersy)
        modeTabs[2].performClick()
        search.setText("nowak")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400))
        assertTrue(texts(root).contains("Profil ›"))
        save(root, "fai_person_search.png")
        val m = MainActivity::class.java.getDeclaredMethod("openPerson", String::class.java, String::class.java); m.isAccessible = true
        m.invoke(act, "Kowalska Anna", "")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val prof = texts(root)
        assertTrue("profil: $prof", prof.contains("84") && prof.contains("pon. 10–11") && prof.any { it.startsWith("Sprzęt na stanie") } && prof.any { it.startsWith("Do likwidacji") })
        save(root, "fai_profile.png", 4200)
        assertTrue(prof.contains("✉ Mail z prośbą o wniosek w AMURAP"))
        // generator maila o wniosek likwidacji (okno z profilu)
        val md = MainActivity::class.java.getDeclaredMethod("mailDialog", String::class.java, String::class.java); md.isAccessible = true
        md.invoke(act, "Kowalska Anna", null)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val dlg = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog() as android.app.AlertDialog
        val dTxt = texts(dlg.window!!.decorView)
        assertTrue("mail: $dTxt", dTxt.contains("anna.kowalska@example.org") && dTxt.any { it.contains("wyklikanie w systemie AMURAP") })
        save(dlg.window!!.decorView.rootView, "fai_mail.png")
        dlg.dismiss()
        // rewersy: lista i karta
        val os = MainActivity::class.java.getDeclaredMethod("openStatus", String::class.java); os.isAccessible = true
        os.invoke(act, "@loans")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(texts(root).contains("+ Nowy rewers"))
        save(root, "fai_loans.png")
        val ol = MainActivity::class.java.getDeclaredMethod("openLoan", String::class.java); ol.isAccessible = true
        ol.invoke(act, "R/2026/001")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val ln = texts(root)
        assertTrue("rewers: $ln", ln.contains("Rewers R/2026/001") && ln.contains("Oznacz jako zwrócony"))
        save(root, "fai_loan.png")
        act.onBackPressed(); act.onBackPressed()
        // wypożyczenia studentom: lista, karta umowy, formularz
        Db.applySnapshot(snapshot().put("script", 6), null)
        os.invoke(act, "@umowy")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val um = texts(root)
        assertTrue("umowy: $um", um.contains("+ Nowe wypożyczenie (umowa)") && um.any { it.contains("Ewa Studencka") })
        save(root, "fai_umowy.png")
        val ou = MainActivity::class.java.getDeclaredMethod("openUmowa", String::class.java); ou.isAccessible = true
        ou.invoke(act, "U/2026/001")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val un = texts(root)
        assertTrue("umowa: $un", un.contains("Umowa U/2026/001") && un.contains("Otwórz umowę (PDF)") && un.contains("Oznacz jako zwrócony"))
        save(root, "fai_umowa.png")
        val nu = MainActivity::class.java.getDeclaredMethod("newUmowa", String::class.java); nu.isAccessible = true
        nu.invoke(act, "PN/0350003")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val udlg = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog() as android.app.AlertDialog
        val uTxt = texts(udlg.window!!.decorView)
        assertTrue("formularz: $uTxt", uTxt.any { it.startsWith("✓ Projektor Epsilon") } && uTxt.contains("z oprogramowaniem i zasilaczem"))
        save(udlg.window!!.decorView.rootView, "fai_umowa_nowa.png", 3200)
        udlg.dismiss()
        // oznaczony do wypożyczenia: karta przedmiotu z ramką „do wypożyczenia” i lista
        Db.applySnapshot(snapshot().put("script", 8), null)
        Db.applyServerUmowa(JSONObject().put("nr", "").put("numer", "PN/0350003").put("nazwa", "Projektor Epsilon").put("student", "Ola Wpisana"))
        val oi = MainActivity::class.java.getDeclaredMethod("openItem", String::class.java); oi.isAccessible = true
        oi.invoke(act, "PN/0350003")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val pc = texts(root)
        assertTrue("oznaczony: $pc", pc.contains("Wypożyczenia") && pc.contains("Uzupełnij dane i utwórz umowę") && pc.contains("Usuń oznaczenie") && pc.contains("+ Wystaw rewers (pracownik)") && !pc.contains("+ Wypożycz studentowi (umowa)"))
        save(root, "fai_oznaczony.png", 3200)
        act.onBackPressed()
        oi.invoke(act, "PN/0332077")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val ic = texts(root)
        assertTrue("karta: $ic", ic.contains("+ Wystaw rewers (pracownik)") && ic.contains("+ Wypożycz studentowi (umowa)") && ic.any { it.contains("U/2026/002") } && ic.any { it.contains("R/2026/001") })
        save(root, "fai_karta_wypozyczenia.png", 3200)
        val ls = MainActivity::class.java.getDeclaredMethod("lendStudent", Item::class.java); ls.isAccessible = true
        ls.invoke(act, Db.byNumer("PN/0332077"))
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val ch = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog() as android.app.AlertDialog
        val chItems = (0 until ch.listView.adapter.count).map { i -> ch.listView.adapter.getItem(i).toString() }
        assertTrue("wybór: $chItems", chItems.any { it.startsWith("Wpiszę dane teraz") } && chItems.any { it.startsWith("Tylko oznacz") })
        ch.dismiss()
        act.onBackPressed()
        act.onBackPressed(); act.onBackPressed()
        // spoza listy pracowników: lista i ostrzeżenie w profilu
        os.invoke(act, "@off")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val offTxt = texts(root)
        assertTrue("spoza listy: $offTxt", offTxt.contains("Zieliński Piotr") && offTxt.contains("brak na liście") && offTxt.contains("Lewandowski Marek") && offTxt.contains("nie powiązano"))
        save(root, "fai_off_list.png")
        m.invoke(act, "Zieliński Piotr", "")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(texts(root).contains("⚠ Spoza listy pracowników"))
        save(root, "fai_off_profile.png")
        m.invoke(act, "Kowalska Anna", "")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse(texts(root).contains("⚠ Spoza listy pracowników"))
        act.onBackPressed(); act.onBackPressed(); act.onBackPressed()

        val set = Robolectric.buildActivity(SettingsActivity::class.java, Intent(app, SettingsActivity::class.java)).setup().get()
        val sroot = set.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        assertTrue(texts(sroot).contains("Połączenie z arkuszem"))
        save(sroot, "fai_settings.png")
        assertNotNull(Db.byNumer("PN/0201449"))
        assertFalse(Db.items.isEmpty())
    }
}
