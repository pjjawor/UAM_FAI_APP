package com.pjjawor.fai

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AutoCompleteTextView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Ekran główny. Układ „pod kciukiem”: u góry to, co się czyta (wyniki, karta przedmiotu), na dole to, czego się dotyka —
 * 4 tryby wyszukiwania (Numer · Nazwa · Osoba · Miejsce) i szeroki pasek wyszukiwania z przyciskiem skanera.
 */
class MainActivity : Activity() {
    private lateinit var ui: Ui
    private val h = Handler(Looper.getMainLooper())

    private lateinit var titleView: TextView
    private lateinit var backBtn: View
    private lateinit var syncView: TextView
    private lateinit var scaleBtn: TextView
    private lateinit var content: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var page: LinearLayout
    private lateinit var list: ListView
    private lateinit var listHeader: LinearLayout
    private lateinit var search: EditText
    private lateinit var clearBtn: View
    private lateinit var modeRow: LinearLayout
    private lateinit var suggestRow: LinearLayout
    private lateinit var suggestScroll: HorizontalScrollView

    private var mode = Mode.CODE
    /**
     * Otwarte karty nad listą/ekranem głównym: przedmiot, profil osoby, lista rewersów, rewers. „Wstecz” wraca o jedną.
     * Każde nazwisko prowadzi do tego samego profilu, każdy numer do tej samej karty przedmiotu, każdy nr rewersu do tej samej karty rewersu.
     */
    private sealed class Scr {
        data class It(val numer: String) : Scr()
        data class Pe(val key: String) : Scr()
        data class Lo(val tab: Int) : Scr()
        data class Ln(val nr: String) : Scr()
        /** Wypożyczenia studentom (umowy użyczenia): lista z zakładką i jedna umowa. */
        data class Um(val tab: Int) : Scr()
        data class Un(val nr: String) : Scr()
        /** Sprzęt własny: lista z zakładką i karta przedmiotu. */
        data class Ow(val tab: Int) : Scr()
        data class Oi(val nr: String) : Scr()
        object Off : Scr()
    }
    private val stack = ArrayList<Scr>()
    private val ys = ArrayList<Int>()
    private var showDisposed = false
    /** Lista według statusu (z menu list) albo null. */
    private var statusList: String? = null
    private var results: List<Item> = emptyList()
    private var scale = 100
    private var suppressWatcher = false

    private val adapter = ResultAdapter()
    private val syncListener: () -> Unit = { updateSync(); if (stack.isNotEmpty()) render(keepScroll = true) else if (results.isNotEmpty() || statusList != null) rerun() else if (search.text.isEmpty()) showHome() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        Db.load(this)
        mode = Prefs.mode(this)
        scale = Prefs.scale(this)
        setContentView(build())
        applyInsets()
        selectMode(mode, focus = false)
        showHome()
        if (Prefs.configured(this)) Sync.refresh(this) { err -> if (err != null && Db.items.isEmpty()) Toaster.show(this, err) }
    }

    override fun onResume() {
        super.onResume()
        Sync.listen(syncListener)
        updateSync()
        if (Prefs.configured(this) && !Sync.busy && System.currentTimeMillis() - lastRefresh > 60_000) { lastRefresh = System.currentTimeMillis(); Sync.refresh(this) }
        if (stack.isEmpty() && results.isEmpty() && statusList == null && search.text.isEmpty()) showHome()
        Updater.resume(this)
        Updater.check(this)   // przy starcie i potem co najwyżej raz na 6 h

    }
    private var lastRefresh = System.currentTimeMillis()
    private val REQ_CAMERA = 41
    private val REQ_PICK = 42

    override fun onPause() { super.onPause(); Sync.unlisten(syncListener) }

    @Deprecated("Android 13+ też wywołuje")
    override fun onBackPressed() {
        when {
            stack.isNotEmpty() -> {
                stack.removeAt(stack.size - 1)
                val y = if (ys.isEmpty()) 0 else ys.removeAt(ys.size - 1)
                render()
                if (stack.isNotEmpty() || (results.isEmpty() && statusList == null)) scroll.post { scroll.scrollTo(0, y) }
            }
            statusList != null -> { statusList = null; showHome() }
            search.text.isNotEmpty() -> { setQuery(""); showHome() }
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // ---------- układ ----------

    private fun build(): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BG) }
        // pasek górny
        val bar = ui.hbox().apply { setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(2)); minimumHeight = ui.dp(56) }
        backBtn = iconBtn(R.drawable.ic_back, "Wstecz") { @Suppress("DEPRECATION") onBackPressed() }
        bar.addView(backBtn)
        titleView = ui.text("Inwentaryzacja", 20f, Ui.FG, true, lines = 1).apply { setPadding(ui.dp(8), 0, ui.dp(4), 0) }
        bar.addView(titleView, ui.weight())
        syncView = TextView(this).apply {
            textSize = 13f; setTextColor(Ui.DIM); gravity = Gravity.CENTER; minHeight = ui.dp(48); setPadding(ui.dp(10), 0, ui.dp(10), 0)
            compoundDrawablePadding = ui.dp(4)
            background = ui.touchBg(Color.TRANSPARENT, 12)
            contentDescription = "Synchronizuj z arkuszem"
            setOnClickListener { ui.tick(it); syncNow(force = false) }
            setOnLongClickListener { syncNow(force = true); true }
        }
        bar.addView(syncView)
        scaleBtn = TextView(this).apply {
            textSize = 13f; setTextColor(Ui.ACCENT); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            minHeight = ui.dp(48); minWidth = ui.dp(48); setPadding(ui.dp(8), 0, ui.dp(8), 0)
            background = ui.touchBg(Color.TRANSPARENT, 12); contentDescription = "Skala listy"
            setOnClickListener { ui.tick(it); pickScale() }
        }
        bar.addView(scaleBtn)
        bar.addView(iconBtn(R.drawable.ic_list, "Listy: likwidacja, zmiana miejsca") { pickList() })
        bar.addView(iconBtn(R.drawable.ic_more, "Ustawienia") { startActivity(Intent(this, SettingsActivity::class.java)) })
        root.addView(bar)

        // treść
        content = FrameLayout(this)
        scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        page = ui.vbox().apply { setPadding(ui.dp(14), ui.dp(4), ui.dp(14), ui.dp(16)) }
        scroll.addView(page)
        list = ListView(this).apply {
            divider = null; dividerHeight = 0; clipToPadding = false; setPadding(ui.dp(10), 0, ui.dp(10), ui.dp(12))
            selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            isFastScrollEnabled = true
        }
        listHeader = ui.vbox().apply { setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(6)) }
        list.addHeaderView(listHeader, null, false)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ -> adapter.getItem(pos - 1)?.let { openItem(it.numer) } }
        content.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        content.addView(list, FrameLayout.LayoutParams(-1, -1))
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))

        // dół: podpowiedzi, tryby, pasek wyszukiwania (pod kciukiem)
        val dock = ui.vbox().apply {
            setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Ui.CARD); val r = ui.dp(22).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            elevation = ui.dp(10).toFloat()
        }
        suggestRow = ui.hbox()
        suggestScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(suggestRow); visibility = View.GONE }
        dock.addView(suggestScroll, ui.lp(0))
        modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (m in Mode.values()) modeRow.addView(modeTab(m), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        dock.addView(modeRow, ui.lp(2))
        dock.addView(searchBar(), ui.lp(8))
        root.addView(dock)
        return root
    }

    private fun applyInsets() {
        val root = window.decorView
        root.setOnApplyWindowInsetsListener { v, insets -> v.onApplyWindowInsets(insets) }
    }

    private fun iconBtn(res: Int, desc: String, onClick: () -> Unit) = FrameLayout(this).apply {
        contentDescription = desc
        background = ui.touchBg(Color.TRANSPARENT, 24)
        addView(ui.icon(res, Ui.FG, 24).apply { layoutParams = FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER) })
        layoutParams = LinearLayout.LayoutParams(ui.dp(48), ui.dp(48))
        setOnClickListener { ui.tick(it); onClick() }
    }

    private val modeIcons = mapOf(Mode.CODE to R.drawable.ic_tag, Mode.NAME to R.drawable.ic_laptop, Mode.PERSON to R.drawable.ic_person, Mode.PLACE to R.drawable.ic_home)

    private fun modeTab(m: Mode) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; tag = m
        minimumHeight = ui.dp(52); setPadding(0, ui.dp(6), 0, ui.dp(4))
        contentDescription = "Szukaj: ${m.label}"
        addView(ui.icon(modeIcons[m]!!, Ui.DIM, 22))
        addView(TextView(this@MainActivity).apply { text = m.label; textSize = 12f; setTextColor(Ui.DIM); gravity = Gravity.CENTER })
        setOnClickListener { ui.tick(it); selectMode(m, focus = true) }
    }

    private fun searchBar(): View {
        val pill = ui.hbox().apply {
            background = ui.rounded(Ui.CARD2, 28)
            setPadding(ui.dp(14), 0, ui.dp(4), 0)
            minimumHeight = ui.dp(56)
        }
        pill.addView(ui.icon(R.drawable.ic_search, Ui.DIM, 22))
        search = EditText(this).apply {
            textSize = 17f; setTextColor(Ui.FG); setHintTextColor(Ui.DIM); isSingleLine = true
            background = null; setPadding(ui.dp(10), ui.dp(14), ui.dp(4), ui.dp(14))
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setOnEditorActionListener { _, id, ev ->
                if (id == EditorInfo.IME_ACTION_SEARCH || (ev != null && ev.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN)) { submit(fromScan = false); true } else false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    clearBtn.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                    if (suppressWatcher) return
                    h.removeCallbacks(live); h.postDelayed(live, 160)
                }
            })
        }
        pill.addView(search, ui.weight())
        clearBtn = iconBtn(R.drawable.ic_close, "Wyczyść") { setQuery(""); closeAll(); statusList = null; showHome() }.apply { visibility = View.GONE }
        pill.addView(clearBtn)
        // skaner: duży, okrągły, w zasięgu prawego kciuka
        val scan = FrameLayout(this).apply {
            contentDescription = "Skanuj kod kreskowy"
            background = ui.touchBg(Ui.ACCENT, 24)
            addView(ui.icon(R.drawable.ic_barcode, Ui.ON_ACCENT, 26).apply { layoutParams = FrameLayout.LayoutParams(ui.dp(26), ui.dp(26), Gravity.CENTER) })
            setOnClickListener { ui.tick(it); scan() }
        }
        pill.addView(scan, LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)).apply { leftMargin = ui.dp(2) })
        return pill
    }

    private fun selectMode(m: Mode, focus: Boolean) {
        mode = m
        Prefs.set(this, "mode", m.name)
        for (i in 0 until modeRow.childCount) {
            val tab = modeRow.getChildAt(i) as LinearLayout
            val on = tab.tag == m
            tab.background = if (on) ui.rounded(Ui.CARD2, 14) else ui.touchBg(Color.TRANSPARENT, 14)
            (tab.getChildAt(0) as android.widget.ImageView).imageTintList = android.content.res.ColorStateList.valueOf(if (on) Ui.ACCENT else Ui.DIM)
            (tab.getChildAt(1) as TextView).apply { setTextColor(if (on) Ui.ACCENT else Ui.DIM); typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
        }
        search.hint = m.hint
        updateSuggestions()
        if (search.text.isNotBlank()) { closeAll(); statusList = null; runLive() }
        if (focus) { search.requestFocus(); showKeyboard() }
    }

    // ---------- wyszukiwanie ----------

    private val live = Runnable { runLive() }

    private fun runLive() {
        updateSuggestions()
        val q = search.text.toString()
        if (q.isBlank()) { if (stack.isEmpty() && statusList == null) showHome(); return }
        closeAll(); statusList = null
        if (mode == Mode.CODE) {
            val r = Db.findCode(q)
            results = r.exact.ifEmpty { r.partial }
            showList(codeInfo = r, q = q)
        } else {
            results = Db.search(mode, q)
            showList(q = q)
        }
    }

    private fun rerun() {
        val st = statusList
        if (st != null) { results = Db.byStatus(st); showList(); return }
        runLive()
    }

    /** Enter na klawiaturze albo skan: w trybie Numer jedno trafienie = od razu karta. */
    private fun submit(fromScan: Boolean) {
        val q = search.text.toString().trim()
        if (q.isEmpty()) return
        if (mode != Mode.CODE) { runLive(); hideKeyboard(); if (results.size == 1) openItem(results[0].numer); return }
        val r = Db.findCode(q)
        hideKeyboard()
        if (r.exact.isEmpty()) Db.ownByCode(q)?.let { o -> setQuery(""); openOwn(o.nr); return }
        when {
            r.exact.size == 1 -> {
                val it = r.exact[0]
                if (fromScan && Prefs.autoCheck(this) && it["sprawdzono"] != today()) Sync.push(this, it.numer, mapOf("sprawdzono" to today()))
                openItem(it.numer)
            }
            r.exact.size > 1 -> { results = r.exact; showList(codeInfo = r, q = q) }
            r.partial.size == 1 && !fromScan -> openItem(r.partial[0].numer)
            else -> { results = r.partial; showList(codeInfo = r, q = q) }
        }
    }

    private fun setQuery(q: String) {
        suppressWatcher = true
        search.setText(q); search.setSelection(q.length)
        suppressWatcher = false
        updateSuggestions()
    }

    private fun scan() {
        val opts = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS).enableAutoZoom().build()
        try {
            GmsBarcodeScanning.getClient(this, opts).startScan()
                .addOnSuccessListener { bc ->
                    val code = (bc.rawValue ?: "").trim()
                    if (code.isEmpty()) return@addOnSuccessListener
                    if (mode != Mode.CODE) selectMode(Mode.CODE, focus = false)
                    setQuery(code)
                    submit(fromScan = true)
                }
                .addOnFailureListener { e -> Toaster.show(this, "Skaner niedostępny: ${e.message ?: "brak usług Google Play"}") }
        } catch (t: Throwable) {
            Toaster.show(this, "Skaner niedostępny — wpisz numer ręcznie")
        }
    }

    private fun updateSuggestions() {
        suggestRow.removeAllViews()
        val q = search.text.toString()
        val sug = when (mode) {
            Mode.PERSON, Mode.PLACE -> Db.suggest(mode, q).filter { !it.equals(q.trim(), true) }
            else -> emptyList()
        }
        val extra = if (mode == Mode.PLACE && q.isBlank()) Prefs.recentPlaces(this).filter { it !in sug } else emptyList()
        for (s in (extra + sug).take(10)) {
            suggestRow.addView(ui.chip(s, false) { setQuery(s); runLive(); hideKeyboard() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = ui.dp(6) })
        }
        suggestScroll.visibility = if (suggestRow.childCount > 0 && (search.hasFocus() || q.isNotBlank())) View.VISIBLE else View.GONE
    }

    // ---------- ekrany ----------

    private fun showPage(title: String, back: Boolean) {
        titleView.text = title
        backBtn.visibility = if (back) View.VISIBLE else View.GONE
        scaleBtn.visibility = View.GONE
        list.visibility = View.GONE
        scroll.visibility = View.VISIBLE
        page.removeAllViews()
    }

    private fun showHome() {
        results = emptyList()
        showPage("Inwentaryzacja", back = false)
        if (!Prefs.configured(this)) {
            val c = ui.card()
            c.addView(ui.text("Połącz z arkuszem", 18f, Ui.FG, true))
            c.addView(ui.hint("Wpisz adres skryptu arkusza i klucz (menu ⋮ → Ustawienia). Do tego czasu aplikacja działa na danych zapisanych w telefonie."))
            c.addView(ui.button("Ustawienia połączenia", primary = true) { startActivity(Intent(this, SettingsActivity::class.java)) }, ui.lp(10))
            page.addView(c, ui.lp(6))
        }
        val s = ui.card()
        s.addView(ui.text(if (Db.items.isEmpty()) "Baza jest pusta" else "Baza: " + Db.summary(Db.items.filter { it.status != Status.DISPOSED }), 16f, Ui.FG, true))
        val when_ = if (Db.syncedAt > 0) "Pobrano z arkusza: " + SimpleDateFormat("d MMM, HH:mm", Locale("pl")).format(Date(Db.syncedAt)) else "Jeszcze nie pobrano bazy z arkusza"
        s.addView(ui.hint(when_ + if (Queue.size() > 0) " · zmian do wysłania: ${Queue.size()}" else ""))
        page.addView(s, ui.lp(6))

        // Listy: na wierzchu tylko te używane na co dzień; rzadsze (zlikwidowane, spoza listy pracowników…) pod „Inne listy”
        page.addView(ui.header("Listy"))
        val grid = ui.card(6)
        val today = today()
        val checked = Db.items.count { it["sprawdzono"] == today }
        val tiles = listOfNotNull(
            Triple(Status.DISPOSE, "Do likwidacji", Db.items.count { it.status == Status.DISPOSE }),
            Triple(Status.DISPOSING, "W likwidacji (z nr wniosku)", Db.items.count { it.status == Status.DISPOSING }),
            Triple(Status.MOVE, "Do zmiany miejsca", Db.items.count { it.status == Status.MOVE }),
            if (checked > 0) Triple("@checked", "Sprawdzone dziś", checked) else null
        )
        for ((i, t) in tiles.withIndex()) {
            if (i > 0) grid.addView(ui.divider())
            grid.addView(ui.row("", t.second, null, t.third.toString(), { openStatus(t.first) }, compact = true))
        }
        // rewersy: na wierzchu, ale poza trybami wyszukiwania
        grid.addView(ui.divider())
        val st = Db.loans.groupingBy { it.state(today) }.eachCount()
        val active = Db.loans.count { !it.returned }
        val overdue = st[Loan.State.OVERDUE] ?: 0
        val loanRow = ui.row("", "Rewersy", when {
            Db.script in 1..2 && Db.loans.isEmpty() -> "wymaga nowej wersji skryptu arkusza"
            active == 0 -> null
            overdue == 0 && (st[Loan.State.SOON] ?: 0) == 0 -> null
            else -> listOfNotNull(if (overdue > 0) "po terminie: $overdue" else null, (st[Loan.State.SOON] ?: 0).let { if (it > 0) "zwrot wkrótce: $it" else null }).joinToString(" · ")
        }, active.toString(), { openStatus("@loans") }, compact = true)
        if (overdue > 0) ((loanRow.getChildAt(0) as LinearLayout).getChildAt(1) as TextView).setTextColor(Ui.RED)
        grid.addView(loanRow)
        // sprzęt własny: na wierzchu tylko, gdy coś jest wydane (inaczej w „Inne listy”)
        val ownOut = Db.own.count { it.out && !it.wycofany }
        if (ownOut > 0) {
            grid.addView(ui.divider())
            grid.addView(ui.row("", "Sprzęt własny — wydany", null, ownOut.toString(), { openStatus("@own") }, compact = true))
        }
        grid.addView(ui.divider())
        grid.addView(ui.row("", "Inne listy", null, "›", { pickList() }, compact = true).apply {
            ((getChildAt(0) as LinearLayout).getChildAt(0) as TextView).setTextColor(Ui.DIM)
        })
        page.addView(grid)

        val hist = Prefs.history(this).mapNotNull { Db.byNumer(it) }
        if (hist.isNotEmpty()) {
            page.addView(ui.header("Ostatnio oglądane"))
            val c = ui.card(6)
            for ((i, it) in hist.withIndex()) {
                if (i > 0) c.addView(ui.divider())
                c.addView(ui.row("", it.nazwa, it.numer + " · " + it.osoba, null, { openItem(it.numer) }))
            }
            page.addView(c)
        }
        page.addView(ui.hint("Skanuj kod przyciskiem po prawej albo wpisz numer PN / stary numer. Tryby nad paskiem: Numer, Nazwa, Osoba, Miejsce.").apply { setPadding(ui.dp(4), ui.dp(16), ui.dp(4), 0) })
    }

    private fun openStatus(st: String) {
        if (st == "@loans") { closeAll(); results = emptyList(); statusList = null; push(Scr.Lo(0)); return }
        if (st == "@off") { closeAll(); results = emptyList(); statusList = null; push(Scr.Off); return }
        if (st == "@umowy") { closeAll(); results = emptyList(); statusList = null; push(Scr.Um(0)); return }
        if (st == "@own") { closeAll(); results = emptyList(); statusList = null; push(Scr.Ow(if (Db.own.any { it.out && !it.wycofany }) 0 else 2)); return }
        closeAll()
        statusList = st
        results = if (st == "@checked") Db.items.filter { it["sprawdzono"] == today() } else Db.byStatus(st)
        showList()
    }

    private fun statusTitle(st: String) = when (st) { "@checked" -> "Sprawdzone dziś"; "@loans" -> "Rewersy"; "@off" -> "Spoza listy pracowników"; "@umowy" -> "Wypożyczenia studentom"; "@own" -> "Sprzęt własny"; else -> Status.label(st) }

    /** Lista wyników (albo lista statusu) — przewijana, ze skalą. */
    private fun showList(codeInfo: CodeResult? = null, q: String = "") {
        val st = statusList
        titleView.text = when {
            st != null -> statusTitle(st)
            else -> mode.label
        }
        backBtn.visibility = View.VISIBLE
        scroll.visibility = View.GONE
        list.visibility = View.VISIBLE
        scaleBtn.visibility = View.VISIBLE
        scaleBtn.text = "Aa $scale%"
        listHeader.removeAllViews()
        // ostrzeżenia: ten sam kod przy kilku pozycjach
        if (codeInfo != null && codeInfo.exact.size > 1) {
            val warn = if (codeInfo.viaOld) "ⓘ Stary numer „$q” ma ${codeInfo.exact.size} pozycji — to numer grupy (np. typu sprzętu), nie egzemplarza. Wybierz właściwą pozycję albo szukaj po numerze PN."
                       else "⚠ Ten sam numer ma ${codeInfo.exact.size} pozycje w bazie — numery PN powinny być unikalne. Sprawdź je w arkuszu."
            listHeader.addView(TextView(this).apply {
                text = warn; textSize = 14f; setTextColor(if (codeInfo.viaOld) Ui.FG else Ui.RED)
                setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10)); background = ui.rounded(if (codeInfo.viaOld) Ui.CARD2 else Color.parseColor("#FDECEA"), 12)
            }, ui.lp(4))
        }
        // tryb Osoba: karta osoby (pokój, dyżur) z wejściem do profilu, nad jej sprzętem
        if (st == null && mode == Mode.PERSON && q.isNotBlank()) {
            val keys = Db.findPersons(q)
            for (k in keys.take(3)) listHeader.addView(personCard(k), ui.lp(4))
            if (keys.size > 3) listHeader.addView(ui.hint("…i ${keys.size - 3} innych osób — wpisz więcej liter."))
        }
        if (st == null && q.isNotBlank() && (mode == Mode.CODE || mode == Mode.NAME)) ownMatches(q)
        if (results.isEmpty()) {
            listHeader.addView(ui.text(if (st != null) "Pusto" else "Nic nie znaleziono" + if (st == null && Db.findOwn(q).isNotEmpty()) " w Bazie" else "", 16f, Ui.FG, true).apply { setPadding(ui.dp(4), ui.dp(12), 0, 0) })
            if (st == null && mode == Mode.CODE && q.isNotBlank()) {
                listHeader.addView(ui.hint("Brak pozycji o numerze „$q”. Sprzęt z wykazu, którego brakuje, możesz dopisać do Bazy; drobny sprzęt spoza ewidencji — do sprzętu własnego."))
                listHeader.addView(ui.button("+ Dodaj nową pozycję do Bazy", primary = true) { addDialog(q) }, ui.lp(10))
                if (Db.ownByCode(q) == null) listHeader.addView(ui.button("+ Dodaj do sprzętu własnego") { addOwn(q) }, ui.lp(8))
            } else if (st == null) listHeader.addView(ui.hint(when (mode) {
                Mode.PERSON -> "Wpisz fragment nazwiska — podpowiedzi pojawią się nad trybami."
                Mode.PLACE -> "Miejsce to „realne miejsce” wpisane przy pozycji (np. sala 94, pokój 7.3)."
                else -> "Spróbuj krótszego fragmentu albo innego trybu."
            }))
        } else listHeader.addView(ui.hint((if (st == null && q.isNotBlank()) "„${q.trim()}” · " else "") + Db.summary(results) + if (mode == Mode.PERSON && st == null) "  (na stanie lub do przekazania)" else "").apply { setPadding(ui.dp(4), ui.dp(6), 0, ui.dp(2)) })
        adapter.notifyDataSetChanged()
        list.setSelection(0)
    }

    private fun pickScale() {
        val steps = listOf(25, 50, 75, 100, 125, 150)
        val box = ui.vbox(20)
        val label = ui.text("$scale%", 18f, Ui.FG, true).apply { gravity = Gravity.CENTER }
        box.addView(label)
        box.addView(SeekBar(this).apply {
            max = steps.size - 1; progress = steps.indexOf(scale).coerceAtLeast(3)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    scale = steps[p]; label.text = "$scale%"; scaleBtn.text = "Aa $scale%"
                    Prefs.set(this@MainActivity, "scale", scale); adapter.notifyDataSetChanged()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }, ui.lp(12))
        box.addView(ui.hint("Mniejsza skala = więcej pozycji na ekranie."))
        AlertDialog.Builder(this).setTitle("Skala listy").setView(box).setPositiveButton("Gotowe", null).show()
    }

    private fun pickList() {
        val opts = listOf(Status.DISPOSE, Status.DISPOSING, Status.MOVE, "@loans", "@own", "@umowy", "@checked", Status.DISPOSED, "@off")
        val labels = opts.map { st -> statusTitle(st) + "  (" + (when (st) { "@checked" -> Db.items.count { it["sprawdzono"] == today() }; "@loans" -> Db.loans.count { !it.returned }; "@umowy" -> Db.umowy.count { !it.returned }; "@own" -> Db.own.count { it.out && !it.wycofany }; "@off" -> Db.offList().sumOf { it.items.size }; else -> Db.items.count { it.status == st } }) + ")" }
        AlertDialog.Builder(this).setTitle("Listy").setItems(labels.toTypedArray()) { _, i -> setQuery(""); openStatus(opts[i]) }.show()
    }

    // ---------- karta przedmiotu ----------

    private fun openItem(numer: String) {
        Prefs.pushHistory(this, numer)
        hideKeyboard()
        push(Scr.It(numer))
    }

    private fun openPerson(name: String, pid: String = "") {
        if (name.isBlank() && pid.isBlank()) return
        hideKeyboard()
        push(Scr.Pe(Db.personKey(name, pid)))
    }

    private fun openLoan(nr: String) { hideKeyboard(); push(Scr.Ln(nr)) }
    private fun openUmowa(nr: String) { hideKeyboard(); push(Scr.Un(nr)) }

    private fun push(s: Scr) {
        if (stack.lastOrNull() == s) { render(); return }
        ys += if (stack.isEmpty()) 0 else scroll.scrollY
        stack += s
        if (stack.size > 40) { stack.removeAt(0); ys.removeAt(0) }
        render()
    }

    private fun closeAll() { stack.clear(); ys.clear() }

    /** Pokazuje to, co jest na wierzchu (karta albo lista/ekran główny pod spodem). */
    private fun render(keepScroll: Boolean = false) {
        when (val s = stack.lastOrNull()) {
            is Scr.It -> showItem(s.numer, keepScroll)
            is Scr.Pe -> showPerson(s.key, keepScroll)
            is Scr.Lo -> showLoans(s.tab, keepScroll)
            is Scr.Ln -> showLoan(s.nr, keepScroll)
            is Scr.Um -> showUmowy(s.tab, keepScroll)
            is Scr.Un -> showUmowa(s.nr, keepScroll)
            is Scr.Ow -> showOwnList(s.tab, keepScroll)
            is Scr.Oi -> showOwn(s.nr, keepScroll)
            is Scr.Off -> showOff(keepScroll)
            // pod spodem: lista statusu, wyniki wyszukiwania (liczone od nowa — z kartami osób w trybie „Osoba”) albo ekran główny
            null -> if (statusList != null) showList() else if (search.text.isNotBlank()) runLive() else if (results.isNotEmpty()) showList() else showHome()
        }
    }

    /** Karta, której już nie ma (np. po odświeżeniu bazy) — zamknij ją. */
    private fun gone() { if (stack.isNotEmpty()) { stack.removeAt(stack.size - 1); if (ys.isNotEmpty()) ys.removeAt(ys.size - 1) }; render() }

    private fun statusColors(st: String): Pair<Int, Int> = when (st) {
        Status.DISPOSE -> Color.parseColor("#FDECEA") to Ui.RED
        Status.DISPOSING -> Color.parseColor("#FFF1E0") to Ui.ORANGE
        Status.DISPOSED -> Color.parseColor("#E6E8EC") to Ui.DIM
        Status.MOVE -> Color.parseColor("#E3EDFB") to Ui.ACCENT
        else -> Color.parseColor("#E5F4EC") to Ui.GREEN
    }

    private fun showItem(numer: String, keepScroll: Boolean) {
        val it = Db.byNumer(numer) ?: run { gone(); return }
        val y = scroll.scrollY
        showPage("Przedmiot", back = true)
        // nagłówek: nazwa, numer, status, ⋮
        val head = ui.card(16)
        val top = ui.hbox().apply { gravity = Gravity.TOP }
        val tl = ui.vbox()
        tl.addView(ui.text(it.nazwa, 20f, Ui.FG, true))
        tl.addView(TextView(this).apply {
            text = it.numer
            textSize = 16f; setTextColor(Ui.ACCENT); typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); setPadding(0, ui.dp(4), 0, 0)
            setTextIsSelectable(true)
        })
        if (it.stary.isNotBlank()) tl.addView(ui.text("Stary numer: ${it.stary}", 14f, Ui.DIM).apply { setTextIsSelectable(true) })
        top.addView(tl, ui.weight())
        top.addView(iconBtn(R.drawable.ic_more, "Więcej: edycja danych stałych") { itemMenu(it) })
        head.addView(top)
        val (bg, fg) = statusColors(it.status)
        val badges = ui.hbox().apply { setPadding(0, ui.dp(8), 0, 0) }
        badges.addView(ui.badge(Status.label(it.status), bg, fg))
        if (it["sprawdzono"].isNotBlank()) badges.addView(ui.badge("✓ sprawdzono ${it["sprawdzono"]}", Color.parseColor("#E5F4EC"), Ui.GREEN), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ui.dp(6) })
        if (Queue.all().any { q -> Text.code(q.numer) == Text.code(it.numer) }) badges.addView(ui.badge("⏳ czeka na wysłanie", Ui.YELLOW_BG, Ui.ORANGE), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ui.dp(6) })
        head.addView(badges)
        page.addView(head, ui.lp(6))

        // dane stałe — szare, tylko do odczytu (edycja: ⋮)
        page.addView(ui.header("Dane z wykazu"))
        val fx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = ui.rounded(Ui.FIXED_BG, 16); setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8)) }
        fun fixedRow(label: String, value: String, onClick: (() -> Unit)? = null) {
            val r = ui.hbox().apply { minimumHeight = ui.dp(if (onClick != null) 44 else 36) }
            r.addView(ui.text(label, 14f, Ui.DIM), LinearLayout.LayoutParams(ui.dp(118), -2))
            if (onClick != null && value.isNotBlank()) {
                r.addView(personLinkText(value), ui.weight())
                r.background = ui.touchBg(Color.TRANSPARENT, 10); r.setOnClickListener { v -> ui.tick(v); onClick() }
            } else r.addView(ui.text(value.ifBlank { "—" }, 15f, Color.parseColor("#3A4453")).apply { setTextIsSelectable(true) }, ui.weight())
            fx.addView(r)
        }
        fixedRow("Na stanie", it.osoba) { openPerson(it.osoba) }
        fixedRow("Wartość", Text.money(it.wartosc).ifBlank { it["wartosc"] })
        fixedRow("Ilość", it["ilosc"])
        fixedRow("Data zakupu", it["data"] + age(it["data"]))
        fixedRow("Pole spisowe", it["pole"])
        if (it["serial"].isNotBlank()) fixedRow("Nr seryjny", it["serial"])
        page.addView(fx)

        // realne miejsce
        page.addView(ui.header("Realne miejsce"))
        val pc = ui.card()
        val place = ui.field("np. sala 94, pokój 7.3", it.miejsce)
        val prow = ui.hbox()
        prow.addView(place, ui.weight())
        prow.addView(ui.button("Zapisz", primary = true) {
            val v = place.text.toString().trim()
            if (v != it.miejsce) { Sync.push(this, it.numer, mapOf("miejsce" to v)); Prefs.rememberPlace(this, v); Toaster.show(this, "Zapisano miejsce") }
            hideKeyboard()
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ui.dp(8) })
        pc.addView(prow)
        val quick = (Prefs.recentPlaces(this) + Db.places).distinct().filter { p -> p != it.miejsce }.take(8)
        if (quick.isNotEmpty()) {
            val chips = ui.hbox()
            for (p in quick) chips.addView(ui.chip(p, false) { place.setText(p); place.setSelection(p.length) }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = ui.dp(6) })
            pc.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, ui.lp(8))
        }
        val checkRow = ui.hbox().apply { setPadding(0, ui.dp(6), 0, 0) }
        val checked = it["sprawdzono"] == today()
        checkRow.addView(ui.hint(if (checked) "Sprawdzono dziś (inwentaryzacja)." else "Fizycznie widzisz ten przedmiot? Zaznacz sprawdzenie.").apply { setPadding(ui.dp(2), 0, 0, 0) }, ui.weight())
        if (!checked) checkRow.addView(ui.link("✓ Sprawdzono") { Sync.push(this, it.numer, mapOf("sprawdzono" to today())) })
        pc.addView(checkRow)
        page.addView(pc)

        // status: zmiana miejsca użytkowania / likwidacja
        page.addView(ui.header("Status"))
        val sc = ui.card()
        val group = when (it.status) { Status.MOVE -> 1; Status.DISPOSE, Status.DISPOSING, Status.DISPOSED -> 2; else -> 0 }
        sc.addView(ui.segmented(listOf("W użyciu", "Zmiana miejsca", "Likwidacja"), group) { sel ->
            when (sel) {
                0 -> confirm("Przywrócić „W użyciu”?", "Usunie oznaczenie „${Status.label(it.status)}”.") { Sync.push(this, it.numer, mapOf("status" to Status.NONE)) }
                1 -> Sync.push(this, it.numer, mapOf("status" to Status.MOVE))
                2 -> if (it.status != Status.DISPOSING && it.status != Status.DISPOSED) Sync.push(this, it.numer, mapOf("status" to Status.DISPOSE)) else showItem(it.numer, true)
            }
        })
        when (group) {
            1 -> moveSection(sc, it)
            2 -> disposeSection(sc, it)
            else -> sc.addView(ui.hint("Oznacz do zmiany miejsca użytkowania (przekazanie innej osobie) albo do likwidacji. Zmiany trafiają do arkusza."))
        }
        page.addView(sc)

        loansSection(it)
        photosSection(it)

        // notatki
        page.addView(ui.header("Notatki"))
        val nc = ui.card()
        val notes = ui.field("Uwagi, stan, nr seryjny…", it["notatki"], lines = 3)
        nc.addView(notes)
        nc.addView(ui.link("Zapisz notatkę") {
            val v = notes.text.toString().trim()
            if (v != it["notatki"]) { Sync.push(this, it.numer, mapOf("notatki" to v)); Toaster.show(this, "Zapisano") }
            hideKeyboard()
        }.apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL })
        page.addView(nc)

        if (it["zmieniono"].isNotBlank()) page.addView(ui.hint("Ostatnia zmiana: ${it["zmieniono"]}" + (if (it["zrodlo"].isNotBlank()) " · ${it["zrodlo"]}" else "")).apply { setPadding(ui.dp(6), ui.dp(14), 0, 0) })
        if (keepScroll) scroll.post { scroll.scrollTo(0, y) } else scroll.post { scroll.scrollTo(0, 0) }
    }

    private fun moveSection(c: LinearLayout, it: Item) {
        c.addView(ui.text("Do kogo", 14f, Ui.DIM), ui.lp(12))
        val who = AutoCompleteTextView(this).apply {
            setText(it["doKogo"]); textSize = 16f; setTextColor(Ui.FG); setHintTextColor(Ui.DIM); hint = "Nazwisko i imię osoby przejmującej"
            isSingleLine = true; threshold = 1; background = ui.rounded(Ui.CARD, 12, Ui.LINE); minHeight = ui.dp(48)
            setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
            setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_dropdown_item_1line, Db.people))
        }
        c.addView(who, ui.lp(4))
        if (it["doKogo"].isNotBlank()) c.addView(ui.row("", "", null, null, { openPerson(it["doKogo"]) }).apply {
            removeAllViews(); addView(ui.text("Przekazywane do: ", 14f, Ui.DIM)); addView(personLinkText(it["doKogo"]), ui.weight())
            minimumHeight = ui.dp(44)
        }, ui.lp(2))
        val row = ui.hbox()
        row.addView(ui.link("Zapisz osobę") {
            val v = who.text.toString().trim()
            if (v != it["doKogo"]) Sync.push(this, it.numer, mapOf("status" to Status.MOVE, "doKogo" to v))
            hideKeyboard()
        }, ui.weight())
        if (it["doKogo"].isNotBlank()) row.addView(ui.button("Przekazano") {
            confirm("Przekazano?", "Osoba na stanie zmieni się z „${it.osoba}” na „${it["doKogo"]}”. Zrób to, gdy zmiana jest już zaksięgowana (formularz ZM podpisany).") {
                Sync.push(this, it.numer, mapOf("zrealizujZM" to "true"))
            }
        }, ui.weight(1f, 8))
        c.addView(row, ui.lp(4))
        c.addView(ui.hint("Formularz „Zmiana miejsca użytkowania” wypełnia się w arkuszu: zakładka „Zmiana miejsca” → ☐ Formularz ZM."))
    }

    private fun disposeSection(c: LinearLayout, it: Item) {
        val stage = when (it.status) { Status.DISPOSE -> 0; Status.DISPOSING -> 1; else -> 2 }
        val steps = ui.hbox().apply { setPadding(0, ui.dp(12), 0, ui.dp(4)) }
        listOf("Do likwidacji", "Wniosek AMURAP", "Zlikwidowano").forEachIndexed { i, s ->
            val done = i <= stage
            steps.addView(TextView(this).apply {
                text = (if (i < stage) "✓ " else "${i + 1}. ") + s; textSize = 13f; gravity = Gravity.CENTER; maxLines = 2
                setTextColor(if (done) Ui.ON_ACCENT else Ui.DIM); typeface = if (i == stage) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8)); background = ui.rounded(if (done) Ui.ACCENT else Ui.CARD2, 10)
            }, ui.weight(1f, if (i > 0) 4 else 0))
        }
        c.addView(steps)
        if (stage < 2) {
            c.addView(ui.text("Nr wniosku likwidacji (AMURAP)", 14f, Ui.DIM), ui.lp(10))
            val nr = ui.field("np. 00697/26/A", it["nrWniosku"])
            val row = ui.hbox()
            row.addView(nr, ui.weight())
            row.addView(ui.button("Zapisz") {
                val v = nr.text.toString().trim()
                if (v != it["nrWniosku"]) Sync.push(this, it.numer, mapOf("nrWniosku" to v))
                hideKeyboard()
            }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ui.dp(8) })
            c.addView(row, ui.lp(4))
            c.addView(ui.hint("Wpisanie numeru wniosku oznacza, że likwidacja jest w trakcie. Opinię techniczną generuje arkusz (zakładka „Opinia”)."))
            if (stage == 0 && it.osoba.isNotBlank()) c.addView(ui.link("✉ Mail z prośbą o wniosek w AMURAP") { mailDialog(it.osoba, it.numer) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
            if (stage == 1) c.addView(ui.button("Oznacz jako zlikwidowane", primary = true) {
                confirm("Zlikwidowano?", "Pozycja przejdzie do listy „Zlikwidowane” (w bazie zostaje).") { Sync.push(this, it.numer, mapOf("status" to Status.DISPOSED)) }
            }, ui.lp(10))
        } else {
            c.addView(ui.hint("Zlikwidowano" + (if (it["dataLikw"].isNotBlank()) " ${it["dataLikw"]}" else "") + (if (it["nrWniosku"].isNotBlank()) " · wniosek ${it["nrWniosku"]}" else "") + "."), ui.lp(6))
            c.addView(ui.link("Cofnij (to pomyłka)") { confirm("Cofnąć likwidację?", "Status wróci do „W likwidacji”.") { Sync.push(this, it.numer, mapOf("status" to Status.DISPOSING)) } }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        }
        if (it["opinia"].startsWith("http")) c.addView(ui.link("Otwórz opinię techniczną (PDF)") {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it["opinia"]))) } catch (_: Throwable) {}
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
    }

    private fun itemMenu(it: Item) {
        val labels = arrayOf("Edytuj dane stałe…", "Kopiuj numer", "Profil osoby na stanie", "Wystaw rewers", "Wypożycz studentowi (umowa)")
        AlertDialog.Builder(this).setItems(labels) { _, i ->
            when (i) {
                0 -> editFixed(it)
                1 -> { (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("numer", it.numer)); Toaster.show(this, "Skopiowano ${it.numer}") }
                2 -> openPerson(it.osoba)
                3 -> newLoan(it.numer, null)
                4 -> lendStudent(it)
            }
        }.show()
    }

    private val fixedLabels = linkedMapOf("nazwa" to "Nazwa", "stary" to "Stary numer", "osoba" to "Na stanie (osoba)", "wartosc" to "Wartość (zł)", "ilosc" to "Ilość", "data" to "Data zakupu (RRRR-MM-DD)", "pole" to "Pole spisowe")

    /** Edycja danych stałych (z wykazu) — tylko z potwierdzeniem, bo to dane księgowe. */
    private fun editFixed(it: Item) {
        val box = ui.vbox(18)
        box.addView(ui.hint("To dane z wykazu księgowości. Zmieniaj tylko, gdy w arkuszu jest błąd."))
        val fields = LinkedHashMap<String, EditText>()
        for ((k, label) in fixedLabels) {
            box.addView(ui.text(label, 13f, Ui.DIM), ui.lp(10))
            val f = ui.field(label, it[k])
            if (k == "wartosc" || k == "ilosc") f.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            fields[k] = f
            box.addView(f, ui.lp(2))
        }
        AlertDialog.Builder(this).setTitle("Dane stałe: ${it.numer}").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Dalej") { _, _ ->
                val changes = LinkedHashMap<String, String>()
                for ((k, f) in fields) { val v = f.text.toString().trim(); if (v != it[k]) changes[k] = v }
                if (changes.isEmpty()) return@setPositiveButton
                val summary = changes.entries.joinToString("\n") { (k, v) -> "• ${fixedLabels[k]}: „${it[k]}” → „$v”" }
                confirm("Na pewno zmienić dane stałe?", summary + "\n\nZmiana trafi do arkusza i do dziennika zmian.") {
                    Sync.push(this, it.numer, changes, confirmFixed = true)
                }
            }.setNegativeButton("Anuluj", null).show()
    }

    private fun addDialog(code: String) {
        val box = ui.vbox(18)
        val numer = ui.field("Numer (PN albo inny)", code)
        val nazwa = ui.field("Nazwa przedmiotu")
        val osoba = AutoCompleteTextView(this).apply {
            hint = "Na stanie (osoba)"; isSingleLine = true; threshold = 1; textSize = 16f; setTextColor(Ui.FG)
            setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_dropdown_item_1line, Db.people))
        }
        val miejsce = ui.field("Realne miejsce")
        listOf(numer, nazwa, osoba, miejsce).forEach { box.addView(it, ui.lp(8)) }
        box.addView(ui.hint("Nowa pozycja trafi do bazy z oznaczeniem „nowa pozycja” w dzienniku zmian."))
        AlertDialog.Builder(this).setTitle("Nowa pozycja").setView(box)
            .setPositiveButton("Dodaj") { _, _ ->
                val n = numer.text.toString().trim().ifBlank { "NOWY-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()) }
                if (Db.byNumer(n) != null) { Toaster.show(this, "Taki numer już jest w bazie"); openItem(n); return@setPositiveButton }
                Sync.add(this, n, mapOf("nazwa" to nazwa.text.toString().trim(), "osoba" to osoba.text.toString().trim(), "miejsce" to miejsce.text.toString().trim()))
                openItem(n)
            }.setNegativeButton("Anuluj", null).show()
    }

    // ---------- osoby ----------

    /** Nazwisko jako link (ten sam wygląd wszędzie): kolor akcentu i „›”. */
    private fun personLinkText(name: String) = ui.text("$name  ›", 15f, Ui.ACCENT, true, lines = 2)

    /** Kompaktowa karta osoby (nad wynikami trybu „Osoba”): nazwisko, pokój, dyżur → profil. */
    private fun personCard(key: String): View {
        val pr = Db.profile(key)
        val p = pr.person
        val c = ui.card(12).apply { background = ui.touchBg(Ui.CARD, 16, Ui.LINE); setOnClickListener { v -> ui.tick(v); push(Scr.Pe(key)) } }
        val top = ui.hbox()
        top.addView(ui.icon(R.drawable.ic_person, Ui.ACCENT, 22))
        top.addView(ui.text(pr.name, 16f, Ui.FG, true, lines = 1).apply { setPadding(ui.dp(8), 0, ui.dp(6), 0) }, ui.weight())
        top.addView(ui.text("Profil ›", 14f, Ui.ACCENT, true))
        c.addView(top)
        val parts = listOfNotNull(
            p?.get("pokoj")?.ifBlank { null }?.let { "pok. $it" },
            p?.let { listOf(it["dyzur1"], it["dyzurWydz"]).firstOrNull { d -> d.isNotBlank() } }?.let { "dyżur: $it" },
            "sprzęt: ${pr.own.count { it.status != Status.DISPOSED }}",
            pr.loans.count { !it.returned }.let { if (it > 0) "rewersy: $it" else null },
            pr.ownHeld.size.let { if (it > 0) "sprzęt własny: $it" else null },
            if (Db.offReason(p) != null) "spoza listy pracowników" else null
        )
        c.addView(ui.text(parts.joinToString("  ·  "), 13f, Ui.DIM, lines = 2).apply { setPadding(ui.dp(30), ui.dp(2), 0, 0) })
        return c
    }

    /** Wiersz przedmiotu w profilu / na liście: nazwa, numer, miejsce, dokąd przekazywany, nr wniosku; dotyk → karta przedmiotu. */
    private fun itemRow(it: Item, showOwner: Boolean = false): View {
        val sub = listOfNotNull(
            it.numer,
            if (showOwner) it.osoba.ifBlank { null } else null,
            it.miejsce.ifBlank { null }?.let { m -> "📍 $m" },
            if (it.status == Status.MOVE && it["doKogo"].isNotBlank()) "→ ${it["doKogo"]}" else null,
            if (it.status == Status.DISPOSING && it["nrWniosku"].isNotBlank()) "wniosek ${it["nrWniosku"]}" else null,
            if (it.status == Status.DISPOSED && it["dataLikw"].isNotBlank()) "zlikwidowano ${Text.date(it["dataLikw"])}" else null,
            Db.loansOf(it.numer).firstOrNull { l -> !l.returned }?.let { l -> "rewers: ${l.osoba}" },
            Db.umowyOf(it.numer).firstOrNull { u -> u.active }?.let { u -> "student: ${u.student}" },
            Db.umowaPending(it.numer)?.let { "⏳ do wypożyczenia" }
        ).joinToString("  ·  ")
        return ui.row("", it.nazwa, sub, null, { openItem(it.numer) })
    }

    private fun showPerson(key: String, keepScroll: Boolean) {
        val y = scroll.scrollY
        val pr = Db.profile(key)
        val p = pr.person
        if (p == null && pr.own.isEmpty() && pr.incoming.isEmpty() && pr.loans.isEmpty() && pr.ownHeld.isEmpty()) {
            showPage("Osoba", back = true)
            page.addView(ui.text(pr.name, 20f, Ui.FG, true), ui.lp(8))
            page.addView(ui.hint("Nie ma tej osoby w bazie Pracownicy ani sprzętu na jej nazwisko."))
            return
        }
        showPage("Osoba", back = true)
        val head = ui.card(16)
        head.addView(ui.text(listOfNotNull(p?.get("tytul")?.ifBlank { null }, pr.name).joinToString(" "), 20f, Ui.FG, true))
        val role = listOfNotNull(p?.stanowisko?.ifBlank { null }, p?.get("zaklad")?.ifBlank { null }).joinToString(" · ")
        if (role.isNotBlank()) head.addView(ui.text(role, 14f, Ui.DIM).apply { setPadding(0, ui.dp(4), 0, 0) })
        val badges = ui.hbox().apply { setPadding(0, ui.dp(8), 0, 0) }
        if (p != null && p.wykaz.isNotBlank() && !Text.norm(p.wykaz).equals(Text.norm(p.nazwa))) badges.addView(ui.badge("w wykazie: ${p.wykaz}", Ui.CARD2, Ui.FG))
        if (badges.childCount > 0) { for (i in 1 until badges.childCount) (badges.getChildAt(i).layoutParams as? LinearLayout.LayoutParams)?.leftMargin = ui.dp(6); head.addView(badges) }
        if (p == null && Db.persons.isEmpty()) head.addView(ui.hint("Dane kontaktowe pojawią się po aktualizacji skryptu arkusza (nowa wersja wdrożenia)."))
        page.addView(head, ui.lp(6))
        offWarning(pr)?.let { page.addView(it, ui.lp(6)) }

        if (p != null) {
            val rows = listOf(
                "Pokój" to p["pokoj"], "Dyżur wydziałowy" to p["dyzurWydz"], "Dyżur dla studentów" to p["dyzur1"], "Dyżur (2)" to p["dyzur2"],
                "Telefon" to p["telefon"], "Komórka" to p["komorka"], "E-mail" to p["email"], "Nr pracownika" to p["nrPrac"]
            ).filter { it.second.isNotBlank() }
            if (rows.isNotEmpty()) {
                page.addView(ui.header("Kontakt i dyżury"))
                val c = ui.card(8)
                for ((i, r) in rows.withIndex()) {
                    if (i > 0) c.addView(ui.divider())
                    val act: (() -> Unit)? = when (r.first) {
                        "Telefon", "Komórka" -> { { launch(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + r.second.replace(Regex("[^0-9+]"), "").let { n -> if (n.length == 9) "+48$n" else n }))) } }
                        "E-mail" -> { { launch(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + r.second))) } }
                        else -> null
                    }
                    c.addView(ui.row("", r.second, r.first, if (act != null) "›" else null, act).apply {
                        // etykieta nad wartością (czytelniej przy długich dyżurach)
                        val mid = getChildAt(0) as LinearLayout
                        val v = mid.getChildAt(0); val l = mid.getChildAt(1); mid.removeAllViews(); mid.addView(l); mid.addView(v)
                        (v as TextView).setTextIsSelectable(act == null)
                    })
                }
                page.addView(c)
            }
        }

        // sprzęt na stanie, pogrupowany według statusu
        val inUse = pr.own.filter { it.status != Status.DISPOSED }
        page.addView(ui.header("Sprzęt na stanie" + if (pr.own.isNotEmpty()) " · " + Db.summary(inUse) else ""))
        if (pr.own.isEmpty()) page.addView(ui.hint("Brak sprzętu na tym nazwisku w wykazie."))
        val groups = listOf(Status.MOVE, Status.DISPOSE, Status.DISPOSING, Status.NONE)
        for (g in groups) {
            val l = pr.own.filter { it.status == g }
            if (l.isEmpty()) continue
            val (bg, fg) = statusColors(g)
            val c = ui.card(6)
            c.addView(ui.hbox().apply {
                setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(2))
                addView(ui.badge(Status.label(g) + " · ${l.size}", bg, fg))
            })
            val limit = if (g == Status.NONE) 40 else 200
            for ((i, it) in l.take(limit).withIndex()) { if (i > 0) c.addView(ui.divider()); c.addView(itemRow(it)) }
            if (l.size > limit) c.addView(ui.link("Pokaż wszystkie (${l.size}) na liście ›") { closeAll(); selectMode(Mode.PERSON, focus = false); setQuery(pr.name); runLive() })
            if (g == Status.DISPOSE) c.addView(ui.link("✉ Mail z prośbą o wniosek w AMURAP") { mailDialog(l[0].osoba, null) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
            page.addView(c, ui.lp(6))
        }
        val disposed = pr.own.filter { it.status == Status.DISPOSED }
        if (disposed.isNotEmpty()) {
            val c = ui.card(6)
            c.addView(ui.link((if (showDisposed) "Ukryj" else "Pokaż") + " zlikwidowane (${disposed.size})") { showDisposed = !showDisposed; render(keepScroll = true) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
            if (showDisposed) for (it in disposed) { c.addView(ui.divider()); c.addView(itemRow(it)) }
            page.addView(c, ui.lp(6))
        }

        if (pr.incoming.isNotEmpty()) {
            page.addView(ui.header("Przekazywane do tej osoby · ${pr.incoming.size}"))
            val c = ui.card(6)
            for ((i, it) in pr.incoming.withIndex()) { if (i > 0) c.addView(ui.divider()); c.addView(itemRow(it, showOwner = true)) }
            page.addView(c)
        }

        page.addView(ui.header("Rewersy"))
        val lc = ui.card(6)
        for ((i, l) in pr.loans.withIndex()) { if (i > 0) lc.addView(ui.divider()); lc.addView(loanRow(l, showPerson = false)) }
        if (pr.loans.isEmpty()) lc.addView(ui.hint("Brak rewersów.").apply { setPadding(ui.dp(8), ui.dp(8), 0, ui.dp(4)) })
        lc.addView(ui.link("+ Wystaw rewers tej osobie") { newLoan(null, p?.nazwa ?: pr.name) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        page.addView(lc)
        ownSection(pr)
        if (keepScroll) scroll.post { scroll.scrollTo(0, y) } else scroll.post { scroll.scrollTo(0, 0) }
    }

    /** Ostrzeżenie w profilu: osoby nie ma na liście pracowników (zniknęła z listy, nieaktywna albo nazwisko niepołączone). */
    private fun offWarning(pr: Profile): View? {
        val reason = Db.offReason(pr.person) ?: return null
        val held = pr.own.count { it.status != Status.DISPOSED }
        val lent = pr.loans.count { !it.returned }
        val c = ui.card(12).apply { background = ui.rounded(Color.parseColor("#FFF4E5"), 16) }
        c.addView(ui.text("⚠ Spoza listy pracowników", 15f, Ui.ORANGE, true))
        c.addView(ui.hint(when (reason) {
            OFF_UNLINKED -> "Tego nazwiska z wykazu nie połączono z nikim z listy pracowników. Jeśli to pracownik zapisany inaczej, połącz go w arkuszu: Pracownicy → „Nazwa w wykazie środków”."
            "brak na liście" -> "Tej osoby nie ma na ostatnio importowanej liście pracowników."
            else -> "W arkuszu oznaczona jako „$reason”."
        }, Ui.FG))
        if (held + lent > 0) c.addView(ui.hint(listOfNotNull(
            if (held > 0) "Ma na stanie: ${Db.summary(pr.own.filter { it.status != Status.DISPOSED })}" else null,
            if (lent > 0) "aktywne rewersy: $lent" else null
        ).joinToString(" · ") + ". Sprawdź, czy sprzęt trzeba odebrać albo przekazać.", Ui.FG))
        return c
    }

    // ---------- spoza listy pracowników ----------

    private fun showOff(keepScroll: Boolean) {
        val y = scroll.scrollY
        showPage("Spoza listy pracowników", back = true)
        val all = Db.offList()
        if (Db.persons.isEmpty()) {
            page.addView(ui.hint("Lista pojawi się po pobraniu bazy z zakładką Pracownicy (skrypt arkusza w wersji 3 lub nowszej)."))
        } else if (all.isEmpty()) {
            page.addView(ui.text("Pusto", 16f, Ui.FG, true).apply { setPadding(ui.dp(4), ui.dp(12), 0, 0) })
            page.addView(ui.hint("Cały sprzęt i rewersy są u osób z listy pracowników."))
        } else {
            page.addView(ui.hint("Sprzęt na stanie i aktywne rewersy osób, których nie ma na liście pracowników: zniknęły z importowanej listy, są oznaczone jako nieaktywne albo ich nazwiska z wykazu nie połączono z listą („nie powiązano”). " +
                "Razem: ${all.size} os., ${Db.summary(all.flatMap { it.items })}.").apply { setPadding(ui.dp(4), 0, ui.dp(4), ui.dp(4)) })
            for (o in all) {
                val c = ui.card(6)
                c.addView(ui.row("", o.name, null, "›", { push(Scr.Pe(o.key)) }, compact = true).apply {
                    ((getChildAt(0) as LinearLayout).getChildAt(0) as TextView).apply { setTextColor(Ui.ACCENT); typeface = android.graphics.Typeface.DEFAULT_BOLD }
                    addView(ui.badge(o.reason, Color.parseColor("#FFF1E0"), Ui.ORANGE), 1)
                })
                for (it in o.items.take(10)) { c.addView(ui.divider()); c.addView(itemRow(it)) }
                if (o.items.size > 10) c.addView(ui.link("…i ${o.items.size - 10} innych — profil ›") { push(Scr.Pe(o.key)) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
                for (l in o.loans) { c.addView(ui.divider()); c.addView(loanRow(l, showPerson = false)) }
                page.addView(c, ui.lp(6))
            }
        }
        if (keepScroll) scroll.post { scroll.scrollTo(0, y) } else scroll.post { scroll.scrollTo(0, 0) }
    }

    /**
     * Generator maila „wyklikaj wniosek o likwidację w AMURAP”: sprzęt osoby oznaczony „do likwidacji”, do zaznaczenia
     * (z karty przedmiotu zaznaczony tylko on, z profilu wszystkie). Otwiera pocztę z odbiorcą z bazy Pracownicy albo kopiuje treść.
     */
    private fun mailDialog(osoba: String, only: String?) {
        val all = Db.profile(Db.personKey(osoba)).own.filter { it.status == Status.DISPOSE }
        if (all.isEmpty()) { Toaster.show(this, "Brak sprzętu „do likwidacji”"); return }
        val to = Mail.emailOf(osoba)
        val ja = Mail.signature()
        val box = ui.vbox(18)
        box.addView(ui.text("Do", 13f, Ui.DIM))
        box.addView(ui.text(if (to.isNotBlank()) to else "brak adresu w bazie Pracownicy — wpiszesz w poczcie", 15f, if (to.isNotBlank()) Ui.FG else Ui.ORANGE).apply { setTextIsSelectable(true) })
        box.addView(ui.text(Db.personFor(osoba)?.nazwa ?: osoba, 13f, Ui.DIM))
        box.addView(ui.text("Przedmioty", 13f, Ui.DIM), ui.lp(12))
        val picked = LinkedHashSet<String>(if (only != null && all.any { it.numer == only }) listOf(only) else all.map { it.numer })
        val preview = ui.text("", 13f, Color.parseColor("#3A4453")).apply {
            setTextIsSelectable(true); background = ui.rounded(Ui.FIXED_BG, 12); setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
        }
        fun draft() = Mail.likwidacja(all.filter { it.numer in picked }, to, ja, Mail.nameOf(osoba))
        fun refresh() { val d = draft(); preview.text = if (picked.isEmpty()) "Zaznacz co najmniej jeden przedmiot." else "Temat: ${d.subject}\n\n${d.body}" }
        for (it in all) box.addView(android.widget.CheckBox(this).apply {
            text = "${it.numer} — ${it.nazwa}"; textSize = 14f; setTextColor(Ui.FG); isChecked = it.numer in picked
            setOnCheckedChangeListener { _, on -> if (on) picked += it.numer else picked -= it.numer; refresh() }
        })
        box.addView(ui.text("Treść", 13f, Ui.DIM), ui.lp(12))
        box.addView(preview, ui.lp(4))
        refresh()
        val dlg = AlertDialog.Builder(this).setTitle("Mail: wniosek o likwidację").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Otwórz pocztę", null).setNeutralButton("Kopiuj", null).setNegativeButton("Anuluj", null).show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (picked.isEmpty()) return@setOnClickListener
            val d = draft()
            val i = Intent(Intent.ACTION_SENDTO, Uri.parse(Mail.mailto(d))).apply {
                if (d.to.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(d.to))
                putExtra(Intent.EXTRA_SUBJECT, d.subject); putExtra(Intent.EXTRA_TEXT, d.body)
            }
            launch(i); dlg.dismiss()
        }
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            if (picked.isEmpty()) return@setOnClickListener
            val d = draft()
            (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("mail", d.body))
            Toaster.show(this, "Skopiowano treść maila")
        }
    }

    private fun launch(i: Intent) { try { startActivity(i) } catch (_: Throwable) { Toaster.show(this, "Brak aplikacji do otwarcia") } }

    // ---------- rewersy ----------

    private fun loanColors(s: Loan.State): Pair<Int, Int> = when (s) {
        Loan.State.OVERDUE -> Color.parseColor("#FDECEA") to Ui.RED
        Loan.State.SOON -> Color.parseColor("#FFF1E0") to Ui.ORANGE
        Loan.State.RETURNED -> Color.parseColor("#E6E8EC") to Ui.DIM
        Loan.State.ACTIVE -> Color.parseColor("#E3EDFB") to Ui.ACCENT
    }

    /** Wiersz rewersu: sprzęt, osoba, termin, stan; dotyk → karta rewersu. */
    private fun loanRow(l: Loan, showPerson: Boolean = true, showItem: Boolean = true): View {
        val st = l.state(today())
        val title = if (showItem) l["nazwa"].ifBlank { l.numer } else (if (showPerson) l.osoba else l.nr)
        val sub = listOfNotNull(
            l.nr.takeIf { showItem || showPerson },
            l.osoba.takeIf { showPerson && showItem },
            if (l.returned) "zwrócono ${Text.date(l["zwrotData"])}".trimEnd() else "do ${Text.date(l.zwrotPlan)}"
        ).joinToString("  ·  ")
        val r = ui.row("", title, sub, null, { openLoan(l.nr) })
        val (bg, fg) = loanColors(st)
        r.addView(ui.badge(st.label, bg, fg))
        return r
    }

    private fun showLoans(tab: Int, keepScroll: Boolean) {
        val y = scroll.scrollY
        showPage("Rewersy", back = true)
        val today = today()
        val all = Db.loans
        val active = all.filter { !it.returned }.sortedBy { it.zwrotPlan }
        val overdue = active.filter { it.state(today) == Loan.State.OVERDUE }
        val returned = all.filter { it.returned }.sortedByDescending { it["zwrotData"].ifBlank { it.data } }
        page.addView(ui.button("+ Nowy rewers", primary = true) { newLoan(null, null) }, ui.lp(6))
        page.addView(ui.segmented(listOf("Aktywne · ${active.size}", "Po terminie · ${overdue.size}", "Zwrócone · ${returned.size}"), tab) { t ->
            stack[stack.size - 1] = Scr.Lo(t); render()
        }, ui.lp(12))
        val list = when (tab) { 1 -> overdue; 2 -> returned; else -> active }
        val c = ui.card(6)
        for ((i, l) in list.withIndex()) { if (i > 0) c.addView(ui.divider()); c.addView(loanRow(l)) }
        if (list.isEmpty()) c.addView(ui.hint(when {
            Db.script in 1..2 -> "Skrypt arkusza jest w starej wersji — w Apps Script: Wdróż → Zarządzaj wdrożeniami → ✎ → Wersja: Nowa wersja → Wdróż. Potem odśwież bazę (⟳)."
            tab == 1 -> "Nic po terminie."
            tab == 2 -> "Brak zwróconych rewersów."
            else -> "Brak wypożyczonego sprzętu. Rewers wystawisz tu albo z karty przedmiotu."
        }).apply { setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8)) })
        page.addView(c, ui.lp(8))
        page.addView(ui.hint("Rejestr jest w arkuszu (zakładka „Rewersy”), PDF-y w folderze „FAI — rewersy” na Dysku.").apply { setPadding(ui.dp(4), ui.dp(14), ui.dp(4), 0) })
        if (keepScroll) scroll.post { scroll.scrollTo(0, y) } else scroll.post { scroll.scrollTo(0, 0) }
    }

    private fun showLoan(nr: String, keepScroll: Boolean) {
        val l = Db.loanByNr(nr) ?: run { gone(); return }
        val y = scroll.scrollY
        showPage("Rewers", back = true)
        val st = l.state(today())
        val head = ui.card(16)
        head.addView(ui.text("Rewers ${l.nr}", 20f, Ui.FG, true))
        val (bg, fg) = loanColors(st)
        head.addView(ui.hbox().apply {
            setPadding(0, ui.dp(8), 0, 0)
            addView(ui.badge(st.label, bg, fg))
            if (Queue.all().any { q -> q.zwrot == l.nr }) addView(ui.badge("⏳ czeka na wysłanie", Ui.YELLOW_BG, Ui.ORANGE), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ui.dp(6) })
        })
        page.addView(head, ui.lp(6))

        val c = ui.card(8)
        fun line(label: String, value: String, onClick: (() -> Unit)? = null) {
            if (value.isBlank()) return
            if (c.childCount > 0) c.addView(ui.divider())
            c.addView(ui.row("", value, label, if (onClick != null) "›" else null, onClick).apply {
                val mid = getChildAt(0) as LinearLayout
                val v = mid.getChildAt(0) as TextView; val lb = mid.getChildAt(1); mid.removeAllViews(); mid.addView(lb); mid.addView(v)
                if (onClick != null) { v.setTextColor(Ui.ACCENT); v.typeface = Typeface.DEFAULT_BOLD } else v.setTextIsSelectable(true)
            })
        }
        val item = Db.byNumer(l.numer)
        line("Sprzęt", (item?.nazwa ?: l["nazwa"]) + "\n" + l.numer, if (item != null) ({ openItem(l.numer) }) else null)
        line("Wypożyczający", l.osoba) { openPerson(l.osoba, l.pid) }
        line("Data wystawienia", Text.date(l.data))
        line("Termin zwrotu", Text.date(l.zwrotPlan))
        if (l.returned) line("Zwrócono", Text.date(l["zwrotData"]).ifBlank { "tak" })
        line("Uzasadnienie", l["uzasad"])
        line("Nr seryjny", l["serial"])
        line("Wartość", l["wartosc"].replace(",", ".").toDoubleOrNull()?.let { Text.money(it) } ?: l["wartosc"])
        line("Uwagi", l["uwagi"])
        page.addView(c, ui.lp(8))

        if (l["pdf"].startsWith("http")) page.addView(ui.button("Otwórz PDF rewersu") { launch(Intent(Intent.ACTION_VIEW, Uri.parse(l["pdf"]))) }, ui.lp(10))
        if (!l.returned) page.addView(ui.button("Oznacz jako zwrócony", primary = true) {
            confirm("Sprzęt wrócił?", "Rewers ${l.nr} zostanie oznaczony jako zwrócony (data: dziś).") { Sync.returnLoan(this, l); Toaster.show(this, "Zapisano zwrot") }
        }, ui.lp(10))
        else page.addView(ui.link("Cofnij zwrot (to pomyłka)") { confirm("Cofnąć zwrot?", "Rewers ${l.nr} znów będzie aktywny.") { Sync.returnLoan(this, l, undo = true) } }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(6))
        if (keepScroll) scroll.post { scroll.scrollTo(0, y) } else scroll.post { scroll.scrollTo(0, 0) }
    }

    /**
     * Sekcja „Wypożyczenia” na karcie przedmiotu: rewersy (pracownicy) i umowy użyczenia (studenci), oznaczenie
     * do wypożyczenia studentowi, „Wystaw rewers” i „Wypożycz studentowi”.
     */
    private fun loansSection(it: Item) {
        val ls = Db.loansOf(it.numer)
        val us = Db.umowyOf(it.numer)
        val pend = us.firstOrNull { u -> u.pending }
        if (ls.isEmpty() && us.isEmpty() && it.status == Status.DISPOSED) return
        page.addView(ui.header("Wypożyczenia"))
        val c = ui.card(6)
        if (pend != null) pendingBox(c, it, pend)
        val rows = ls.map { l -> loanRow(l, showPerson = true, showItem = false) } + us.filter { u -> !u.pending }.map { u -> umowaRow(u, showItem = false) }
        for (v in rows) { if (c.childCount > 0) c.addView(ui.divider()); c.addView(v) }
        if (c.childCount == 0) c.addView(ui.hint("Ten sprzęt nie był wypożyczany.").apply { setPadding(ui.dp(8), ui.dp(8), 0, ui.dp(4)) })
        if (it.status != Status.DISPOSED) {
            c.addView(ui.link("+ Wystaw rewers (pracownik)") { newLoan(it.numer, null) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
            if (pend == null) c.addView(ui.link("+ Wypożycz studentowi (umowa)") { lendStudent(it) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        }
        page.addView(c)
    }

    /** Sprzęt oznaczony do wypożyczenia: dane studenta teraz w telefonie albo później w arkuszu; usunięcie oznaczenia. */
    private fun pendingBox(c: LinearLayout, it: Item, u: Umowa) {
        val box = ui.vbox().apply { setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(4)) }
        box.addView(ui.hbox().apply {
            addView(ui.badge("do wypożyczenia", Ui.YELLOW_BG, Ui.ORANGE))
            if (Queue.all().any { q -> q.oznacz != null && Text.code(q.numer) == Text.code(it.numer) }) addView(ui.badge("⏳ czeka na wysłanie", Ui.YELLOW_BG, Ui.ORANGE), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ui.dp(6) })
        })
        box.addView(ui.text("Oznaczony do wypożyczenia studentowi" + (if (u.student.isNotBlank()) " · ${u.student}" else ""), 15f, Ui.FG, true), ui.lp(8))
        box.addView(ui.hint("Uzupełnij dane studenta tutaj albo w arkuszu: zakładka „Wypożyczenia”, wiersz „DO UZUPEŁNIENIA”, potem FAI → Umowa użyczenia: utwórz."))
        box.addView(ui.button("Uzupełnij dane i utwórz umowę", primary = true) { newUmowa(it.numer) }, ui.lp(10))
        box.addView(ui.link("Usuń oznaczenie") {
            confirm("Usunąć oznaczenie?", "Wiersz „DO UZUPEŁNIENIA” zniknie z zakładki „Wypożyczenia” (razem z wpisanymi tam danymi).") { Sync.markUmowa(this, it.numer, undo = true); Toaster.show(this, "Usunięto oznaczenie") }
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        c.addView(box)
    }

    /** „Wypożycz studentowi”: dane od razu w telefonie (umowa teraz) albo tylko oznaczenie — dane i umowa w arkuszu. */
    private fun lendStudent(it: Item) {
        if (Db.script in 1..7) { newUmowa(it.numer); return }
        if (Db.umowaPending(it.numer) != null) { newUmowa(it.numer); return }
        val active = Db.umowyOf(it.numer).firstOrNull { u -> u.active }
        val opts = arrayOf("Wpiszę dane teraz (telefon) i utworzę umowę", "Tylko oznacz — dane wpiszę w arkuszu")
        AlertDialog.Builder(this).setTitle("Wypożyczenie studentowi")
            .setItems(opts) { _, i ->
                if (i == 0) newUmowa(it.numer)
                else {
                    val mark = { Sync.markUmowa(this, it.numer); Toaster.show(this, "Oznaczono — dane uzupełnisz w arkuszu (zakładka „Wypożyczenia”)") }
                    if (active != null) confirm("Sprzęt jest wypożyczony", "Ma niezwróconą umowę ${active.nr} (${active.student}). Oznaczyć mimo to?") { mark() } else mark()
                }
            }.setNegativeButton("Anuluj", null).show()
    }

    // ---------- zdjęcia przedmiotu ----------

    /** Sekcja „Zdjęcia” na karcie przedmiotu: ile jest na Dysku, co czeka w telefonie, aparat / galeria, folder na Dysku. */
    private fun photosSection(it: Item) {
        page.addView(ui.header("Zdjęcia"))
        val c = ui.card()
        val n = it["zdjeciaN"].toDoubleOrNull()?.toInt() ?: 0
        val pend = Photos.pendingFor(this, it.numer)
        val info = StringBuilder()
        info.append(if (n > 0) "Na Dysku: $n ${Db.plural(n, "zdjęcie", "zdjęcia", "zdjęć")}." else if (pend.isEmpty()) "Brak zdjęć." else "")
        if (pend.isNotEmpty()) info.append((if (info.isNotEmpty()) " " else "") + "⏳ ${pend.size} czeka na wysłanie (${Photos.kb(pend.sumOf { p -> p.size })}).")
        if (n == 0 && pend.isEmpty()) info.append(" Zdjęcie trafi na Dysk do folderu tego przedmiotu, jako mały plik WebP (ok. 100–250 KB).")
        c.addView(ui.hint(info.toString()))
        if (pend.isNotEmpty()) {
            val strip = ui.hbox()
            for (p in pend.takeLast(6)) strip.addView(android.widget.ImageView(this).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                try { setImageBitmap(android.graphics.BitmapFactory.decodeFile(p.file.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = 8 })) } catch (_: Throwable) {}
                background = ui.rounded(Ui.CARD2, 8)
            }, LinearLayout.LayoutParams(ui.dp(64), ui.dp(64)).apply { rightMargin = ui.dp(6) })
            c.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) }, ui.lp(8))
        }
        val row = ui.hbox()
        row.addView(ui.button("📷 Zrób zdjęcie", primary = true) { takePhoto(it.numer) }, ui.weight())
        row.addView(ui.button("Z galerii") { pickPhotos(it.numer) }, ui.weight(1f, 8))
        c.addView(row, ui.lp(10))
        if (it["zdjecia"].startsWith("http")) c.addView(ui.link("Otwórz folder zdjęć na Dysku") {
            launch(Intent(Intent.ACTION_VIEW, Uri.parse(it["zdjecia"])))
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        page.addView(c)
    }

    private fun takePhoto(numer: String) {
        val dir = File(cacheDir, "foto").apply { mkdirs() }
        dir.listFiles()?.forEach { f -> if (System.currentTimeMillis() - f.lastModified() > 86_400_000L) f.delete() }
        val f = File(dir, "aparat_${System.currentTimeMillis()}.jpg")
        Prefs.set(this, "fotoCam", numer + "\n" + f.absolutePath)
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.updates", f)
        val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = android.content.ClipData.newRawUri("foto", uri)
        try { startActivityForResult(i, REQ_CAMERA) } catch (_: ActivityNotFoundException) { Toaster.show(this, "Brak aplikacji aparatu") }
    }

    private fun pickPhotos(numer: String) {
        Prefs.set(this, "fotoPick", numer)
        val i = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        try { startActivityForResult(Intent.createChooser(i, "Wybierz zdjęcia przedmiotu"), REQ_PICK) } catch (_: ActivityNotFoundException) { Toaster.show(this, "Brak galerii") }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val prefs = getSharedPreferences("fai", MODE_PRIVATE)
        when (requestCode) {
            REQ_CAMERA -> {
                val (numer, path) = prefs.getString("fotoCam", "").orEmpty().split('\n').let { p -> (p.getOrNull(0).orEmpty()) to p.getOrNull(1).orEmpty() }
                val f = File(path)
                if (resultCode != RESULT_OK || numer.isBlank() || !f.exists() || f.length() == 0L) { f.delete(); return }
                savePhotos(numer, listOf(Uri.fromFile(f))) { f.delete() }
            }
            REQ_PICK -> {
                val numer = prefs.getString("fotoPick", "").orEmpty()
                if (resultCode != RESULT_OK || data == null || numer.isBlank()) return
                val uris = ArrayList<Uri>()
                data.clipData?.let { cd -> for (k in 0 until cd.itemCount) cd.getItemAt(k).uri?.let { u -> uris += u } }
                if (uris.isEmpty()) data.data?.let { u -> uris += u }
                if (uris.isNotEmpty()) savePhotos(numer, uris.take(20))
            }
        }
    }

    private fun savePhotos(numer: String, uris: List<Uri>, cleanup: () -> Unit = {}) {
        Toaster.show(this, if (uris.size == 1) "Zapisuję zdjęcie…" else "Zapisuję ${uris.size} zdjęć…")
        Sync.addPhotos(this, numer, uris, cleanup) { msg ->
            Toaster.show(this, msg + if (Prefs.configured(this)) "" else " — wyślę po ustawieniu połączenia z arkuszem")
            updateSync()
            if (stack.lastOrNull() == Scr.It(numer)) render(keepScroll = true)
        }
    }

    /**
     * Formularz nowego rewersu: sprzęt (numer / skan), wypożyczający (z listy Pracownicy), uzasadnienie, okres, mój podpis.
     * Numer, PDF i wpis w rejestrze robi arkusz — potrzebne połączenie.
     */
    private fun newLoan(numer: String?, person: String?) {
        if (Db.script in 1..2) {
            AlertDialog.Builder(this).setTitle("Potrzebna nowa wersja skryptu")
                .setMessage("Arkusz ma jeszcze starą wersję wdrożenia. W Apps Script: Wdróż → Zarządzaj wdrożeniami → ✎ (edytuj) → Wersja: Nowa wersja → Wdróż. Potem w aplikacji odśwież bazę (⟳).")
                .setPositiveButton("OK", null).show()
            return
        }
        val opId = java.util.UUID.randomUUID().toString()
        val box = ui.vbox(18)
        box.addView(ui.text("Sprzęt", 13f, Ui.DIM))
        val nr = ui.field("Numer PN, seryjny albo stary", numer.orEmpty())
        val nrRow = ui.hbox()
        nrRow.addView(nr, ui.weight())
        val itemInfo = ui.hint("")
        nrRow.addView(iconBtn(R.drawable.ic_barcode, "Skanuj kod") {
            val opts = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS).enableAutoZoom().build()
            try { GmsBarcodeScanning.getClient(this, opts).startScan().addOnSuccessListener { bc -> nr.setText((bc.rawValue ?: "").trim()) } } catch (_: Throwable) { Toaster.show(this, "Skaner niedostępny") }
        })
        box.addView(nrRow, ui.lp(2))
        box.addView(itemInfo)
        fun resolveItem(): Item? = Db.findCode(nr.text.toString()).exact.singleOrNull()
            ?: Db.items.filter { x -> x["serial"].isNotBlank() && Text.code(x["serial"]) == Text.code(nr.text.toString()) }.singleOrNull()
        fun updateInfo() {
            val q = nr.text.toString().trim()
            val it = resolveItem()
            itemInfo.text = when {
                q.isEmpty() -> "Wpisz albo zeskanuj numer."
                it == null -> if (Db.findCode(q).exact.size > 1) "⚠ Ten numer ma kilka pozycji — wpisz PN." else "✗ Nie ma takiego numeru w bazie."
                else -> "✓ ${it.nazwa} · na stanie: ${it.osoba}" + (if (it.status.isNotBlank()) " · ⚠ ${Status.label(it.status)}" else "")
            }
            itemInfo.setTextColor(if (it == null && q.isNotEmpty()) Ui.RED else Ui.DIM)
        }
        nr.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { updateInfo() }
        })
        updateInfo()

        box.addView(ui.text("Wypożyczający", 13f, Ui.DIM), ui.lp(12))
        val names = (Db.persons.filter { it.active }.map { it.nazwa } + Db.people).filter { it.isNotBlank() }.distinctBy { Db.personKey(it) }.sortedBy { Text.norm(it) }
        val who = AutoCompleteTextView(this).apply {
            setText(person.orEmpty()); hint = "Nazwisko i imię"; isSingleLine = true; threshold = 1; textSize = 16f; setTextColor(Ui.FG); setHintTextColor(Ui.DIM)
            background = ui.rounded(Ui.CARD, 12, Ui.LINE); minHeight = ui.dp(48); setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
            setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_dropdown_item_1line, names))
        }
        box.addView(who, ui.lp(2))

        box.addView(ui.text("Uzasadnienie", 13f, Ui.DIM), ui.lp(12))
        val why = ui.field("np. praca zdalna, badania terenowe", lines = 2)
        box.addView(why, ui.lp(2))

        val max = Db.rewersMax.coerceIn(1, 12)
        var months = max
        box.addView(ui.text("Okres (miesiące, maks. $max)", 13f, Ui.DIM), ui.lp(12))
        val monthsBox = ui.vbox()
        val dueInfo = ui.hint("")
        fun drawMonths() {
            monthsBox.removeAllViews()
            monthsBox.addView(ui.segmented((1..max).map { it.toString() }, months - 1) { i -> months = i + 1; drawMonths() })
            val cal = java.util.Calendar.getInstance().apply { add(java.util.Calendar.MONTH, months) }
            dueInfo.text = "Zwrot do " + SimpleDateFormat("dd.MM.yyyy", Locale.ROOT).format(cal.time)
        }
        drawMonths()
        box.addView(monthsBox, ui.lp(2))
        box.addView(dueInfo)

        val sign = android.widget.CheckBox(this).apply { text = "Wstaw mój podpis (osoba materialnie odpowiedzialna)"; textSize = 14f; setTextColor(Ui.FG) }
        box.addView(sign, ui.lp(10))
        box.addView(ui.hint("Podpisy wypożyczającego i kierownika zostają puste — do podpisu na wydruku."))

        val dlg = AlertDialog.Builder(this).setTitle("Nowy rewers").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Wystaw", null).setNegativeButton("Anuluj", null).create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val item = resolveItem()
                val name = who.text.toString().trim()
                if (item == null) { Toaster.show(this, "Wybierz sprzęt z bazy"); return@setOnClickListener }
                if (item.status == Status.DISPOSED) { Toaster.show(this, "Sprzęt jest zlikwidowany — bez rewersu"); return@setOnClickListener }
                if (name.isEmpty()) { Toaster.show(this, "Wpisz wypożyczającego"); return@setOnClickListener }
                val p = Db.personFor(name)
                val active = Db.loansOf(item.numer).firstOrNull { l -> !l.returned }
                val warn = listOfNotNull(
                    if (item.status.isNotBlank()) "status sprzętu: „${Status.label(item.status)}”" else null,
                    if (item["serial"].isBlank()) "brak numeru seryjnego (pole „numer fabryczny” będzie puste)" else null,
                    if (why.text.isBlank()) "puste uzasadnienie" else null,
                    if (active != null) "sprzęt ma niezwrócony rewers ${active.nr} (${active.osoba})" else null,
                    if (p == null) "„$name” nie ma w bazie Pracownicy — dane osoby trzeba będzie dopisać na wydruku" else null,
                    if (sign.isChecked && !Text.samePerson(item.osoba, Db.ja)) "Twój podpis, choć sprzęt jest na stanie: ${item.osoba}" else null
                )
                val req = org.json.JSONObject().put("numer", item.numer).put("uzasad", why.text.toString().trim()).put("miesiace", months)
                    .put("podpis", sign.isChecked).put("mimo", active != null)
                if (p != null) req.put("pid", p.id) else req.put("osoba", name)
                val go = {
                    val wait = AlertDialog.Builder(this).setMessage("Wystawiam rewers… (arkusz tworzy PDF, to trwa kilka sekund)").setCancelable(false).show()
                    Sync.createLoan(this, opId, req) { loan, err ->
                        try { wait.dismiss() } catch (_: Throwable) {}
                        if (loan != null) { dlg.dismiss(); Toaster.show(this, "Rewers ${loan.nr} zapisany"); openLoan(loan.nr) }
                        else AlertDialog.Builder(this).setTitle("Rewers nie został wystawiony").setMessage((err ?: "Nieznany błąd") + "\n\nFormularz zostaje — możesz spróbować ponownie (nie powstanie drugi rewers).").setPositiveButton("OK", null).show()
                    }
                }
                if (warn.isEmpty()) go()
                else AlertDialog.Builder(this).setTitle("Sprawdź przed wystawieniem").setMessage("• " + warn.joinToString("\n• ") + "\n\nWystawić mimo to?")
                    .setPositiveButton("Wystaw") { _, _ -> go() }.setNegativeButton("Wróć", null).show()
            }
        }
        dlg.show()
    }

    // ---------- wypożyczenia studentom (umowy użyczenia) ----------

    /** Wiersz umowy: sprzęt albo student, nr, termin, stan; dotyk → karta umowy. */
    private fun umowaRow(u: Umowa, showItem: Boolean = true): View {
        if (u.pending) {
            val r = ui.row("", u["nazwa"].ifBlank { u.numer }, listOfNotNull(u.numer, u.student.ifBlank { null }, "czeka na dane studenta").joinToString("  ·  "), null, { openItem(u.numer) })
            r.addView(ui.badge("do wypożyczenia", Ui.YELLOW_BG, Ui.ORANGE))
            return r
        }
        val st = u.state(today())
        val title = if (showItem) u["nazwa"].ifBlank { u.numer } else u.student
        val sub = listOfNotNull(
            u.nr,
            u.student.takeIf { showItem },
            if (u.returned) "zwrócono ${Text.date(u["zwrotData"])}".trimEnd() else "do ${Text.date(u.doDnia)}"
        ).joinToString("  ·  ")
        val r = ui.row("", title, sub, null, { openUmowa(u.nr) })
        val (bg, fg) = loanColors(st)
        r.addView(ui.badge(st.label, bg, fg))
        return r
    }

    private fun showUmowy(tab: Int, keepScroll: Boolean) {
        val y = scroll.scrollY
        showPage("Wypożyczenia studentom", back = true)
        val today = today()
        val all = Db.umowy
        val active = all.filter { !it.returned }.sortedWith(compareByDescending<Umowa> { it.pending }.thenBy { it.doDnia })
        val overdue = active.filter { it.state(today) == Loan.State.OVERDUE }
        val returned = all.filter { it.returned }.sortedByDescending { it["zwrotData"].ifBlank { it.data } }
        page.addView(ui.button("+ Nowe wypożyczenie (umowa)", primary = true) { newUmowa(null) }, ui.lp(6))
        page.addView(ui.segmented(listOf("Aktywne · ${active.size}", "Po terminie · ${overdue.size}", "Zwrócone · ${returned.size}"), tab) { t ->
            stack[stack.size - 1] = Scr.Um(t); render()
        }, ui.lp(12))
        val list = when (tab) { 1 -> overdue; 2 -> returned; else -> active }
        val c = ui.card(6)
        for ((i, u) in list.withIndex()) { if (i > 0) c.addView(ui.divider()); c.addView(umowaRow(u)) }
        if (list.isEmpty()) c.addView(ui.hint(when {
            Db.script in 1..5 -> "Skrypt arkusza jest w starszej wersji (potrzebna 6). Odśwież bazę (⟳); jeśli to nie pomoże — w Apps Script: Wdróż → Zarządzaj wdrożeniami → ✎ → Nowa wersja → Wdróż."
            tab == 1 -> "Nic po terminie."
            tab == 2 -> "Brak zwróconych."
            else -> "Brak wypożyczeń. Umowę sporządzisz tu albo z karty przedmiotu (po zeskanowaniu: „Wypożycz studentowi”)."
        }).apply { setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8)) })
        page.addView(c, ui.lp(8))
        page.addView(ui.hint("Rejestr z danymi osobowymi jest w arkuszu (zakładka „Wypożyczenia”) — PESEL i adres nie są zapisywane w telefonie. Umowy (Dokument + PDF) są na Dysku w „01 Dokumenty/Umowy użyczenia”.").apply { setPadding(ui.dp(4), ui.dp(14), ui.dp(4), 0) })
        if (keepScroll) scroll.post { scroll.scrollTo(0, y) } else scroll.post { scroll.scrollTo(0, 0) }
    }

    private fun showUmowa(nr: String, keepScroll: Boolean) {
        val u = Db.umowaByNr(nr) ?: run { gone(); return }
        val y = scroll.scrollY
        showPage("Umowa użyczenia", back = true)
        val st = u.state(today())
        val head = ui.card(16)
        head.addView(ui.text("Umowa ${u.nr}", 20f, Ui.FG, true))
        val (bg, fg) = loanColors(st)
        head.addView(ui.hbox().apply {
            setPadding(0, ui.dp(8), 0, 0)
            addView(ui.badge(st.label, bg, fg))
            if (Queue.all().any { q -> q.umowa && q.zwrot == u.nr }) addView(ui.badge("⏳ czeka na wysłanie", Ui.YELLOW_BG, Ui.ORANGE), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ui.dp(6) })
        })
        page.addView(head, ui.lp(6))

        val c = ui.card(8)
        fun line(label: String, value: String, onClick: (() -> Unit)? = null) {
            if (value.isBlank()) return
            if (c.childCount > 0) c.addView(ui.divider())
            c.addView(ui.row("", value, label, if (onClick != null) "›" else null, onClick).apply {
                val mid = getChildAt(0) as LinearLayout
                val v = mid.getChildAt(0) as TextView; val lb = mid.getChildAt(1); mid.removeAllViews(); mid.addView(lb); mid.addView(v)
                if (onClick != null) { v.setTextColor(Ui.ACCENT); v.typeface = Typeface.DEFAULT_BOLD } else v.setTextIsSelectable(true)
            })
        }
        val item = Db.byNumer(u.numer)
        line("Sprzęt", (item?.nazwa ?: u["nazwa"]) + "\n" + u.numer, if (item != null) ({ openItem(u.numer) }) else null)
        line("Student", u.student)
        line("Nr albumu", u["album"])
        line("Telefon", u["tel"], if (u["tel"].isNotBlank()) ({ launch(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + u["tel"].filter { ch -> ch.isDigit() || ch == '+' }))) }) else null)
        line("E-mail", u["email"], if (u["email"].contains("@")) ({ launch(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + u["email"].trim()))) }) else null)
        line("Okres", Text.date(u.od) + " – " + Text.date(u.doDnia))
        if (u.returned) line("Zwrócono", Text.date(u["zwrotData"]).ifBlank { "tak" })
        line("Nr seryjny", u["serial"])
        line("Wartość", u["wartosc"].replace(",", ".").toDoubleOrNull()?.let { Text.money(it) } ?: u["wartosc"])
        line("Wyposażenie", u["wyposazenie"])
        line("Uwagi", u["uwagi"])
        page.addView(c, ui.lp(8))

        if (u["pdf"].startsWith("http")) page.addView(ui.button("Otwórz umowę (PDF)") { launch(Intent(Intent.ACTION_VIEW, Uri.parse(u["pdf"]))) }, ui.lp(10))
        if (u["doc"].startsWith("http")) page.addView(ui.link("Popraw w Dokumentach Google") { launch(Intent(Intent.ACTION_VIEW, Uri.parse(u["doc"]))) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(4))
        if (!u.returned) page.addView(ui.button("Oznacz jako zwrócony", primary = true) {
            confirm("Sprzęt wrócił?", "Umowa ${u.nr} zostanie oznaczona jako zwrócona (data: dziś).") { Sync.returnUmowa(this, u); Toaster.show(this, "Zapisano zwrot") }
        }, ui.lp(10))
        else page.addView(ui.link("Cofnij zwrot (to pomyłka)") { confirm("Cofnąć zwrot?", "Umowa ${u.nr} znów będzie aktywna.") { Sync.returnUmowa(this, u, undo = true) } }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(6))
        page.addView(ui.hint("PESEL i adres studenta są tylko w arkuszu (zakładka „Wypożyczenia”).").apply { setPadding(ui.dp(4), ui.dp(14), ui.dp(4), 0) })
        if (keepScroll) scroll.post { scroll.scrollTo(0, y) } else scroll.post { scroll.scrollTo(0, 0) }
    }

    /**
     * Formularz umowy użyczenia: sprzęt (numer / skan), dane studenta, okres, wyposażenie i stan.
     * Numer umowy, dokument z szablonu, PDF i wpis w rejestrze robi arkusz — potrzebne połączenie.
     */
    private fun newUmowa(numer: String?) {
        if (Db.script in 1..5) {
            AlertDialog.Builder(this).setTitle("Potrzebna nowa wersja skryptu")
                .setMessage("Wypożyczenia studentom działają od wersji 6 skryptu arkusza. Odśwież bazę (⟳); jeśli to nie pomoże — w Apps Script: Wdróż → Zarządzaj wdrożeniami → ✎ → Nowa wersja → Wdróż.")
                .setPositiveButton("OK", null).show()
            return
        }
        val opId = java.util.UUID.randomUUID().toString()
        val box = ui.vbox(18)
        box.addView(ui.text("Sprzęt", 13f, Ui.DIM))
        val nr = ui.field("Numer PN, seryjny albo stary", numer.orEmpty())
        val nrRow = ui.hbox()
        nrRow.addView(nr, ui.weight())
        nrRow.addView(iconBtn(R.drawable.ic_barcode, "Skanuj kod") {
            val opts = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS).enableAutoZoom().build()
            try { GmsBarcodeScanning.getClient(this, opts).startScan().addOnSuccessListener { bc -> nr.setText((bc.rawValue ?: "").trim()) } } catch (_: Throwable) { Toaster.show(this, "Skaner niedostępny") }
        })
        box.addView(nrRow, ui.lp(2))
        val itemInfo = ui.hint("")
        box.addView(itemInfo)
        fun resolveItem(): Item? = Db.findCode(nr.text.toString()).exact.singleOrNull()
            ?: Db.items.filter { x -> x["serial"].isNotBlank() && Text.code(x["serial"]) == Text.code(nr.text.toString()) }.singleOrNull()
        fun updateInfo() {
            val q = nr.text.toString().trim()
            val it = resolveItem()
            val active = it?.let { x -> Db.umowyOf(x.numer).firstOrNull { u -> u.active } }
            itemInfo.text = when {
                q.isEmpty() -> "Wpisz albo zeskanuj numer."
                it == null -> if (Db.findCode(q).exact.size > 1) "⚠ Ten numer ma kilka pozycji — wpisz PN." else "✗ Nie ma takiego numeru w bazie."
                else -> "✓ ${it.nazwa}" + (if (it["serial"].isNotBlank()) " · s/n ${it["serial"]}" else " · ⚠ brak nr seryjnego") +
                    (it.wartosc?.let { w -> " · " + Text.money(w) } ?: "") + (if (it.status.isNotBlank()) " · ⚠ ${Status.label(it.status)}" else "") +
                    (if (active != null) " · ⚠ wypożyczony: ${active.student}" else "")
            }
            itemInfo.setTextColor(if (it == null && q.isNotEmpty()) Ui.RED else Ui.DIM)
        }
        nr.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { updateInfo() }
        })
        updateInfo()

        fun label(t: String) = box.addView(ui.text(t, 13f, Ui.DIM), ui.lp(12))
        label("Student")
        val who = ui.field("Imię i nazwisko").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME or InputType.TYPE_TEXT_FLAG_CAP_WORDS }
        box.addView(who, ui.lp(2))
        val pesel = ui.field("PESEL").apply { inputType = InputType.TYPE_CLASS_NUMBER }
        box.addView(pesel, ui.lp(6))
        val peselInfo = ui.hint("")
        box.addView(peselInfo)
        pesel.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val p = s.toString().trim()
                peselInfo.text = if (p.length < 11) "" else if (peselOk(p)) "✓ PESEL poprawny" else "⚠ PESEL nie przechodzi sumy kontrolnej — sprawdź"
                peselInfo.setTextColor(if (p.length >= 11 && !peselOk(p)) Ui.RED else Ui.DIM)
            }
        })
        val adres = ui.field("Adres zamieszkania (ulica, nr, kod, miasto)", lines = 2).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        box.addView(adres, ui.lp(6))
        val album = ui.field("Nr albumu (opcjonalnie)").apply { inputType = InputType.TYPE_CLASS_NUMBER }
        box.addView(album, ui.lp(6))
        val tel = ui.field("Telefon (opcjonalnie)").apply { inputType = InputType.TYPE_CLASS_PHONE }
        box.addView(tel, ui.lp(6))
        val email = ui.field("E-mail (opcjonalnie)").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS }
        box.addView(email, ui.lp(6))

        val choices = (listOf(1, 2, 3, 4, 5, 6, 9, 12) + Db.umowaMiesiace.coerceIn(1, 24)).distinct().sorted()
        var months = Db.umowaMiesiace.coerceIn(1, 24)
        label("Okres (miesiące)")
        val monthsBox = ui.vbox()
        val dueInfo = ui.hint("")
        fun drawMonths() {
            monthsBox.removeAllViews()
            monthsBox.addView(ui.segmented(choices.map { it.toString() }, choices.indexOf(months)) { i -> months = choices[i]; drawMonths() })
            val cal = java.util.Calendar.getInstance().apply { add(java.util.Calendar.MONTH, months) }
            dueInfo.text = "Od dziś do " + SimpleDateFormat("dd.MM.yyyy", Locale.ROOT).format(cal.time)
        }
        drawMonths()
        box.addView(monthsBox, ui.lp(2))
        box.addView(dueInfo)

        label("Wyposażenie (po nazwie sprzętu w § 1)")
        val wyp = ui.field("np. z oprogramowaniem i zasilaczem", Db.umowaWyposazenie)
        box.addView(wyp, ui.lp(2))
        label("Stan sprzętu (§ 2: „Przedmiot użyczenia …”)")
        val stan = ui.field("np. jest kompletny i sprawny", Db.umowaStan, lines = 2)
        box.addView(stan, ui.lp(2))
        label("Uwagi (tylko w rejestrze)")
        val uwagi = ui.field("opcjonalnie")
        box.addView(uwagi, ui.lp(2))
        // oznaczony do wypożyczenia: to, co już wpisano w arkuszu (bez PESEL i adresu — te zostają tylko w arkuszu)
        numer?.let { n -> Db.umowaPending(n) }?.let { p ->
            if (p.student.isNotBlank()) who.setText(p.student)
            if (p["album"].isNotBlank()) album.setText(p["album"])
            if (p["tel"].isNotBlank()) tel.setText(p["tel"])
            if (p["email"].isNotBlank()) email.setText(p["email"])
            if (p["wyposazenie"].isNotBlank()) wyp.setText(p["wyposazenie"])
            if (p["uwagi"].isNotBlank()) uwagi.setText(p["uwagi"])
        }
        box.addView(ui.hint("PESEL i adres trafiają tylko do arkusza i do umowy — nie zostają w telefonie. Umowę (PDF do druku) tworzy arkusz z szablonu.").apply { setPadding(0, ui.dp(10), 0, 0) })

        val dlg = AlertDialog.Builder(this).setTitle("Wypożyczenie studentowi").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Utwórz umowę", null).setNegativeButton("Anuluj", null).create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val item = resolveItem()
                val name = who.text.toString().trim().replace(Regex("\\s+"), " ")
                val p = pesel.text.toString().filterNot { ch -> ch.isWhitespace() }
                val adr = adres.text.toString().trim().replace(Regex("\\s*\\n\\s*"), ", ")
                when {
                    item == null -> { Toaster.show(this, "Wybierz sprzęt z bazy"); return@setOnClickListener }
                    item.status == Status.DISPOSED -> { Toaster.show(this, "Sprzęt jest zlikwidowany"); return@setOnClickListener }
                    name.isEmpty() -> { Toaster.show(this, "Wpisz imię i nazwisko studenta"); return@setOnClickListener }
                    p.isEmpty() -> { Toaster.show(this, "Wpisz PESEL"); return@setOnClickListener }
                    adr.isEmpty() -> { Toaster.show(this, "Wpisz adres zamieszkania"); return@setOnClickListener }
                    stan.text.isBlank() -> { Toaster.show(this, "Uzupełnij stan sprzętu"); return@setOnClickListener }
                }
                item!!
                val active = Db.umowyOf(item.numer).firstOrNull { u -> u.active }
                val warn = listOfNotNull(
                    if (!peselOk(p)) "PESEL nie przechodzi sumy kontrolnej" else null,
                    if (item.status.isNotBlank()) "status sprzętu: „${Status.label(item.status)}”" else null,
                    if (item["serial"].isBlank()) "brak numeru seryjnego w bazie (w umowie go nie będzie)" else null,
                    if (active != null) "sprzęt ma niezwróconą umowę ${active.nr} (${active.student})" else null,
                    Db.loansOf(item.numer).firstOrNull { l -> !l.returned }?.let { l -> "sprzęt ma niezwrócony rewers ${l.nr} (${l.osoba})" }
                )
                val req = org.json.JSONObject().put("numer", item.numer).put("student", name).put("pesel", p).put("adres", adr)
                    .put("album", album.text.toString().trim()).put("tel", tel.text.toString().trim()).put("email", email.text.toString().trim())
                    .put("miesiace", months).put("wyposazenie", wyp.text.toString().trim()).put("stan", stan.text.toString().trim())
                    .put("uwagi", uwagi.text.toString().trim()).put("mimo", active != null)
                val go = {
                    val wait = AlertDialog.Builder(this).setMessage("Tworzę umowę… (arkusz wypełnia szablon i robi PDF, to trwa kilka sekund)").setCancelable(false).show()
                    Sync.createUmowa(this, opId, req) { u, err ->
                        try { wait.dismiss() } catch (_: Throwable) {}
                        if (u != null) { dlg.dismiss(); Toaster.show(this, "Umowa ${u.nr} gotowa"); openUmowa(u.nr) }
                        else AlertDialog.Builder(this).setTitle("Umowa nie została utworzona").setMessage((err ?: "Nieznany błąd") + "\n\nFormularz zostaje — możesz spróbować ponownie (nie powstanie druga umowa).").setPositiveButton("OK", null).show()
                    }
                }
                if (warn.isEmpty()) go()
                else AlertDialog.Builder(this).setTitle("Sprawdź przed utworzeniem").setMessage("• " + warn.joinToString("\n• ") + "\n\nUtworzyć mimo to?")
                    .setPositiveButton("Utwórz") { _, _ -> go() }.setNegativeButton("Wróć", null).show()
            }
        }
        dlg.show()
    }

    // ---------- sprzęt własny (własna ewidencja spoza wykazu) ----------

    private fun openOwn(nr: String) { hideKeyboard(); push(Scr.Oi(nr)) }

    /** Za stary skrypt arkusza (sprzęt własny od wersji 7) — komunikat i true. */
    private fun ownNeedsScript(): Boolean {
        if (Db.script !in 1..6) return false
        AlertDialog.Builder(this).setTitle("Potrzebna nowa wersja skryptu")
            .setMessage("Sprzęt własny działa od wersji 7 skryptu arkusza. Odśwież bazę (⟳); jeśli to nie pomoże — w Apps Script: Wdróż → Zarządzaj wdrożeniami → ✎ → Nowa wersja → Wdróż.")
            .setPositiveButton("OK", null).show()
        return true
    }

    private val OWN_OUT_BG = Color.parseColor("#EDE9FE")
    private val OWN_OUT_FG = Color.parseColor("#5B21B6")

    private fun ownBadge(o: Own): View = when {
        o.wycofany -> ui.badge("wycofany", Color.parseColor("#E6E8EC"), Ui.DIM)
        o.out -> ui.badge("wydany", OWN_OUT_BG, OWN_OUT_FG)
        else -> ui.badge("na miejscu", Color.parseColor("#E5F4EC"), Ui.GREEN)
    }

    /** Wiersz przedmiotu własnego: nazwa, nr, u kogo / miejsce; dotyk → karta. */
    private fun ownRow(o: Own, showHolder: Boolean = true): LinearLayout {
        val sub = listOfNotNull(
            o.nr,
            o.kategoria.ifBlank { null },
            if (showHolder && o.out) "u: ${o.uKogo}" + (if (o.wydano.isNotBlank()) " od ${Text.date(o.wydano.take(10))}" else "") else null,
            if (!o.out && o.miejsce.isNotBlank()) "📍 ${o.miejsce}" else null
        ).joinToString("  ·  ")
        val r = ui.row("", o.nazwa.ifBlank { o.nr }, sub, null, { openOwn(o.nr) })
        r.addView(ownBadge(o))
        return r
    }

    private fun showOwnList(tab: Int, keepScroll: Boolean) {
        val y = scroll.scrollY
        showPage("Sprzęt własny", back = true)
        val all = Db.own.sortedBy { Db.ownSortKey(it.nr) }
        val out = all.filter { it.out && !it.wycofany }.sortedBy { Text.norm(it.uKogo) }
        val home = all.filter { !it.out && !it.wycofany }
        val gone = all.filter { it.wycofany }
        val bar = ui.hbox()
        bar.addView(ui.button("+ Dodaj", primary = true) { addOwn(null) }, ui.weight())
        bar.addView(ui.button("Etykiety do druku") { labelsDialog(null) }, ui.weight(left = 8))
        page.addView(bar, ui.lp(6))
        page.addView(ui.segmented(listOf("Wydane · ${out.size}", "Na miejscu · ${home.size}", "Wszystkie · ${all.size}"), tab) { t ->
            stack[stack.size - 1] = Scr.Ow(t); render()
        }, ui.lp(12))
        val c = ui.card(6)
        when (tab) {
            0 -> {
                // pogrupowane według osoby
                var prev = ""
                for ((i, o) in out.withIndex()) {
                    if (i > 0) c.addView(ui.divider())
                    if (Text.norm(o.uKogo) != prev) {
                        prev = Text.norm(o.uKogo)
                        c.addView(ui.link(o.uKogo + "  ›") { openPerson(o.uKogo, o.pid) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
                    }
                    c.addView(ownRow(o, showHolder = false))
                }
            }
            1 -> for ((i, o) in home.withIndex()) { if (i > 0) c.addView(ui.divider()); c.addView(ownRow(o)) }
            else -> for ((i, o) in (all - gone.toSet() + gone).withIndex()) { if (i > 0) c.addView(ui.divider()); c.addView(ownRow(o)) }
        }
        if (c.childCount == 0) c.addView(ui.hint(when {
            Db.script in 1..6 -> "Skrypt arkusza jest w starszej wersji (potrzebna 7). Odśwież bazę (⟳)."
            all.isEmpty() -> "Jeszcze nic tu nie ma. Dodaj pierwszy przedmiot (+ Dodaj) — numer nada się sam (${Db.nextOwnNr()}), potem wydrukuj etykietę."
            tab == 0 -> "Nic nie jest teraz wydane."
            else -> "Pusto."
        }).apply { setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8)) })
        page.addView(c, ui.lp(8))
        page.addView(ui.hint("Wydajesz najszybciej skanując etykietę przyciskiem skanera na dole ekranu. Lista jest też w arkuszu: zakładki „Sprzęt własny” i „Wydania własne” — osobno od oficjalnej Bazy.").apply { setPadding(ui.dp(4), ui.dp(14), ui.dp(4), 0) })
        if (keepScroll) scroll.post { scroll.scrollTo(0, y) } else scroll.post { scroll.scrollTo(0, 0) }
    }

    private fun showOwn(nr: String, keepScroll: Boolean) {
        val o = Db.ownByNr(nr) ?: run { gone(); return }
        val y = scroll.scrollY
        showPage("Sprzęt własny", back = true)
        val head = ui.card(16)
        val top = ui.hbox().apply { gravity = Gravity.TOP }
        val tl = ui.vbox()
        tl.addView(ui.text(o.nazwa, 20f, Ui.FG, true))
        tl.addView(TextView(this).apply {
            text = o.nr + if (o.kategoria.isNotBlank()) "  ·  ${o.kategoria}" else ""
            textSize = 16f; setTextColor(OWN_OUT_FG); typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); setPadding(0, ui.dp(4), 0, 0)
            setTextIsSelectable(true)
        })
        top.addView(tl, ui.weight())
        top.addView(iconBtn(R.drawable.ic_more, "Więcej") { ownMenu(o) })
        head.addView(top)
        val badges = ui.hbox().apply { setPadding(0, ui.dp(8), 0, 0) }
        badges.addView(ownBadge(o))
        if (Queue.all().any { q -> q.wl != null && Text.code(q.numer) == Text.code(o.nr) }) badges.addView(ui.badge("⏳ czeka na wysłanie", Ui.YELLOW_BG, Ui.ORANGE), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ui.dp(6) })
        head.addView(badges)
        page.addView(head, ui.lp(6))

        // u kogo + najważniejsze przyciski
        val act = ui.card(14)
        if (o.out) {
            act.addView(ui.text("U kogo", 13f, Ui.DIM))
            act.addView(personLinkText(o.uKogo).apply { setOnClickListener { openPerson(o.uKogo, o.pid) } })
            if (o.wydano.isNotBlank()) act.addView(ui.hint("od ${Text.date(o.wydano.take(10))}" + (Db.ownHistOf(o.nr).firstOrNull { it.open }?.get("uwagi")?.ifBlank { null }?.let { " · $it" } ?: "")))
            if (Db.offReason(o.uKogo, o.pid) != null) act.addView(ui.hint("⚠ spoza listy pracowników", Ui.ORANGE))
            act.addView(ui.button("Oddane — przyjmij zwrot", primary = true) { returnOwn(o) }, ui.lp(12))
            act.addView(ui.link("Wydaj komuś innemu") { issueOwn(o) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(4))
        } else if (o.wycofany) {
            act.addView(ui.hint("Wycofany z użycia (zepsuty, zgubiony, oddany). Przywrócisz go w menu ⋮."))
        } else {
            if (o.miejsce.isNotBlank()) act.addView(ui.text("📍 ${o.miejsce}", 15f, Ui.FG))
            act.addView(ui.button("Wydaj pracownikowi", primary = true) { issueOwn(o) }, ui.lp(if (o.miejsce.isNotBlank()) 10 else 0))
        }
        page.addView(act, ui.lp(6))

        val c = ui.card(8)
        fun line(label: String, value: String) {
            if (value.isBlank()) return
            if (c.childCount > 0) c.addView(ui.divider())
            c.addView(ui.row("", value, label, null, null).apply {
                val mid = getChildAt(0) as LinearLayout
                val v = mid.getChildAt(0) as TextView; val lb = mid.getChildAt(1); mid.removeAllViews(); mid.addView(lb); mid.addView(v)
                v.setTextIsSelectable(true)
            })
        }
        if (o.out) line("Miejsce (gdy wróci)", o.miejsce)
        line("Kod z etykiety", o.kod)
        line("Nr seryjny", o.serial)
        line("Opis", o["opis"])
        line("Notatki", o["notatki"])
        line("Dodano", Text.date(o["dodano"]))
        if (c.childCount > 0) page.addView(c, ui.lp(4))
        page.addView(ui.link("🏷 Etykieta do druku") { labelsDialog(listOf(o)) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(4))

        val hist = Db.ownHistOf(o.nr)
        page.addView(ui.header("Historia wydań" + if (hist.isNotEmpty()) " · ${hist.size}" else ""))
        val hc = ui.card(6)
        for ((i, h) in hist.withIndex()) {
            if (i > 0) hc.addView(ui.divider())
            val period = Text.date(h.data.take(10)) + " – " + if (h.open) "nadal" else Text.date(h.zwrot.take(10))
            hc.addView(ui.row("", h.osoba, listOfNotNull(period, h["uwagi"].ifBlank { null }).joinToString("  ·  "), if (h.open) "ma" else null, { openPerson(h.osoba, h.pid) }))
        }
        if (hist.isEmpty()) hc.addView(ui.hint("Jeszcze nikomu nie wydany.").apply { setPadding(ui.dp(8), ui.dp(8), 0, ui.dp(8)) })
        page.addView(hc)
        if (keepScroll) scroll.post { scroll.scrollTo(0, y) } else scroll.post { scroll.scrollTo(0, 0) }
    }

    private fun ownMenu(o: Own) {
        val labels = arrayOf("Edytuj…", "Etykieta do druku", "Kopiuj numer", if (o.wycofany) "Przywróć do użycia" else "Wycofaj (zepsuty, zgubiony…)")
        AlertDialog.Builder(this).setItems(labels) { _, i ->
            when (i) {
                0 -> editOwn(o)
                1 -> labelsDialog(listOf(o))
                2 -> { (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("numer", o.nr)); Toaster.show(this, "Skopiowano ${o.nr}") }
                3 -> if (o.wycofany) Sync.own(this, org.json.JSONObject().put("akcja", "edytuj").put("nr", o.nr).put("set", org.json.JSONObject().put("wycofany", "false")))
                     else confirm("Wycofać ${o.nr}?", "Zostanie na liście i w historii, ale nie da się go wydać." + if (o.out) "\n\nUwaga: jest wydany (${o.uKogo}) — najpierw przyjmij zwrot." else "") {
                         if (o.out) Sync.own(this, org.json.JSONObject().put("akcja", "zwrot").put("nr", o.nr))
                         Sync.own(this, org.json.JSONObject().put("akcja", "edytuj").put("nr", o.nr).put("set", org.json.JSONObject().put("wycofany", "true")))
                     }
            }
        }.show()
    }

    /** Pole z podpowiedziami pracowników (aktywni z listy + osoby z wykazu). */
    private fun personField(value: String = ""): AutoCompleteTextView {
        val names = (Db.persons.filter { it.active }.map { it.nazwa } + Db.people).filter { it.isNotBlank() }.distinctBy { Db.personKey(it) }.sortedBy { Text.norm(it) }
        return AutoCompleteTextView(this).apply {
            setText(value); hint = "Nazwisko i imię"; isSingleLine = true; threshold = 1; textSize = 16f; setTextColor(Ui.FG); setHintTextColor(Ui.DIM)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            background = ui.rounded(Ui.CARD, 12, Ui.LINE); minHeight = ui.dp(48); setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
            setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_dropdown_item_1line, names))
        }
    }

    /** Wydanie: kto bierze (+ opcjonalna uwaga). Działa bez internetu — wyśle się później. */
    private fun issueOwn(o: Own, person: String? = null) {
        if (ownNeedsScript()) return
        if (o.wycofany) { Toaster.show(this, "${o.nr} jest wycofany"); return }
        val box = ui.vbox(18)
        box.addView(ui.text(o.nazwa, 16f, Ui.FG, true))
        box.addView(ui.hint(o.nr + if (o.out) " · teraz u: ${o.uKogo}" else ""))
        box.addView(ui.text("Kto bierze", 13f, Ui.DIM), ui.lp(12))
        val who = personField(person.orEmpty())
        box.addView(who, ui.lp(2))
        box.addView(ui.text("Uwagi (opcjonalnie)", 13f, Ui.DIM), ui.lp(12))
        val note = ui.field("np. na konferencję, do piątku")
        box.addView(note, ui.lp(2))
        val dlg = AlertDialog.Builder(this).setTitle("Wydaj").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Wydaj", null).setNegativeButton("Anuluj", null).create()
        dlg.setOnShowListener {
            if (person.isNullOrBlank()) { who.requestFocus(); h.postDelayed({ (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(who, 0) }, 150) }
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = who.text.toString().trim().replace(Regex("\\s+"), " ")
                if (name.isEmpty()) { Toaster.show(this, "Wpisz, kto bierze"); return@setOnClickListener }
                val p = Db.personFor(name)
                val go = {
                    val w = org.json.JSONObject().put("akcja", "wydaj").put("nr", o.nr).put("uwagi", note.text.toString().trim())
                    if (p != null) w.put("pid", p.id).put("osoba", p.nazwa) else w.put("osoba", name)
                    Sync.own(this, w)
                    dlg.dismiss(); hideKeyboard()
                    Toaster.show(this, "Wydano: ${p?.nazwa ?: name}")
                    render(keepScroll = true)
                }
                if (p == null && Db.persons.isNotEmpty()) AlertDialog.Builder(this).setTitle("Spoza listy pracowników")
                    .setMessage("„$name” nie ma w bazie Pracownicy. Wydać mimo to?").setPositiveButton("Wydaj") { _, _ -> go() }.setNegativeButton("Wróć", null).show()
                else go()
            }
        }
        dlg.show()
    }

    private fun returnOwn(o: Own) {
        if (ownNeedsScript()) return
        val box = ui.vbox(18)
        box.addView(ui.hint("${o.nazwa} (${o.nr}) wraca od: ${o.uKogo}", Ui.FG, 15f))
        box.addView(ui.text("Gdzie odkładasz (opcjonalnie)", 13f, Ui.DIM), ui.lp(12))
        val place = ui.field("np. szafa w pok. 7.3", o.miejsce)
        box.addView(place, ui.lp(2))
        AlertDialog.Builder(this).setTitle("Przyjmij zwrot").setView(box)
            .setPositiveButton("Oddane") { _, _ ->
                Sync.own(this, org.json.JSONObject().put("akcja", "zwrot").put("nr", o.nr).put("miejsce", place.text.toString().trim()))
                Toaster.show(this, "Zwrot zapisany")
                render(keepScroll = true)
            }.setNegativeButton("Anuluj", null).show()
    }

    /** Pola przedmiotu (dodawanie i edycja). */
    private class OwnForm(val box: LinearLayout, val nr: EditText?, val nazwa: EditText, val kategoria: AutoCompleteTextView, val kod: EditText, val serial: EditText, val miejsce: EditText, val opis: EditText, val notatki: EditText?)

    private fun ownForm(o: Own?, code: String?): OwnForm {
        val box = ui.vbox(18)
        fun label(t: String) = box.addView(ui.text(t, 13f, Ui.DIM), ui.lp(10))
        var nr: EditText? = null
        if (o == null) {
            label("Numer (nadaje się sam — możesz wpisać własny)")
            val f = ui.field("Numer", code?.trim()?.ifBlank { null } ?: Db.nextOwnNr())
            nr = f
            val row = ui.hbox()
            row.addView(f, ui.weight())
            row.addView(iconBtn(R.drawable.ic_barcode, "Skanuj etykietę") { scanInto(f) })
            box.addView(row, ui.lp(2))
            box.addView(ui.hint("Masz już etykietę z innym kodem? Zeskanuj ją tutaj — ten kod będzie numerem."))
        }
        label("Nazwa ●")
        val nazwa = ui.field("np. Przejściówka USB-C → HDMI", o?.nazwa.orEmpty()).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        box.addView(nazwa, ui.lp(2))
        label("Kategoria")
        val cats = Db.own.map { it.kategoria }.filter { it.isNotBlank() }.distinctBy { Text.norm(it) }.sortedBy { Text.norm(it) }
        val kategoria = AutoCompleteTextView(this).apply {
            setText(o?.kategoria.orEmpty()); hint = "np. Przejściówki, Kable, Laptopy"; isSingleLine = true; threshold = 1; textSize = 16f; setTextColor(Ui.FG); setHintTextColor(Ui.DIM)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = ui.rounded(Ui.CARD, 12, Ui.LINE); minHeight = ui.dp(48); setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
            setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_dropdown_item_1line, cats))
        }
        box.addView(kategoria, ui.lp(2))
        if (cats.isNotEmpty() && o == null) {
            val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (cName in cats.take(8)) chips.addView(ui.chip(cName, false, check = false) { kategoria.setText(cName); kategoria.dismissDropDown() }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = ui.dp(6) })
            box.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, ui.lp(6))
        }
        val kod = ui.field("Kod z innej etykiety (opcjonalnie)", o?.kod.orEmpty())
        if (o != null) {
            label("Kod z etykiety (gdy inny niż numer)")
            val row = ui.hbox(); row.addView(kod, ui.weight()); row.addView(iconBtn(R.drawable.ic_barcode, "Skanuj etykietę") { scanInto(kod) })
            box.addView(row, ui.lp(2))
        }
        label("Nr seryjny")
        val serial = ui.field("opcjonalnie", o?.serial.orEmpty())
        val srow = ui.hbox(); srow.addView(serial, ui.weight()); srow.addView(iconBtn(R.drawable.ic_barcode, "Skanuj nr seryjny") { scanInto(serial) })
        box.addView(srow, ui.lp(2))
        label("Miejsce (gdzie leży, gdy nie wydany)")
        val miejsce = ui.field("np. szafa w pok. 7.3", o?.miejsce.orEmpty())
        box.addView(miejsce, ui.lp(2))
        label("Opis")
        val opis = ui.field("opcjonalnie", o?.get("opis").orEmpty(), lines = 2)
        box.addView(opis, ui.lp(2))
        var notatki: EditText? = null
        if (o != null) { label("Notatki"); notatki = ui.field("opcjonalnie", o["notatki"], lines = 2); box.addView(notatki, ui.lp(2)) }
        return OwnForm(box, nr, nazwa, kategoria, kod, serial, miejsce, opis, notatki)
    }

    private fun scanInto(f: EditText) {
        val opts = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS).enableAutoZoom().build()
        try { GmsBarcodeScanning.getClient(this, opts).startScan().addOnSuccessListener { bc -> f.setText((bc.rawValue ?: "").trim()) } } catch (_: Throwable) { Toaster.show(this, "Skaner niedostępny") }
    }

    private fun addOwn(code: String?) {
        if (ownNeedsScript()) return
        val form = ownForm(null, code)
        val dlg = AlertDialog.Builder(this).setTitle("Nowy sprzęt własny").setView(ScrollView(this).apply { addView(form.box) })
            .setPositiveButton("Dodaj", null).setNegativeButton("Anuluj", null).create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val nr = form.nr!!.text.toString().trim().replace(Regex("\\s+"), " ")
                val nazwa = form.nazwa.text.toString().trim()
                when {
                    nr.isEmpty() -> { Toaster.show(this, "Wpisz numer"); return@setOnClickListener }
                    nazwa.isEmpty() -> { Toaster.show(this, "Wpisz nazwę"); return@setOnClickListener }
                    Db.ownTaken(nr) -> { Toaster.show(this, "Numer $nr jest już zajęty"); return@setOnClickListener }
                    Db.findCode(nr).exact.isNotEmpty() -> { Toaster.show(this, "$nr to numer z oficjalnej Bazy — wybierz inny"); return@setOnClickListener }
                }
                Sync.own(this, org.json.JSONObject().put("akcja", "dodaj").put("nr", nr).put("nazwa", nazwa)
                    .put("kategoria", form.kategoria.text.toString().trim()).put("serial", form.serial.text.toString().trim())
                    .put("miejsce", form.miejsce.text.toString().trim()).put("opis", form.opis.text.toString().trim()))
                dlg.dismiss(); hideKeyboard()
                Toaster.show(this, "Dodano $nr")
                setQuery("")
                openOwn(nr)
            }
        }
        dlg.show()
    }

    private fun editOwn(o: Own) {
        if (ownNeedsScript()) return
        val form = ownForm(o, null)
        val dlg = AlertDialog.Builder(this).setTitle("Edytuj ${o.nr}").setView(ScrollView(this).apply { addView(form.box) })
            .setPositiveButton("Zapisz", null).setNegativeButton("Anuluj", null).create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val vals = mapOf("nazwa" to form.nazwa, "kategoria" to form.kategoria, "kod" to form.kod, "serial" to form.serial, "miejsce" to form.miejsce, "opis" to form.opis, "notatki" to form.notatki!!)
                    .mapValues { it.value.text.toString().trim() }
                if (vals["nazwa"].isNullOrEmpty()) { Toaster.show(this, "Nazwa nie może być pusta"); return@setOnClickListener }
                val kod = vals["kod"].orEmpty()
                if (kod.isNotEmpty() && Text.code(kod) != Text.code(o.nr) && Db.ownTaken(kod, except = o)) { Toaster.show(this, "Kod $kod ma już inny przedmiot"); return@setOnClickListener }
                val set = org.json.JSONObject()
                vals.forEach { (k, v) -> if (v != o[k]) set.put(k, v) }
                if (set.length() > 0) Sync.own(this, org.json.JSONObject().put("akcja", "edytuj").put("nr", o.nr).put("set", set))
                dlg.dismiss(); hideKeyboard()
                render(keepScroll = true)
            }
        }
        dlg.show()
    }

    /** Wybór przedmiotów i rodzaju kodu → PDF A4 (naklejki 3 × 8, 70 × 37 mm) → podgląd / druk / udostępnienie. */
    private fun labelsDialog(only: List<Own>?) {
        val items = only ?: Db.own.filter { !it.wycofany }.sortedBy { Db.ownSortKey(it.nr) }
        if (items.isEmpty()) { Toaster.show(this, "Nie ma czego drukować — dodaj sprzęt"); return }
        val picked = LinkedHashSet(items.map { it.nr })
        var kind = Labels.Kind.QR
        val box = ui.vbox(18)
        val kindBox = ui.vbox()
        fun drawKind() { kindBox.removeAllViews(); kindBox.addView(ui.segmented(Labels.Kind.values().map { it.label }, kind.ordinal) { i -> kind = Labels.Kind.values()[i]; drawKind() }) }
        drawKind()
        box.addView(kindBox)
        box.addView(ui.text("Pomiń naklejki już zużyte na arkuszu", 13f, Ui.DIM), ui.lp(12))
        val skip = ui.field("0", "0").apply { inputType = InputType.TYPE_CLASS_NUMBER }
        box.addView(skip, ui.lp(2))
        val info = ui.hint("")
        if (only == null) {
            box.addView(ui.text("Przedmioty", 13f, Ui.DIM), ui.lp(12))
            val checks = ui.vbox()
            for (o in items) checks.addView(android.widget.CheckBox(this).apply {
                text = "${o.nr} — ${o.nazwa}"; isChecked = true; textSize = 14f; setTextColor(Ui.FG)
                setOnCheckedChangeListener { _, on -> if (on) picked += o.nr else picked -= o.nr; info.text = "Zaznaczono: ${picked.size}" }
            })
            box.addView(ui.hbox().apply {
                addView(ui.link("Wszystkie") { for (i in 0 until checks.childCount) (checks.getChildAt(i) as android.widget.CheckBox).isChecked = true })
                addView(ui.link("Żadne") { for (i in 0 until checks.childCount) (checks.getChildAt(i) as android.widget.CheckBox).isChecked = false }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ui.dp(16) })
            })
            box.addView(checks)
            info.text = "Zaznaczono: ${picked.size}"
            box.addView(info)
        }
        box.addView(ui.hint("Arkusz A4 z naklejkami 3 × 8 (70 × 37 mm). PDF otworzy się w przeglądarce PDF — stamtąd wydrukujesz albo wyślesz na komputer. Drukuj w skali 100% (bez dopasowania).").apply { setPadding(0, ui.dp(10), 0, 0) })
        AlertDialog.Builder(this).setTitle("Etykiety do druku").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Utwórz PDF") { _, _ ->
                val sel = items.filter { it.nr in picked }
                if (sel.isEmpty()) { Toaster.show(this, "Nic nie zaznaczono"); return@setPositiveButton }
                try {
                    val f = Labels.pdf(this, sel, kind, skip.text.toString().toIntOrNull() ?: 0)
                    val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.updates", f)
                    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    try { startActivity(view) } catch (_: ActivityNotFoundException) { launch(Intent.createChooser(send, "Etykiety (PDF)")) }
                } catch (t: Throwable) { Toaster.show(this, "Nie udało się utworzyć PDF: ${t.message ?: t.javaClass.simpleName}") }
            }.setNegativeButton("Anuluj", null).show()
    }

    /** Z profilu osoby: skan etykiety → wydanie tej osobie. */
    private fun scanIssueTo(name: String) {
        if (ownNeedsScript()) return
        val opts = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS).enableAutoZoom().build()
        try {
            GmsBarcodeScanning.getClient(this, opts).startScan().addOnSuccessListener { bc ->
                val code = (bc.rawValue ?: "").trim()
                val o = Db.ownByCode(code)
                if (o == null) { Toaster.show(this, "„$code” nie jest w sprzęcie własnym"); return@addOnSuccessListener }
                issueOwn(o, name)
            }
        } catch (_: Throwable) { Toaster.show(this, "Skaner niedostępny") }
    }

    /** Sekcja w profilu osoby: sprzęt własny, który teraz ma. */
    private fun ownSection(pr: Profile) {
        if (pr.ownHeld.isEmpty() && Db.own.isEmpty()) return
        page.addView(ui.header("Sprzęt własny" + if (pr.ownHeld.isNotEmpty()) " · ${pr.ownHeld.size}" else ""))
        val c = ui.card(6)
        for ((i, o) in pr.ownHeld.withIndex()) {
            if (i > 0) c.addView(ui.divider())
            val r = ownRow(o, showHolder = false)
            r.addView(ui.link("Oddał") { returnOwn(o) })
            c.addView(r)
        }
        if (pr.ownHeld.isEmpty()) c.addView(ui.hint("Nic nie ma.").apply { setPadding(ui.dp(8), ui.dp(8), 0, ui.dp(4)) })
        c.addView(ui.link("+ Wydaj tej osobie (skanuj etykietę)") { scanIssueTo(pr.person?.nazwa ?: pr.name) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        page.addView(c)
    }

    /** Nad wynikami wyszukiwania: pasujący sprzęt własny (osobno od Bazy). */
    private fun ownMatches(q: String) {
        val m = Db.findOwn(q)
        if (m.isEmpty()) return
        val c = ui.card(6)
        c.addView(ui.text("Sprzęt własny · ${m.size}", 13f, OWN_OUT_FG, true).apply { setPadding(ui.dp(8), ui.dp(4), 0, ui.dp(2)) })
        for (o in m.take(5)) { c.addView(ui.divider()); c.addView(ownRow(o)) }
        if (m.size > 5) c.addView(ui.link("Wszystkie (${m.size}) ›") { closeAll(); push(Scr.Ow(2)) })
        listHeader.addView(c, ui.lp(4))
    }

    // ---------- pomocnicze ----------

    private fun confirm(title: String, msg: String, ok: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("Tak") { _, _ -> ok() }.setNegativeButton("Anuluj", null).show()
    }

    private fun syncNow(force: Boolean) {
        if (!Prefs.configured(this)) { startActivity(Intent(this, SettingsActivity::class.java)); return }
        Toaster.show(this, if (force) "Pobieram całą bazę…" else "Synchronizuję…")
        Sync.refresh(this, force) { err ->
            Toaster.show(this, err ?: "Gotowe: ${Db.items.size} pozycji")
            val rej = synchronized(Sync.rejected) { Sync.rejected.toList().also { Sync.rejected.clear() } }
            if (rej.isNotEmpty()) AlertDialog.Builder(this).setTitle("Arkusz odrzucił zmiany").setMessage(rej.joinToString("\n")).setPositiveButton("OK", null).show()
        }
    }

    private fun updateSync() {
        val n = Queue.size() + Photos.pending(this).size
        syncView.text = when {
            Sync.busy -> "⟳"
            !Prefs.configured(this) -> "⚠"
            n > 0 -> "⏳ $n"
            Sync.lastError != null -> "⚠"
            else -> "✓"
        }
        syncView.setTextColor(if (n > 0 || Sync.lastError != null) Ui.ORANGE else Ui.DIM)
    }

    private fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())

    private fun age(d: String): String {
        val y = d.take(4).toIntOrNull() ?: return ""
        val now = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val a = now - y
        return if (a <= 0) "" else "  (ok. $a ${Db.plural(a, "rok", "lata", "lat")})"
    }

    private fun showKeyboard() { h.postDelayed({ (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(search, 0) }, 80) }
    private fun hideKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(search.windowToken, 0)
        currentFocus?.clearFocus()
        suggestScroll.visibility = View.GONE
    }

    /** Lista wyników: wiersz zależny od skali (25–150%). */
    private inner class ResultAdapter : BaseAdapter() {
        override fun getCount() = results.size
        override fun getItem(position: Int): Item? = results.getOrNull(position)
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val it = results[position]
            val s = scale / 100f
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                val p = (ui.dp(12) * s.coerceAtLeast(0.5f)).toInt()
                setPadding(p, (p * 0.8f).toInt(), p, (p * 0.8f).toInt())
                background = ui.touchBg(Ui.CARD, (12 * s).toInt().coerceAtLeast(4))
                layoutParams = android.widget.AbsListView.LayoutParams(-1, -2)
            }
            fun t(txt: String, size: Float, color: Int, bold: Boolean = false, lines: Int = 1) = TextView(this@MainActivity).apply {
                text = txt; textSize = (size * s).coerceAtLeast(7f); setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
                maxLines = lines; ellipsize = TextUtils.TruncateAt.END
            }
            val (bg, fg) = statusColors(it.status)
            if (scale <= 50) {
                // zwarty wiersz: numer · nazwa · osoba
                val line = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                line.addView(t(it.numer, 15f, Ui.ACCENT, true), LinearLayout.LayoutParams(0, -2, 0.9f))
                line.addView(t(it.nazwa, 15f, Ui.FG), LinearLayout.LayoutParams(0, -2, 2f))
                line.addView(t(it.osoba, 15f, Ui.DIM), LinearLayout.LayoutParams(0, -2, 1.2f))
                if (it.status.isNotEmpty()) line.addView(View(this@MainActivity).apply { background = ui.rounded(fg, 4) }, LinearLayout.LayoutParams((ui.dp(8) * s).toInt().coerceAtLeast(4), (ui.dp(8) * s).toInt().coerceAtLeast(4)))
                row.addView(line)
            } else {
                val top = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                top.addView(t(it.nazwa, 16f, Ui.FG, true, 2), LinearLayout.LayoutParams(0, -2, 1f))
                if (it.status.isNotEmpty()) top.addView(ui.badge(Status.label(it.status), bg, fg).apply { textSize = (12 * s).coerceAtLeast(7f) })
                row.addView(top)
                row.addView(t(it.numer + if (it.stary.isNotBlank()) "  ·  ${it.stary}" else "", 14f, Ui.ACCENT))
                val parts = listOfNotNull(it.osoba.ifBlank { null }, it.miejsce.ifBlank { null }?.let { m -> "📍 $m" }, Text.money(it.wartosc).ifBlank { null })
                row.addView(t(parts.joinToString("  ·  "), 13f, Ui.DIM))
            }
            val wrap = FrameLayout(this@MainActivity).apply {
                setPadding(0, (ui.dp(3) * s).toInt(), 0, (ui.dp(3) * s).toInt())
                addView(row)
                layoutParams = android.widget.AbsListView.LayoutParams(-1, -2)
            }
            return wrap
        }
    }
}

/** Historia oglądanych pozycji (ekran główny). */
fun Prefs.history(ctx: android.content.Context) = ctx.getSharedPreferences("fai", 0).getString("history", "").orEmpty().split('\n').filter { it.isNotBlank() }
fun Prefs.pushHistory(ctx: android.content.Context, numer: String) {
    val l = (listOf(numer) + history(ctx).filter { it != numer }).take(10)
    set(ctx, "history", l.joinToString("\n"))
}
