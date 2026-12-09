package com.pjjawor.fai

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
    /** Otwarta karta przedmiotu (numer) albo null. */
    private var openNumer: String? = null
    /** Lista według statusu (z menu list) albo null. */
    private var statusList: String? = null
    private var results: List<Item> = emptyList()
    private var scale = 100
    private var suppressWatcher = false

    private val adapter = ResultAdapter()
    private val syncListener: () -> Unit = { updateSync(); if (openNumer != null) showItem(openNumer!!, keepScroll = true) else if (results.isNotEmpty() || statusList != null) rerun() else if (search.text.isEmpty()) showHome() }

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
        if (openNumer == null && results.isEmpty() && statusList == null && search.text.isEmpty()) showHome()
    }
    private var lastRefresh = System.currentTimeMillis()

    override fun onPause() { super.onPause(); Sync.unlisten(syncListener) }

    @Deprecated("Android 13+ też wywołuje")
    override fun onBackPressed() {
        when {
            openNumer != null && (results.isNotEmpty() || statusList != null) -> { openNumer = null; showList() }
            openNumer != null -> { openNumer = null; showHome() }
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
        clearBtn = iconBtn(R.drawable.ic_close, "Wyczyść") { setQuery(""); openNumer = null; statusList = null; showHome() }.apply { visibility = View.GONE }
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
        if (search.text.isNotBlank()) { openNumer = null; statusList = null; runLive() }
        if (focus) { search.requestFocus(); showKeyboard() }
    }

    // ---------- wyszukiwanie ----------

    private val live = Runnable { runLive() }

    private fun runLive() {
        updateSuggestions()
        val q = search.text.toString()
        if (q.isBlank()) { if (openNumer == null && statusList == null) showHome(); return }
        openNumer = null; statusList = null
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

        page.addView(ui.header("Listy"))
        val grid = ui.card(6)
        val today = today()
        val tiles = listOf(
            Triple(Status.DISPOSE, "Do likwidacji", Db.items.count { it.status == Status.DISPOSE }),
            Triple(Status.DISPOSING, "W likwidacji (z nr wniosku)", Db.items.count { it.status == Status.DISPOSING }),
            Triple(Status.MOVE, "Do zmiany miejsca", Db.items.count { it.status == Status.MOVE }),
            Triple(Status.DISPOSED, "Zlikwidowane", Db.items.count { it.status == Status.DISPOSED }),
            Triple("@checked", "Sprawdzone dziś", Db.items.count { it["sprawdzono"] == today })
        )
        for ((i, t) in tiles.withIndex()) {
            if (i > 0) grid.addView(ui.divider())
            grid.addView(ui.row("", t.second, null, t.third.toString(), { openStatus(t.first) }))
        }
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
        openNumer = null
        statusList = st
        results = if (st == "@checked") Db.items.filter { it["sprawdzono"] == today() } else Db.byStatus(st)
        showList()
    }

    private fun statusTitle(st: String) = if (st == "@checked") "Sprawdzone dziś" else Status.label(st)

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
        if (results.isEmpty()) {
            listHeader.addView(ui.text(if (st != null) "Pusto" else "Nic nie znaleziono", 16f, Ui.FG, true).apply { setPadding(ui.dp(4), ui.dp(12), 0, 0) })
            if (st == null && mode == Mode.CODE && q.isNotBlank()) {
                listHeader.addView(ui.hint("Brak pozycji o numerze „$q”. Sprzęt spoza wykazu możesz dopisać do bazy."))
                listHeader.addView(ui.button("+ Dodaj nową pozycję", primary = true) { addDialog(q) }, ui.lp(10))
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
        val opts = listOf(Status.DISPOSE, Status.DISPOSING, Status.MOVE, Status.DISPOSED, "@checked")
        val labels = opts.map { st -> statusTitle(st) + "  (" + (if (st == "@checked") Db.items.count { it["sprawdzono"] == today() } else Db.items.count { it.status == st }) + ")" }
        AlertDialog.Builder(this).setTitle("Listy").setItems(labels.toTypedArray()) { _, i -> setQuery(""); openStatus(opts[i]) }.show()
    }

    // ---------- karta przedmiotu ----------

    private fun openItem(numer: String) {
        openNumer = numer
        Prefs.pushHistory(this, numer)
        hideKeyboard()
        showItem(numer, keepScroll = false)
    }

    private fun statusColors(st: String): Pair<Int, Int> = when (st) {
        Status.DISPOSE -> Color.parseColor("#FDECEA") to Ui.RED
        Status.DISPOSING -> Color.parseColor("#FFF1E0") to Ui.ORANGE
        Status.DISPOSED -> Color.parseColor("#E6E8EC") to Ui.DIM
        Status.MOVE -> Color.parseColor("#E3EDFB") to Ui.ACCENT
        else -> Color.parseColor("#E5F4EC") to Ui.GREEN
    }

    private fun showItem(numer: String, keepScroll: Boolean) {
        val it = Db.byNumer(numer) ?: run { openNumer = null; showHome(); return }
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
        fun fixedRow(label: String, value: String) {
            val r = ui.hbox().apply { minimumHeight = ui.dp(36) }
            r.addView(ui.text(label, 14f, Ui.DIM), LinearLayout.LayoutParams(ui.dp(118), -2))
            r.addView(ui.text(value.ifBlank { "—" }, 15f, Color.parseColor("#3A4453")).apply { setTextIsSelectable(true) }, ui.weight())
            fx.addView(r)
        }
        fixedRow("Na stanie", it.osoba)
        fixedRow("Wartość", Text.money(it.wartosc).ifBlank { it["wartosc"] })
        fixedRow("Ilość", it["ilosc"])
        fixedRow("Data zakupu", it["data"] + age(it["data"]))
        fixedRow("Pole spisowe", it["pole"])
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
        val labels = arrayOf("Edytuj dane stałe…", "Kopiuj numer", "Szukaj innych pozycji tej osoby")
        AlertDialog.Builder(this).setItems(labels) { _, i ->
            when (i) {
                0 -> editFixed(it)
                1 -> { (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("numer", it.numer)); Toaster.show(this, "Skopiowano ${it.numer}") }
                2 -> { selectMode(Mode.PERSON, focus = false); setQuery(it.osoba); runLive() }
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
        val n = Queue.size()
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
