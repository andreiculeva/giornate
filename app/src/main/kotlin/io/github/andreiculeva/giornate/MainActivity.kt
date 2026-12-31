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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

class MainActivity : ComponentActivity() {
    // The app speaks Italian: the date and time pickers must too, whatever the phone speaks
    override fun attachBaseContext(c: Context) { super.attachBaseContext(c); applyOverrideConfiguration(Configuration().apply { setLocale(Locale.ITALY) }) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            // Again when the theme changes, so the clock at the top stays readable
            val dark = isSystemInDarkTheme()
            DisposableEffect(dark) { enableEdgeToEdge(); onDispose { } }
            Theme { App() }
        }
    }
}

@Composable
fun App(store: Store = viewModel()) {
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        snapshotFlow { store.message }.collectLatest { m ->
            if (m == null) return@collectLatest
            val undo = store.undo; store.undo = null
            val r = snack.showSnackbar(m, if (undo != null) "Annulla" else null, duration = if (undo != null) SnackbarDuration.Long else SnackbarDuration.Short)
            store.message = null
            if (r == SnackbarResult.ActionPerformed && undo != null) store.change(undo)
        }
    }
    store.trouble?.let { AlertDialog({}, { TextButton({ store.trouble = null }) { Text("Ho capito") } }, title = { Text("Dati non leggibili") }, text = { Text(it) }) }
    BackHandler(store.canGoBack) { store.back() }
    Surface(Modifier.fillMaxSize()) {
        Box {
            // Going back finds a page as it was left; a page that was closed starts afresh
            val holder = rememberSaveableStateHolder()
            val pages = store.stack.mapIndexed { i, s -> i to s }
            var seen by remember { mutableStateOf(pages) }
            LaunchedEffect(pages) { (seen - pages.toSet()).forEach { holder.removeState("$it") }; seen = pages }
            val now = pages.lastOrNull()
            // The rest of a quick double tap would land on whatever the new page has in the same spot
            var settled by remember { mutableStateOf(now) }
            LaunchedEffect(now) { delay(300); settled = now }
            AnimatedContent(now, label = "page", transitionSpec = {
                val dir = if ((targetState?.first ?: -1) >= (initialState?.first ?: -1)) 1 else -1
                (slideInHorizontally(tween(220)) { dir * it / 8 } + fadeIn(tween(160))) togetherWith (slideOutHorizontally(tween(220)) { -dir * it / 8 } + fadeOut(tween(120)))
            }) { p ->
                val active = p == now
                CompositionLocalProvider(LocalActive provides active, LocalOnTop provides { store.stack.size - 1 == (p?.first ?: -1) && store.stack.lastOrNull() == p?.second }) {
                    Box {
                        holder.SaveableStateProvider("$p") {
                            when (val top = p?.second) {
                                null -> Home(store)
                                is Screen.EditWork -> EditWork(store, top)
                                is Screen.EditClient -> EditClient(store, top)
                                is Screen.EditExpense -> EditExpense(store, top)
                                is Screen.Sheet -> Sheet(store, top.target, top.order)
                                Screen.Voice -> VoicePage(store)
                                Screen.Day -> DayPage(store)
                                Screen.Settings -> SettingsPage(store)
                                Screen.Company -> EditCompany(store)
                                Screen.Rate -> EditRate(store)
                            }
                        }
                        // A second tap must not save twice while the page slides away
                        if (!active || settled != now) Box(Modifier.matchParentSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } } })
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
        TopAppBar({ Text(listOf("Calendario", "Clienti", "Luoghi", "Riepilogo")[store.tab]) }, actions = {
            if (store.tab == 0 && (store.day != LocalDate.now() || store.month != YearMonth.now())) TextButton({ store.month = YearMonth.now(); store.day = LocalDate.now() }) { Text("Oggi") }
            FilledTonalButton({ store.open(Screen.Voice) }, contentPadding = PaddingValues(14.dp, 0.dp)) { Icon(painterResource(R.drawable.ic_mic), null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text("Voce", maxLines = 1) }
            IconButton({ store.open(Screen.Settings) }) { Icon(Icons.Default.Settings, "Impostazioni") } })
    },
    bottomBar = {
        NavigationBar {
            listOf("Calendario" to rememberVectorPainter(Icons.Default.DateRange), "Clienti" to rememberVectorPainter(Icons.Default.Person), "Luoghi" to rememberVectorPainter(Icons.Default.Place), "Riepilogo" to painterResource(R.drawable.ic_chart)).forEachIndexed { i, (s, icon) ->
                NavigationBarItem(store.tab == i, { store.show(i) }, { Icon(icon, null) }, label = { Text(s, maxLines = 1, softWrap = false, fontSize = fixed(12)) })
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
                    3 -> Stats(store)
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
    Item(title, sub, euro(r.total), hours(r.minutes), badge = if (t is Target.OfClient) title.trim().take(1).uppercase() else null, due = r.due.takeIf { r.total > 0 }) { store.open(Screen.Sheet(t)) }
}

@Composable
fun Item(title: String, sub: String, right: String = "", small: String = "", badge: String? = null, due: Long? = null, foot: (@Composable () -> Unit)? = null, click: () -> Unit) {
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
                if (due != null) Text(if (due == 0L) "✓ Pagato" else "Da avere ${euro(due)}", style = MaterialTheme.typography.bodyMedium, color = if (due == 0L) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary)
                foot?.invoke()
            }
        }
    }
}

@Composable
private fun WorkItem(store: Store, w: Work, title: String, sub: List<String>) {
    val own = store.data.expenses.filter { it.workId == w.id }
    val mat = own.filter { !it.round }.sumOf { it.cents }
    Item(title, (sub + times(w) + if (mat > 0) "Materiali ${euro(mat)}" else "").filter { it.isNotBlank() }.joinToString("\n"), if (w.rate == null) "–" else euro(w.cents), hours(w.minutes),
        foot = if (w.cents + mat == 0L) null else ({ PaidChip(w.paid != null) { store.pay(Report(listOf(w), emptyList(), emptyList(), 0), it) } })) { store.open(Screen.EditWork(w.id, w.date)) }
}

/** Shows whether it is paid; a touch changes it. */
@Composable
private fun PaidChip(paid: Boolean, set: (Boolean) -> Unit) = FilterChip(paid, { set(!paid) }, { Text(if (paid) "Pagato" else "Da pagare") }, leadingIcon = if (paid) ({ Icon(Icons.Default.Check, null, Modifier.size(18.dp)) }) else null)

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
    val today = byDay[store.day].orEmpty()
    if (today.isEmpty()) Hint("Nessun lavoro in questo giorno.")
    DayWorks(store, today)
}

@Composable
private fun DayWorks(store: Store, list: List<Work>) = list.sortedWith(compareBy({ it.start ?: 0 }, { it.id })).forEach { w ->
    val who = store.data.client(w.clientId)?.name
    WorkItem(store, w, who ?: w.place.ifBlank { w.desc.ifBlank { "Lavoro" } }, listOf(if (who != null) w.place else "", if (who == null && w.place.isBlank()) "" else w.desc))
}

/** Everything that happened on one day; touching an entry edits it. */
@Composable
private fun DayPage(store: Store) {
    fun go(d: LocalDate) { store.day = d; store.month = YearMonth.from(d) }
    val swipe = with(LocalDensity.current) { 56.dp.toPx() }
    Page("Giornata", store::back, bottom = {
        Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(16.dp, 8.dp), Alignment.Center) {
            Button({ store.open(Screen.EditWork(0, store.day)) }, Modifier.widthIn(max = 608.dp).fillMaxWidth().height(52.dp)) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Aggiungi lavoro", style = MaterialTheme.typography.titleMedium) }
        }
    }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ go(store.day.minusDays(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Giorno precedente") }
            Text(long(store.day), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            IconButton({ go(store.day.plusDays(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Giorno successivo") }
        }
        AnimatedContent(store.day, Modifier.fillMaxWidth().pointerInput(Unit) {
            var dx = 0f
            detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = { if (dx > swipe) go(store.day.minusDays(1)) else if (dx < -swipe) go(store.day.plusDays(1)) }) { _, d -> dx += d }
        }, label = "day", transitionSpec = {
            val dir = if (targetState > initialState) 1 else -1
            (slideInHorizontally(tween(240)) { dir * it / 3 } + fadeIn(tween(200))) togetherWith (slideOutHorizontally(tween(240)) { -dir * it / 3 } + fadeOut(tween(120)))
        }) { day ->
            val works = store.data.works.filter { it.date == day }
            // Materials inside a job are shown with the job
            val loose = store.data.expenses.filter { it.date == day && it.workId == null }
            val total = remember(store.data, day) { store.data.report(null, day, day) }
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                if (works.isEmpty() && loose.isEmpty()) Empty(Icons.Default.DateRange, "Niente segnato in questo giorno.")
                else {
                    DayTotal(total)
                    if (works.isNotEmpty()) Heading(if (works.size == 1) "Il lavoro" else "I ${works.size} lavori")
                    works.sortedWith(compareBy({ it.start ?: 0 }, { it.id })).forEach { DayWork(store, it) }
                    loose.filter { it.round }.forEach { e ->
                        val t = e.clientId?.let { Target.OfClient(it) } ?: Target.OfPlace(e.place)
                        Item(ROUNDING, store.data.client(e.clientId)?.name ?: e.place, euro(e.cents)) { store.open(Screen.Sheet(t)) }
                    }
                    if (loose.any { !it.round }) Heading("Altri materiali")
                    loose.filter { !it.round }.forEach { e ->
                        DayCard(e.desc, listOf("Cliente" to store.data.client(e.clientId)?.name.orEmpty(), "Dove" to e.place), emptyList(), e.cents, e.paid != null, { store.pay(Report(emptyList(), listOf(e), emptyList(), 0), it) }) {
                            store.open(Screen.EditExpense(e.id, e.clientId?.let { Target.OfClient(it) } ?: Target.OfPlace(e.place)))
                        }
                    }
                }
            }
        }
    }
}

/** The day at a glance: how long, how much, and whether it is paid. */
@Composable
private fun DayTotal(r: Report) = Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(6.dp)) {
        Row {
            Column(Modifier.weight(1f)) { Text("Ore lavorate", style = MaterialTheme.typography.bodyMedium); Text(hours(r.minutes), style = MaterialTheme.typography.headlineMedium) }
            Column(horizontalAlignment = Alignment.End) { Text("Totale del giorno", style = MaterialTheme.typography.bodyMedium); Text(euro(r.total), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }
        }
        if (r.materials > 0 || r.rounding != 0L) Text("Lavoro ${euro(r.labour)}" + (if (r.materials > 0) ", materiali ${euro(r.materials)}" else "") + if (r.rounding != 0L) ", arrotondamento ${euro(r.rounding)}" else "", style = MaterialTheme.typography.bodyMedium)
        if (r.total > 0) Text(if (r.due == 0L) "✓ Tutto pagato" else if (r.due == r.total) "Ancora da pagare" else "Ancora da pagare ${euro(r.due)}", style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun DayWork(store: Store, w: Work) {
    val own = store.data.expenses.filter { it.workId == w.id }
    val sum = w.cents + own.sumOf { it.cents }
    DayCard(
        store.data.client(w.clientId)?.name ?: "Senza cliente", listOf("Dove" to w.place, "Quando" to times(w), "Cosa" to w.desc),
        listOf((if (w.rate == null) "${hours(w.minutes)}, senza tariffa" else "${hours(w.minutes)} × ${euro(w.rate)}") to w.cents) + own.map { it.desc to it.cents },
        sum, w.paid != null, { store.pay(Report(listOf(w), emptyList(), emptyList(), 0), it) },
    ) { store.open(Screen.EditWork(w.id, w.date)) }
}

/** One entry of the day: what it was, how the amount comes about, paid or not. */
@Composable
private fun DayCard(title: String, facts: List<Pair<String, String>>, sums: List<Pair<String, Long>>, total: Long, paid: Boolean, pay: (Boolean) -> Unit, edit: () -> Unit) =
    Card(edit, Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp, 14.dp, 16.dp, 8.dp), Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            facts.filter { it.second.isNotBlank() }.forEach { (a, b) -> Row { Text(a, Modifier.weight(.28f), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(b, Modifier.weight(.72f)) } }
            if (sums.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = 4.dp))
            sums.forEach { (a, b) -> Row { Text(a, Modifier.weight(1f).padding(end = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(euro(b)) } }
            if (sums.size != 1) Row { Text(if (sums.isEmpty()) "Costo" else "Totale", Modifier.weight(1f), fontWeight = FontWeight.Bold); Text(euro(total), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                if (total > 0) PaidChip(paid, pay) else Spacer(Modifier)
                TextButton(edit) { Text("Modifica") }
            }
        }
    }

@Composable
fun Totals(r: Report, round: (() -> Unit)? = null) = Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
        @Composable fun line(x: String, y: String) = Row { Text(x, Modifier.weight(1f)); Text(y) }
        line("Ore totali", hours(r.minutes)); line("Manodopera", euro(r.labour)); line("Materiali", euro(r.materials)); if (r.rounding != 0L) line(ROUNDING, euro(r.rounding))
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.Bottom) { Text("Totale", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge); Text(euro(r.total), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
        if (round != null) OutlinedButton(round, Modifier.align(Alignment.End), colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onPrimaryContainer), border = BorderStroke(1.dp, MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = .5f))) { Text(if (r.total == r.exact) "Arrotonda" else "Cambia arrotondamento") }
    }
}

/** For text that has to fit in a narrow box: it grows only a little with the phone's text size. */
@Composable
private fun fixed(sp: Int) = with(LocalDensity.current) { minOf(sp.sp.toPx(), (sp + 1).dp.toPx()).toSp() }

/** The fuller the day, the stronger the colour. */
@Composable
private fun Day(store: Store, d: LocalDate, min: Int, modifier: Modifier) {
    val chosen = d == store.day
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val fill = if (min == 0) scheme.surface else scheme.primary.copy(alpha = .14f + .26f * (min / 480f).coerceAtMost(1f))
    Column(
        modifier.heightIn(min = 52.dp).clip(shape).background(fill).then(if (chosen) Modifier.border(2.dp, scheme.primary, shape) else Modifier).clickable { store.day = d; store.open(Screen.Day) }.clearAndSetSemantics {
            contentDescription = long(d) + if (min > 0) ", ${hours(min)}" else ""; selected = chosen; onClick("Apri il giorno") { store.day = d; store.open(Screen.Day); true }
        }.padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val now = d == LocalDate.now()
        Text("${d.dayOfMonth}", style = MaterialTheme.typography.bodyMedium, fontWeight = if (now) FontWeight.Bold else null, color = if (now) scheme.tertiary else scheme.onSurface)
        if (min > 0) Text(hoursField(min), fontSize = fixed(12), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun Sheet(store: Store, t: Target, order: Order?) {
    val c = LocalContext.current
    val d = store.data
    val client = (t as? Target.OfClient)?.let { d.client(it.id) }
    var period by rememberSaveable { mutableStateOf(order?.period ?: Period.ALL) }
    var from by rememberSaveable { mutableStateOf(LocalDate.now().withDayOfMonth(1)) }
    var to by rememberSaveable { mutableStateOf(LocalDate.now()) }
    var each by rememberSaveable { mutableStateOf(order?.each ?: false) }
    var listed by rememberSaveable { mutableStateOf(false) }
    var file by remember { mutableStateOf<File?>(null) }
    val (a, b) = if (period == Period.CUSTOM) minOf(from, to) to maxOf(from, to) else period.range(LocalDate.now())
    val r = remember(d, t, a, b) { d.report(t, a, b) }
    val dates = r.works.map { it.date } + r.expenses.map { it.date }
    val start = a ?: dates.minOrNull()
    val end = b ?: dates.maxOrNull()
    val text = if (start == null || end == null) "" else if (start == end) short(start) else "${short(start)} – ${short(end)}"
    var made by rememberSaveable { mutableStateOf(order == null) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    fun make() { if (!busy) { busy = true; scope.launch { file = store.pdf(t, r, text, each); busy = false } } }
    LaunchedEffect(Unit) { if (!made) { made = true; make() } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri: Uri? ->
        val f = file
        if (uri != null && f != null) store.message = try { c.contentResolver.openOutputStream(uri, "wt")!!.use { o -> f.inputStream().use { it.copyTo(o) } }; "PDF salvato" } catch (_: Exception) { "PDF non salvato" }
        file = null
    }
    Page(client?.name ?: (t as? Target.OfPlace)?.name.orEmpty(), store::back, actions = { if (client != null) IconButton({ store.open(Screen.EditClient(client.id)) }) { Icon(Icons.Default.Edit, "Modifica cliente") } }, bottom = {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(16.dp, 8.dp), Alignment.Center) {
                Button({ make() }, Modifier.widthIn(max = 608.dp).fillMaxWidth().height(52.dp), enabled = dates.isNotEmpty() && !busy) { Text(if (busy) "Creo il PDF…" else "Crea report PDF") }
            }
        }
    }) {
        if (client != null) listOf(client.place, client.phone, client.email, client.vat, client.notes).filter { it.isNotBlank() }.let { if (it.isNotEmpty()) Hint(it.joinToString("\n")) }
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { Period.entries.forEach { FilterChip(period == it, { period = it }, { Text(it.label) }) } }
        if (period == Period.CUSTOM) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DateField("Dal", from, Modifier.weight(1f), short(from)) { from = it }
            DateField("Al", to, Modifier.weight(1f), short(to)) { to = it }
        }
        var rounding by remember { mutableStateOf(false) }
        Totals(r, if (r.exact > 0) ({ rounding = true }) else null)
        if (rounding) RoundDialog(r.exact, r.total, { rounding = false }) { w -> store.change { it.round(t, r, w) } }
        if (r.total > 0) Payment(r) { store.pay(r, it) }
        if (r.noRate > 0) Warn(if (r.noRate == 1) "Un lavoro non ha la tariffa e vale 0." else "${r.noRate} lavori non hanno la tariffa e valgono 0.")
        if (r.leftOut.isNotEmpty()) Warn("Non sono comprese spese per ${euro(r.leftOut.sumOf { it.cents })}: " + r.leftOut.joinToString { it.desc } + if (client != null) ". Sono segnate solo sul luogo, senza cliente." else ". Sono segnate solo sul cliente, senza luogo.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilledTonalButton({ store.open(Screen.EditWork(0, LocalDate.now(), client?.id, (t as? Target.OfPlace)?.name.orEmpty())) }) { Text("Aggiungi lavoro") }
            FilledTonalButton({ store.open(Screen.EditExpense(0, t)) }) { Text("Aggiungi materiali") }
        }
        if (r.works.isNotEmpty()) Heading("Lavoro")
        r.works.asReversed().forEach { w -> WorkItem(store, w, short(w.date), listOf(if (client != null) w.place else d.client(w.clientId)?.name.orEmpty(), w.desc)) }
        if (r.costs.isNotEmpty()) {
            Heading("Materiali")
            if (r.costs.size > 1) Item(if (listed) "Nascondi le voci" else "Totale di ${r.costs.size} voci", if (listed) "" else "Tocca per vederle", euro(r.materials)) { listed = !listed }
            AnimatedVisibility(listed || r.costs.size == 1) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    r.costs.asReversed().forEach { e ->
                        Item(e.desc, listOf(short(e.date), if (client != null) d.placeOf(e) else d.client(d.clientOf(e))?.name.orEmpty()).filter { it.isNotBlank() }.joinToString("\n"), euro(e.cents), foot = { PaidChip(d.isPaid(e)) { store.pay(Report(emptyList(), listOf(e), emptyList(), 0), it) } }) {
                            store.open(if (e.workId != null) Screen.EditWork(e.workId, e.date) else Screen.EditExpense(e.id, t))
                        }
                    }
                }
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
                if (r.costs.isNotEmpty()) Row(Modifier.fillMaxWidth().toggleable(each, enabled = !busy, role = Role.Switch) { each = it; make() }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) { Text("Elenca i materiali", color = MaterialTheme.colorScheme.onSurface); Text(if (each) "Uno per uno, più il totale" else "Ora c'è solo il totale", style = MaterialTheme.typography.bodySmall) }
                    Switch(each, null)
                }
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
