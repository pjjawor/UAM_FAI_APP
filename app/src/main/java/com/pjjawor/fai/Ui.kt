package com.pjjawor.fai

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Wspólne elementy interfejsu aplikacji (jeden styl wszędzie): kontrast ≥ 4,5:1, tekst ≥ 14 sp
 * (podpisy 13 sp), cele dotyku ≥ 48 dp, jedna akcja główna na ekran.
 */
class Ui(val a: Activity) {
    companion object {
        // jasny, „urzędowy” styl: granat UAM, białe karty, szare dane stałe; kontrast tekstu ≥ 4,5:1
        val BG = Color.parseColor("#F3F5F9")
        val CARD = Color.parseColor("#FFFFFF")
        val CARD2 = Color.parseColor("#E8EDF5")
        val ACCENT = Color.parseColor("#1D4E89")
        val ON_ACCENT = Color.parseColor("#FFFFFF")
        val FG = Color.parseColor("#141C28")
        val DIM = Color.parseColor("#566173")
        val GREEN = Color.parseColor("#1B7A4B")
        val ORANGE = Color.parseColor("#A65400")
        val RED = Color.parseColor("#B3261E")
        val LINE = Color.parseColor("#D9E0EA")
        val FIXED_BG = Color.parseColor("#EEF1F5")
        val YELLOW_BG = Color.parseColor("#FFF6D6")

        fun onColor(bg: Int): Int {
            fun ch(c: Int): Double { val v = c / 255.0; return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4) }
            val l = 0.2126 * ch(Color.red(bg)) + 0.7152 * ch(Color.green(bg)) + 0.0722 * ch(Color.blue(bg))
            // kontrast z bielą: 1.05/(l+0.05); z prawie czarnym (#1A1A1A, l≈0.01): (l+0.05)/0.06
            return if (1.05 / (l + 0.05) >= (l + 0.05) / 0.06) Color.WHITE else Color.parseColor("#1A1A1A")
        }
    }

    fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()

    /** Biały albo ciemny tekst — ten z lepszym kontrastem do tła [bg] (np. żółte linie ZTM). */
    fun onColor(bg: Int) = Ui.onColor(bg)
    fun dpf(v: Float) = v * a.resources.displayMetrics.density

    fun rounded(color: Int, r: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(1), stroke)
    }

    /** Tło z efektem dotknięcia (ripple). */
    fun touchBg(color: Int, r: Int, stroke: Int = 0) = RippleDrawable(ColorStateList.valueOf(0x221D4E89), rounded(color, r, stroke), rounded(Color.WHITE, r))

    fun lp(top: Int = 0, w: Int = ViewGroup.LayoutParams.MATCH_PARENT) =
        LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    fun weight(w: Float = 1f, left: Int = 0) = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w).apply { leftMargin = dp(left) }

    fun vbox(pad: Int = 0) = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; if (pad > 0) setPadding(dp(pad), dp(pad), dp(pad), dp(pad)) }
    fun hbox() = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    fun title(t: String) = TextView(a).apply { text = t; textSize = 24f; setTextColor(FG); typeface = Typeface.DEFAULT_BOLD }

    /** Nagłówek sekcji. */
    fun header(t: String) = TextView(a).apply {
        text = t; textSize = 14f; setTextColor(ACCENT); typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.02f
        setPadding(dp(4), dp(18), dp(4), dp(6))
    }

    fun text(s: CharSequence, size: Float = 16f, color: Int = FG, bold: Boolean = false, lines: Int = 0) = TextView(a).apply {
        text = s; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
        if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
    }

    /** Podpowiedź / opis pod elementem. */
    fun hint(s: CharSequence, color: Int = DIM, size: Float = 13f) = TextView(a).apply {
        text = s; textSize = size; setTextColor(color); setPadding(dp(4), dp(6), dp(4), 0); setLineSpacing(0f, 1.1f)
    }

    fun card(pad: Int = 14) = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(pad), dp(pad - 2), dp(pad), dp(pad - 4))
        background = rounded(CARD, 16)
    }

    fun button(label: String, primary: Boolean = false, onClick: () -> Unit) = TextView(a).apply {
        text = label; textSize = 16f; gravity = Gravity.CENTER; minHeight = dp(48)
        setTextColor(if (primary) ON_ACCENT else FG); if (primary) typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = touchBg(if (primary) ACCENT else CARD2, 14)
        setOnClickListener { tick(it); onClick() }
    }

    /** Przycisk tekstowy (akcja drugorzędna), cel dotyku 48 dp. */
    fun link(label: String, color: Int = ACCENT, onClick: () -> Unit) = TextView(a).apply {
        text = label; textSize = 14f; setTextColor(color); typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER; minHeight = dp(48); minWidth = dp(48); setPadding(dp(10), 0, dp(10), 0)
        background = touchBg(Color.TRANSPARENT, 12)
        setOnClickListener { tick(it); onClick() }
    }

    /** Pigułka wyboru (filtr); [on] = zaznaczona. */
    fun chip(label: String, on: Boolean, check: Boolean = true, onClick: () -> Unit) = TextView(a).apply {
        text = if (on && check && !label.startsWith("✓")) "✓ $label" else label
        textSize = 14f; gravity = Gravity.CENTER; minHeight = dp(40); maxLines = 1
        setTextColor(if (on) ON_ACCENT else FG); if (on) typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = touchBg(if (on) ACCENT else CARD, 20, if (on) 0 else LINE)
        setOnClickListener { tick(it); onClick() }
    }

    /** Rząd pigułek przewijany poziomo (gdy się nie mieści). */
    fun chipRow(vararg chips: View): View {
        val row = hbox().apply { setPadding(0, dp(4), 0, dp(4)) }
        for ((i, c) in chips.withIndex()) row.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (i > 0) leftMargin = dp(8) })
        return HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }

    /** Przełącznik segmentowy (jedna z kilku opcji). */
    fun segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit): View {
        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; background = rounded(CARD, 14); setPadding(dp(3), dp(3), dp(3), dp(3)) }
        for ((i, o) in options.withIndex()) {
            row.addView(TextView(a).apply {
                text = o; textSize = 14f; gravity = Gravity.CENTER; minHeight = dp(42); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                setTextColor(if (i == selected) ON_ACCENT else FG); if (i == selected) typeface = Typeface.DEFAULT_BOLD
                background = if (i == selected) rounded(ACCENT, 11) else touchBg(Color.TRANSPARENT, 11)
                setOnClickListener { if (i != selected) onSelect(i) }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return row
    }

    /** Wiersz listy: ikona, tytuł, opis, wartość po prawej; min. 56 dp. */
    fun row(icon: String, title: String, sub: String? = null, value: String? = null, onClick: (() -> Unit)? = null, onLong: (() -> Unit)? = null, compact: Boolean = false): LinearLayout {
        val r = hbox().apply {
            minimumHeight = dp(if (compact) 46 else 56); setPadding(dp(4), dp(if (compact) 5 else 8), dp(4), dp(if (compact) 5 else 8))
            if (onClick != null) { background = touchBg(Color.TRANSPARENT, 12); setOnClickListener { onClick() } }
            if (onLong != null) setOnLongClickListener { onLong(); true }
        }
        if (icon.isNotEmpty()) r.addView(TextView(a).apply { text = icon; textSize = 20f; gravity = Gravity.CENTER; minWidth = dp(36) })
        val mid = vbox().apply { setPadding(dp(if (icon.isEmpty()) 2 else 8), 0, dp(6), 0) }
        mid.addView(text(title, if (compact) 15f else 16f, FG, lines = 2))
        if (!sub.isNullOrEmpty()) mid.addView(text(sub, if (compact) 12f else 13f, DIM, lines = 2))
        r.addView(mid, weight())
        if (!value.isNullOrEmpty()) r.addView(text(value, 14f, ACCENT, true).apply { gravity = Gravity.END })
        return r
    }

    /**
     * Objaśnienie: krótkie widać całe, długie zwinięte do pierwszego zdania z „Więcej ›” (dotknięcie rozwija).
     * Zamiast ścian tekstu w ustawieniach.
     */
    fun explain(t: String, color: Int = DIM, size: Float = 13f) = TextView(a).apply {
        textSize = size; setTextColor(color)
        if (t.length <= 140) { text = t; return@apply }
        val cut = Regex("[.!?](\\s|$)").find(t)?.range?.first?.plus(1)?.takeIf { it in 30..160 } ?: t.take(110).lastIndexOf(' ').coerceAtLeast(60)
        val short = "ⓘ " + t.take(cut).trimEnd() + "  "
        val more = android.text.SpannableString(short + "Więcej ›").apply {
            setSpan(android.text.style.ForegroundColorSpan(ACCENT), short.length, length, 0)
        }
        var open = false
        text = more
        setOnClickListener { open = !open; text = if (open) t else more }
    }

    /** Delikatna wibracja przy dotknięciu przycisku (jak w systemie). */
    fun tick(v: View) { try { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY) } catch (_: Throwable) {} }

    fun divider() = View(a).apply { setBackgroundColor(LINE); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)) }

    /** Ikona wektorowa w kolorze [color]. */
    fun icon(res: Int, color: Int, size: Int = 24) = android.widget.ImageView(a).apply {
        setImageResource(res); imageTintList = ColorStateList.valueOf(color)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    /** Znaczek statusu (pigułka z kolorem). */
    fun badge(label: String, bg: Int, fg: Int) = TextView(a).apply {
        text = label; textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setTextColor(fg); maxLines = 1
        setPadding(dp(8), dp(2), dp(8), dp(2)); background = rounded(bg, 10)
    }

    /** Pole tekstowe w stylu aplikacji. */
    fun field(hint: String, value: String = "", lines: Int = 1) = android.widget.EditText(a).apply {
        this.hint = hint; setText(value); textSize = 16f; setTextColor(FG); setHintTextColor(DIM)
        if (lines == 1) isSingleLine = true else { minLines = lines; gravity = Gravity.TOP }
        background = rounded(CARD, 12, LINE); minHeight = dp(48)
        setPadding(dp(14), dp(10), dp(14), dp(10))
    }
}

/** Krótki komunikat na dole ekranu. */
object Toaster {
    fun show(ctx: android.content.Context, msg: String) {
        try { android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show() } catch (_: Throwable) {}
    }
}
