package com.pjjawor.fai

/**
 * Prosty generator maila: prośba do osoby, która ma sprzęt na stanie, o złożenie („wyklikanie”) w AMURAP
 * wniosku o likwidację środków trwałych oznaczonych „do likwidacji”. Ten sam tekst tworzy skrypt arkusza
 * (menu FAI → „Mail: prośba o wniosek likwidacji (AMURAP)”), więc zmiany wprowadzaj w obu miejscach.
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

    /** @param ja podpis (imię i nazwisko) albo pusty. */
    fun likwidacja(items: List<Item>, to: String, ja: String): Draft {
        val one = items.size == 1
        val subject = "Prośba o wniosek o likwidację w AMURAP — " + (if (one) items[0].numer else srodki(items.size))
        val body = buildString {
            append("Dzień dobry,\n\n")
            append("uprzejmie proszę o wyklikanie w systemie AMURAP wniosku o likwidację ")
            append(if (one) "środka trwałego:" else "następujących środków trwałych:")
            append("\n\n")
            items.forEach { append(line(it)).append('\n') }
            append("\n")
            append(if (one) "Sprzęt został zakwalifikowany do likwidacji. " else "Sprzęt ten został zakwalifikowany do likwidacji. ")
            append("Po złożeniu wniosku proszę o przesłanie mi jego numeru — przygotuję opinię techniczną.\n\n")
            append("Z poważaniem")
            if (ja.isNotBlank()) append(",\n").append(ja) else append(",")
            append('\n')
        }
        return Draft(to.trim(), subject, body)
    }

    /** Podpis: „Imię Nazwisko” z bazy Pracownicy, gdy „Ja” z Ustawień arkusza da się do kogoś dopasować. */
    fun signature(): String = Db.ja.trim().let { j -> if (j.isBlank()) "" else Db.personFor(j)?.imieNazwisko?.ifBlank { null } ?: j }

    /** Adres e-mail osoby z wykazu (z bazy Pracownicy) — pierwszy, gdy wpisano kilka. */
    fun emailOf(osoba: String): String =
        Db.personFor(osoba)?.get("email").orEmpty().split(Regex("[;,\\s]+")).firstOrNull { it.contains('@') }.orEmpty()

    /** mailto: z odbiorcą, tematem i treścią (Uri.encode — spacje jako %20, nie „+”). */
    fun mailto(d: Draft): String = "mailto:" + android.net.Uri.encode(d.to, "@.") +
        "?subject=" + android.net.Uri.encode(d.subject) + "&body=" + android.net.Uri.encode(d.body)
}
