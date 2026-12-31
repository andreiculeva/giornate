package io.github.andreiculeva.giornate

import java.text.Normalizer
import java.time.LocalDate
import java.time.YearMonth

/** What was understood, shown on screen before anything is saved. [edit] opens the same thing in its form. */
data class Card(val title: String, val rows: List<Pair<String, String>>, val yes: String = "Salva", val edit: Screen? = null)

/** The ears, the mouth and the data of a [Talk]. */
interface Io {
    val data: Data
    val today: LocalDate
    /** Says something and waits for the answer. */
    suspend fun ask(s: String, card: Card?): String
    fun change(f: (Data) -> Data): Boolean
    fun report(t: Target, p: Period, each: Boolean)
}

private open class Cancelled : Exception()
private class Back : Cancelled()
private class Quit : Exception()

const val HELLO = "Dimmi cosa vuoi fare. Per esempio: ieri otto ore da un cliente, cosa ho fatto oggi, oppure crea un report. Di' aiuto per sentire tutti i comandi."
private const val HELP = "Ecco cosa puoi dirmi. Aggiungi lavoro. Aggiungi materiali. Nuovo cliente. Modifica o elimina un lavoro, un cliente o dei materiali. Cosa ho fatto ieri. Quante ore questo mese. Chi deve pagare. Un cliente ha pagato. Arrotonda il totale di un cliente. Crea report. Cambia tariffa. " +
    "Mentre parliamo puoi dire: ripeti, indietro, annulla, oppure chiudi per uscire."

/** The conversation, without microphone or speaker: they are behind [Io], so all of this can be tested. */
class Talk(private val io: Io) {
    private val d get() = io.data

    /** Takes back the payment just marked, if it was the last thing done. */
    private var undo: ((Data) -> Data)? = null
    private suspend fun undoPayment(): String {
        undo?.let { u -> undo = null; return if (io.change(u)) "Ho annullato il pagamento." else "Non sono riuscito ad annullare." }
        val t = target("annulla"); val r = d.report(t)
        if (r.due == r.total) return "${name(t)} non ha pagamenti segnati."
        val ok = yes("Tolgo tutti i pagamenti di ${name(t)}?", Card("Annulla pagamento", listOf("Per" to name(t), "Importo" to euro(r.total - r.due)), "Sì"))
        return if (ok && io.change { it.setPaid(r, null) }) "Ho annullato il pagamento." else "Non ho cambiato niente."
    }

    suspend fun run() {
        var q = HELLO
        while (true) q = try {
            val s = try { ask(q) } catch (c: Cancelled) { if (undo == null) throw c; "annulla pagamento" }
            if (Regex("annulla.*pagament").containsMatchIn(norm(s))) undoPayment() + " Cos'altro?" else { undo = null; command(s) + " Cos'altro?" }
        } catch (_: Cancelled) { "Va bene, lascio stare. Cos'altro?" } catch (_: Quit) { return }
    }

    private suspend fun ask(q: String, card: Card? = null): String {
        var say = q
        while (true) {
            val r = io.ask(say, card)
            when (norm(r)) {
                "chiudi", "esci", "stop", "fine", "basta", "ho finito" -> throw Quit()
                "annulla", "lascia stare", "lascia perdere" -> throw Cancelled()
                "indietro", "torna indietro" -> throw Back()
                "ripeti", "puoi ripetere", "come", "non ho capito" -> say = q
                "aiuto", "istruzioni", "comandi", "cosa posso dire" -> say = "$HELP $q"
                "" -> say = q
                else -> return r
            }
        }
    }

    private suspend fun yes(q: String, card: Card? = null): Boolean {
        var say = q
        while (true) { isYes(ask(say, card))?.let { return it }; say = "Rispondi sì o no. $q" }
    }

    private suspend fun command(s: String): String {
        val n = norm(s)
        fun has(vararg w: String) = w.any { Regex("\\b$it").containsMatchIn(n) }
        val client = has("client"); val materials = has("material", "spes[ae]\\b", "speso", "comprat")
        val add = has("aggiungi", "nuov", "segna", "inserisci", "registra", "crea", "scrivi")
        return when {
            has("elimina", "cancella", "togli", "rimuovi") -> when { client -> deleteClient(s); materials -> material(s, true); else -> pickWork(s, "Quale elimino?")?.let { deleteWork(it) } ?: "Non c'è nessun lavoro in quel giorno." }
            has("modifica", "cambia", "correggi", "sposta") -> when {
                has("tariffa") && !client && d.clientsIn(n).isEmpty() -> rate(s)
                client || (!has("lavoro", "giornata") && d.clientsIn(n).isNotEmpty()) -> editClient(s)
                materials -> material(s, false)
                else -> pickWork(s, "Quale modifico?")?.let { w -> review(Draft(w, d.expenses.filter { it.workId == w.id }, true), "Ecco il lavoro.") } ?: "Non c'è nessun lavoro in quel giorno."
            }
            has("chi (mi )?dev", "chi non ha pagato", "chi ha pagato", "da incassare", "devono pagar", "devono ancora") -> owed()
            has("arrotond") -> round(s)
            has("pagato", "saldato", "incassato", "pagati", "pagata") -> paid(s)
            has("report", "rapporto", "pdf", "resoconto") -> report(s)
            has("tariffa") -> rate(s)
            has("quant[eoi]", "totale", "guadagn", "riepilogo") -> totals(s)
            has("cosa (ho|abbiamo) fatto", "che (cosa )?ho fatto", "leggi", "dove (ho|sono)", "cosa c e") -> read(s)
            has("lavoro", "giornata", "lavorat") || parseSpan(n) != null || (parseSpokenHours(n) != null && Regex("\\bor[ae]\\b|mezz ?ora").containsMatchIn(digits(n))) -> work(s)
            materials -> expense(s)
            client && add -> newClient(s)
            client -> if (d.clients.isEmpty()) "Non hai ancora clienti." else "I tuoi clienti: ${d.clients.joinToString { it.name }}."
            else -> "Non ho capito. Prova con: aggiungi lavoro, cosa ho fatto ieri, crea report. Oppure di' aiuto."
        }
    }

    // Jobs

    private class Draft(var w: Work, var costs: List<Expense>, var ownRate: Boolean = false) {
        val real get() = costs.filter { !it.round }
        val exact get() = w.cents + real.sumOf { it.cents }
        fun roundTo(v: Long?) { costs = real + if (v == null || v == exact) emptyList() else listOf(Expense(0, w.date, ROUNDING, v - exact, round = true)) }
    }

    private suspend fun work(s: String): String {
        val x = Draft(Work(0, io.today, null, "", "", null, null, 0, 0, d.rateFor(null)), emptyList())
        fill(s, x)
        // A sentence that already has the hours goes straight to the summary; otherwise one question at a time
        if (x.w.minutes == 0) {
            val steps = buildList<suspend () -> Unit> {
                if (parseDate(norm(s), io.today) == null) add { askDate(x) }
                if (x.w.clientId == null) add { askClient(x) }
                if (x.w.place.isBlank() || x.w.place == d.client(x.w.clientId)?.place) add { askPlace(x) }
                add { askHours(x) }
                add { askDesc(x) }
                if (x.costs.isEmpty()) add { askCosts(x) }
            }
            var i = 0
            while (i < steps.size) i = try { steps[i](); i + 1 } catch (b: Back) { if (i == 0) throw b; i - 1 }
        }
        return review(x, "Ho capito così.")
    }

    private suspend fun review(x: Draft, intro: String): String {
        var say = intro
        while (true) {
            val w = x.w; val sum = w.cents + x.costs.sumOf { it.cents }
            val who = d.client(w.clientId)?.name
            val card = Card(if (w.id == 0L) "Nuovo lavoro" else "Modifica lavoro", listOf(
                "Giorno" to "${long(w.date)} ${w.date.year}", "Cliente" to (who ?: "–"), "Luogo" to w.place.ifBlank { "–" }, "Cosa hai fatto" to w.desc.ifBlank { "–" },
                "Ore" to if (w.minutes == 0) "–" else hours(w.minutes) + times(w).let { if (it.isBlank()) "" else " ($it)" }, "Tariffa" to (w.rate?.let { "${euro(it)}/h" } ?: "–"),
                "Materiali" to if (x.real.isEmpty()) "–" else euro(x.real.sumOf { it.cents }), "Totale" to euro(sum) + if (sum != x.exact) " (era ${euro(x.exact)})" else "",
            ), edit = Screen.EditWork(w.id, w.date, draft = WorkDraft(w, x.costs)))
            val text = listOf(long(w.date), who?.let { "per $it" } ?: "senza cliente", w.place, spokenHours(w.minutes), w.desc, if (x.real.isEmpty()) "" else "materiali ${spokenMoney(x.real.sumOf { it.cents })}", "totale ${spokenMoney(sum)}").filter { it.isNotBlank() }.joinToString(", ")
            val a = ask("$say $text. Salvo, o cambio qualcosa?", card); val n = norm(a)
            val before = listOf(x.w, x.costs)
            if (isYes(a) == true && n.split(" ").size <= 4) {
                if (!io.change { it.saveWork(x.w, x.costs) }) return "Non sono riuscito a salvare."
                return "Salvato."
            }
            say = "Va bene."
            if (isYes(a) == false && n.split(" ").size <= 2 || n in listOf("cambia", "modifica", "cambia qualcosa", "cambio")) {
                val f = ask("Cosa cambio? Giorno, cliente, luogo, ore, tariffa, materiali, descrizione o arrotondamento?", card)
                if (!field(f, x)) say = "Non ho capito cosa cambiare."
            } else if (!field(a, x)) say = "Non ho capito."
            else if (before == listOf(x.w, x.costs)) say = "È rimasto uguale."
        }
    }

    /** Changes what the sentence talks about, asking for the value when it isn't there. */
    private suspend fun field(s: String, x: Draft): Boolean {
        val n = norm(s); val before = listOf(x.w, x.costs)
        fun has(w: String) = Regex("\\b($w)").containsMatchIn(n)
        val exact = x.exact
        try {
            when {
                has("arrotond") -> x.roundTo(if (has("senza|togli|nessun")) null else roundTo(s, x.exact))
                has("descrizione|cosa ho fatto|note") -> { val v = Regex("(?i)(?:descrizione|cosa ho fatto|note)\\W+(.+)").find(s)?.groupValues?.get(1); if (v == null) askDesc(x) else x.w = x.w.copy(desc = first(v)) }
                has("tariffa") -> setRate(x, parseSpokenMoney(n) ?: money("Quanto all'ora?"))
                has("material|spes[ae]\\b") -> { val c = parseSpokenMoney(n); if (has("senza|niente|togli|nessun")) x.costs = emptyList() else if (c != null) x.costs = listOf(Expense(0, x.w.date, "Materiali", c)) else askCosts(x) }
                has("luogo|posto|indirizzo") -> { val v = Regex("(?i)(?:luogo|posto|indirizzo)\\W+(?:è\\s+|e'\\s+|in\\s+)?(.+)").find(s)?.groupValues?.get(1); if (v == null) askPlace(x) else x.w = x.w.copy(place = place(v)) }
                has("client") -> { val v = Regex("(?i)cliente\\W+(?:è\\s+|e'\\s+)?(.+)").find(s)?.groupValues?.get(1); setClient(x, client(v)) }
                else -> {
                    fill(s, x)
                    if (before == listOf(x.w, x.costs)) when {
                        has("giorno|data") -> askDate(x)
                        has("or[ae]\\b|orari|pausa") -> askHours(x)
                        else -> return false
                    }
                }
            }
        } catch (_: Back) { }
        // The amount it was made for is no longer there
        if (x.exact != exact) x.costs = x.real
        return true
    }

    /** Takes from a free sentence whatever can be recognised for certain. */
    private suspend fun fill(s: String, x: Draft) {
        val n = norm(s)
        parseDate(n, io.today)?.let { x.w = x.w.copy(date = it) }
        val span = parseSpan(n)
        if (span != null) { val p = parsePause(n) ?: x.w.pause; x.w = x.w.copy(start = span.first, end = span.second, pause = p, minutes = worked(span.first, span.second, p).takeIf { it > 0 } ?: 0) }
        else if (parsePause(n) != null && x.w.start != null) { val p = parsePause(n)!!; x.w = x.w.copy(pause = p, minutes = worked(x.w.start!!, x.w.end!!, p)) }
        else if (Regex("\\bor[ae]\\b|mezz ?ora|minuti").containsMatchIn(digits(n))) parseSpokenHours(n)?.let { x.w = x.w.copy(start = null, end = null, pause = 0, minutes = it) }
        val found = d.clientsIn(n)
        if (found.size == 1) setClient(x, found[0]) else if (found.size > 1) setClient(x, choose(found))
        else Regex("\\b(?:per|da|cliente)\\s+((?:\\p{Lu}[\\p{L}'’]*\\s?)+)").find(s)?.groupValues?.get(1)?.trim()?.takeIf { it.length > 2 && !Regex("(?i)(via|viale|corso|piazza).*").matches(it) }?.let { setClient(x, client(it)) }
        val known = d.places().filter { norm(it).length > 3 && Regex("\\b${Regex.escape(norm(it))}\\b").containsMatchIn(n) }.maxByOrNull { it.length }
        val street = Regex("(?i)\\b((?:via|viale|corso|piazza|piazzale|largo|strada|vicolo)\\s+.+?)(?=\\s+(?:dalle|dall|da|per|con|ho|oggi|ieri|e ho|materiali|\\d+\\s+ore|\\d+\\s+euro)\\b|[,.]|$)").find(s)?.groupValues?.get(1)
        (known ?: street)?.let { x.w = x.w.copy(place = place(it)) }
        Regex("(?:(\\S+(?: e \\S+)?|\\S+ euro(?: e \\S+)?) (?:euro )?(?:di|per i|in) material|(?:materiali?|speso) (?:per |di |a )?(.+))").find(digits(n))?.let { m -> parseSpokenMoney(m.groupValues[1].ifEmpty { m.groupValues[2] })?.takeIf { it > 0 }?.let { x.costs = listOf(Expense(0, x.w.date, "Materiali", it)) } }
        Regex("(?i)\\b(?:ho fatto|descrizione)\\s+(?!\\d)(.+)").find(s)?.groupValues?.get(1)?.takeIf { parseSpokenHours(norm(it)) == null }?.let { x.w = x.w.copy(desc = first(it)) }
    }

    private fun setClient(x: Draft, c: Client?) {
        val old = d.client(x.w.clientId)?.place.orEmpty()
        x.w = x.w.copy(clientId = c?.id, place = if (x.w.place.isBlank() || x.w.place == old) c?.place.orEmpty() else x.w.place, rate = if (x.ownRate) x.w.rate else d.rateFor(c?.id))
    }
    private fun setRate(x: Draft, r: Long) { x.w = x.w.copy(rate = r); x.ownRate = true }

    private suspend fun askDate(x: Draft) { x.w = x.w.copy(date = date("Che giorno? Per esempio oggi, ieri o 12 dicembre.")) }
    private suspend fun date(q: String): LocalDate { var say = q; while (true) { parseDate(norm(ask(say)), io.today)?.let { return it }; say = "Non ho capito il giorno. $q" } }
    private suspend fun askClient(x: Draft) = setClient(x, client(null))

    private suspend fun askPlace(x: Draft) {
        val usual = d.client(x.w.clientId)?.place.orEmpty()
        val a = ask(if (usual.isBlank()) "Dove? Se non serve, di' salta." else "Dove? Se è $usual, di' sì.")
        x.w = x.w.copy(place = when { isYes(a) == true && usual.isNotBlank() -> usual; isNone(a) -> ""; else -> place(a) })
    }

    private suspend fun askHours(x: Draft) {
        var say = "Quante ore? Puoi anche dire, per esempio, dalle 8 alle 17."
        while (true) {
            val n = norm(ask(say)); val span = parseSpan(n)
            if (span != null) {
                val p = parsePause(n) ?: pause()
                val m = worked(span.first, span.second, p)
                if (m > 0) { x.w = x.w.copy(start = span.first, end = span.second, pause = p, minutes = m); return }
            }
            val m = if (span == null) parseSpokenHours(n) else null
            if (m != null) { x.w = x.w.copy(start = null, end = null, pause = 0, minutes = m); return }
            say = "Non ho capito le ore. Di' per esempio sette ore e mezza."
        }
    }
    private suspend fun pause(): Int {
        var say = "Quanto è durata la pausa? Se non c'è stata, di' nessuna."
        while (true) { val a = ask(say); if (isNone(a)) return 0; (parseSpokenHours(norm(a), true))?.let { return it }; say = "Non ho capito. Di' per esempio un'ora, 30 minuti, o nessuna." }
    }
    private suspend fun askDesc(x: Draft) { val a = ask("Cosa hai fatto? Se non serve, di' salta."); x.w = x.w.copy(desc = if (isNone(a)) "" else first(a)) }

    private suspend fun askCosts(x: Draft) {
        var say = "Quanto hai speso di materiali? Se non hai speso, di' niente. Per dirli uno per uno, di' elenco."
        while (true) {
            val a = ask(say)
            if (isNone(a) || norm(a) in listOf("zero", "0")) { x.costs = emptyList(); return }
            if (Regex("elenco|uno per uno|uno alla volta").containsMatchIn(norm(a))) { x.costs = costs(x.w.date); return }
            parseSpokenMoney(norm(a))?.takeIf { it > 0 }?.let { x.costs = listOf(Expense(0, x.w.date, "Materiali", it)); return }
            say = "Non ho capito l'importo. Di' per esempio 25 euro e 50, oppure niente."
        }
    }
    private suspend fun costs(day: LocalDate): List<Expense> {
        val l = mutableListOf<Expense>()
        var say = "Dimmi un materiale e il costo, per esempio cavo 20 euro. Quando hai finito, di' ecco tutto."
        while (true) {
            val a = ask(say); val n = norm(a)
            if (isNone(a) || Regex("ecco tutto|tutto|nient altro|terminato|a posto").matches(n)) return l
            val c = parseSpokenMoney(n)
            say = if (c == null || c == 0L) "Non ho capito il costo. Ripeti il materiale e il costo." else {
                l += Expense(0, day, costName(a), c); "${spokenMoney(c)}. Il prossimo? Oppure di' ecco tutto."
            }
        }
    }

    private suspend fun client(first: String?): Client? {
        var a = first ?: ask(if (d.clients.isEmpty()) "Per quale cliente? Dimmi il nome, oppure di' nessuno." else "Per quale cliente? Se non serve, di' nessuno.")
        while (true) {
            if (isNone(a)) return null
            val name = a.trim().replace(Regex("(?i)^(per|da|il cliente è|il cliente|cliente|si chiama|è)\\s+"), "")
            val l = d.find(name)
            if (l.size == 1) return l[0]
            if (l.size > 1) return choose(l)
            val new = title(name)
            if (yes("Non trovo $new. Lo aggiungo come nuovo cliente?")) { if (io.change { it.saveClient(Client(0, new)) }) return d.clients.last() else return null }
            a = ask("Ripeti il nome del cliente, oppure di' nessuno.")
        }
    }
    private suspend fun choose(l: List<Client>): Client? {
        val q = "Quale? ${l.joinToString(", oppure ") { it.name }}."
        var say = q
        while (true) { val a = ask(say); if (isNone(a)) return null; ordinal(norm(a), l.size)?.let { return l[it] }; l.filter { it in d.find(a) }.singleOrNull()?.let { return it }; l.find { norm(it.name) == norm(a) }?.let { return it }; say = "Non ho capito. $q" }
    }
    private suspend fun money(q: String): Long { var say = q; while (true) { parseSpokenMoney(norm(ask(say)))?.let { return it }; say = "Non ho capito l'importo. $q" } }

    private suspend fun pickWork(s: String, q: String): Work? {
        val day = parseDate(norm(s), io.today) ?: date("Di che giorno?")
        val all = d.works.filter { it.date == day }.sortedWith(compareBy({ it.start ?: 0 }, { it.id }))
        val who = d.clientsIn(norm(s))
        val l = all.filter { w -> who.any { it.id == w.clientId } }.ifEmpty { all }
        if (l.size <= 1) return l.firstOrNull()
        val list = l.withIndex().joinToString(". ") { (i, w) -> "${i + 1}: ${describe(w)}" }
        var say = "$q $list."
        while (true) { val a = ask(say, Card(long(day), l.mapIndexed { i, w -> "${i + 1}" to describe(w) }, "")); ordinal(norm(a), l.size)?.let { return l[it] }
            d.find(a).let { f -> l.filter { w -> f.any { it.id == w.clientId } } }.singleOrNull()?.let { return it }; say = "Dimmi il numero. $list." }
    }
    private fun describe(w: Work) = listOf(d.client(w.clientId)?.name ?: w.place.ifBlank { "senza cliente" }, spokenHours(w.minutes), w.desc).filter { it.isNotBlank() }.joinToString(", ")

    private suspend fun deleteWork(w: Work): String {
        val ok = yes("Elimino ${long(w.date)}, ${describe(w)}, con i suoi materiali?", Card("Elimina lavoro", listOf("Giorno" to long(w.date), "Lavoro" to describe(w), "Importo" to euro(w.cents)), "Elimina"))
        return if (ok && io.change { it.deleteWork(w.id) }) "Eliminato." else "Non ho eliminato niente."
    }

    // Materials that belong to a client or a place

    private suspend fun expense(s: String): String {
        val n = norm(s)
        val cents = parseSpokenMoney(digits(n).replace(Regex("\\b(il )?\\d{1,2} (${MONTHS.joinToString("|")})\\b"), ""))?.takeIf { it > 0 } ?: money("Quanto hai speso?")
        var c = d.clientsIn(n).let { if (it.size > 1) choose(it) else it.firstOrNull() }
        var p = d.places().firstOrNull { Regex("\\b${Regex.escape(norm(it))}\\b").containsMatchIn(n) }.orEmpty()
        val day = parseDate(n, io.today) ?: io.today
        if (c == null && p.isEmpty()) {
            c = client(null)
            while (c == null && p.isEmpty()) { val a = ask("Allora per quale luogo?"); if (!isNone(a)) p = place(a) }
        }
        var desc = Regex("(?i)\\bcomprato\\s+(.+)").find(s)?.groupValues?.get(1)?.let(::costName) ?: ask("Cosa hai comprato? Se non serve, di' salta.").let { if (isNone(it)) "Materiali" else first(it) }
        if (desc.isBlank()) desc = "Materiali"
        val e = Expense(0, day, desc, cents, null, c?.id, p)
        val ok = yes("${spokenMoney(cents)} di $desc, ${c?.name ?: p}, ${long(day)}. Salvo?", Card("Nuovi materiali", listOf("Giorno" to long(day), "Cosa" to desc, "Costo" to euro(cents), "Cliente" to (c?.name ?: "–"), "Luogo" to p.ifBlank { "–" }), edit = Screen.EditExpense(0, c?.let { Target.OfClient(it.id) } ?: Target.OfPlace(p), e)))
        return if (ok && io.change { it.saveExpense(e) }) "Salvato." else "Non ho salvato."
    }

    private suspend fun material(s: String, delete: Boolean): String {
        val day = parseDate(norm(s), io.today) ?: date("Di che giorno?")
        val l = d.expenses.filter { it.date == day && !it.round }
        if (l.isEmpty()) return "Non ci sono materiali in quel giorno."
        fun name(e: Expense) = "${e.desc}, ${spokenMoney(e.cents)}"
        var e = l.singleOrNull()
        while (e == null) e = ordinal(norm(ask("Quale? ${l.withIndex().joinToString(". ") { (i, x) -> "${i + 1}: ${name(x)}" }}.", Card(long(day), l.mapIndexed { i, x -> "${i + 1}" to "${x.desc}, ${euro(x.cents)}" }, ""))), l.size)?.let { l[it] }
        if (delete) return if (yes("Elimino ${name(e)}?", Card("Elimina materiali", listOf("Giorno" to long(day), "Cosa" to e.desc, "Costo" to euro(e.cents)), "Elimina")) && io.change { it.deleteExpense(e.id) }) "Eliminato." else "Non ho eliminato niente."
        val c = money("${name(e)}. Qual è il costo giusto?")
        return if (yes("${e.desc}, da ${spokenMoney(e.cents)} a ${spokenMoney(c)}. Salvo?", Card("Modifica materiali", listOf("Cosa" to e.desc, "Prima" to euro(e.cents), "Adesso" to euro(c)))) && io.change { it.saveExpense(e.copy(cents = c)) }) "Salvato." else "Non ho salvato."
    }

    // Clients

    private suspend fun newClient(s: String): String {
        val given = Regex("(?i)cliente\\s+(?:che si chiama\\s+|di nome\\s+)?(.+)").find(s)?.groupValues?.get(1)
        var c = Client(0, title(given ?: ask("Come si chiama il cliente?")))
        val a = ask("Qual è il suo luogo o indirizzo? Se non serve, di' salta."); if (!isNone(a)) c = c.copy(place = place(a))
        return clientReview(c)
    }
    private suspend fun clientReview(start: Client): String {
        var c = start; var say = "Ho capito così."
        while (true) {
            val card = Card(if (c.id == 0L) "Nuovo cliente" else "Modifica cliente", listOf("Nome" to c.name, "Luogo" to c.place.ifBlank { "–" }, "Telefono" to c.phone.ifBlank { "–" }, "Tariffa" to (c.rate?.let { "${euro(it)}/h" } ?: "Predefinita")), edit = Screen.EditClient(c.id, c))
            val a = ask("$say ${listOf(c.name, c.place).filter { it.isNotBlank() }.joinToString(", ")}. Salvo, o cambio nome, luogo, telefono o tariffa?", card)
            say = "Va bene."
            val n = norm(a)
            fun after(w: String) = Regex("(?i)\\b(?:$w)\\W+(?:è\\s+)?(.+)").find(a)?.groupValues?.get(1)
            when {
                "nome" in n -> c = c.copy(name = title(after("nome") ?: ask("Qual è il nome?")))
                Regex("luogo|indirizzo|posto").containsMatchIn(n) -> c = c.copy(place = place(after("luogo|indirizzo|posto") ?: ask("Qual è il luogo?")))
                Regex("telefono|numero").containsMatchIn(n) -> c = c.copy(phone = (after("telefono|numero") ?: ask("Qual è il numero?")).filter { it.isDigit() || it == '+' })
                "tariffa" in n -> c = c.copy(rate = parseSpokenMoney(n) ?: money("Quanto all'ora?"))
                isYes(a) == true -> return if (io.change { it.saveClient(c) }) "Salvato." else "Non sono riuscito a salvare."
                isYes(a) == false -> say = "Dimmi cosa cambiare, oppure annulla."
                else -> say = "Non ho capito."
            }
        }
    }
    private suspend fun existing(s: String): Client {
        if (d.clients.isEmpty()) throw Cancelled()
        d.clientsIn(norm(s)).let { l -> if (l.size == 1) return l[0]; if (l.size > 1) return choose(l) ?: throw Cancelled() }
        while (true) { val l = d.find(ask("Quale cliente? ${if (d.clients.size <= 5) d.clients.joinToString { it.name } + "." else ""}")); if (l.size == 1) return l[0]; if (l.size > 1) choose(l)?.let { return it } }
    }
    private suspend fun editClient(s: String): String = clientReview(existing(s))
    private suspend fun deleteClient(s: String): String {
        val c = existing(s)
        return if (yes("Elimino ${c.name}? Le giornate restano, ma senza cliente.", Card("Elimina cliente", listOf("Nome" to c.name), "Elimina")) && io.change { it.deleteClient(c.id) }) "Eliminato." else "Non ho eliminato niente."
    }

    // Questions, payments and reports

    private suspend fun roundTo(s: String, exact: Long): Long {
        fun of(t: String, bare: Boolean): Long? { val n = digits(norm(t)); return when {
            "difetto" in n || "in basso" in n || "in giu" in n -> roundings(exact).firstOrNull()?.takeIf { it < exact }
            "eccesso" in n || "in alto" in n || "in su" in n -> roundings(exact).lastOrNull()
            bare -> parseSpokenMoney(n)
            else -> Regex("\\ba (\\d.*)").find(n)?.let { parseSpokenMoney(it.groupValues[1]) }
        }?.takeIf { it > 0 } }
        of(s, false)?.let { return it }
        var say = "Il totale è ${spokenMoney(exact)}. A quanto lo arrotondo? ${roundings(exact).joinToString(" o ") { spokenMoney(it) }}, oppure un altro importo."
        while (true) { of(ask(say), true)?.let { return it }; say = "Non ho capito l'importo. A quanto lo arrotondo?" }
    }
    private suspend fun round(s: String): String {
        val t = target(s); val r = d.report(t)
        if (r.exact <= 0) return "Per ${name(t)} non c'è niente da arrotondare."
        val v = roundTo(s, r.exact)
        return if (yes("Il totale di ${name(t)} passa da ${spokenMoney(r.exact)} a ${spokenMoney(v)}. Salvo?", Card("Arrotonda il totale", listOf("Per" to name(t), "Esatto" to euro(r.exact), "Arrotondato" to euro(v)))) && io.change { it.round(t, r, v) }) "Arrotondato." else "Non ho cambiato niente."
    }

    private suspend fun target(s: String): Target {
        val n = norm(s)
        fun place(t: String) = d.places().filter { norm(it) in t }.maxByOrNull { it.length }?.let { Target.OfPlace(it) }
        val l = d.clientsIn(n)
        if (l.size == 1) return Target.OfClient(l[0].id)
        if (l.size > 1) return Target.OfClient((choose(l) ?: throw Cancelled()).id)
        place(n)?.let { return it }
        if (d.clients.isEmpty() && d.places().isEmpty()) throw Cancelled()
        var say = "Per quale cliente o luogo?"
        while (true) {
            val a = ask(say); val f = d.find(a)
            if (f.size == 1) return Target.OfClient(f[0].id)
            if (f.size > 1) choose(f)?.let { return Target.OfClient(it.id) }
            place(norm(a))?.let { return it }
            d.places().filter { norm(a).length > 2 && norm(a) in norm(it) }.firstOrNull()?.let { return Target.OfPlace(it) }
            say = "Non lo trovo. Per quale cliente o luogo?"
        }
    }
    private fun name(t: Target) = when (t) { is Target.OfClient -> d.client(t.id)?.name.orEmpty(); is Target.OfPlace -> t.name }

    private suspend fun paid(s: String): String {
        val t = target(s); val r = d.report(t)
        if (r.due == 0L) return "${name(t)} non deve niente."
        val ok = yes("${name(t)} ha pagato ${spokenMoney(r.due)}?", Card("Segna come pagato", listOf("Per" to name(t), "Importo" to euro(r.due)), "Pagato"))
        val before = d.paymentsAsNow()
        return if (ok && io.change { it.setPaid(r, io.today) }) { undo = before; "Segnato come pagato. Se ho sbagliato, di' annulla." } else "Non ho cambiato niente."
    }
    private fun owed(): String {
        val l = d.clients.map { it.name to d.report(Target.OfClient(it.id)).due }.filter { it.second > 0 }.sortedByDescending { it.second }
        val none = d.report(null).due - l.sumOf { it.second }
        return if (l.isEmpty() && none == 0L) "Nessuno, è tutto pagato." else "Da incassare: " + (l.map { "${it.first}, ${spokenMoney(it.second)}" } + if (none > 0) listOf("senza cliente, ${spokenMoney(none)}") else emptyList()).joinToString("; ") + "."
    }

    private suspend fun report(s: String): String {
        val t = target(s)
        val p = period(norm(s)) ?: run { var a: Period? = null; var say = "Di che periodo? Tutto, questo mese o mese scorso."; while (a == null) { a = period(norm(ask(say))); say = "Di' tutto, questo mese o mese scorso." }; a!! }
        val r = p.range(io.today).let { (a, b) -> d.report(t, a, b) }
        if (r.works.isEmpty() && r.expenses.isEmpty()) return "Per ${name(t)} non c'è niente in quel periodo."
        val each = r.costs.size > 1 && yes("Vuoi i materiali elencati uno per uno? Se dici no, metto solo il totale.")
        io.report(t, p, each)
        throw Quit()
    }
    private fun period(n: String) = when { Regex("mese scorso|scorso mese|mese passato").containsMatchIn(n) -> Period.LAST; Regex("questo mese|mese corrente|del mese").containsMatchIn(n) -> Period.THIS; Regex("\\btutt|sempre|completo").containsMatchIn(n) -> Period.ALL; else -> null }

    private suspend fun totals(s: String): String {
        val n = norm(s); val day = parseDate(n, io.today); val p = period(n)
        val month = MONTHS.indexOfFirst { Regex("\\b$it\\b").containsMatchIn(n) }.takeIf { it >= 0 && day == null }
        val (a, b) = when {
            day != null -> day to day
            month != null -> YearMonth.of(io.today.year, month + 1).let { if (it.atDay(1) > io.today) it.minusYears(1) else it }.let { it.atDay(1) to it.atEndOfMonth() }
            "anno" in n -> LocalDate.of(io.today.year, 1, 1) to LocalDate.of(io.today.year, 12, 31)
            p != null -> p.range(io.today)
            else -> null to null
        }
        val c = d.clientsIn(n).firstOrNull()
        val place = if (c == null) d.places().filter { norm(it) in n }.maxByOrNull { it.length } else null
        // "Quante ore?" alone means this month
        val whole = c == null && place == null && a == null && p == null
        val r = if (whole) Period.THIS.range(io.today).let { (x, y) -> d.report(null, x, y) } else d.report(c?.let { Target.OfClient(it.id) } ?: place?.let { Target.OfPlace(it) }, a, b)
        return listOfNotNull(c?.name ?: place, if (whole) "questo mese" else null, spokenHours(r.minutes), "manodopera ${spokenMoney(r.labour)}", if (r.materials > 0) "materiali ${spokenMoney(r.materials)}" else null, if (r.materials > 0 || r.rounding != 0L) "totale ${spokenMoney(r.total)}" else null, if (r.due > 0) "da incassare ${spokenMoney(r.due)}" else null).joinToString(", ").replaceFirstChar { it.uppercase() } + "."
    }

    private fun read(s: String): String {
        val day = parseDate(norm(s), io.today) ?: io.today
        val l = d.works.filter { it.date == day }.sortedWith(compareBy({ it.start ?: 0 }, { it.id }))
        return if (l.isEmpty()) "${long(day)} non c'è niente." else "${long(day)}: ${l.joinToString(". ") { describe(it) }}. In tutto ${spokenHours(l.sumOf { it.minutes })}."
    }

    private suspend fun rate(s: String): String {
        val r = parseSpokenMoney(norm(s)) ?: money("Qual è la nuova tariffa oraria?")
        return if (yes("Tariffa predefinita di ${spokenMoney(r)} all'ora, per i nuovi lavori. Salvo?", Card("Tariffa predefinita", listOf("Prima" to (d.me.rate?.let(::euro) ?: "–"), "Adesso" to euro(r)))) && io.change { it.saveMe(it.me.copy(rate = r)) }) "Salvato." else "Non ho cambiato niente."
    }

    private fun place(s: String) = s.trim().trimEnd('.', ',').replace(Regex("(?i)^(in|a|al|alla|presso|da)\\s+"), "").let { p -> d.places().find { norm(it) == norm(p) } ?: title(p) }
}

// Understanding Italian

fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").replace(Regex("['’`]"), " ")
    .replace("€", " euro ").replace(Regex("(?<!\\d)[,.:;!?]|[,.:;!?](?!\\d)|[\"«»()]"), " ").replace(Regex("\\s+"), " ").trim()

fun isYes(s: String): Boolean? = norm(s).let { n -> when {
    Regex("^(si|ok|okay|va bene|certo|confermo|conferma|salva|salvalo|esatto|giusto|corretto|perfetto|d accordo|elimina|pagato|procedi)\\b").containsMatchIn(n) -> true
    Regex("^(no|non|sbagliato|aspetta)\\b").containsMatchIn(n) -> false
    else -> null
} }
fun isNone(s: String) = Regex("(no|nessun[oa]?|niente|nulla|salta|non serve|non c e|non c e stata|senza|vuoto|avanti|nessuna pausa|nessun cliente|nessun luogo|senza pausa|senza cliente|non ho speso( niente| nulla)?)").matches(norm(s))

private val WORDS = listOf("zero", "uno", "due", "tre", "quattro", "cinque", "sei", "sette", "otto", "nove", "dieci", "undici", "dodici", "tredici", "quattordici", "quindici", "sedici", "diciassette", "diciotto", "diciannove").withIndex().associate { it.value to it.index }
private val TENS = listOf("venti", "trenta", "quaranta", "cinquanta", "sessanta", "settanta", "ottanta", "novanta")
val MONTHS = listOf("gennaio", "febbraio", "marzo", "aprile", "maggio", "giugno", "luglio", "agosto", "settembre", "ottobre", "novembre", "dicembre")
private val DAYS = listOf("lunedi", "martedi", "mercoledi", "giovedi", "venerdi", "sabato", "domenica")

private fun number(t: String): Int? {
    WORDS[t]?.let { return it }
    if (t == "un" || t == "una") return 1
    Regex("(.+)mila(.*)").matchEntire(t)?.destructured?.let { (a, b) -> return (number(a) ?: return null) * 1000 + if (b.isEmpty()) 0 else number(b) ?: return null }
    if (t.startsWith("mille")) return 1000 + if (t.length == 5) 0 else number(t.drop(5)) ?: return null
    Regex("(due|tre|quattro|cinque|sei|sette|otto|nove)?cent(?:o(.*)|(ott.*))").matchEntire(t)?.destructured?.let { (a, b, c) -> val rest = b + c; return (if (a.isEmpty()) 1 else WORDS[a]!!) * 100 + if (rest.isEmpty()) 0 else number(rest)?.takeIf { it < 100 } ?: return null }
    TENS.forEachIndexed { i, w ->
        val v = (i + 2) * 10
        if (t.startsWith(w)) return v + if (t == w) 0 else WORDS[t.drop(w.length)]?.takeIf { it in 1..9 } ?: return null
        if (t == w.dropLast(1) + "uno" || t == w.dropLast(1) + "un") return v + 1
        if (t == w.dropLast(1) + "otto") return v + 8
    }
    return null
}

/** Number words become figures: "venticinque euro e cinquanta" is "25 euro e 50". */
fun digits(n: String): String = n.split(" ").mapIndexed { _, t -> number(t)?.toString() ?: t }.joinToString(" ").replace(Regex("\\b(\\d+)000 (\\d{1,3})\\b")) { "${it.groupValues[1].toInt() * 1000 + it.groupValues[2].toInt()}" }

private const val PART = "(?:[:.](\\d{2})| e (mezza|mezzo|1 quarto|3 quarti|\\d{1,2})(?!\\d| euro| cent)(?: minuti)?)?"
private fun part(a: String, b: String) = when { a.isNotEmpty() -> a.toInt(); b.isEmpty() -> 0; b.startsWith("mezz") -> 30; b == "1 quarto" -> 15; b == "3 quarti" -> 45; else -> b.toInt() }

/** "7 ore e mezza", "sette e 30", "7,5", "mezz'ora", "90 minuti". With [short], a bare number is minutes. */
fun parseSpokenHours(n: String, short: Boolean = false): Int? {
    val t = digits(n)
    Regex("\\b(\\d{1,4}) minut").find(t)?.takeIf { !Regex("\\bor[ae]\\b").containsMatchIn(t) }?.let { return it.groupValues[1].toInt().takeIf { m -> m in 1..1440 } }
    if (Regex("mezz ?ora").containsMatchIn(t) && !Regex("\\d+ or[ae] e mezz").containsMatchIn(t)) return 30
    if (Regex("^(1 |)(3 quarti d ora)").containsMatchIn(t)) return 45
    if (Regex("quarto d ora").containsMatchIn(t)) return 15
    val m = Regex("\\b(\\d{1,2})(?:,(\\d{1,2})|\\.(\\d)\\b)(?: or[ae])?").find(t)?.let { val f = it.groupValues[2] + it.groupValues[3]; (("${it.groupValues[1]}.$f").toDouble() * 60 + .5).toInt() }
        ?: Regex("\\b(\\d{1,2})( or[ae])?$PART(?! euro)").findAll(t).let { all -> all.firstOrNull { it.groupValues[2].isNotEmpty() } ?: all.firstOrNull() }?.let {
            if (short && it.groupValues[2].isEmpty() && it.groupValues[3].isEmpty()) return it.groupValues[1].toInt()
            it.groupValues[1].toInt() * 60 + part(it.groupValues[3], it.groupValues[4]).also { p -> if (p > 59) return null }
        }
    return m?.takeIf { it in 1..1440 }
}

private const val TIME = "(?:or[ae] )?(?:(\\d{1,2})$PART|(mezzogiorno|mezzanotte)$PART)"
/** "dalle 8 e 30 alle 17", "da mezzogiorno alle 6 di sera" */
fun parseSpan(n: String): Pair<Int, Int>? {
    val m = Regex("\\b(?:dalle|dall|dal|da|delle) $TIME(?: di mattina| del mattino| del pomeriggio| di sera)? (?:fino )?(?:alle|all|al|a) $TIME( di mattina| del mattino| del pomeriggio| di pomeriggio| di sera)?").find(digits(n)) ?: return null
    val g = m.groupValues
    fun time(i: Int): Int? = when (g[i + 3]) { "mezzogiorno" -> 720 + part(g[i + 4], g[i + 5]); "mezzanotte" -> part(g[i + 4], g[i + 5]); else -> g[i].toInt().takeIf { it <= 24 }?.let { it % 24 * 60 + part(g[i + 1], g[i + 2]) } }
    var a = time(1) ?: return null; var b = time(7) ?: return null
    if ((g[13].contains("pomeriggio") || g[13].contains("sera")) && b < 720) { b += 720; if (a < 7 * 60) a += 720 }
    // "Dalle 8 alle 5" is an ordinary day, "dalle 22 alle 6" is a night
    if (b <= a && b < 720 && b + 720 > a && a >= 5 * 60) b += 720
    return if (a == b) null else a to b
}
fun parsePause(n: String): Int? {
    val t = digits(n)
    if (Regex("senza pausa|nessuna pausa").containsMatchIn(t)) return 0
    return Regex("(?:con|meno|e|,)? ?((?:\\d{1,3}|mezz ?ora)(?: or[ae])?(?: e (?:mezza|1 quarto|\\d{1,2}))?(?: minuti)?) di pausa").find(t)?.let { parseSpokenHours(it.groupValues[1], true) }
        ?: Regex("\\bpausa (?:di |da )?((?:\\d{1,3}|mezz ?ora)(?: or[ae])?(?: e (?:mezza|1 quarto|\\d{1,2}))?(?: minuti)?)").find(t)?.let { parseSpokenHours(it.groupValues[1], true) }
}

/** "25 euro e 50", "25,50", "1.200", "venticinque" */
fun parseSpokenMoney(n: String): Long? {
    val t = digits(n)
    val num = "(\\d{1,3}(?:\\.\\d{3})+|\\d{1,7})(?:[,.](\\d{1,2})(?!\\d))?"
    val m = Regex("\\b$num euro(?: e (\\d{1,2})(?! or[ae]| ?%|\\d))?").find(t) ?: Regex("\\b$num(?: e (\\d{1,2}))?(?! ?(?:or[ae]|minut)\\b)\\b").find(t) ?: return null
    val (w, f, c) = m.destructured
    return w.replace(".", "").toLong() * 100 + when { f.isNotEmpty() -> f.padEnd(2, '0').toLong(); c.isNotEmpty() -> c.toLong(); else -> 0 }
}

/** Days are mostly in the past: a date without a year is the last one, unless it is only a few days away. */
fun parseDate(n: String, today: LocalDate): LocalDate? {
    val t = digits(n)
    if (Regex("altro ieri|altroieri|avantieri|ieri l altro").containsMatchIn(t)) return today.minusDays(2)
    if (Regex("\\bieri\\b").containsMatchIn(t)) return today.minusDays(1)
    if (Regex("\\b(oggi|stamattina|stasera|oggi pomeriggio)\\b").containsMatchIn(t)) return today
    if (Regex("dopodomani").containsMatchIn(t)) return today.plusDays(2)
    if (Regex("\\bdomani\\b").containsMatchIn(t)) return today.plusDays(1)
    Regex("\\b(\\d{1,2}|primo) (${MONTHS.joinToString("|")})(?: (?:del )?(\\d{4}))?").find(t)?.destructured?.let { (a, b, y) ->
        fun of(year: Int) = try { LocalDate.of(year, MONTHS.indexOf(b) + 1, if (a == "primo") 1 else a.toInt()) } catch (_: Exception) { null }
        if (y.isNotEmpty()) return of(y.toInt())
        return listOfNotNull(of(today.year + 1), of(today.year), of(today.year - 1)).firstOrNull { it <= today.plusDays(14) }
    }
    val i = DAYS.indexOfFirst { Regex("\\b$it\\b").containsMatchIn(t) }
    if (i >= 0) { val back = (today.dayOfWeek.value - 1 - i + 7) % 7; return today.minusDays(if (back == 0 && Regex("scors[oa]|passat[oa]").containsMatchIn(t)) 7L else back.toLong()) }
    Regex("(?:^|\\b(?:il|del|giorno) )(\\d{1,2}|primo)$").find(t)?.groupValues?.get(1)?.let { a ->
        val day = if (a == "primo") 1 else a.toInt()
        return (0L..2L).mapNotNull { k -> YearMonth.from(today).minusMonths(k).let { m -> if (day in 1..m.lengthOfMonth()) m.atDay(day) else null } }.firstOrNull { it <= today }
    }
    return null
}

private fun ordinal(n: String, size: Int): Int? {
    val i = listOf("prim", "second", "terz", "quart", "quint", "sest", "settim", "ottav").indexOfFirst { Regex("\\b$it[oa]\\b").containsMatchIn(n) }
    val k = if (i >= 0) i else if (Regex("\\bultim[oa]\\b").containsMatchIn(n)) size - 1 else (Regex("\\b(\\d{1,2})\\b").find(digits(n))?.groupValues?.get(1)?.toInt() ?: return null) - 1
    return k.takeIf { it in 0 until size }
}

private val COMMON = setOf("srl", "spa", "snc", "sas", "studio", "condominio", "ditta", "impresa", "societa", "della", "delle", "degli", "dello", "figli", "casa", "lavoro", "lavori", "cliente", "materiali")
private fun tokens(name: String) = norm(name).split(" ").filter { it.length >= 3 && it !in COMMON }

/** Clients named in a longer sentence. */
fun Data.clientsIn(n: String): List<Client> {
    fun word(w: String) = Regex("\\b${Regex.escape(w)}\\b").containsMatchIn(n)
    clients.filter { norm(it.name).isNotEmpty() && word(norm(it.name)) }.maxByOrNull { it.name.length }?.let { return listOf(it) }
    // Words of a place don't count: "via Rossi" is not Rossi
    val rest = places().map(::norm).filter { it.isNotEmpty() }.fold(n) { s, p -> s.replace(p, " ") }.replace(Regex("\\b(via|viale|corso|piazza) \\S+"), " ")
    val hits = clients.map { c -> c to tokens(c.name).count { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(rest) } }.filter { it.second > 0 }
    val best = hits.maxOfOrNull { it.second }
    return hits.filter { it.second == best }.map { it.first }
}

/** Clients that an answer may mean, forgiving small mistakes of the recogniser. */
fun Data.find(answer: String): List<Client> {
    val n = norm(answer)
    if (n.isEmpty()) return emptyList()
    clients.filter { norm(it.name) == n }.let { if (it.isNotEmpty()) return it }
    clientsIn(n).let { if (it.isNotEmpty()) return it }
    if (n.length >= 3) clients.filter { norm(it.name).startsWith(n) }.let { if (it.isNotEmpty()) return it }
    val scored = clients.map { c -> c to (listOf(norm(c.name)) + tokens(c.name)).minOf { distance(it, n) } }.filter { it.second <= n.length / 4 }
    val best = scored.minOfOrNull { it.second }
    return scored.filter { it.second == best }.map { it.first }
}

private fun distance(a: String, b: String): Int {
    var row = IntArray(b.length + 1) { it }
    a.forEachIndexed { i, x -> val next = IntArray(b.length + 1); next[0] = i + 1; b.forEachIndexed { j, y -> next[j + 1] = minOf(next[j] + 1, row[j + 1] + 1, row[j] + if (x == y) 0 else 1) }; row = next }
    return row[b.length]
}

private fun first(s: String) = s.trim().trimEnd('.').replaceFirstChar { it.uppercase() }
private fun title(s: String) = s.trim().trimEnd('.', ',').split(Regex("\\s+")).joinToString(" ") { w -> if (w.lowercase() in setOf("di", "del", "della", "dei", "delle", "e", "da", "in", "al", "alla")) w else w.replaceFirstChar { it.uppercase() } }.replaceFirstChar { it.uppercase() }
/** "cavo elettrico 20 euro" is "Cavo elettrico" */
private fun costName(s: String): String {
    val words = s.trim().split(Regex("\\s+"))
    val cut = words.indexOfFirst { w -> norm(w).let { it.firstOrNull()?.isDigit() == true || (it !in listOf("un", "una", "uno") && number(it) != null) } }
    return first((if (cut < 0) words else words.take(cut)).joinToString(" ").replace(Regex("(?i)[\\s,]+(a|per|da|di|costo|costa|costano|€)$"), "").trim(',', ' ')).ifBlank { "Materiali" }
}

fun spokenHours(m: Int): String = if (m == 0) "nessuna ora" else listOf(if (m / 60 == 0) "" else if (m / 60 == 1) "un'ora" else "${m / 60} ore", if (m % 60 == 0) "" else "${m % 60} minuti").filter { it.isNotEmpty() }.joinToString(" e ")
fun spokenMoney(c: Long): String = "${c / 100} euro" + if (c % 100 == 0L) "" else " e ${c % 100} centesimi"
