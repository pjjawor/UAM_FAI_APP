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
        places = (o.optJSONArray("places")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList()).let { (it + list.map { x -> x.miejsce }).filter { s -> s.isNotBlank() }.distinct().sortedBy { s -> Text.norm(s) } }
        if (save != null) {
            o.put("syncedAt", System.currentTimeMillis())
            syncedAt = System.currentTimeMillis()
            try { file(save).writeText(o.toString()) } catch (_: Throwable) {}
            // zmiany jeszcze niewysłane muszą być widoczne także po pobraniu świeżej bazy
            Queue.all().forEach { applyLocal(it) }
        }
    }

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

    /** Zmiana lokalna (od razu widoczna), zanim serwer ją potwierdzi. */
    fun applyLocal(op: Op) {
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
class Op(val id: String, val numer: String, val set: Map<String, String>, val confirmFixed: Boolean = false, val add: Map<String, String>? = null, val at: Long = System.currentTimeMillis()) {
    fun toJson(dev: String): JSONObject = JSONObject().apply {
        put("id", id); put("numer", numer); put("dev", dev); put("at", at)
        if (add != null) put("add", JSONObject(add as Map<*, *>).put("numer", numer))
        else put("set", JSONObject().apply { set.forEach { (k, v) -> if (k == "zrealizujZM") put(k, v == "true") else put(k, v) } })
        if (confirmFixed) put("confirmFixed", true)
    }

    companion object {
        fun fromJson(o: JSONObject): Op {
            val set = HashMap<String, String>()
            o.optJSONObject("set")?.let { s -> s.keys().forEach { k -> set[k] = s.opt(k).toString() } }
            val add = o.optJSONObject("add")?.let { a -> HashMap<String, String>().also { m -> a.keys().forEach { k -> m[k] = a.opt(k).toString() } } }
            return Op(o.getString("id"), o.getString("numer"), set, o.optBoolean("confirmFixed"), add, o.optLong("at"))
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
