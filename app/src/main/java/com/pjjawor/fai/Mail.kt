package com.pjjawor.fai

/**
 * Prosty generator maila: prośba do osoby, która ma sprzęt na stanie, o złożenie („wyklikanie”) w AMURAP
 * wniosku o likwidację środków trwałych oznaczonych „do likwidacji”. Ten sam tekst tworzy skrypt arkusza
 * (menu FAI → „Mail: prośba o wniosek likwidacji (AMURAP)”). Szablon (temat, treść) można zmienić w arkuszu: zakładka Ustawienia.
 */
object Mail {
    class Draft(val to: String, val subject: String, val body: String)

    /** 1 środek trwały · 2–4 środki trwałe · 5+ środków trwałych (12–14 jak 5+). */
    fun srodki(n: Int): String {
        val d = n % 10; val dd = n % 100
        return when {
            n == 1 -> "1 środek trwały"
            d in 2..4 && dd !in 12..14 -> "$n środki trwałe"
            else -> "$n środków trwałych"
        }
    }

    fun line(it: Item) = "• " + it.numer + " — " + it.nazwa.ifBlank { "(bez nazwy)" } +
        (if (it.stary.isNotBlank()) " (stary nr: ${it.stary})" else "")

    /** Domyślny szablon — taki sam jak w skrypcie arkusza (MAIL_TEMAT_ / MAIL_TRESC_). Własny ustawiasz w arkuszu: Ustawienia → „Mail o wniosek likwidacji”. */
    const val TEMAT = "Prośba o wniosek o likwidację w AMURAP — {krotko}"
    const val TRESC = "Dzień dobry,\n\nuprzejmie proszę o wyklikanie w systemie AMURAP wniosku o likwidację {przedmioty}:\n\n{lista}\n\n" +
        "Sprzęt został zakwalifikowany do likwidacji. Po złożeniu wniosku proszę o przesłanie mi jego numeru — przygotuję opinię techniczną.\n\nZ poważaniem,\n{podpis}"

    /** Pola szablonu: {lista}, {numery}, {ile}, {przedmioty}, {krotko}, {osoba}, {podpis}. */
    fun pola(items: List<Item>, ja: String, osoba: String): Map<String, String> {
        val one = items.size == 1
        return mapOf(
            "lista" to items.joinToString("\n") { line(it) },
            "numery" to items.joinToString(", ") { it.numer },
            "ile" to srodki(items.size),
            "przedmioty" to if (one) "środka trwałego" else "następujących środków trwałych",
            "krotko" to if (one) items[0].numer else srodki(items.size),
            "osoba" to osoba,
            "podpis" to ja
        )
    }

    /** Wstawia pola w szablon; nieznane {pole} zostaje bez zmian. */
    fun fill(tpl: String, pola: Map<String, String>): String =
        Regex("\\{(\\w+)\\}").replace(tpl.replace("\r\n", "\n")) { m -> pola[m.groupValues[1]] ?: m.value }

    /** @param ja podpis (imię i nazwisko) albo pusty; temat/tresc z Ustawień arkusza (puste = domyślne). */
    fun likwidacja(items: List<Item>, to: String, ja: String, osoba: String = "", temat: String = Db.mailTemat, tresc: String = Db.mailTresc): Draft {
        val p = pola(items, ja, osoba)
        val subject = fill(temat.ifBlank { TEMAT }, p).trim()
        val body = fill(tresc.ifBlank { TRESC }, p).trimEnd() + "\n"
        return Draft(to.trim(), subject, body)
    }

    /** Imię i nazwisko osoby z wykazu (z bazy Pracownicy), inaczej nazwisko z wykazu. */
    fun nameOf(osoba: String): String = Db.personFor(osoba)?.imieNazwisko?.ifBlank { null } ?: osoba

    /** Podpis: „Imię Nazwisko” z bazy Pracownicy, gdy „Ja” z Ustawień arkusza da się do kogoś dopasować. */
    fun signature(): String = Db.ja.trim().let { j -> if (j.isBlank()) "" else Db.personFor(j)?.imieNazwisko?.ifBlank { null } ?: j }

    /** Adres e-mail osoby z wykazu (z bazy Pracownicy) — pierwszy, gdy wpisano kilka. */
    fun emailOf(osoba: String): String =
        Db.personFor(osoba)?.get("email").orEmpty().split(Regex("[;,\\s]+")).firstOrNull { it.contains('@') }.orEmpty()

    /** mailto: z odbiorcą, tematem i treścią (Uri.encode — spacje jako %20, nie „+”). */
    fun mailto(d: Draft): String = "mailto:" + android.net.Uri.encode(d.to, "@.") +
        "?subject=" + android.net.Uri.encode(d.subject) + "&body=" + android.net.Uri.encode(d.body)
}
