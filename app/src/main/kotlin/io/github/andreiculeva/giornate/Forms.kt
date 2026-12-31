package io.github.andreiculeva.giornate

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MATERIALS = "Materiali"

private data class Material(val id: Long, val desc: String, val amount: String)

private data class WorkForm(
    val date: LocalDate, val clientId: Long?, val place: String, val desc: String, val byTime: Boolean, val hours: String,
    val start: Int?, val end: Int?, val pause: String, val rate: String, val materials: List<Material>,
    /** Materials written one by one instead of as a single figure. */
    val each: Boolean,
    val paid: LocalDate? = null,
    /** The exact total and the one wanted instead; when the exact one changes, this no longer counts. */
    val round: Pair<Long, Long>? = null,
) {
    val rest get() = if (pause.isBlank()) 0 else pause.trim().toIntOrNull()
    val minutes get() = if (!byTime) parseHours(hours) else if (start != null && end != null && rest != null) worked(start, end, rest!!).takeIf { it > 0 } else null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditWork(store: Store, s: Screen.EditWork) {
    val old = remember { store.data.works.find { it.id == s.id } }
    fun rateText(client: Long?) = store.data.rateFor(client)?.let(::plain).orEmpty()
    val first = remember {
        val draft = s.draft ?: old?.let { o -> WorkDraft(o, store.data.expenses.filter { it.workId == o.id }) }
        if (draft != null) draft.work.let { old -> WorkForm(old.date, old.clientId, old.place, old.desc, old.start != null, if (old.start != null || old.minutes == 0) "" else hoursField(old.minutes), old.start, old.end, if (old.pause > 0) "${old.pause}" else "", old.rate?.let(::plain).orEmpty(),
            draft.materials.filter { !it.round }.map { Material(it.id, it.desc, plain(it.cents)) }, draft.materials.filter { !it.round }.let { l -> l.size > 1 || l.any { it.desc != MATERIALS } }, old.paid,
            draft.materials.find { it.round }?.let { e -> (old.cents + draft.materials.filter { !it.round }.sumOf { it.cents }).let { it to it + e.cents } }) }
        else {
            // Someone who writes times keeps writing times
            val last = store.data.works.maxByOrNull { it.id }
            WorkForm(s.date, s.clientId, s.place.ifEmpty { store.data.client(s.clientId)?.place.orEmpty() }, "", last?.start != null, "", null, null, "", rateText(s.clientId), emptyList(), false)
        }
    }
    var f by remember { mutableStateOf(first) }
    var tried by remember { mutableStateOf(false) }
    val rateOk = f.rate.isBlank() || parseMoney(f.rate) != null
    fun ok(m: Material) = (m.desc.isBlank() && m.amount.isBlank()) || (parseMoney(m.amount) ?: 0) > 0
    var rounding by remember { mutableStateOf(false) }
    val exact = amount(f.minutes ?: 0, parseMoney(f.rate) ?: 0) + f.materials.sumOf { parseMoney(it.amount) ?: 0 }
    val sum = f.round?.takeIf { it.first == exact }?.second ?: exact
    Form(if (old == null) "Nuovo lavoro" else "Modifica lavoro", f != first || s.draft != null, store::back, {
        tried = true
        val min = f.minutes
        if (min != null && rateOk && f.materials.all(::ok)) {
            val w = Work(old?.id ?: 0, f.date, f.clientId, f.place.trim(), f.desc.trim(), f.start.takeIf { f.byTime }, f.end.takeIf { f.byTime }, if (f.byTime) f.rest!! else 0, min, parseMoney(f.rate), f.paid)
            val list = f.materials.filter { it.amount.isNotBlank() }.map { Expense(it.id, f.date, it.desc.trim().ifEmpty { MATERIALS }, parseMoney(it.amount)!!) } + if (sum != exact) listOf(Expense(0, f.date, ROUNDING, sum - exact, round = true)) else emptyList()
            if (store.change { it.saveWork(w, list) }) { store.day = f.date; store.month = java.time.YearMonth.from(f.date); store.back() }
        } else store.message = when { min == null -> "Controlla le ore"; !rateOk -> "Controlla la tariffa"; else -> "Controlla gli importi dei materiali" }
    }, if (old == null) null else ({ if (store.change { it.deleteWork(old.id) }) store.back() }), "Elimino questo lavoro e i suoi materiali.", "Salva" + if (sum > 0) "  ·  ${euro(sum)}" else "") {
        DateField("Giorno", f.date) { f = f.copy(date = it) }
        ClientField(store, f.clientId) { id ->
            // Place and rate follow the client unless they were written by hand
            val before = store.data.client(f.clientId)?.place.orEmpty()
            val place = if (f.place.isBlank() || f.place == before) store.data.client(id)?.place.orEmpty() else f.place
            f = f.copy(clientId = id, place = place, rate = if (f.rate == rateText(f.clientId)) rateText(id) else f.rate)
        }
        PlaceField(store, f.place, f.clientId) { f = f.copy(place = it) }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(!f.byTime, { f = f.copy(byTime = false) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Ore totali") }
            SegmentedButton(f.byTime, { f = f.copy(byTime = true) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Orari") }
        }
        if (f.byTime) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeField("Inizio", f.start, 8 * 60, Modifier.weight(1f), tried && f.start == null) { f = f.copy(start = it) }
                TimeField("Fine", f.end, 17 * 60, Modifier.weight(1f), tried && f.end == null) { f = f.copy(end = it) }
            }
            Field("Pausa (facoltativa)", f.pause, { f = f.copy(pause = it) }, type = KeyboardType.Number, suffix = "min", error = if (f.rest == null) "Scrivi solo i minuti" else null)
            if (f.start != null && f.end != null && f.rest != null) {
                if (f.minutes == null) Text("Con questi orari le ore sono zero", color = MaterialTheme.colorScheme.error)
                else Hint("${hours(f.minutes!!)} di lavoro" + if (f.end!! < f.start!!) ", fino al giorno dopo" else "")
            }
        } else Field("Ore", f.hours, { f = f.copy(hours = it) }, type = KeyboardType.Text, hint = "Per esempio 8, 7,5 oppure 7:30", error = if (parseHours(f.hours) == null && (tried || f.hours.isNotBlank())) "Scrivi le ore, per esempio 7,5 oppure 7:30" else null)
        Field("Cosa hai fatto (facoltativo)", f.desc, { f = f.copy(desc = it) }, lines = 2)
        Column(Modifier.animateContentSize(), Arrangement.spacedBy(12.dp)) {
            if (!f.each) {
                val m = f.materials.firstOrNull() ?: Material(0, MATERIALS, "")
                Field("Materiali (facoltativo)", m.amount, { f = f.copy(materials = if (it.isBlank() && m.id == 0L) emptyList() else listOf(m.copy(amount = it))) }, type = KeyboardType.Decimal, suffix = "€",
                    error = if (m.amount.isNotBlank() && !ok(m)) "Scrivi un importo, per esempio 25,50" else null, hint = "Quanto hai speso in tutto")
                TextButton({ f = f.copy(each = true, materials = f.materials.ifEmpty { listOf(Material(0, "", "")) }) }) { Text("Scrivi i materiali uno per uno") }
            } else {
                Heading("Materiali")
                f.materials.forEachIndexed { i, m ->
                    fun set(x: Material) { f = f.copy(materials = f.materials.toMutableList().also { it[i] = x }) }
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Field("Materiale", m.desc, { set(m.copy(desc = it)) }, Modifier.weight(1.4f))
                        Field("Costo", m.amount, { set(m.copy(amount = it)) }, Modifier.weight(1f), KeyboardType.Decimal, suffix = "€", error = if (tried && !ok(m)) "Importo" else null)
                        IconButton({ f = f.copy(materials = f.materials.filterIndexed { j, _ -> j != i }, each = f.materials.size > 1) }, Modifier.padding(top = 10.dp)) { Icon(Icons.Default.Close, "Togli materiale") }
                    }
                }
                OutlinedButton({ f = f.copy(materials = f.materials + Material(0, "", "")) }) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Aggiungi materiale") }
                Hint("Nel report compare solo il totale dei materiali. Se vuoi l'elenco, lo scegli dopo aver creato il PDF.")
            }
        }
        Field("Tariffa oraria", f.rate, { f = f.copy(rate = it) }, type = KeyboardType.Decimal, suffix = "€/h", error = if (rateOk) null else "Scrivi un importo, per esempio 25,50",
            hint = when { f.rate.isBlank() -> "Senza tariffa il lavoro vale 0"; f.rate == rateText(f.clientId) -> if (store.data.client(f.clientId)?.rate != null) "Tariffa del cliente" else "Tariffa predefinita"; else -> "Solo per questo lavoro" })
        if (exact > 0) Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Totale ${euro(sum)}", style = MaterialTheme.typography.titleMedium); if (sum != exact) Hint("Arrotondato, era ${euro(exact)}") }
            OutlinedButton({ rounding = true }) { Text("Arrotonda") }
        }
        if (rounding) RoundDialog(exact, sum, { rounding = false }) { w -> f = f.copy(round = w?.let { exact to it }) }
        PaidSwitch(f.paid) { f = f.copy(paid = it) }
    }
}

@Composable
fun EditExpense(store: Store, s: Screen.EditExpense) {
    val old = remember { store.data.expenses.find { it.id == s.id } }
    val first = remember { s.draft ?: old ?: when (val t = s.target) {
        is Target.OfClient -> Expense(0, LocalDate.now(), "", 0, clientId = t.id)
        // A place with a single client: the cost is theirs too
        is Target.OfPlace -> Expense(0, LocalDate.now(), "", 0, place = t.name, clientId = store.data.report(t).works.map { it.clientId }.distinct().singleOrNull())
    } }
    val firstAmount = remember { if (first.cents == 0L) "" else plain(first.cents) }
    var e by remember { mutableStateOf(first) }
    var amount by remember { mutableStateOf(firstAmount) }
    var tried by remember { mutableStateOf(false) }
    val cents = parseMoney(amount)?.takeIf { it > 0 }
    val linked = e.clientId != null || e.place.isNotBlank()
    Form(if (old == null) "Nuova spesa" else "Modifica spesa", s.draft != null || e != first || amount != firstAmount, store::back, {
        tried = true
        if (cents != null && linked && store.change { it.saveExpense(e.copy(cents = cents, desc = e.desc.trim().ifEmpty { MATERIALS }, place = e.place.trim())) }) store.back()
    }, if (old == null) null else ({ if (store.change { it.deleteExpense(old.id) }) store.back() }), "Elimino questa spesa.") {
        Field("Cosa hai comprato (facoltativo)", e.desc, { e = e.copy(desc = it) })
        Field("Costo", amount, { amount = it }, type = KeyboardType.Decimal, suffix = "€", error = if (cents == null && (tried || amount.isNotBlank())) "Scrivi un importo, per esempio 25,50" else null)
        DateField("Data", e.date) { e = e.copy(date = it) }
        PaidSwitch(e.paid) { e = e.copy(paid = it) }
        Heading("Per chi è")
        Hint("Con il cliente entra nel report del cliente, con il luogo in quello del luogo. Con tutti e due, in entrambi.")
        ClientField(store, e.clientId) { e = e.copy(clientId = it) }
        PlaceField(store, e.place, e.clientId) { e = e.copy(place = it) }
        if (tried && !linked) Text("Scegli un cliente o scrivi un luogo", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
fun EditClient(store: Store, s: Screen.EditClient) {
    val old = remember { store.data.client(s.id) }
    val first = remember { s.draft ?: old ?: Client(0, "") }
    val firstRate = remember { first.rate?.let(::plain).orEmpty() }
    var c by remember { mutableStateOf(first) }
    var rate by remember { mutableStateOf(firstRate) }
    var tried by remember { mutableStateOf(false) }
    val rateOk = rate.isBlank() || parseMoney(rate) != null
    Form(if (old == null) "Nuovo cliente" else "Modifica cliente", s.draft != null || c != first || rate != firstRate, store::back, {
        tried = true
        if (c.name.isNotBlank() && rateOk && store.change { it.saveClient(c.copy(name = c.name.trim(), place = c.place.trim(), rate = parseMoney(rate))) }) store.back()
    }, if (old == null) null else ({ if (store.change { it.deleteClient(old.id) }) { store.stack.clear() } }), "Le giornate già scritte restano nel calendario, ma senza cliente. Le spese generali di questo cliente, senza un luogo, vengono eliminate.") {
        Field("Nome", c.name, { c = c.copy(name = it) }, caps = KeyboardCapitalization.Words, error = if (tried && c.name.isBlank()) "Scrivi il nome" else null)
        Heading("Facoltativi")
        Field("Luogo o indirizzo", c.place, { c = c.copy(place = it) }, caps = KeyboardCapitalization.Words, hint = "Viene proposto quando aggiungi un lavoro")
        Field("Tariffa oraria", rate, { rate = it }, type = KeyboardType.Decimal, suffix = "€/h", hint = "Vuota: vale quella predefinita", error = if (rateOk) null else "Scrivi un importo, per esempio 25,50")
        Field("Telefono", c.phone, { c = c.copy(phone = it) }, type = KeyboardType.Phone)
        Field("Email", c.email, { c = c.copy(email = it) }, type = KeyboardType.Email, caps = KeyboardCapitalization.None)
        Field("Partita IVA o codice fiscale", c.vat, { c = c.copy(vat = it) }, caps = KeyboardCapitalization.Characters)
        Field("Note", c.notes, { c = c.copy(notes = it) }, lines = 3, hint = "Non compaiono nel PDF")
    }
}

@Composable
fun EditRate(store: Store) {
    val first = remember { store.data.me.rate?.let(::plain).orEmpty() }
    var rate by remember { mutableStateOf(first) }
    val ok = rate.isBlank() || parseMoney(rate) != null
    Form("Tariffa predefinita", rate != first, store::back, { if (ok && store.change { it.saveMe(it.me.copy(rate = parseMoney(rate))) }) store.back() }) {
        Field("Tariffa oraria", rate, { rate = it }, type = KeyboardType.Decimal, suffix = "€/h", error = if (ok) null else "Scrivi un importo, per esempio 25,50")
        Hint("Viene proposta in ogni nuovo lavoro, e lì la puoi cambiare. I lavori già scritti tengono la loro. Un cliente può avere una tariffa sua.")
    }
}

@Composable
fun EditCompany(store: Store) {
    val first = remember { store.data.me }
    var me by remember { mutableStateOf(first) }
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val l = withContext(Dispatchers.IO) { store.logo(uri) }
            if (l == null) store.message = "Questa immagine non si apre" else me = me.copy(logo = l)
        }
    }
    val choose = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    val image = remember(me.logo) { picture(me.logo)?.asImageBitmap() }
    Form("La tua azienda", me != first, store::back, { if (store.change { it.saveMe(me.copy(name = me.name.trim())) }) store.back() }) {
        Hint("Questi dati compaiono in alto nei report PDF. Sono tutti facoltativi.")
        if (image == null) OutlinedButton(choose) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Aggiungi logo") }
        else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // White like the paper it is printed on
            Surface(color = Color.White, shape = MaterialTheme.shapes.small, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) { Image(image, "Logo", Modifier.size(128.dp, 80.dp).padding(8.dp)) }
            Column { TextButton(choose) { Text("Cambia logo") }; TextButton({ me = me.copy(logo = "") }) { Text("Togli logo") } }
        }
        Field("Nome o azienda", me.name, { me = me.copy(name = it) }, caps = KeyboardCapitalization.Words)
        Field("Partita IVA", me.vat, { me = me.copy(vat = it) }, caps = KeyboardCapitalization.Characters)
        Field("Codice fiscale", me.tax, { me = me.copy(tax = it) }, caps = KeyboardCapitalization.Characters)
        Field("Indirizzo", me.address, { me = me.copy(address = it) }, caps = KeyboardCapitalization.Words)
        Field("Telefono", me.phone, { me = me.copy(phone = it) }, type = KeyboardType.Phone)
        Field("Email", me.email, { me = me.copy(email = it) }, type = KeyboardType.Email, caps = KeyboardCapitalization.None)
        Field("IBAN", me.iban, { me = me.copy(iban = it) }, caps = KeyboardCapitalization.Characters)
    }
}

@Composable
fun SettingsPage(store: Store) {
    var incoming by remember { mutableStateOf<Data?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { if (it != null) store.backup(it) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) incoming = store.read(it) }
    val me = store.data.me
    Page("Impostazioni", store::back) {
        Item("La tua azienda", me.name.ifBlank { "Nome, partita IVA, logo per i report" }) { store.open(Screen.Company) }
        Item("Tariffa oraria predefinita", me.rate?.let { "${euro(it)} all'ora" } ?: "Non impostata") { store.open(Screen.Rate) }
        Heading("Backup")
        Hint("I dati stanno solo su questo telefono. Salva ogni tanto una copia, per esempio su Drive.")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton({ save.launch("Giornate ${LocalDate.now()}.json") }) { Text("Salva copia") }
            OutlinedButton({ open.launch(arrayOf("*/*")) }) { Text("Ripristina") }
        }
    }
    incoming?.let { d ->
        Ask("Sostituire tutti i dati?", "Nel backup: clienti ${d.clients.size}, lavori ${d.works.size}. Prende il posto di quello che c'è adesso: clienti ${store.data.clients.size}, lavori ${store.data.works.size}.", "Sostituisci", { incoming = null }) {
            if (store.change { d }) { store.message = "Dati ripristinati"; store.back() }
        }
    }
}
