package com.pjjawor.fai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.Locale

/**
 * Pozycja bazy (wiersz zakładki „Baza” w arkuszu). Kolumny w tej samej kolejności co w skrypcie arkusza —
 * aplikacja i tak czyta nazwy kolumn z odpowiedzi serwera ([Db.columns]), więc nowa kolumna niczego nie psuje.
 */
data class Item(val f: MutableMap<String, String>) {
    operator fun get(k: String) = f[k].orEmpty()
    val numer get() = this["numer"]
    val stary get() = this["stary"]
    val nazwa get() = this["nazwa"]
    val osoba get() = this["osoba"]
    val miejsce get() = this["miejsce"]
    val status get() = this["status"]
    val wartosc: Double? get() = this["wartosc"].replace(" ", "").replace(",", ".").toDoubleOrNull()

    fun copy(): Item = Item(HashMap(f))
}

object Status {
    const val NONE = ""
    const val MOVE = "do zmiany miejsca"
    const val DISPOSE = "do likwidacji"
    const val DISPOSING = "w likwidacji"
    const val DISPOSED = "zlikwidowano"
    val ALL = listOf(NONE, MOVE, DISPOSE, DISPOSING, DISPOSED)

    fun label(s: String) = when (s) {
        MOVE -> "Do zmiany miejsca"
        DISPOSE -> "Do likwidacji"
        DISPOSING -> "W likwidacji"
        DISPOSED -> "Zlikwidowano"
        else -> "W użyciu"
    }
}

/** Tryby wyszukiwania (dolny pasek). */
enum class Mode(val label: String, val hint: String) {
    CODE("Numer", "Numer PN albo stary numer…"),
    NAME("Nazwa", "Nazwa przedmiotu…"),
    PERSON("Osoba", "Imię lub nazwisko…"),
    PLACE("Miejsce", "Sala, pokój…");
}

/** Wynik wyszukiwania po numerze: dokładne trafienia (kod = kod) i podobne (fragment). */
class CodeResult(val exact: List<Item>, val partial: List<Item>, val viaOld: Boolean)

object Text {
    /** Małe litery, bez polskich znaków i nadmiarowych spacji — do porównań nazw, osób, miejsc. */
    fun norm(s: String): String {
        val n = Normalizer.normalize(s.lowercase(Locale("pl")).replace('ł', 'l'), Normalizer.Form.NFD)
        return n.replace(Regex("\\p{M}+"), "").replace(Regex("\\s+"), " ").trim()
    }

    /** Kod do porównań: bez spacji, myślników, ukośników (PN/0201449 = pn 0201449 = PN0201449). */
    fun code(s: String) = s.uppercase(Locale.ROOT).replace(Regex("[\\s\\-/._]"), "")

    /** „2026-12-10” → „10.12.2026” (inne zapisy bez zmian). */
    fun date(s: String): String = Regex("^(\\d{4})-(\\d\\d)-(\\d\\d)").find(s)?.groupValues?.let { "${it[3]}.${it[2]}.${it[1]}" } ?: s

    /** Ta sama osoba? Kolejność (Nazwisko Imię / Imię Nazwisko), drugie imiona i myślniki bez znaczenia — jak w skrypcie arkusza. */
    fun samePerson(a: String, b: String): Boolean {
        fun toks(s: String) = norm(s).replace(Regex("\\s*-\\s*"), "-").split(' ').filter { it.isNotEmpty() }
        val x = toks(a); val y = toks(b)
        if (x.size < 2 || y.size < 2) return false
        fun pairs(t: List<String>) = listOf(t[0] + "|" + t[1], t[t.size - 1] + "|" + t[0])
        return pairs(x).any { it in pairs(y) }
    }

    fun money(v: Double?): String {
        if (v == null) return ""
        val s = String.format(Locale("pl", "PL"), "%,.2f", v)
        return s.replace(' ', ' ').replace(' ', ' ') + " zł"
    }
}

/**
 * Baza w pamięci telefonu (kopia arkusza) + kolejka zmian do wysłania. Całość mieści się w pamięci
 * (kilka tysięcy pozycji ≈ 0,5 MB), więc wyszukiwanie działa natychmiast i bez sieci.
 */
object Db {
    var columns: List<String> = listOf("numer", "stary", "nazwa", "osoba", "pole", "data", "wartosc", "ilosc", "miejsce", "status",
        "doKogo", "nrWniosku", "dataLikw", "notatki", "sprawdzono", "opinia", "zmieniono", "zrodlo")
        private set
    var fixed: List<String> = listOf("stary", "nazwa", "osoba", "pole", "data", "wartosc", "ilosc")
        private set
    var items: List<Item> = emptyList()
        private set
    var people: List<String> = emptyList()
        private set
    var places: List<String> = emptyList()
        private set
    var version: Long = 0
        private set
    /** Pracownicy (zakładka „Pracownicy”; od wersji 3 skryptu). */
    var persons: List<Person> = emptyList()
        private set
    /** Rejestr rewersów (zakładka „Rewersy”; od wersji 3 skryptu). */
    var loans: List<Loan> = emptyList()
        private set
    var rewersMax = 6
        private set
    /** Wypożyczenia studentom — umowy użyczenia (zakładka „Wypożyczenia”; od wersji 6 skryptu; bez PESEL i adresu). */
    var umowy: List<Umowa> = emptyList()
        private set
    var umowaMiesiace = 3
        private set
    var umowaWyposazenie = "z oprogramowaniem i zasilaczem"
        private set
    var umowaStan = ""
        private set
    /** Sprzęt własny — własna ewidencja spoza wykazu (zakładki „Sprzęt własny” i „Wydania własne”; od wersji 7 skryptu). */
    var own: List<Own> = emptyList()
        private set
    var ownHist: List<OwnHist> = emptyList()
        private set
    var ownPrefix = "WPiK-"
        private set
    /** „Ja” z Ustawień arkusza (do podpowiedzi przy własnym podpisie). */
    var ja = ""
        private set
    /** Szablon maila o wniosek likwidacji z Ustawień arkusza (od wersji 5 skryptu; puste = domyślny). */
    var mailTemat = ""
        private set
    var mailTresc = ""
        private set
    /** Wersja skryptu arkusza (3+ = pracownicy, rewersy). */
    var script = 0
        private set
    private var personIndex: Map<String, Person> = emptyMap()
    var syncedAt: Long = 0
        private set
    private var byCode: Map<String, List<Item>> = emptyMap()
    private var byOld: Map<String, List<Item>> = emptyMap()
    private var loaded = false

    private fun file(ctx: Context) = File(ctx.filesDir, "baza.json")

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        try {
            val f = file(ctx)
            if (f.exists()) applySnapshot(JSONObject(f.readText()), save = null)
        } catch (_: Throwable) {}
        Queue.load(ctx)
        Queue.all().forEach { applyLocal(it) }
    }

    /** Odpowiedź „snapshot” ze skryptu arkusza: kolumny, wiersze, osoby, miejsca, wersja. */
    fun applySnapshot(o: JSONObject, save: Context?) {
        val cols = o.getJSONArray("columns").let { a -> List(a.length()) { a.getString(it) } }
        val fx = o.optJSONArray("fixed")?.let { a -> List(a.length()) { a.getString(it) } } ?: fixed
        val rows = o.getJSONArray("rows")
        val list = ArrayList<Item>(rows.length())
        for (i in 0 until rows.length()) {
            val r = rows.getJSONArray(i)
            val m = HashMap<String, String>(cols.size * 2)
            for (c in cols.indices) m[cols[c]] = cellText(r.opt(c))
            if (m["numer"].isNullOrBlank()) continue
            list += Item(m)
        }
        columns = cols
        fixed = fx
        version = o.optLong("version", 0)
        syncedAt = o.optLong("syncedAt", System.currentTimeMillis())
        setItems(list)
        people = (o.optJSONArray("people")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList()).let { (it + list.map { x -> x.osoba }).filter { s -> s.isNotBlank() }.distinct().sortedBy { s -> Text.norm(s) } }
        script = o.optInt("script", 0)
        rewersMax = o.optInt("rewersMax", 6)
        ja = o.optString("ja", "")
        mailTemat = o.optString("mailTemat", "")
        mailTresc = o.optString("mailTresc", "")
        setPersons(table(o, "pracCols", "pracownicy").map { Person(it) })
        loans = table(o, "rewersyCols", "rewersy").filter { it["nr"].orEmpty().isNotBlank() }.map { Loan(HashMap(it)) }
        umowy = table(o, "umowyCols", "umowy").filter { it["nr"].orEmpty().isNotBlank() || it["numer"].orEmpty().isNotBlank() }.map { Umowa(HashMap(it)) }
        umowaMiesiace = o.optInt("umowaMiesiace", 3)
        umowaWyposazenie = o.optString("umowaWyposazenie", "z oprogramowaniem i zasilaczem")
        umowaStan = o.optString("umowaStan", "")
        own = table(o, "wlCols", "wl").filter { it["nr"].orEmpty().isNotBlank() }.map { Own(HashMap(it)) }
        ownHist = table(o, "whCols", "wh").filter { it["nr"].orEmpty().isNotBlank() }.map { OwnHist(HashMap(it)) }
        ownPrefix = o.optString("wlPrefiks", "WPiK-")
        places = (o.optJSONArray("places")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList()).let { (it + list.map { x -> x.miejsce }).filter { s -> s.isNotBlank() }.distinct().sortedBy { s -> Text.norm(s) } }
        if (save != null) {
            o.put("syncedAt", System.currentTimeMillis())
            syncedAt = System.currentTimeMillis()
            try { file(save).writeText(o.toString()) } catch (_: Throwable) {}
            // zmiany jeszcze niewysłane muszą być widoczne także po pobraniu świeżej bazy
            Queue.all().forEach { applyLocal(it) }
        }
    }

    /** Tabela {kolumny, wiersze} z odpowiedzi „snapshot” jako lista map. */
    private fun table(o: JSONObject, colsKey: String, rowsKey: String): List<Map<String, String>> {
        val c = o.optJSONArray(colsKey) ?: return emptyList()
        val r = o.optJSONArray(rowsKey) ?: return emptyList()
        val names = List(c.length()) { c.getString(it) }
        return List(r.length()) { i -> val a = r.getJSONArray(i); names.indices.associate { names[it] to cellText(a.opt(it)) } }
    }

    fun setPersons(list: List<Person>) {
        persons = list
        val m = HashMap<String, Person>()
        // pierwszeństwo: nazwa z wykazu (łączy osobę ze sprzętem), potem nazwa z listy, potem „Imię Nazwisko”
        for (p in list) for (n in listOf(p.imieNazwisko, p.nazwa, p.wykaz)) if (n.isNotBlank()) m[Text.norm(n)] = p
        personIndex = m
    }

    fun setLoans(list: List<Loan>) { loans = list }
    fun setUmowy(list: List<Umowa>) { umowy = list }
    fun setOwn(list: List<Own>, hist: List<OwnHist> = emptyList()) { own = list; ownHist = hist }

    private fun cellText(v: Any?): String = when (v) {
        null, JSONObject.NULL -> ""
        is Double -> if (v == Math.floor(v) && !v.isInfinite() && kotlin.math.abs(v) < 1e15) v.toLong().toString() else v.toString()
        else -> v.toString()
    }

    fun setItems(list: List<Item>) {
        items = list
        val c = HashMap<String, MutableList<Item>>()
        val o = HashMap<String, MutableList<Item>>()
        for (it in list) {
            c.getOrPut(Text.code(it.numer)) { ArrayList(1) } += it
            if (it.stary.isNotBlank()) o.getOrPut(Text.code(it.stary)) { ArrayList(1) } += it
        }
        byCode = c
        byOld = o
    }

    /** Dla testów i trybu pokazowego: baza z listy. */
    fun replaceForTest(list: List<Item>, people: List<String> = emptyList(), places: List<String> = emptyList()) {
        loaded = true
        setItems(list)
        this.people = (people + list.map { it.osoba }).filter { it.isNotBlank() }.distinct().sorted()
        this.places = (places + list.map { it.miejsce }).filter { it.isNotBlank() }.distinct().sorted()
    }

    fun byNumer(n: String) = byCode[Text.code(n)]?.firstOrNull()

    // ---------- osoby: jedna osoba = jeden profil, skądkolwiek przyjdzie nazwisko ----------

    fun personById(id: String) = if (id.isBlank()) null else persons.firstOrNull { it.id == id }

    /** Osoba z bazy Pracownicy dla nazwiska z wykazu, „do kogo”, rewersu… albo null. */
    fun personFor(name: String): Person? {
        if (name.isBlank()) return null
        personIndex[Text.norm(name)]?.let { return it }
        // „Appelt Karolina Magdalena” (wykaz) ↔ „Appelt Karolina” (lista): jednoznaczne dopasowanie
        val m = persons.filter { Text.samePerson(it.nazwa, name) || (it.wykaz.isNotBlank() && Text.samePerson(it.wykaz, name)) }
        return m.singleOrNull()
    }

    /** Klucz profilu: „id:P-0001” dla osoby z bazy Pracownicy, inaczej samo nazwisko z wykazu. */
    fun personKey(name: String, pid: String = ""): String {
        val p = personById(pid) ?: personFor(name)
        return if (p != null) "id:" + p.id else name.trim()
    }

    fun profile(key: String): Profile {
        val p = if (key.startsWith("id:")) personById(key.removePrefix("id:")) else personFor(key)
        val name = p?.nazwa ?: key.removePrefix("id:")
        val names = (listOfNotNull(p?.nazwa, p?.wykaz, p?.imieNazwisko) + (if (p == null) listOf(name) else emptyList()))
            .filter { it.isNotBlank() }.map { Text.norm(it) }.toSet()
        fun mine(s: String) = s.isNotBlank() && Text.norm(s) in names
        val own = items.filter { mine(it.osoba) }.sortedWith(compareBy({ Text.norm(it.nazwa) }, { it.numer }))
        val incoming = items.filter { it.status == Status.MOVE && mine(it["doKogo"]) }.sortedBy { Text.norm(it.nazwa) }
        val pl = loans.filter { (p != null && it.pid == p.id) || mine(it.osoba) }
        val loansSorted = pl.filter { !it.returned }.sortedBy { it.zwrotPlan } + pl.filter { it.returned }.sortedByDescending { it.data }
        val held = this.own.filter { it.out && ((p != null && it.pid.isNotBlank() && it.pid == p.id) || mine(it.uKogo)) }.sortedByDescending { it.wydano }
        return Profile(p, name, own, incoming, loansSorted, held)
    }

    /** Czy nazwisko (z pidem) jest spoza listy pracowników: null = jest na liście (albo baza Pracownicy jeszcze pusta). */
    fun offReason(name: String, pid: String = ""): String? {
        if (persons.isEmpty() || (name.isBlank() && pid.isBlank())) return null
        return offReason(personById(pid) ?: personFor(name))
    }
    fun offReason(p: Person?): String? = when {
        persons.isEmpty() -> null
        p == null -> OFF_UNLINKED
        p.active -> null
        else -> p["status"]
    }

    /** Sprzęt (bez zlikwidowanego) i aktywne rewersy u osób spoza listy pracowników, pogrupowane według osoby. */
    fun offList(): List<OffPerson> {
        if (persons.isEmpty()) return emptyList()
        val keyOf = HashMap<String, String?>()   // nazwisko → klucz profilu albo null (na liście)
        fun key(name: String, pid: String = ""): String? = keyOf.getOrPut(name + "\u0000" + pid) {
            val p = personById(pid) ?: personFor(name)
            if (offReason(p) == null) null else if (p != null) "id:" + p.id else name.trim()
        }
        val its = LinkedHashMap<String, MutableList<Item>>()
        val lns = LinkedHashMap<String, MutableList<Loan>>()
        for (it in items) if (it.status != Status.DISPOSED && it.osoba.isNotBlank()) key(it.osoba)?.let { k -> its.getOrPut(k) { ArrayList() } += it }
        for (l in loans) if (!l.returned) key(l.osoba, l.pid)?.let { k -> lns.getOrPut(k) { ArrayList() } += l }
        return (its.keys + lns.keys).map { k ->
            val p = if (k.startsWith("id:")) personById(k.removePrefix("id:")) else null
            OffPerson(k, p?.nazwa ?: k, offReason(p) ?: OFF_UNLINKED,
                its[k].orEmpty().sortedWith(compareBy({ Text.norm(it.nazwa) }, { it.numer })), lns[k].orEmpty())
        }.sortedWith(compareBy({ it.reason == OFF_UNLINKED }, { Text.norm(it.name) }))
    }

    /** Tryb „Osoba”: osoby pasujące do zapytania (z bazy Pracownicy i nazwiska z wykazu bez pary). */
    fun findPersons(q: String): List<String> {
        val words = Text.norm(q).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        fun has(s: String): Boolean { val n = Text.norm(s); return words.all { n.contains(it) } }
        val keys = LinkedHashSet<String>()
        for (p in persons) if (has(p.nazwa + " " + p.wykaz)) keys += "id:" + p.id
        for (n in people) if (has(n)) keys += personKey(n)
        return keys.toList()
    }

    fun loansOf(numer: String) = loans.filter { Text.code(it.numer) == Text.code(numer) }.sortedByDescending { it.data }
    fun loanByNr(nr: String) = loans.firstOrNull { it.nr == nr }

    fun applyServerLoan(o: JSONObject) {
        val m = HashMap<String, String>()
        o.keys().forEach { k -> m[k] = cellText(o.opt(k)) }
        val nr = m["nr"].orEmpty()
        if (nr.isBlank()) return
        val ex = loanByNr(nr)
        if (ex != null) { ex.f.clear(); ex.f.putAll(m) } else loans = loans + Loan(m)
    }

    /** Umowy tego sprzętu, najnowsze pierwsze; oznaczenie do wypożyczenia (bez umowy) na początku. */
    fun umowyOf(numer: String) = umowy.filter { Text.code(it.numer) == Text.code(numer) }.sortedWith(compareByDescending<Umowa> { it.pending }.thenByDescending { it.data })
    fun umowaByNr(nr: String) = if (nr.isBlank()) null else umowy.firstOrNull { it.nr == nr }
    /** Oznaczenie do wypożyczenia studentowi (wiersz „Wypożyczeń” bez numeru umowy) albo null. */
    fun umowaPending(numer: String) = umowy.firstOrNull { it.pending && Text.code(it.numer) == Text.code(numer) }

    fun applyServerUmowa(o: JSONObject) {
        val m = HashMap<String, String>()
        o.keys().forEach { k -> m[k] = cellText(o.opt(k)) }
        val nr = m["nr"].orEmpty()
        val numer = m["numer"].orEmpty()
        // oznaczenie do wypożyczenia: bez numeru umowy, jedno na sprzęt; umowa na ten sprzęt je zastępuje
        if (numer.isNotBlank()) umowy = umowy.filterNot { it.pending && Text.code(it.numer) == Text.code(numer) }
        if (nr.isBlank()) { if (numer.isNotBlank() && m["usunieto"] != "true") umowy = umowy + Umowa(m); return }
        val ex = umowaByNr(nr)
        if (ex != null) { ex.f.clear(); ex.f.putAll(m) } else umowy = umowy + Umowa(m)
    }

    // ---------- sprzęt własny ----------

    fun ownByNr(nr: String) = Text.code(nr).let { c -> if (c.isEmpty()) null else own.firstOrNull { Text.code(it.nr) == c } }

    /** Przedmiot po zeskanowanym / wpisanym kodzie: własny numer albo kod z etykiety. */
    fun ownByCode(q: String): Own? {
        val c = Text.code(q)
        if (c.isEmpty()) return null
        return own.firstOrNull { Text.code(it.nr) == c } ?: own.firstOrNull { it.kod.isNotBlank() && Text.code(it.kod) == c }
    }

    /** Wyszukiwanie: numer / kod (fragment) albo słowa z nazwy, kategorii, opisu, osoby. */
    fun findOwn(q: String): List<Own> {
        val c = Text.code(q)
        val words = Text.norm(q).split(' ').filter { it.isNotEmpty() }
        if (c.isEmpty() && words.isEmpty()) return emptyList()
        return own.filter { o ->
            (c.length >= 2 && (Text.code(o.nr).contains(c) || Text.code(o.kod).contains(c) || (o.serial.isNotBlank() && Text.code(o.serial) == c))) ||
                (words.isNotEmpty() && Text.norm(listOf(o.nazwa, o.kategoria, o["opis"], o.uKogo, o.nr).joinToString(" ")).let { n -> words.all { n.contains(it) } })
        }.sortedWith(compareBy({ it.wycofany }, { ownSortKey(it.nr) }))
    }

    /** Historia wydań przedmiotu, najnowsze na górze. */
    fun ownHistOf(nr: String) = ownHist.filter { Text.code(it.nr) == Text.code(nr) }.sortedByDescending { it.data }

    /** Kolejność numerów: WPiK-2 przed WPiK-10. */
    fun ownSortKey(nr: String): String = Regex("\\d+").replace(Text.code(nr)) { m -> m.value.padStart(8, '0') }

    /** Kolejny wolny numer z przedrostkiem z Ustawień arkusza (WPiK-1, WPiK-2…). */
    fun nextOwnNr(): String {
        val p = Text.code(ownPrefix)
        var max = 0
        var width = 1
        for (o in own) {
            val c = Text.code(o.nr)
            if (!c.startsWith(p)) continue
            val tail = c.substring(p.length)
            if (tail.isEmpty() || !tail.all { it.isDigit() }) continue
            max = maxOf(max, tail.toIntOrNull() ?: 0)
            if (tail.startsWith("0")) width = maxOf(width, tail.length)
        }
        return ownPrefix + (max + 1).toString().padStart(width, '0')
    }

    /** Czy numer albo kod zajmuje już inny przedmiot (poza [except]). */
    fun ownTaken(code: String, except: Own? = null): Boolean {
        val c = Text.code(code)
        return c.isNotEmpty() && own.any { it !== except && (Text.code(it.nr) == c || (it.kod.isNotBlank() && Text.code(it.kod) == c)) }
    }

    fun applyServerOwn(o: JSONObject) {
        val m = HashMap<String, String>()
        o.keys().forEach { k -> m[k] = cellText(o.opt(k)) }
        val nr = m["nr"].orEmpty()
        if (nr.isBlank()) return
        val ex = ownByNr(nr)
        if (ex != null) { ex.f.clear(); ex.f.putAll(m) } else own = own + Own(m)
    }

    private fun applyLocalOwn(op: Op, w: JSONObject) {
        val nr = w.optString("nr")
        val now = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(java.util.Date(op.at))
        when (w.optString("akcja")) {
            "dodaj" -> if (ownByNr(nr) == null && nr.isNotBlank()) {
                val m = HashMap<String, String>()
                for (k in listOf("nazwa", "kategoria", "kod", "serial", "opis", "miejsce")) m[k] = w.optString(k).trim()
                m["nr"] = nr; m["wycofany"] = "false"
                own = own + Own(m)
            }
            "wydaj" -> ownByCode(nr)?.let { o ->
                val p = personById(w.optString("pid")) ?: personFor(w.optString("osoba"))
                val name = p?.nazwa ?: w.optString("osoba").trim()
                ownHist.filter { Text.code(it.nr) == Text.code(o.nr) && it.open }.forEach { h -> h.f["zwrot"] = now }
                o.f["uKogo"] = name; o.f["pid"] = p?.id.orEmpty(); o.f["wydano"] = now.take(10)
                ownHist = ownHist + OwnHist(hashMapOf("data" to now, "nr" to o.nr, "nazwa" to o.nazwa, "osoba" to name, "pid" to p?.id.orEmpty(), "zwrot" to "", "uwagi" to w.optString("uwagi"), "zrodlo" to "aplikacja"))
            }
            "zwrot" -> ownByCode(nr)?.let { o ->
                ownHist.filter { Text.code(it.nr) == Text.code(o.nr) && it.open }.forEach { h -> h.f["zwrot"] = now }
                o.f["uKogo"] = ""; o.f["pid"] = ""; o.f["wydano"] = ""
                w.optString("miejsce").trim().let { m -> if (m.isNotEmpty()) o.f["miejsce"] = m }
            }
            "edytuj" -> ownByCode(nr)?.let { o ->
                val set = w.optJSONObject("set") ?: return
                set.keys().forEach { k -> o.f[k] = set.opt(k).toString() }
            }
        }
    }

    /** Zmiana lokalna (od razu widoczna), zanim serwer ją potwierdzi. */
    fun applyLocal(op: Op) {
        if (op.wl != null) { applyLocalOwn(op, op.wl); return }
        if (op.oznacz != null) {
            if (op.cofnij) umowy = umowy.filterNot { it.pending && Text.code(it.numer) == Text.code(op.numer) }
            else if (umowaPending(op.numer) == null) {
                val it = byNumer(op.numer)
                umowy = umowy + Umowa(hashMapOf("nr" to "", "numer" to (it?.numer ?: op.numer), "nazwa" to it?.nazwa.orEmpty(), "serial" to it?.get("serial").orEmpty(),
                    "wartosc" to it?.get("wartosc").orEmpty(), "wyposazenie" to umowaWyposazenie, "zwrocono" to "false"))
            }
            return
        }
        if (op.zwrot != null) {
            (if (op.umowa) umowaByNr(op.zwrot)?.f else loanByNr(op.zwrot)?.f)?.let { f ->
                f["zwrocono"] = (!op.cofnij).toString()
                f["zwrotData"] = if (op.cofnij) "" else java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(java.util.Date())
            }
            return
        }
        if (op.add != null) {
            if (byNumer(op.numer) == null) {
                val m = HashMap<String, String>()
                columns.forEach { m[it] = "" }
                m.putAll(op.add)
                m["numer"] = op.numer
                if (m["ilosc"].isNullOrBlank()) m["ilosc"] = "1"
                setItems(items + Item(m))
            }
            return
        }
        val it = byNumer(op.numer) ?: return
        val f = it.f
        for ((k, v) in op.set) if (k != "zrealizujZM") f[k] = v
        // te same reguły co w skrypcie arkusza
        if (op.set["zrealizujZM"] == "true" && f["doKogo"].orEmpty().isNotBlank()) { f["osoba"] = f["doKogo"]!!; f["doKogo"] = ""; f["status"] = "" }
        if (op.set.containsKey("nrWniosku")) {
            val st = f["status"].orEmpty()
            if (f["nrWniosku"].orEmpty().isNotBlank() && (st == "" || st == Status.DISPOSE)) f["status"] = Status.DISPOSING
            if (f["nrWniosku"].orEmpty().isBlank() && st == Status.DISPOSING) f["status"] = Status.DISPOSE
        }
        if (op.set.containsKey("status") && f["status"] != Status.MOVE) f["doKogo"] = ""
    }

    /** Wiersz potwierdzony przez serwer zastępuje lokalny. */
    fun applyServerRow(row: JSONArray) {
        val m = HashMap<String, String>()
        for (c in columns.indices) m[columns[c]] = cellText(row.opt(c))
        val existing = byNumer(m["numer"].orEmpty())
        if (existing != null) { existing.f.clear(); existing.f.putAll(m) } else setItems(items + Item(m))
    }

    // ---------- wyszukiwanie ----------

    /** Tryb „Numer”: dokładny kod (PN albo stary), a gdy go brak — numer bez przedrostka (0201449 → PN/0201449). */
    fun findCode(q: String): CodeResult {
        val c = Text.code(q)
        if (c.isEmpty()) return CodeResult(emptyList(), emptyList(), false)
        val exact = byCode[c].orEmpty()
        if (exact.isNotEmpty()) return CodeResult(exact, emptyList(), false)
        val old = byOld[c].orEmpty()
        if (old.isNotEmpty()) return CodeResult(old, emptyList(), true)
        // sam numer bez przedrostka „PN/” albo „40/”
        if (c.length >= 5 && c.all { it.isDigit() }) {
            val tail = items.filter { Text.code(it.numer).endsWith(c) && Text.code(it.numer).length - c.length <= 3 }
            if (tail.isNotEmpty()) return CodeResult(tail, emptyList(), false)
        }
        val partial = if (c.length < 2) emptyList() else items.filter { Text.code(it.numer).contains(c) || Text.code(it.stary).contains(c) }
        return CodeResult(emptyList(), partial.sortedBy { it.numer }.take(500), false)
    }

    fun search(mode: Mode, q: String): List<Item> {
        val words = Text.norm(q).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        fun has(s: String): Boolean { val n = Text.norm(s); return words.all { n.contains(it) } }
        return when (mode) {
            Mode.CODE -> findCode(q).let { it.exact.ifEmpty { it.partial } }
            Mode.NAME -> items.filter { has(it.nazwa) || has(it.nazwa + " " + it.stary) }.sortedWith(compareBy({ Text.norm(it.nazwa) }, { it.numer }))
            Mode.PERSON -> items.filter { has(it.osoba) || has(it["doKogo"]) }.sortedWith(compareBy({ Text.norm(it.osoba) }, { Text.norm(it.nazwa) }, { it.numer }))
            Mode.PLACE -> items.filter { has(it.miejsce) }.sortedWith(compareBy({ Text.norm(it.miejsce) }, { Text.norm(it.nazwa) }))
        }
    }

    fun byStatus(status: String) = items.filter { it.status == status }.sortedWith(compareBy({ Text.norm(it.osoba) }, { Text.norm(it.nazwa) }))

    /** Podpowiedzi osób / miejsc do pola wyszukiwania. */
    fun suggest(mode: Mode, q: String, max: Int = 8): List<String> {
        val src = when (mode) { Mode.PERSON -> people; Mode.PLACE -> places; else -> return emptyList() }
        val words = Text.norm(q).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return src.take(max)
        return src.filter { s -> val n = Text.norm(s); words.all { n.contains(it) } }.take(max)
    }

    fun summary(list: List<Item>): String {
        val sum = list.sumOf { it.wartosc ?: 0.0 }
        return "${list.size} ${plural(list.size, "pozycja", "pozycje", "pozycji")} · ${Text.money(sum)}"
    }

    fun plural(n: Int, one: String, few: String, many: String): String {
        val n10 = n % 10; val n100 = n % 100
        return if (n == 1) one else if (n10 in 2..4 && n100 !in 12..14) few else many
    }
}

/** Zmiana do wysłania do arkusza. [add] = nowa pozycja. Każda ma unikalne id (serwer stosuje ją dokładnie raz). */
class Op(val id: String, val numer: String, val set: Map<String, String>, val confirmFixed: Boolean = false, val add: Map<String, String>? = null, val at: Long = System.currentTimeMillis(),
         /** Zwrot rewersu o tym numerze (albo cofnięcie zwrotu). */
         val zwrot: String? = null, val cofnij: Boolean = false,
         /** [zwrot] dotyczy umowy użyczenia (wypożyczenie studentowi), nie rewersu. */
         val umowa: Boolean = false,
         /** Sprzęt własny: {akcja: dodaj | edytuj | wydaj | zwrot, nr, …}. */
         val wl: JSONObject? = null,
         /** Oznaczenie do wypożyczenia studentowi (numer środka = [numer]); z [cofnij] — usunięcie oznaczenia. Skrypt od wersji 8. */
         val oznacz: Boolean? = null) {
    fun toJson(dev: String): JSONObject = JSONObject().apply {
        put("id", id); put("numer", numer); put("dev", dev); put("at", at)
        if (wl != null) put("wl", wl)
        else if (oznacz != null) put("umowaOznacz", JSONObject().put("numer", numer).put("cofnij", cofnij))
        else if (zwrot != null) put(if (umowa) "umowaZwrot" else "zwrot", JSONObject().put("nr", zwrot).put("cofnij", cofnij))
        else if (add != null) put("add", JSONObject(add as Map<*, *>).put("numer", numer))
        else put("set", JSONObject().apply { set.forEach { (k, v) -> if (k == "zrealizujZM") put(k, v == "true") else put(k, v) } })
        if (confirmFixed) put("confirmFixed", true)
    }

    companion object {
        fun fromJson(o: JSONObject): Op {
            val set = HashMap<String, String>()
            o.optJSONObject("set")?.let { s -> s.keys().forEach { k -> set[k] = s.opt(k).toString() } }
            val add = o.optJSONObject("add")?.let { a -> HashMap<String, String>().also { m -> a.keys().forEach { k -> m[k] = a.opt(k).toString() } } }
            val uz = o.optJSONObject("umowaZwrot")
            val z = o.optJSONObject("zwrot") ?: uz
            val oz = o.optJSONObject("umowaOznacz")
            return Op(o.getString("id"), o.getString("numer"), set, o.optBoolean("confirmFixed"), add, o.optLong("at"), z?.optString("nr"),
                (z ?: oz)?.optBoolean("cofnij") ?: false, uz != null, o.optJSONObject("wl"), if (oz != null) true else null)
        }
    }
}

/** Kolejka zmian czekających na wysłanie (przetrwa zamknięcie aplikacji i brak sieci). */
object Queue {
    private val ops = ArrayList<Op>()
    private var file: File? = null

    fun load(ctx: Context) {
        file = File(ctx.filesDir, "kolejka.json")
        ops.clear()
        try {
            val f = file!!
            if (f.exists()) { val a = JSONArray(f.readText()); for (i in 0 until a.length()) ops += Op.fromJson(a.getJSONObject(i)) }
        } catch (_: Throwable) {}
    }

    @Synchronized fun all(): List<Op> = ArrayList(ops)
    @Synchronized fun size() = ops.size

    @Synchronized fun add(op: Op) { ops += op; save() }

    @Synchronized fun remove(ids: Set<String>) { ops.removeAll { it.id in ids }; save() }

    private fun save() {
        val f = file ?: return
        try { f.writeText(JSONArray().apply { ops.forEach { put(it.toJson("")) } }.toString()) } catch (_: Throwable) {}
    }

    fun clearForTest() { ops.clear() }
}

/** Osoba z zakładki „Pracownicy”. */
class Person(val f: Map<String, String>) {
    operator fun get(k: String) = f[k].orEmpty()
    val id get() = this["id"]
    val nazwa get() = this["nazwa"]
    val wykaz get() = this["wykaz"]
    val imieNazwisko get() = (this["imie"] + " " + this["nazwisko"]).trim()
    /** Stanowisko do pokazania: ręczne (do dokumentów) ma pierwszeństwo. */
    val stanowisko get() = this["stanowiskoDok"].ifBlank { this["stanowisko"] }
    val active get() = this["status"].let { it.isBlank() || it == "aktywny" }
}

/** Powód „spoza listy” dla nazwiska z wykazu, którego nie połączono z nikim z zakładki Pracownicy. */
const val OFF_UNLINKED = "nie powiązano"

/** Osoba spoza listy pracowników z jej sprzętem i aktywnymi rewersami. */
class OffPerson(val key: String, val name: String, val reason: String, val items: List<Item>, val loans: List<Loan>)

/** Profil osoby: dane (jeśli jest w bazie Pracownicy), sprzęt na stanie, sprzęt przekazywany do niej, rewersy. */
class Profile(val person: Person?, val name: String, val own: List<Item>, val incoming: List<Item>, val loans: List<Loan>,
              /** Sprzęt własny, który ta osoba teraz ma. */
              val ownHeld: List<Own> = emptyList())

/** Rewers (wiersz zakładki „Rewersy”). */
class Loan(val f: MutableMap<String, String>) {
    operator fun get(k: String) = f[k].orEmpty()
    val nr get() = this["nr"]
    val numer get() = this["numer"]
    val osoba get() = this["osoba"]
    val pid get() = this["pid"]
    val data get() = this["data"]
    val zwrotPlan get() = this["zwrotPlan"]
    val returned get() = this["zwrocono"] == "true"

    enum class State(val label: String) { ACTIVE("wypożyczony"), SOON("zwrot ≤ 14 dni"), OVERDUE("po terminie"), RETURNED("zwrócony") }

    fun state(today: String): State = state(returned, zwrotPlan, today)

    companion object {
        /** Stan wypożyczenia (rewers albo umowa) na dziś — jak kolumna „Stan” w arkuszu. */
        fun state(returned: Boolean, due: String, today: String): State {
            if (returned) return State.RETURNED
            if (due.isBlank()) return State.ACTIVE
            if (due < today) return State.OVERDUE
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
            val days = try { (fmt.parse(due)!!.time - fmt.parse(today)!!.time) / 86_400_000L } catch (_: Throwable) { 99L }
            return if (days <= 14) State.SOON else State.ACTIVE
        }
    }
}

/** Wypożyczenie studentowi na umowę użyczenia (wiersz zakładki „Wypożyczenia”, bez PESEL i adresu). */
class Umowa(val f: MutableMap<String, String>) {
    operator fun get(k: String) = f[k].orEmpty()
    val nr get() = this["nr"]
    val numer get() = this["numer"]
    val student get() = this["student"]
    val data get() = this["data"]
    val od get() = this["od"]
    val doDnia get() = this["do"]
    val returned get() = this["zwrocono"] == "true"
    /** Oznaczony do wypożyczenia — umowy jeszcze nie ma (dane studenta do uzupełnienia w telefonie albo w arkuszu). */
    val pending get() = nr.isBlank()
    /** Sprzęt jest u studenta (umowa niezwrócona). */
    val active get() = !pending && !returned
    fun state(today: String) = Loan.state(returned, doDnia, today)
}

/** PESEL: 11 cyfr z poprawną cyfrą kontrolną (jak w skrypcie arkusza). */
fun peselOk(p: String): Boolean {
    val s = p.filterNot { it.isWhitespace() }
    if (s.length != 11 || !s.all { it.isDigit() }) return false
    val w = intArrayOf(1, 3, 7, 9, 1, 3, 7, 9, 1, 3)
    val sum = (0 until 10).sumOf { w[it] * (s[it] - '0') }
    return (10 - sum % 10) % 10 == s[10] - '0'
}

/** Przedmiot z własnej ewidencji (wiersz zakładki „Sprzęt własny”) — spoza wykazu środków. */
class Own(val f: MutableMap<String, String>) {
    operator fun get(k: String) = f[k].orEmpty()
    val nr get() = this["nr"]
    val nazwa get() = this["nazwa"]
    val kategoria get() = this["kategoria"]
    val kod get() = this["kod"]
    val serial get() = this["serial"]
    val miejsce get() = this["miejsce"]
    val uKogo get() = this["uKogo"]
    val pid get() = this["pid"]
    val wydano get() = this["wydano"]
    val wycofany get() = this["wycofany"] == "true"
    /** Wydany komuś (jest wpis „U kogo”). */
    val out get() = uKogo.isNotBlank()
}

/** Wpis historii wydań sprzętu własnego (zakładka „Wydania własne”). */
class OwnHist(val f: MutableMap<String, String>) {
    operator fun get(k: String) = f[k].orEmpty()
    val nr get() = this["nr"]
    val osoba get() = this["osoba"]
    val pid get() = this["pid"]
    val data get() = this["data"]
    val zwrot get() = this["zwrot"]
    /** Jeszcze nie oddany. */
    val open get() = zwrot.isBlank()
}
