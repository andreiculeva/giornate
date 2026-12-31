package io.github.andreiculeva.giornate

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

// Money is in cents and time in minutes, so nothing is ever lost to decimals

data class Client(
    val id: Long, val name: String, val place: String = "", val phone: String = "", val email: String = "",
    val vat: String = "", val notes: String = "", val rate: Long? = null,
)

/** One job on one day. A day can have several, for different clients and places. */
data class Work(
    val id: Long, val date: LocalDate, val clientId: Long?, val place: String, val desc: String,
    val start: Int?, val end: Int?, val pause: Int, val minutes: Int,
    /** Kept on the job, so changing the default rate never changes the past. */
    val rate: Long?,
    /** The day it was paid, with its materials; null while still to be paid. */
    val paid: LocalDate? = null,
) {
    val cents get() = amount(minutes, rate ?: 0)
}

/** Belongs to one job ([workId]), or in general to a client, a place or both. */
data class Expense(val id: Long, val date: LocalDate, val desc: String, val cents: Long, val workId: Long? = null, val clientId: Long? = null, val place: String = "",
    /** Only for a cost of its own; the others follow their job. */
    val paid: LocalDate? = null,
    /** Not a cost: the difference, also negative, that makes a total round. */
    val round: Boolean = false)

/** The worker and their company. [logo] is a small picture in base64, so that the backup is a single file. */
data class Me(
    val rate: Long? = null, val name: String = "", val address: String = "", val phone: String = "", val email: String = "",
    val vat: String = "", val tax: String = "", val iban: String = "", val logo: String = "",
)

data class Data(
    val clients: List<Client> = emptyList(), val works: List<Work> = emptyList(), val expenses: List<Expense> = emptyList(),
    val me: Me = Me(), val nextId: Long = 1,
) {
    private val byId by lazy { works.associateBy { it.id } }
    fun client(id: Long?) = clients.find { it.id == id }
    fun rateFor(clientId: Long?) = client(clientId)?.rate ?: me.rate
    fun clientOf(e: Expense) = if (e.workId != null) byId[e.workId]?.clientId else e.clientId
    fun placeOf(e: Expense) = if (e.workId != null) byId[e.workId]?.place.orEmpty() else e.place

    fun isPaid(e: Expense) = (if (e.workId != null) byId[e.workId]?.paid else e.paid) != null
    fun setPaid(r: Report, day: LocalDate?): Data {
        val w = r.works.map { it.id }.toSet() + r.expenses.mapNotNull { it.workId }; val e = r.expenses.filter { it.workId == null }.map { it.id }.toSet()
        // What was already paid keeps its date
        return copy(works = works.map { if (it.id in w && (day == null || it.paid == null)) it.copy(paid = day) else it }, expenses = expenses.map { if (it.id in e && (day == null || it.paid == null)) it.copy(paid = day) else it })
    }

    /** Puts every payment back as it is now, leaving alone anything else that changes later. */
    fun paymentsAsNow(): (Data) -> Data {
        val w = works.associate { it.id to it.paid }; val e = expenses.associate { it.id to it.paid }
        return { d -> d.copy(works = d.works.map { if (it.id in w) it.copy(paid = w[it.id]) else it }, expenses = d.expenses.map { if (it.id in e) it.copy(paid = e[it.id]) else it }) }
    }

    /** Every place ever written, most recent spelling, most recent first. */
    fun places(): List<String> = (works.map { it.date to it.place } + expenses.map { it.date to placeOf(it) })
        .filter { it.second.isNotBlank() }.sortedByDescending { it.first }.map { it.second.trim() }.distinctBy(::key)

    fun saveClient(c: Client) = if (c.id == 0L) copy(clients = clients + c.copy(id = nextId), nextId = nextId + 1)
    else copy(clients = clients.map { if (it.id == c.id) c else it })

    /** The days stay, without a client. */
    fun deleteClient(id: Long) = copy(
        clients = clients.filter { it.id != id },
        works = works.map { if (it.clientId == id) it.copy(clientId = null) else it },
        expenses = expenses.filterNot { it.clientId == id && it.place.isBlank() }.map { if (it.clientId == id) it.copy(clientId = null) else it },
    )

    fun saveWork(w: Work, materials: List<Expense>): Data {
        var next = nextId
        val saved = if (w.id == 0L) w.copy(id = next++) else w
        val own = materials.map { it.copy(id = if (it.id == 0L) next++ else it.id, workId = saved.id, date = saved.date, clientId = null, place = "", paid = null) }
        return copy(works = works.filter { it.id != saved.id } + saved, expenses = expenses.filter { it.workId != saved.id } + own, nextId = next)
    }

    fun deleteWork(id: Long) = copy(works = works.filter { it.id != id }, expenses = expenses.filter { it.workId != id })
    fun saveExpense(e: Expense) = if (e.id == 0L) copy(expenses = expenses + e.copy(id = nextId), nextId = nextId + 1)
    else copy(expenses = expenses.map { if (it.id == e.id) e else it })
    fun deleteExpense(id: Long) = copy(expenses = expenses.filter { it.id != id })

    /** Jobs written before there was any rate take the first one that comes. */
    fun saveMe(m: Me) = copy(me = m).let { d -> d.copy(works = works.map { if (it.rate == null) it.copy(rate = d.rateFor(it.clientId)) else it }) }
}

enum class Period(val label: String) {
    ALL("Tutto"), THIS("Questo mese"), LAST("Mese scorso"), CUSTOM("Scegli date");
    fun range(today: LocalDate): Pair<LocalDate?, LocalDate?> = when (this) {
        THIS -> YearMonth.from(today).let { it.atDay(1) to it.atEndOfMonth() }
        LAST -> YearMonth.from(today).minusMonths(1).let { it.atDay(1) to it.atEndOfMonth() }
        else -> null to null
    }
}

sealed interface Target {
    data class OfClient(val id: Long) : Target
    data class OfPlace(val name: String) : Target
}

const val ROUNDING = "Arrotondamento"

data class Report(val works: List<Work>, val expenses: List<Expense>, val leftOut: List<Expense>, /** Still to be paid. */ val due: Long) {
    val minutes = works.sumOf { it.minutes }
    val labour = works.sumOf { it.cents }
    /** The real costs, without roundings. */
    val costs = expenses.filter { !it.round }
    val materials = costs.sumOf { it.cents }
    val rounding = expenses.sumOf { it.cents } - materials
    val total = labour + materials + rounding
    /** The total before the rounding made on the report itself; those of the single jobs stay. */
    val exact = total - expenses.filter { it.round && it.workId == null }.sumOf { it.cents }
    val noRate = works.count { it.rate == null }
}

/** Without a target, everything. */
fun Data.report(t: Target?, from: LocalDate? = null, to: LocalDate? = null): Report {
    fun inside(d: LocalDate) = (from == null || d >= from) && (to == null || d <= to)
    val w = works.filter { inside(it.date) && when (t) { null -> true; is Target.OfClient -> it.clientId == t.id; is Target.OfPlace -> key(it.place) == key(t.name) } }
        .sortedWith(compareBy({ it.date }, { it.start ?: 0 }, { it.id }))
    val (e, rest) = expenses.filter { inside(it.date) }.sortedWith(compareBy({ it.date }, { it.id })).partition {
        when (t) { null -> true; is Target.OfClient -> clientOf(it) == t.id; is Target.OfPlace -> key(placeOf(it)) == key(t.name) }
    }
    // Costs written only on a place this client also has (or the other way round): easy to forget, so they are pointed out
    val places = works.filter { t is Target.OfClient && it.clientId == t.id }.map { key(it.place) }.toSet() - ""
    val clients = works.filter { t is Target.OfPlace && key(it.place) == key(t.name) }.mapNotNull { it.clientId }.toSet()
    val left = rest.filter { !it.round && when (t) {
        null -> false
        is Target.OfClient -> clientOf(it) == null && key(placeOf(it)) in places
        is Target.OfPlace -> placeOf(it).isBlank() && clientOf(it) in clients
    } }
    // A rounding is not something to be paid by itself: it only lowers or raises what is still due
    val open = w.any { it.paid == null } || e.any { !it.round && !isPaid(it) }
    return Report(w, e, left, if (!open) 0 else (w.filter { it.paid == null }.sumOf { it.cents } + e.filterNot(::isPaid).sumOf { it.cents }).coerceAtLeast(0))
}

/** Makes the total of [r] come to [wanted]; null goes back to the exact one. */
fun Data.round(t: Target, r: Report, wanted: Long?): Data {
    val old = r.expenses.filter { it.round && it.workId == null }.map { it.id }.toSet()
    val clean = copy(expenses = expenses.filter { it.id !in old })
    if (wanted == null || wanted == r.exact) return clean
    val day = (r.works.map { it.date } + r.costs.map { it.date }).maxOrNull() ?: return clean
    val clients = (r.works.map { it.clientId } + r.costs.map(::clientOf)).distinct()
    val places = (r.works.map { it.place } + r.costs.map(::placeOf)).filter { it.isNotBlank() }.distinctBy(::key)
    val paid = if (r.due == 0L) (r.works.mapNotNull { it.paid } + r.costs.mapNotNull { it.paid }).maxOrNull() else null
    return clean.saveExpense(when (t) {
        is Target.OfClient -> Expense(0, day, ROUNDING, wanted - r.exact, null, t.id, places.singleOrNull().orEmpty(), paid, true)
        is Target.OfPlace -> Expense(0, day, ROUNDING, wanted - r.exact, null, clients.singleOrNull(), t.name, paid, true)
    })
}

/** Down and up to the ten: 233,33 gives 230 and 240. */
fun roundings(cents: Long): List<Long> = (cents / 1000 * 1000).let { listOf(it, it + 1000) }.filter { it > 0 && cents % 1000 != 0L }

fun key(place: String) = place.trim().lowercase(Locale.ITALY).replace(Regex("\\s+"), " ")

fun amount(minutes: Int, rate: Long): Long = BigDecimal(minutes).multiply(BigDecimal(rate)).divide(BigDecimal(60), 0, RoundingMode.HALF_UP).toLong()

/** Minutes between two times; an end before the start is the next day. */
fun worked(start: Int, end: Int, pause: Int) = ((end - start + 1440) % 1440 - pause).coerceAtLeast(0)

/** "25", "25,5", "25.50", "1.200,50" */
fun parseMoney(s: String): Long? {
    val t = s.replace("€", "").replace(" ", "").let {
        when {
            ',' in it -> it.replace(".", "").replace(',', '.')
            Regex("""\d{1,3}(\.\d{3})+""").matches(it) -> it.replace(".", "")
            else -> it
        }
    }
    if (!Regex("""\d{1,8}(\.\d{0,2})?|\.\d{1,2}""").matches(t)) return null
    return BigDecimal(t.trimEnd('.')).movePointRight(2).toLong()
}

/** "8", "7,5", "7.5", "7:30" */
fun parseHours(s: String): Int? {
    val t = s.trim().replace(',', '.')
    val m = Regex("""(\d{1,2}):([0-5]\d)""").matchEntire(t)?.destructured?.let { (h, m) -> h.toInt() * 60 + m.toInt() }
        ?: if (Regex("""\d{1,2}(\.\d{0,2})?|\.\d{1,2}""").matches(t)) (BigDecimal(t.trimEnd('.')) * BigDecimal(60)).setScale(0, RoundingMode.HALF_UP).toInt() else null
    return m?.takeIf { it in 1..1440 }
}

fun euro(cents: Long) = (if (cents < 0) "−" else "") + "€ " + kotlin.math.abs(cents).let { String.format(Locale.ITALY, "%,d,%02d", it / 100, it % 100) }
fun plain(cents: Long) = if (cents % 100 == 0L) "${cents / 100}" else String.format(Locale.ITALY, "%d,%02d", cents / 100, cents % 100)
fun hours(min: Int) = if (min % 60 == 0) "${min / 60} h" else "${min / 60} h ${"%02d".format(min % 60)}"
fun hoursField(min: Int) = if (min % 60 == 0) "${min / 60}" else "${min / 60}:${"%02d".format(min % 60)}"
fun clock(min: Int) = "%02d:%02d".format(min / 60, min % 60)
fun times(w: Work) = if (w.start != null && w.end != null) "${clock(w.start)}–${clock(w.end)}" + (if (w.pause > 0) ", pausa ${w.pause} min" else "") else ""
private val SHORT = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val LONG = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALY)
private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ITALY)
fun short(d: LocalDate): String = d.format(SHORT)
fun long(d: LocalDate) = d.format(LONG).replaceFirstChar { it.titlecase(Locale.ITALY) }
fun monthName(m: java.time.YearMonth) = m.format(MONTH).replaceFirstChar { it.titlecase(Locale.ITALY) }

fun Data.toJson(): String = JSONObject().put("app", "giornate").put("version", 1).put("nextId", nextId)
    .put("me", JSONObject().put("rate", me.rate).put("name", me.name).put("address", me.address).put("phone", me.phone).put("email", me.email).put("vat", me.vat).put("tax", me.tax).put("iban", me.iban).put("logo", me.logo))
    .put("clients", JSONArray(clients.map { JSONObject().put("id", it.id).put("name", it.name).put("place", it.place).put("phone", it.phone).put("email", it.email).put("vat", it.vat).put("notes", it.notes).put("rate", it.rate) }))
    .put("works", JSONArray(works.map { JSONObject().put("id", it.id).put("date", "${it.date}").put("client", it.clientId).put("place", it.place).put("desc", it.desc).put("start", it.start).put("end", it.end).put("pause", it.pause).put("minutes", it.minutes).put("rate", it.rate).put("paid", it.paid?.toString()) }))
    .put("expenses", JSONArray(expenses.map { JSONObject().put("id", it.id).put("date", "${it.date}").put("desc", it.desc).put("cents", it.cents).put("work", it.workId).put("client", it.clientId).put("place", it.place).put("paid", it.paid?.toString()).put("round", if (it.round) true else null) }))
    .toString()

fun parseData(json: String): Data {
    val o = JSONObject(json)
    require(o.optString("app") == "giornate") { "Non è una copia di Giornate" }
    fun JSONObject.num(k: String) = if (has(k) && !isNull(k)) getLong(k) else null
    fun JSONObject.day(k: String) = if (has(k) && !isNull(k)) LocalDate.parse(getString(k)) else null
    fun <T> list(k: String, f: (JSONObject) -> T) = o.getJSONArray(k).let { a -> List(a.length()) { f(a.getJSONObject(it)) } }
    val m = o.getJSONObject("me")
    return Data(
        list("clients") { Client(it.getLong("id"), it.getString("name"), it.optString("place"), it.optString("phone"), it.optString("email"), it.optString("vat"), it.optString("notes"), it.num("rate")) },
        list("works") { Work(it.getLong("id"), LocalDate.parse(it.getString("date")), it.num("client"), it.optString("place"), it.optString("desc"), it.num("start")?.toInt(), it.num("end")?.toInt(), it.optInt("pause"), it.getInt("minutes"), it.num("rate"), it.day("paid")) },
        list("expenses") { Expense(it.getLong("id"), LocalDate.parse(it.getString("date")), it.optString("desc"), it.getLong("cents"), it.num("work"), it.num("client"), it.optString("place"), it.day("paid"), it.optBoolean("round")) },
        Me(m.num("rate"), m.optString("name"), m.optString("address"), m.optString("phone"), m.optString("email"), m.optString("vat"), m.optString("tax"), m.optString("iban"), m.optString("logo")), o.getLong("nextId"),
    )
}
