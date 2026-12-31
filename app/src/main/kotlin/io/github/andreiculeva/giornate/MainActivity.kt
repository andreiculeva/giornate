package io.github.andreiculeva.giornate

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

class MainActivity : ComponentActivity() {
    // The app speaks Italian: the date and time pickers must too, whatever the phone speaks
    override fun attachBaseContext(c: Context) = super.attachBaseContext(c.createConfigurationContext(Configuration(c.resources.configuration).apply { setLocale(Locale.ITALY) }))

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { Theme { App() } }
    }
}

@Composable
fun App(store: Store = viewModel()) {
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(store.message) { store.message?.let { store.message = null; snack.showSnackbar(it) } }
    BackHandler(store.canGoBack) { store.back() }
    Surface(Modifier.fillMaxSize()) {
        Box {
            // Going back finds a page as it was left; a page that was closed starts afresh
            val holder = rememberSaveableStateHolder()
            val pages = store.stack.mapIndexed { i, s -> i to s }
            var seen by remember { mutableStateOf(pages) }
            LaunchedEffect(pages) { (seen - pages.toSet()).forEach { holder.removeState("$it") }; seen = pages }
            val now = pages.lastOrNull()
            AnimatedContent(now, label = "page", transitionSpec = {
                val dir = if ((targetState?.first ?: -1) >= (initialState?.first ?: -1)) 1 else -1
                (slideInHorizontally(tween(220)) { dir * it / 8 } + fadeIn(tween(160))) togetherWith (slideOutHorizontally(tween(220)) { -dir * it / 8 } + fadeOut(tween(120)))
            }) { p ->
                val active = p == now
                CompositionLocalProvider(LocalActive provides active) {
                    Box {
                        holder.SaveableStateProvider("$p") {
                            when (val top = p?.second) {
                                null -> Home(store)
                                is Screen.EditWork -> EditWork(store, top)
                                is Screen.EditClient -> EditClient(store, top)
                                is Screen.EditExpense -> EditExpense(store, top)
                                is Screen.Sheet -> Sheet(store, top.target)
                                Screen.Settings -> SettingsPage(store)
                                Screen.Company -> EditCompany(store)
                                Screen.Rate -> EditRate(store)
                            }
                        }
                        // A second tap must not save twice while the page slides away
                        if (!active) Box(Modifier.matchParentSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } } })
                    }
                }
            }
            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 72.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Home(store: Store) = Scaffold(
    topBar = {
        TopAppBar({ Text(listOf("Calendario", "Clienti", "Luoghi")[store.tab]) }, actions = {
            if (store.tab == 0 && (store.day != LocalDate.now() || store.month != YearMonth.now())) TextButton({ store.month = YearMonth.now(); store.day = LocalDate.now() }) { Text("Oggi") }
            IconButton({ store.open(Screen.Settings) }) { Icon(Icons.Default.Settings, "Impostazioni") } })
    },
    bottomBar = {
        NavigationBar {
            listOf("Calendario" to Icons.Default.DateRange, "Clienti" to Icons.Default.Person, "Luoghi" to Icons.Default.Place).forEachIndexed { i, (s, icon) ->
                NavigationBarItem(store.tab == i, { store.show(i) }, { Icon(icon, null) }, label = { Text(s) })
            }
        }
    },
    floatingActionButton = {
        when (store.tab) {
            0 -> ExtendedFloatingActionButton({ store.open(Screen.EditWork(0, store.day)) }) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Lavoro") }
            1 -> ExtendedFloatingActionButton({ store.open(Screen.EditClient(0)) }) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Cliente") }
        }
    },
) { pad ->
    Box(Modifier.fillMaxSize().padding(pad), Alignment.TopCenter) {
        AnimatedContent(store.tab, label = "tab", transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(90)) }) { tab ->
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 88.dp), Arrangement.spacedBy(8.dp)) {
                when (tab) {
                    0 -> Calendar(store)
                    1 -> {
                        val list = store.data.clients.sortedBy { it.name.lowercase() }
                        if (list.isEmpty()) Empty(Icons.Default.Person, "Aggiungi i tuoi clienti: basta il nome. Toccandone uno vedi ore, costi e materiali, e crei il report PDF.")
                        list.forEach { Entry(store, it.name, it.place, Target.OfClient(it.id)) }
                    }
                    2 -> {
                        val list = store.data.places().sortedBy(::key)
                        if (list.isEmpty()) Empty(Icons.Default.Place, "Qui compaiono da soli i luoghi che scrivi nei lavori. Toccandone uno vedi ore, costi e materiali, e crei il report PDF.")
                        list.forEach { Entry(store, it, "", Target.OfPlace(it)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Entry(store: Store, title: String, sub: String, t: Target) {
    val r = remember(store.data, t) { store.data.report(t) }
    Item(title, sub, euro(r.total), hours(r.minutes), badge = if (t is Target.OfClient) title.trim().take(1).uppercase() else null) { store.open(Screen.Sheet(t)) }
}

@Composable
fun Item(title: String, sub: String, right: String = "", small: String = "", badge: String? = null, click: () -> Unit) {
    Card(click, Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(Modifier.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (badge != null) {
                Box(Modifier.size(42.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape).clearAndSetSemantics {}, Alignment.Center) { Text(badge, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer) }
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.padding(start = 12.dp), horizontalAlignment = Alignment.End) {
                Text(right, style = MaterialTheme.typography.titleMedium)
                if (small.isNotBlank()) Text(small, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun WorkItem(store: Store, w: Work, title: String, sub: List<String>) {
    val mat = store.data.expenses.filter { it.workId == w.id }.sumOf { it.cents }
    Item(title, (sub + times(w) + if (mat > 0) "Materiali ${euro(mat)}" else "").filter { it.isNotBlank() }.joinToString("\n"), if (w.rate == null) "–" else euro(w.cents), hours(w.minutes)) { store.open(Screen.EditWork(w.id, w.date)) }
}

@Composable
private fun Calendar(store: Store) {
    val m = store.month
    val byDay = remember(store.data, m) { store.data.works.filter { YearMonth.from(it.date) == m }.groupBy { it.date } }
    fun go(to: YearMonth) { store.month = to; store.day = if (to == YearMonth.now()) LocalDate.now() else to.atDay(1) }
    if (store.data.me.rate == null) Card({ store.open(Screen.Rate) }, Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Text("Imposta la tua tariffa oraria, così i costi si calcolano da soli.", Modifier.padding(16.dp))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton({ go(m.minusMonths(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Mese precedente") }
        Text(monthName(m), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        IconButton({ go(m.plusMonths(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Mese successivo") }
    }
    Row { listOf("L", "M", "M", "G", "V", "S", "D").forEach { Text(it, Modifier.weight(1f).clearAndSetSemantics {}, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    val swipe = with(LocalDensity.current) { 56.dp.toPx() }
    AnimatedContent(m, Modifier.pointerInput(m) {
        var dx = 0f
        detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = { if (dx > swipe) go(m.minusMonths(1)) else if (dx < -swipe) go(m.plusMonths(1)) }) { _, d -> dx += d }
    }, label = "month", transitionSpec = {
        val dir = if (targetState > initialState) 1 else -1
        (slideInHorizontally(tween(240)) { dir * it / 3 } + fadeIn(tween(200))) togetherWith (slideOutHorizontally(tween(240)) { -dir * it / 3 } + fadeOut(tween(120)))
    }) { m ->
        val byDay = remember(store.data, m) { store.data.works.filter { YearMonth.from(it.date) == m }.groupBy { it.date } }
        val offset = m.atDay(1).dayOfWeek.value - 1
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (week in 0 until (offset + m.lengthOfMonth() + 6) / 7) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (i in 0..6) {
                val n = week * 7 + i - offset + 1
                if (n in 1..m.lengthOfMonth()) Day(store, m.atDay(n), byDay[m.atDay(n)]?.sumOf { it.minutes } ?: 0, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
            }
        }
    }
    }
    val all = byDay.values.flatten()
    Card(Modifier.fillMaxWidth().padding(top = 8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Row(Modifier.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Ore del mese", style = MaterialTheme.typography.bodyMedium); Text(hours(all.sumOf { it.minutes }), style = MaterialTheme.typography.titleLarge) }
            Column(horizontalAlignment = Alignment.End) { Text("Guadagno", style = MaterialTheme.typography.bodyMedium); Text(euro(all.sumOf { it.cents }), style = MaterialTheme.typography.titleLarge) }
        }
    }
    Heading(long(store.day))
    val today = byDay[store.day].orEmpty().sortedWith(compareBy({ it.start ?: 0 }, { it.id }))
    if (today.isEmpty()) Hint("Nessun lavoro in questo giorno.")
    today.forEach { w ->
        val who = store.data.client(w.clientId)?.name
        WorkItem(store, w, who ?: w.place.ifBlank { w.desc.ifBlank { "Lavoro" } }, listOf(if (who != null) w.place else "", if (who == null && w.place.isBlank()) "" else w.desc))
    }
}

/** The fuller the day, the stronger the colour. */
@Composable
private fun Day(store: Store, d: LocalDate, min: Int, modifier: Modifier) {
    val chosen = d == store.day
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val fill = if (min == 0) scheme.surface else scheme.primary.copy(alpha = .14f + .26f * (min / 480f).coerceAtMost(1f))
    Column(
        modifier.heightIn(min = 52.dp).clip(shape).background(fill).then(if (chosen) Modifier.border(2.dp, scheme.primary, shape) else Modifier).clickable { store.day = d }.clearAndSetSemantics {
            contentDescription = long(d) + if (min > 0) ", ${hours(min)}" else ""; selected = chosen; onClick { store.day = d; true }
        }.padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val now = d == LocalDate.now()
        Text("${d.dayOfMonth}", style = MaterialTheme.typography.bodyMedium, fontWeight = if (now) FontWeight.Bold else null, color = if (now) scheme.tertiary else scheme.onSurface)
        if (min > 0) Text(hoursField(min), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

private enum class Period(val label: String) { ALL("Tutto"), THIS("Questo mese"), LAST("Mese scorso"), CUSTOM("Scegli date") }

@Composable
private fun Sheet(store: Store, t: Target) {
    val c = LocalContext.current
    val d = store.data
    val client = (t as? Target.OfClient)?.let { d.client(it.id) }
    var period by rememberSaveable { mutableStateOf(Period.ALL) }
    var from by rememberSaveable { mutableStateOf(LocalDate.now().withDayOfMonth(1)) }
    var to by rememberSaveable { mutableStateOf(LocalDate.now()) }
    var each by rememberSaveable { mutableStateOf(false) }
    var listed by rememberSaveable { mutableStateOf(false) }
    var file by remember { mutableStateOf<File?>(null) }
    val (a, b) = when (period) {
        Period.ALL -> null to null
        Period.THIS -> YearMonth.now().let { it.atDay(1) to it.atEndOfMonth() }
        Period.LAST -> YearMonth.now().minusMonths(1).let { it.atDay(1) to it.atEndOfMonth() }
        Period.CUSTOM -> minOf(from, to) to maxOf(from, to)
    }
    val r = remember(d, t, a, b) { d.report(t, a, b) }
    val dates = r.works.map { it.date } + r.expenses.map { it.date }
    val start = a ?: dates.minOrNull()
    val end = b ?: dates.maxOrNull()
    val text = if (start == null || end == null) "" else if (start == end) short(start) else "${short(start)} – ${short(end)}"
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri: Uri? ->
        val f = file
        if (uri != null && f != null) store.message = try { c.contentResolver.openOutputStream(uri, "wt")!!.use { o -> f.inputStream().use { it.copyTo(o) } }; "PDF salvato" } catch (_: Exception) { "PDF non salvato" }
        file = null
    }
    Page(client?.name ?: (t as? Target.OfPlace)?.name.orEmpty(), store::back, actions = { if (client != null) IconButton({ store.open(Screen.EditClient(client.id)) }) { Icon(Icons.Default.Edit, "Modifica cliente") } }, bottom = {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(16.dp, 8.dp), Alignment.Center) {
                Button({ file = store.pdf(t, r, text, each) }, Modifier.widthIn(max = 608.dp).fillMaxWidth().height(52.dp), enabled = dates.isNotEmpty()) { Text("Crea report PDF") }
            }
        }
    }) {
        if (client != null) listOf(client.place, client.phone, client.email, client.vat, client.notes).filter { it.isNotBlank() }.let { if (it.isNotEmpty()) Hint(it.joinToString("\n")) }
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { Period.entries.forEach { FilterChip(period == it, { period = it }, { Text(it.label) }) } }
        if (period == Period.CUSTOM) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DateField("Dal", from, Modifier.weight(1f), short(from)) { from = it }
            DateField("Al", to, Modifier.weight(1f), short(to)) { to = it }
        }
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
                @Composable fun line(x: String, y: String) = Row { Text(x, Modifier.weight(1f)); Text(y) }
                line("Ore totali", hours(r.minutes)); line("Manodopera", euro(r.labour)); line("Materiali", euro(r.materials))
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.Bottom) { Text("Totale", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge); Text(euro(r.total), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
            }
        }
        if (r.noRate > 0) Warn(if (r.noRate == 1) "Un lavoro non ha la tariffa e vale 0." else "${r.noRate} lavori non hanno la tariffa e valgono 0.")
        if (r.leftOut.isNotEmpty()) Warn("Non sono comprese spese per ${euro(r.leftOut.sumOf { it.cents })}: " + r.leftOut.joinToString { it.desc } + if (client != null) ". Sono segnate solo sul luogo, senza cliente." else ". Sono segnate solo sul cliente, senza luogo.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilledTonalButton({ store.open(Screen.EditWork(0, LocalDate.now(), client?.id, (t as? Target.OfPlace)?.name.orEmpty())) }) { Text("Aggiungi lavoro") }
            FilledTonalButton({ store.open(Screen.EditExpense(0, t)) }) { Text("Aggiungi materiali") }
        }
        if (r.works.isNotEmpty()) Heading("Lavoro")
        r.works.asReversed().forEach { w -> WorkItem(store, w, short(w.date), listOf(if (client != null) w.place else d.client(w.clientId)?.name.orEmpty(), w.desc)) }
        if (r.expenses.isNotEmpty()) {
            Heading("Materiali")
            if (r.expenses.size > 1) Item(if (listed) "Nascondi le voci" else "Totale di ${r.expenses.size} voci", if (listed) "" else "Tocca per vederle", euro(r.materials)) { listed = !listed }
            AnimatedVisibility(listed || r.expenses.size == 1) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    r.expenses.asReversed().forEach { e ->
                        Item(e.desc, listOf(short(e.date), if (client != null) d.placeOf(e) else d.client(d.clientOf(e))?.name.orEmpty()).filter { it.isNotBlank() }.joinToString("\n"), euro(e.cents)) {
                            store.open(if (e.workId != null) Screen.EditWork(e.workId, e.date) else Screen.EditExpense(e.id, t))
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().toggleable(each, role = Role.Switch) { each = it }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Elenca i materiali nel PDF"); Hint(if (each) "Uno per uno, più il totale" else "Ora compare solo il totale") }
                Switch(each, null)
            }
        }
        if (dates.isEmpty()) Hint(if (period == Period.ALL) "Ancora niente qui. Aggiungi un lavoro o una spesa." else "Niente in questo periodo.")
    }
    file?.let { f ->
        val uri = remember(f) { FileProvider.getUriForFile(c, "${c.packageName}.files", f) }
        fun send(i: Intent) = try { c.startActivity(i); file = null } catch (_: ActivityNotFoundException) { store.message = "Non c'è un'app per aprire i PDF" }
        AlertDialog({ file = null }, { TextButton({ file = null }) { Text("Chiudi") } }, title = { Text("Report pronto") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(f.name)
                Button({ send(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri).apply { clipData = ClipData.newRawUri(f.name, uri) }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)) }, Modifier.fillMaxWidth()) { Text("Condividi") }
                OutlinedButton({ send(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }, Modifier.fillMaxWidth()) { Text("Apri") }
                OutlinedButton({ save.launch(f.name) }, Modifier.fillMaxWidth()) { Text("Salva sul telefono") }
                if (d.me.name.isBlank()) TextButton({ file = null; store.open(Screen.Company) }, Modifier.fillMaxWidth()) { Text("Aggiungi prima la tua azienda") }
            }
        })
    }
}

@Composable
private fun Warn(s: String) = Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) { Text(s, Modifier.padding(16.dp, 12.dp)) }
