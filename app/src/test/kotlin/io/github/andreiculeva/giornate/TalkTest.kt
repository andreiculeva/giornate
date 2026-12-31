package io.github.andreiculeva.giornate

import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import kotlin.test.*

class TalkTest {
    private val today = LocalDate.of(2026, 12, 31) // Thursday
    private val base = Data(me = Me(rate = 2000)).saveClient(Client(0, "Bianchi Srl", "Via Roma 5", rate = 2550)).saveClient(Client(0, "Anna Verdi")).saveClient(Client(0, "Mario Rossi")).saveClient(Client(0, "Luca Rossi"))

    private class Fake(override var data: Data, override val today: LocalDate, val answers: MutableList<String>) : Io {
        val said = mutableListOf<String>(); val cards = mutableListOf<Card?>(); var report: Triple<Target, Period, Boolean>? = null
        override suspend fun ask(s: String, card: Card?): String { said += s; cards += card; check(said.size < 60) { "loop: ${said.takeLast(4)}" }; return if (answers.isEmpty()) "chiudi" else answers.removeAt(0) }
        override fun change(f: (Data) -> Data): Boolean { data = f(data); return true }
        override fun report(t: Target, p: Period, each: Boolean) { report = Triple(t, p, each) }
    }
    private fun talk(vararg a: String, data: Data = base) = Fake(data, today, a.toMutableList()).also { runBlocking { Talk(it).run() }; assertTrue(it.answers.isEmpty(), "left ${it.answers} after ${it.said}") }

    @Test fun hours() = mapOf("8" to 480, "otto" to 480, "8 ore" to 480, "Otto ore." to 480, "sette e mezza" to 450, "7 ore e mezza" to 450, "7 ore e 30" to 450, "sette ore e trenta minuti" to 450, "7,5" to 450, "7.5 ore" to 450, "7:30" to 450, "un'ora" to 60,
        "un'ora e mezza" to 90, "mezz'ora" to 30, "due ore e un quarto" to 135, "90 minuti" to 90, "ho lavorato 6 ore" to 360, "tre quarti d'ora" to 45, "25 ore" to null, "boh" to null).forEach { (s, m) -> assertEquals(m, parseSpokenHours(norm(s)), s) }
    @Test fun spans() = mapOf("dalle 8 alle 17" to (480 to 1020), "dalle otto e mezza alle diciassette" to (510 to 1020), "dalle 8:30 alle 12:15" to (510 to 735), "dalle 8 alle 5" to (480 to 1020), "dalle 22 alle 6" to (1320 to 360), "da mezzogiorno alle 6 di sera" to (720 to 1080),
        "dalle 2 alle 6 del pomeriggio" to (840 to 1080), "dall'una alle cinque" to (60 to 300), "dalle 9 all'una" to (540 to 780), "dalle ore 7 alle ore 16" to (420 to 960), "8 ore" to null).forEach { (s, m) -> assertEquals(m, parseSpan(norm(s)), s) }
    @Test fun pauses() = mapOf("dalle 8 alle 17 con un'ora di pausa" to 60, "dalle 8 alle 17 con 30 minuti di pausa" to 30, "con mezz'ora di pausa" to 30, "pausa di 45 minuti" to 45, "senza pausa" to 0, "dalle 8 alle 17" to null).forEach { (s, m) -> assertEquals(m, parsePause(norm(s)), s) }
    @Test fun money() = mapOf("25 euro e 50" to 2550L, "venticinque euro e cinquanta" to 2550L, "25,50" to 2550L, "€ 25,5" to 2550L, "25,50 €" to 2550L, "1.200 euro" to 120000L, "mille duecento euro" to 120000L, "milleduecento" to 120000L, "centoventotto euro" to 12800L, "trentuno" to 3100L, "duemilacinquecento euro" to 250000L,
        "42.90" to 4290L, "3 euro e 5 centesimi" to 305L, "niente" to null).forEach { (s, m) -> assertEquals(m, parseSpokenMoney(norm(s)), s) }
    @Test fun dates() = mapOf("oggi" to today, "ieri" to today.minusDays(1), "l'altro ieri" to today.minusDays(2), "lunedì" to LocalDate.of(2026, 12, 28), "giovedì" to today, "giovedì scorso" to today.minusDays(7), "venerdì" to LocalDate.of(2026, 12, 25), "12 dicembre" to LocalDate.of(2026, 12, 12), "il dodici dicembre" to LocalDate.of(2026, 12, 12),
        "primo novembre" to LocalDate.of(2026, 11, 1), "5 gennaio" to LocalDate.of(2027, 1, 5), "20 gennaio" to LocalDate.of(2026, 1, 20), "3 marzo 2025" to LocalDate.of(2025, 3, 3), "il 12" to LocalDate.of(2026, 12, 12), "31 novembre" to null, "8 ore" to null).forEach { (s, m) -> assertEquals(m, parseDate(norm(s), today), s) }

    @Test fun oneSentence() {
        val t = talk("Ieri ho lavorato da Bianchi dalle 8 alle 17 con un'ora di pausa", "salva"); val w = t.data.works.single()
        assertEquals(today.minusDays(1), w.date); assertEquals(480, w.minutes); assertEquals(480, w.start); assertEquals(base.clients[0].id, w.clientId); assertEquals("Via Roma 5", w.place); assertEquals(2550, w.rate)
        val c = t.cards[1]!!; assertTrue("Cliente" to "Bianchi Srl" in c.rows); assertEquals(480, (c.edit as Screen.EditWork).draft!!.work.minutes)
    }
    @Test fun oneSentenceWithMaterials() { val t = talk("Aggiungi lavoro per Anna Verdi 8 ore e 30 euro di materiali", "sì"); assertEquals(480, t.data.works.single().minutes); assertEquals(3000, t.data.expenses.single().cents) }
    @Test fun halfHoursAreNotMoney() { val t = talk("oggi 7 ore e 30 in via Milano 12", "salva"); assertEquals(450, t.data.works.single().minutes); assertEquals("Via Milano 12", t.data.works.single().place.replaceFirstChar { it.uppercase() }); assertEquals(0, t.data.expenses.size) }
    @Test fun guided() {
        val t = talk("aggiungi lavoro", "ieri", "bianchi", "sì", "dalle otto alle diciassette", "un'ora", "posa cavi", "elenco", "cavo elettrico 20 euro", "viti a 5 euro e 10", "ecco tutto", "va bene"); val w = t.data.works.single()
        assertEquals("Posa cavi", w.desc); assertEquals(480, w.minutes); assertEquals(listOf("Cavo elettrico" to 2000L, "Viti" to 510L), t.data.expenses.map { it.desc to it.cents })
    }
    @Test fun guidedSkippingAll() { val t = talk("aggiungi lavoro", "oggi", "nessuno", "salta", "otto", "salta", "niente", "sì"); val w = t.data.works.single(); assertNull(w.clientId); assertEquals("", w.place + w.desc); assertEquals(2000, w.rate) }
    @Test fun goingBack() { val t = talk("aggiungi lavoro", "oggi", "indietro", "ieri", "nessuno", "salta", "8", "salta", "niente", "sì"); assertEquals(today.minusDays(1), t.data.works.single().date) }
    @Test fun changeInSummary() {
        val t = talk("oggi 8 ore da Bianchi", "no", "cliente", "anna verdi", "ore", "sette e mezza", "tariffa 30 euro", "materiali 12 euro", "descrizione tinteggiatura", "luogo Via Po 3", "ieri", "salva"); val w = t.data.works.single()
        assertEquals(base.clients[1].id, w.clientId); assertEquals(450, w.minutes); assertEquals(3000, w.rate); assertEquals("Tinteggiatura", w.desc); assertEquals("Via Po 3", w.place); assertEquals(today.minusDays(1), w.date); assertEquals(1200, t.data.expenses.single().cents)
    }
    @Test fun cancelSavesNothing() { assertEquals(0, talk("oggi 8 ore", "annulla").data.works.size) }
    @Test fun ambiguousClient() { val t = talk("oggi 8 ore da Rossi", "il secondo", "salva"); assertEquals("Luca Rossi", t.data.client(t.data.works.single().clientId)!!.name) }
    @Test fun unknownClientIsAdded() { val t = talk("oggi 8 ore per Carlo Neri", "sì", "salva"); assertEquals("Carlo Neri", t.data.client(t.data.works.single().clientId)!!.name) }
    @Test fun misheardClient() { val t = talk("aggiungi lavoro", "oggi", "bianchi", "sì", "8", "salta", "niente", "sì"); assertEquals(base.clients[0].id, t.data.works.single().clientId) }
    private val filled = talk("oggi 8 ore da Bianchi", "salva", "oggi 2 ore per Anna Verdi", "salva").data
    @Test fun editAndDelete() {
        assertEquals(setOf(480, 180), talk("modifica il lavoro di oggi", "il secondo", "3 ore", "salva", data = filled).data.works.map { it.minutes }.toSet())
        assertEquals(listOf(480), talk("elimina il lavoro di oggi", "anna", "sì", data = filled).data.works.map { it.minutes })
        assertEquals(2, talk("elimina il lavoro di oggi", "2", "no", data = filled).data.works.size)
    }
    @Test fun payments() {
        val t = talk("Bianchi ha pagato", "sì", "chi deve pagare", data = filled); assertEquals(today, t.data.works.first { it.clientId == base.clients[0].id }.paid)
        assertEquals(4000, t.data.report(null).due); assertTrue("Anna Verdi, 40 euro" in t.said.last()); assertFalse("Bianchi" in t.said.last())
    }
    @Test fun undoPayment() {
        assertEquals(filled.report(null).due, talk("Bianchi ha pagato", "sì", "annulla", data = filled).data.report(null).due)
        val paid = talk("Bianchi ha pagato", "sì", data = filled).data; assertEquals(4000, paid.report(null).due)
        assertEquals(24400, talk("annulla il pagamento", "bianchi", "sì", data = paid).data.report(null).due)
        assertEquals(4000, talk("annulla", "cosa ho fatto oggi", data = paid).data.report(null).due)
    }
    @Test fun roundByVoice() {
        val t = talk("oggi 7 ore da Bianchi", "arrotonda a 180 euro", "salva"); assertEquals(18000, t.data.report(null).total); assertEquals(150, t.data.report(null).rounding)
        assertEquals(17000, talk("oggi 7 ore da Bianchi", "arrotonda", "per difetto", "salva").data.report(null).total)
        assertEquals(20400, talk("oggi 7 ore da Bianchi", "arrotonda a 180 euro", "8 ore", "salva").data.report(null).total)
        assertEquals(20000, talk("arrotonda Bianchi a 200", "sì", data = filled).data.report(Target.OfClient(base.clients[0].id)).total)
        assertEquals(21000, talk("arrotonda il totale di Bianchi", "duecentodieci", "sì", data = filled).data.report(Target.OfClient(base.clients[0].id)).total)
    }
    @Test fun questions() {
        assertTrue("In tutto 10 ore" in talk("cosa ho fatto oggi", data = filled).said.last()); assertTrue("10 ore" in talk("quante ore questo mese", data = filled).said.last())
        assertTrue("204 euro" in talk("quanto ho guadagnato da Bianchi", data = filled).said.last()); assertTrue("essuna ora" in talk("quante ore a novembre", data = filled).said.last())
    }
    @Test fun reports() { assertEquals(Triple(Target.OfClient(base.clients[0].id), Period.THIS, false), talk("crea report per Bianchi", "questo mese", data = filled).report); assertEquals(Period.ALL, talk("report completo di via roma 5", data = filled).report!!.second) }
    @Test fun clients() {
        val t = talk("nuovo cliente", "carlo neri", "via Po 1", "tariffa 28 euro", "salva"); val c = t.data.clients.last(); assertEquals(listOf("Carlo Neri", "Via Po 1", 2800L), listOf(c.name, c.place, c.rate))
        assertEquals("333123", talk("modifica cliente Anna Verdi", "telefono 333 123", "salva").data.clients[1].phone); assertEquals(3, talk("elimina cliente Anna Verdi", "sì").data.clients.size)
    }
    @Test fun expenses() { val e = talk("aggiungi materiali", "42 euro e 90", "bianchi", "quadro elettrico", "sì").data.expenses.single(); assertEquals(listOf(4290L, "Quadro elettrico", base.clients[0].id), listOf(e.cents, e.desc, e.clientId)) }
    @Test fun rate() { assertEquals(2200, talk("cambia tariffa", "ventidue euro", "sì").data.me.rate); assertEquals(2200, talk("tariffa 22 euro", "sì").data.me.rate) }
    @Test fun helpRepeatAndNonsense() { val t = talk("aiuto", "ripeti", "blu elefante"); assertTrue("Aggiungi lavoro" in t.said[1]); assertTrue("Non ho capito" in t.said[3]) }
    @Test fun emptyData() { val e = Data(); talk("crea report", data = e); talk("chi deve pagare", data = e); talk("elimina cliente", data = e); talk("modifica lavoro", "oggi", data = e); talk("bianchi ha pagato", data = e) }
}
