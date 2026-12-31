package io.github.andreiculeva.giornate

import java.time.LocalDate
import kotlin.test.*

class ModelTest {
    private val d1 = LocalDate.of(2026, 12, 1)
    private val d2 = LocalDate.of(2027, 1, 5)
    private fun work(client: Long?, place: String, min: Int, rate: Long?, date: LocalDate = d1) = Work(0, date, client, place, "x", null, null, 0, min, rate)
    private val base = Data(me = Me(rate = 2000)).saveClient(Client(0, "Rossi")).saveClient(Client(0, "Bianchi", rate = 3000))
    private val rossi = base.clients[0].id
    private val bianchi = base.clients[1].id

    @Test fun money() {
        mapOf("25" to 2500L, "25,5" to 2550L, "25.50" to 2550L, "1.200,50" to 120050L, "1.200" to 120000L, "0,05" to 5L, "€ 12" to 1200L, "12," to 1200L).forEach { (s, c) -> assertEquals(c, parseMoney(s), s) }
        listOf("", "abc", "1,234", "-5", "1,2,3").forEach { assertNull(parseMoney(it), it) }
        assertEquals("€ 1.200,50", euro(120050)); assertEquals("€ 0,05", euro(5))
    }
    @Test fun hourInput() {
        mapOf("8" to 480, "7,5" to 450, "7.5" to 450, "7:30" to 450, "0,25" to 15, "24" to 1440).forEach { (s, m) -> assertEquals(m, parseHours(s), s) }
        listOf("", "0", "25", "7:75", "x").forEach { assertNull(parseHours(it), it) }
        assertEquals("7 h 30", hours(450)); assertEquals(450, parseHours(hoursField(450)))
    }
    @Test fun clockTimes() { assertEquals(480, worked(480, 1020, 60)); assertEquals(480, worked(1320, 360, 0)); assertEquals(0, worked(480, 500, 60)) }
    @Test fun amountsRoundToTheCent() { assertEquals(18750, amount(450, 2500)); assertEquals(833, amount(20, 2500)); assertEquals(1667, amount(40, 2500)) }

    @Test fun twoClientsInOneDay() {
        val d = base.saveWork(work(rossi, "Milano", 240, 2000), emptyList()).saveWork(work(bianchi, "Como", 180, 3000), emptyList())
        assertEquals(8000, d.report(Target.OfClient(rossi)).total); assertEquals(9000, d.report(Target.OfClient(bianchi)).total)
        assertEquals(9000, d.report(Target.OfPlace(" como ")).total)
    }
    @Test fun allThreeKindsOfExpense() {
        val d = base.saveWork(work(rossi, "Milano", 60, 2000), listOf(Expense(0, d1, "viti", 500)))
            .saveExpense(Expense(0, d1, "ponteggio", 10000, clientId = rossi))
            .saveExpense(Expense(0, d1, "sabbia", 3000, place = "Milano"))
        val c = d.report(Target.OfClient(rossi))
        assertEquals(10500, c.materials); assertEquals(listOf("sabbia"), c.leftOut.map { it.desc })
        val p = d.report(Target.OfPlace("milano"))
        assertEquals(3500, p.materials); assertEquals(listOf("ponteggio"), p.leftOut.map { it.desc })
    }
    @Test fun expenseOnClientAndPlaceIsInBoth() {
        val d = base.saveExpense(Expense(0, d1, "vernice", 700, clientId = rossi, place = "Milano"))
        assertEquals(700, d.report(Target.OfClient(rossi)).total); assertEquals(700, d.report(Target.OfPlace("Milano")).total)
    }
    @Test fun periodIncludesItsEnds() {
        val d = base.saveWork(work(rossi, "", 60, 2000, d1), emptyList()).saveWork(work(rossi, "", 60, 2000, d2), listOf(Expense(0, d1, "a", 1)))
        assertEquals(1, d.report(Target.OfClient(rossi), d1, d1).works.size)
        d.report(Target.OfClient(rossi), d2, d2).let { assertEquals(1, it.works.size); assertEquals(1, it.materials) }
        assertEquals(2, d.report(Target.OfClient(rossi)).works.size)
    }
    @Test fun changingTheDefaultRateLeavesThePast() {
        val d = base.saveWork(work(rossi, "", 60, 2000), emptyList()).saveWork(work(rossi, "", 60, null), emptyList()).saveMe(Me(rate = 5000))
        assertEquals(listOf<Long?>(2000, 5000), d.works.map { it.rate })
        assertEquals(3000, d.rateFor(bianchi)); assertEquals(5000, d.rateFor(rossi))
    }
    @Test fun editingAJobReplacesItsMaterials() {
        val a = base.saveWork(work(rossi, "", 60, 2000), listOf(Expense(0, d1, "a", 1), Expense(0, d1, "b", 2)))
        val b = a.saveWork(a.works[0].copy(clientId = bianchi), a.expenses.take(1))
        assertEquals(1, b.works.size); assertEquals(listOf("a"), b.expenses.map { it.desc }); assertEquals(1, b.report(Target.OfClient(bianchi)).materials)
        assertTrue(b.deleteWork(b.works[0].id).expenses.isEmpty())
    }
    @Test fun deletingAClientKeepsTheDays() {
        val d = base.saveWork(work(rossi, "Milano", 60, 2000), emptyList()).deleteClient(rossi)
        assertNull(d.works[0].clientId); assertEquals(2000, d.report(Target.OfPlace("Milano")).total)
    }
    @Test fun backupComesBackIdentical() {
        val d = base.saveWork(Work(0, d1, rossi, "Città \"alta\"", "àè\nriga", 480, 1020, 60, 480, 2550), listOf(Expense(0, d1, "è", 99))).saveWork(work(null, "", 5, null), emptyList())
        assertEquals(d, parseData(d.toJson())); assertFails { parseData("{}") }
    }
    @Test fun placesAreNotRepeated() {
        val d = base.saveWork(work(rossi, "milano ", 60, 1, d1), emptyList()).saveWork(work(rossi, "Milano", 60, 1, d2), emptyList())
        assertEquals(listOf("Milano"), d.places())
    }

    @Test fun rounding() {
        assertEquals(listOf(23000L, 24000L), roundings(23333)); assertEquals(emptyList(), roundings(23000)); assertEquals(listOf(1000L), roundings(420)); assertEquals("−€ 3,33", euro(-333))
        val t = Target.OfClient(rossi); var d = base.saveWork(work(rossi, "Casa", 700, 2000), listOf(Expense(0, d1, "Viti", 100)))
        fun r() = d.report(t)
        assertEquals(23433, r().total)
        d = d.round(t, r(), 23000); assertEquals(23000, r().total); assertEquals(23000, r().due); assertEquals(-433, r().rounding); assertEquals(100, r().materials); assertEquals(23433, r().exact)
        // Again replaces, does not add up; the place of that job agrees; a copy keeps it
        d = d.round(t, r(), 24000); assertEquals(24000, r().total); assertEquals(24000, d.report(Target.OfPlace("casa")).total); assertEquals(d, parseData(d.toJson()))
        d = d.setPaid(r(), d1); assertEquals(0, r().due)
        // Paid job by job: the rounding alone is never due
        d = d.setPaid(r(), null).round(t, r(), 23000); d = d.setPaid(Report(d.works, emptyList(), emptyList(), 0), d1); assertEquals(0, r().due)
        d = d.round(t, r(), null); assertEquals(23433, r().total); assertEquals(1, d.expenses.size)
    }
}
