package com.pjjawor.fai

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.Executors

/** Ustawienia połączenia z arkuszem (tylko w telefonie — nigdy w repozytorium). */
object Prefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("fai", Context.MODE_PRIVATE)
    fun url(ctx: Context) = p(ctx).getString("url", "").orEmpty()
    fun key(ctx: Context) = p(ctx).getString("key", "").orEmpty()
    fun device(ctx: Context) = p(ctx).getString("device", Build.MODEL ?: "telefon").orEmpty()
    fun autoCheck(ctx: Context) = p(ctx).getBoolean("autoCheck", true)
    fun scale(ctx: Context) = p(ctx).getInt("scale", 100)
    fun mode(ctx: Context) = try { Mode.valueOf(p(ctx).getString("mode", Mode.CODE.name)!!) } catch (_: Throwable) { Mode.CODE }
    fun recentPlaces(ctx: Context) = p(ctx).getString("recentPlaces", "").orEmpty().split('\n').filter { it.isNotBlank() }
    fun set(ctx: Context, k: String, v: Any) {
        val e = p(ctx).edit()
        when (v) { is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); else -> e.putString(k, v.toString()) }
        e.apply()
    }
    fun rememberPlace(ctx: Context, place: String) {
        if (place.isBlank()) return
        val l = (listOf(place) + recentPlaces(ctx).filter { !it.equals(place, true) }).take(8)
        set(ctx, "recentPlaces", l.joinToString("\n"))
    }
    fun configured(ctx: Context) = url(ctx).startsWith("https://") && key(ctx).isNotBlank()
}

/**
 * Wymiana danych z arkuszem przez skrypt (Apps Script): pobranie bazy, gdy zmieniła się jej wersja,
 * i wysyłka kolejki zmian. Wszystko w tle; wynik na wątku głównym.
 */
object Sync {
    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile var busy = false
        private set
    @Volatile var lastError: String? = null
        private set
    /** Zmiany odrzucone przez arkusz (np. pozycji już nie ma) — pokazywane użytkownikowi. */
    val rejected = ArrayList<String>()
    private val listeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }
    private fun changed() = main.post { listeners.forEach { try { it() } catch (_: Throwable) {} } }

    /** Do testów: zamiast sieci (url, ciało POST albo null dla GET) → odpowiedź. */
    var transport: ((String, String?) -> String)? = null

    /** Zmiana z aplikacji: od razu w bazie lokalnej, potem do arkusza. */
    fun push(ctx: Context, numer: String, set: Map<String, String>, confirmFixed: Boolean = false) {
        val op = Op(UUID.randomUUID().toString(), numer, set, confirmFixed)
        Queue.add(op)
        Db.applyLocal(op)
        changed()
        flushAsync(ctx)
    }

    fun add(ctx: Context, numer: String, fields: Map<String, String>) {
        val op = Op(UUID.randomUUID().toString(), numer, emptyMap(), false, fields)
        Queue.add(op)
        Db.applyLocal(op)
        changed()
        flushAsync(ctx)
    }

    /** Zwrot rewersu (albo cofnięcie zwrotu): jak każda zmiana — od razu w telefonie, potem do arkusza. */
    fun returnLoan(ctx: Context, loan: Loan, undo: Boolean = false) {
        val op = Op(UUID.randomUUID().toString(), loan.numer, emptyMap(), zwrot = loan.nr, cofnij = undo)
        Queue.add(op)
        Db.applyLocal(op)
        changed()
        flushAsync(ctx)
    }

    /**
     * Nowy rewers — tylko przy połączeniu (numer nadaje arkusz). [opId] stały dla jednego formularza: ponowienie po zerwanym
     * połączeniu nie wystawi drugiego rewersu, tylko zwróci ten sam. Wynik (rewers albo błąd) na wątku głównym.
     */
    fun createLoan(ctx: Context, opId: String, req: JSONObject, done: (Loan?, String?) -> Unit) {
        val app = ctx.applicationContext
        if (!Prefs.configured(app)) { done(null, "Brak połączenia z arkuszem — ustaw adres i klucz"); return }
        busy = true; changed()
        exec.execute {
            var loan: Loan? = null
            var err: String? = null
            try {
                val op = JSONObject().put("id", opId).put("dev", Prefs.device(app)).put("rewers", req)
                val res = JSONObject(post(app, JSONObject().put("key", Prefs.key(app)).put("ops", JSONArray().put(op)).toString()))
                if (!res.optBoolean("ok")) throw IllegalStateException(res.optString("error", "błąd skryptu"))
                val r = res.optJSONArray("results")?.optJSONObject(0) ?: throw IllegalStateException("Arkusz nie odpowiedział na rewers")
                if (!r.optBoolean("ok")) throw IllegalStateException(r.optString("error", "Arkusz odrzucił rewers"))
                val o = r.optJSONObject("loan") ?: throw IllegalStateException("Rewers zapisany, ale arkusz nie zwrócił numeru — odśwież bazę")
                Db.applyServerLoan(o)
                loan = Db.loanByNr(o.optString("nr"))
                // świeża baza (rejestr, „Zmiany”) — zapisana w telefonie
                try { Db.applySnapshot(JSONObject(get(app, "snapshot")), app) } catch (_: Throwable) {}
                loan = Db.loanByNr(o.optString("nr")) ?: loan
            } catch (t: Throwable) {
                err = friendly(t).let { if (it.startsWith("Brak internetu")) "Brak internetu — rewers wystawia się tylko przy połączeniu z arkuszem" else it }
            }
            busy = false
            val l = loan; val e = err
            main.post { done(l, e) }
            changed()
        }
    }

    /**
     * Sprzęt własny: dodanie, edycja, wydanie, zwrot — od razu w telefonie, potem do arkusza (działa też bez internetu).
     * [wl] = {akcja, nr, …} jak w skrypcie (wlOp_).
     */
    fun own(ctx: Context, wl: JSONObject) {
        val op = Op(UUID.randomUUID().toString(), wl.optString("nr"), emptyMap(), wl = wl)
        Queue.add(op)
        Db.applyLocal(op)
        changed()
        flushAsync(ctx)
    }

    /** Oznaczenie sprzętu do wypożyczenia studentowi (albo usunięcie oznaczenia) — działa też bez internetu. */
    fun markUmowa(ctx: Context, numer: String, undo: Boolean = false) {
        val op = Op(UUID.randomUUID().toString(), numer, emptyMap(), cofnij = undo, oznacz = true)
        Queue.add(op)
        Db.applyLocal(op)
        changed()
        flushAsync(ctx)
    }

    /** Zwrot wypożyczenia studentowi (albo cofnięcie zwrotu) — jak zwrot rewersu. */
    fun returnUmowa(ctx: Context, u: Umowa, undo: Boolean = false) {
        val op = Op(UUID.randomUUID().toString(), u.numer, emptyMap(), zwrot = u.nr, cofnij = undo, umowa = true)
        Queue.add(op)
        Db.applyLocal(op)
        changed()
        flushAsync(ctx)
    }

    /**
     * Nowa umowa użyczenia (wypożyczenie studentowi) — tylko przy połączeniu: numer, dokument i PDF robi arkusz.
     * [opId] stały dla jednego formularza (ponowienie nie utworzy drugiej umowy). Wynik na wątku głównym.
     */
    fun createUmowa(ctx: Context, opId: String, req: JSONObject, done: (Umowa?, String?) -> Unit) {
        val app = ctx.applicationContext
        if (!Prefs.configured(app)) { done(null, "Brak połączenia z arkuszem — ustaw adres i klucz"); return }
        busy = true; changed()
        exec.execute {
            var umowa: Umowa? = null
            var err: String? = null
            try {
                val op = JSONObject().put("id", opId).put("numer", req.optString("numer")).put("dev", Prefs.device(app)).put("umowa", req)
                val res = JSONObject(post(app, JSONObject().put("key", Prefs.key(app)).put("ops", JSONArray().put(op)).toString()))
                if (!res.optBoolean("ok")) throw IllegalStateException(res.optString("error", "błąd skryptu"))
                val r = res.optJSONArray("results")?.optJSONObject(0) ?: throw IllegalStateException("Arkusz nie odpowiedział")
                if (!r.optBoolean("ok")) throw IllegalStateException(r.optString("error", "Arkusz odrzucił umowę"))
                val o = r.optJSONObject("umowa") ?: throw IllegalStateException("Arkusz nie zna jeszcze umów — potrzebna nowa wersja skryptu (6)")
                Db.applyServerUmowa(o)
                umowa = Db.umowaByNr(o.optString("nr"))
                // oznaczenie tego sprzętu czekające w telefonie jest już zbędne (umowa je zastąpiła)
                Queue.remove(Queue.all().filter { q -> q.oznacz != null && Text.code(q.numer) == Text.code(o.optString("numer")) }.map { q -> q.id }.toSet())
                // świeża baza (rejestr, „Zmiany”) — zapisana w telefonie
                try { Db.applySnapshot(JSONObject(get(app, "snapshot")), app) } catch (_: Throwable) {}
                umowa = Db.umowaByNr(o.optString("nr")) ?: umowa
            } catch (t: Throwable) {
                err = friendly(t).let { if (it.startsWith("Brak internetu")) "Brak internetu — umowę tworzy arkusz, potrzebne połączenie" else it }
            }
            busy = false
            val u = umowa; val e = err
            main.post { done(u, e) }
            changed()
        }
    }

    fun flushAsync(ctx: Context) {
        if (!Prefs.configured(ctx)) return
        val app = ctx.applicationContext
        exec.execute { try { flush(app); flushPhotos(app) } catch (_: Throwable) {}; changed() }
    }

    /**
     * Nowe zdjęcia przedmiotu (z aparatu albo galerii): kompresja w tle, kolejka w telefonie, wysyłka do arkusza.
     * [done] na wątku głównym: komunikat dla użytkownika.
     */
    fun addPhotos(ctx: Context, numer: String, uris: List<android.net.Uri>, cleanup: () -> Unit = {}, done: (String) -> Unit) {
        val app = ctx.applicationContext
        exec.execute {
            var n = 0; var total = 0L; var err: String? = null
            for (u in uris) try { total += Photos.add(app, numer, u); n++ } catch (t: Throwable) { err = t.message ?: t.javaClass.simpleName }
            try { cleanup() } catch (_: Throwable) {}
            val msg = when {
                n == 0 -> "Nie zapisano zdjęcia: ${err ?: "brak pliku"}"
                n == 1 -> "Zdjęcie zapisane (${Photos.kb(total)})"
                else -> "Zapisano $n zdjęć (razem ${Photos.kb(total)})"
            } + if (n > 0 && err != null) " — część się nie udała: $err" else ""
            main.post { done(msg) }
            changed()
            if (n > 0 && Prefs.configured(app)) { try { flushPhotos(app) } catch (_: Throwable) {}; changed() }
        }
    }

    /**
     * Wysyła zdjęcia z kolejki — po jednym na żądanie (każde ma kilkaset KB). Tylko do skryptu w wersji ≥ 4
     * (starszy nie zna zdjęć — zdjęcie czeka w telefonie). Wysłane albo odrzucone znika z telefonu.
     */
    @Synchronized fun flushPhotos(ctx: Context) {
        if (Db.script in 1..3) return
        for (p in Photos.pending(ctx)) {
            val body = JSONObject().put("key", Prefs.key(ctx)).put("ops", JSONArray().put(Photos.op(p, Prefs.device(ctx))))
            val res = JSONObject(post(ctx, body.toString()))
            if (!res.optBoolean("ok")) throw IllegalStateException(res.optString("error", "błąd skryptu"))
            val r = res.optJSONArray("results")?.optJSONObject(0) ?: throw IllegalStateException("Arkusz nie odpowiedział na zdjęcie")
            if (r.optBoolean("ok")) {
                if (r.optJSONObject("foto") == null && !r.optBoolean("dup")) return   // skrypt bez obsługi zdjęć — zostaw w kolejce
                r.optJSONArray("row")?.let { Db.applyServerRow(it) }
            } else synchronized(rejected) { rejected += p.numer + ": zdjęcie — " + r.optString("error") }
            Photos.remove(ctx, p.id)
            changed()
        }
    }

    /** Pełna synchronizacja: najpierw wysyłka, potem pobranie bazy (gdy nowsza albo [force]). */
    fun refresh(ctx: Context, force: Boolean = false, done: ((String?) -> Unit)? = null) {
        val app = ctx.applicationContext
        if (!Prefs.configured(app)) { done?.invoke("Brak połączenia z arkuszem — ustaw adres i klucz"); return }
        busy = true; changed()
        exec.execute {
            var err: String? = null
            try {
                flush(app)
                val ping = JSONObject(get(app, "ping"))
                if (!ping.optBoolean("ok")) throw IllegalStateException(ping.optString("error", "błąd skryptu"))
                // nowa wersja skryptu (np. 3: pracownicy i rewersy) → pełne pobranie, nawet gdy dane się nie zmieniły
                if (force || ping.optLong("version") != Db.version || ping.optInt("script", 0) != Db.script || Db.items.isEmpty()) {
                    val snap = JSONObject(get(app, "snapshot"))
                    if (!snap.optBoolean("ok")) throw IllegalStateException(snap.optString("error", "błąd skryptu"))
                    Db.applySnapshot(snap, app)
                }
                flushPhotos(app)
            } catch (t: Throwable) {
                err = friendly(t)
            }
            lastError = err
            busy = false
            main.post { done?.invoke(err) }
            changed()
        }
    }

    private fun friendly(t: Throwable): String = when (t) {
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException -> "Brak internetu — zmiany zapiszą się później"
        else -> t.message ?: t.javaClass.simpleName
    }

    /** Wysyła kolejkę partiami. Odrzucone zmiany usuwa z kolejki i zgłasza (arkusz ma wtedy rację). */
    @Synchronized fun flush(ctx: Context) {
        while (true) {
            // sprzęt własny czeka w telefonie, dopóki arkusz nie ma skryptu w wersji 7
            val batch = Queue.all().filter { (it.wl == null || Db.script !in 1..6) && (it.oznacz == null || Db.script !in 1..7) }.take(40)
            if (batch.isEmpty()) return
            val body = JSONObject().put("key", Prefs.key(ctx)).put("ops", JSONArray().apply { batch.forEach { put(it.toJson(Prefs.device(ctx))) } })
            val res = JSONObject(post(ctx, body.toString()))
            if (!res.optBoolean("ok")) throw IllegalStateException(res.optString("error", "błąd skryptu"))
            val done = HashSet<String>()
            var loans = false
            val results = res.optJSONArray("results") ?: JSONArray()
            for (i in 0 until results.length()) {
                val r = results.getJSONObject(i)
                val id = r.optString("id")
                done += id
                if (r.optBoolean("ok")) {
                    r.optJSONArray("row")?.let { Db.applyServerRow(it) }
                    r.optJSONObject("loan")?.let { Db.applyServerLoan(it); loans = true }
                    r.optJSONObject("umowa")?.let { Db.applyServerUmowa(it); loans = true }
                    r.optJSONObject("wl")?.let { Db.applyServerOwn(it); loans = true }
                }
                else synchronized(rejected) { rejected += (batch.firstOrNull { it.id == id }?.numer ?: "") + ": " + r.optString("error") }
            }
            if (done.isEmpty()) return
            Queue.remove(done)
            if (loans || results.length() > 0 && (0 until results.length()).any { !results.getJSONObject(it).optBoolean("ok") }) {
                // coś odrzucone → odśwież bazę z arkusza, żeby telefon nie pokazywał zmiany, której tam nie ma;
                // zwrot rewersu → zapisz w telefonie aktualny rejestr
                try { Db.applySnapshot(JSONObject(get(ctx, "snapshot")), ctx) } catch (_: Throwable) {}
            }
        }
    }

    fun test(ctx: Context, url: String, key: String): String? = try {
        val o = JSONObject(http("$url?action=ping&key=" + URLEncoder.encode(key, "UTF-8"), null))
        if (o.optBoolean("ok")) null else o.optString("error", "Skrypt odpowiedział błędem")
    } catch (t: Throwable) { friendly(t) }

    private fun get(ctx: Context, action: String) = http(Prefs.url(ctx) + "?action=$action&key=" + URLEncoder.encode(Prefs.key(ctx), "UTF-8"), null)
    private fun post(ctx: Context, body: String) = http(Prefs.url(ctx), body)

    private fun http(url: String, body: String?): String {
        transport?.let { return it(url, body) }
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 60_000
        c.instanceFollowRedirects = true   // Apps Script odpowiada przekierowaniem 302 na googleusercontent
        if (body != null) {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else (c.errorStream ?: c.inputStream)).bufferedReader().use { it.readText() }
        if (code !in 200..299) throw IllegalStateException("Serwer odpowiedział: HTTP $code")
        if (!txt.trimStart().startsWith("{")) throw IllegalStateException("Pod tym adresem nie ma skryptu FAI (wdrożenie musi mieć dostęp „Każdy”)")
        return txt
    }
}
