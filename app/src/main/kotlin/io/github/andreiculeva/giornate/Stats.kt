package io.github.andreiculeva.giornate

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth

/** Figures of a month or a year, all clients together. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColumnScope.Stats(store: Store) {
    val d = store.data
    if (d.works.isEmpty() && d.expenses.isEmpty()) { Empty(painterResource(R.drawable.ic_chart), "Qui vedi ore, guadagni e quanto devi ancora incassare, mese per mese. Comincia aggiungendo un lavoro."); return }
    var yearly by rememberSaveable { mutableStateOf(false) }
    val m = store.month
    fun go(to: YearMonth) { store.month = to; store.day = if (to == YearMonth.now()) LocalDate.now() else to.atDay(1) }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        SegmentedButton(!yearly, { yearly = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Mese") }
        SegmentedButton(yearly, { yearly = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Anno") }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton({ go(if (yearly) m.minusYears(1) else m.minusMonths(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, if (yearly) "Anno precedente" else "Mese precedente") }
        Text(if (yearly) "${m.year}" else monthName(m), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        IconButton({ go(if (yearly) m.plusYears(1) else m.plusMonths(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, if (yearly) "Anno successivo" else "Mese successivo") }
    }
    val from = if (yearly) LocalDate.of(m.year, 1, 1) else m.atDay(1)
    val to = if (yearly) LocalDate.of(m.year, 12, 31) else m.atEndOfMonth()
    val r = remember(d, from, to) { d.report(null, from, to) }
    val before = remember(d, from, to) { if (yearly) d.report(null, from.minusYears(1), to.minusYears(1)) else m.minusMonths(1).let { d.report(null, it.atDay(1), it.atEndOfMonth()) } }
    Totals(r.minutes, r.labour, r.materials)
    if (r.total > 0) Payment(r, "${euro(r.due)} di tutti i clienti, ${if (yearly) "anno ${m.year}" else monthName(m).lowercase()}. Per uno solo, aprilo da Clienti.") { store.pay(r, it) }

    val months = remember(d, m.year) { val y = d.report(null, LocalDate.of(m.year, 1, 1), LocalDate.of(m.year, 12, 31)); (1..12).map { k -> y.works.filter { it.date.monthValue == k }.sumOf { it.cents } } }
    if (months.any { it > 0 }) {
        Heading("Manodopera nel ${m.year}")
        Months(months, if (yearly) null else m.monthValue) { yearly = false; go(YearMonth.of(m.year, it)) }
    }
    val days = r.works.map { it.date }.distinct().size
    if (days > 0) {
        Heading("In media")
        Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(8.dp)) {
            Tile("Giorni di lavoro", "$days", Modifier.weight(1f)); Tile("Ore al giorno", hours(r.minutes / days), Modifier.weight(1f)); Tile("Paga oraria", if (r.minutes == 0) "–" else euro(r.labour * 60 / r.minutes), Modifier.weight(1f))
        }
        if (before.labour > 0) { val diff = r.labour - before.labour; Hint(if (diff == 0L) "Come ${if (yearly) "l'anno" else "il mese"} prima." else "${euro(kotlin.math.abs(diff))} in ${if (diff > 0) "più" else "meno"} ${if (yearly) "dell'anno" else "del mese"} prima.") }
    }
    val clients = remember(r, d) { r.shares({ it.clientId }, d::clientOf).map { (id, v) -> (d.client(id)?.name ?: "Senza cliente") to v to id?.let { Target.OfClient(it) } } }
    if (clients.isNotEmpty()) { Heading("Per cliente"); Bars(clients.map { Triple(it.first.first, it.first.second, it.second) }) { store.open(Screen.Sheet(it)) } }
    val places = remember(r, d) { val names = d.places().associateBy(::key); r.shares({ key(it.place) }, { key(d.placeOf(it)) }).map { (k, v) -> Triple(names[k] ?: "Senza luogo", v, names[k]?.let { Target.OfPlace(it) }) } }
    if (places.any { it.third != null }) { Heading("Per luogo"); Bars(places) { store.open(Screen.Sheet(it)) } }
    if (r.works.isEmpty() && r.expenses.isEmpty()) Hint("Niente segnato in questo periodo.")
}

private fun <K> Report.shares(w: (Work) -> K, e: (Expense) -> K): List<Pair<K, Long>> =
    (works.map { w(it) to it.cents } + expenses.map { e(it) to it.cents }).groupBy({ it.first }, { it.second }).map { it.key to it.value.sum() }.filter { it.second > 0 }.sortedByDescending { it.second }

@Composable
private fun Tile(a: String, b: String, modifier: Modifier) = Card(modifier.fillMaxHeight(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
    Column(Modifier.padding(12.dp), Arrangement.spacedBy(4.dp)) { Text(a, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(b, style = MaterialTheme.typography.titleMedium) }
}

/** One bar a month, one colour; the chosen month stands out and shows its figure. Touching a bar goes to that month. */
@Composable
private fun Months(v: List<Long>, chosen: Int?, go: (Int) -> Unit) {
    val top = v.max().coerceAtLeast(1)
    val shown = chosen ?: (v.indexOf(v.max()) + 1)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(12.dp, 14.dp)) {
            Text("${MONTHS[shown - 1].replaceFirstChar { it.uppercase() }}: ${euro(v[shown - 1])}" + if (chosen == null) ", il mese migliore" else "", Modifier.padding(4.dp, 0.dp, 4.dp, 12.dp), style = MaterialTheme.typography.titleSmall)
            Row {
                v.forEachIndexed { i, x ->
                    val on = i + 1 == shown
                    val h by animateFloatAsState(x.toFloat() / top, tween(350), label = "bar")
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { go(i + 1) }.clearAndSetSemantics { contentDescription = "${MONTHS[i]}, ${euro(x)}"; selected = on; onClick { go(i + 1); true } }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.height(120.dp).fillMaxWidth(), Alignment.BottomCenter) {
                            if (x > 0) Box(Modifier.fillMaxHeight(h.coerceAtLeast(.02f)).width(14.dp).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = .4f), RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)))
                        }
                        HorizontalDivider()
                        Text(MONTHS[i].take(1).uppercase(), Modifier.padding(top = 6.dp, bottom = 4.dp), style = MaterialTheme.typography.labelMedium, fontWeight = if (on) FontWeight.Bold else null, color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun Bars(l: List<Triple<String, Long, Target?>>, open: (Target) -> Unit) {
    var all by rememberSaveable { mutableStateOf(false) }
    val top = l.maxOf { it.second }.coerceAtLeast(1)
    Card(Modifier.fillMaxWidth().animateContentSize(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        (if (all) l else l.take(5)).forEach { (name, v, t) ->
            Column(Modifier.fillMaxWidth().then(if (t != null) Modifier.clickable { open(t) } else Modifier).padding(16.dp, 10.dp), Arrangement.spacedBy(6.dp)) {
                Row { Text(name, Modifier.weight(1f).padding(end = 12.dp)); Text(euro(v), fontWeight = FontWeight.Medium) }
                Box(Modifier.fillMaxWidth((v.toFloat() / top).coerceAtLeast(.02f)).height(8.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)))
            }
        }
        if (l.size > 5) TextButton({ all = !all }, Modifier.padding(horizontal = 8.dp)) { Text(if (all) "Mostra meno" else "Mostra tutti (${l.size})") }
    }
}

/** What is paid and what is not, and the button to change it. */
@Composable
fun Payment(r: Report, ask: String? = null, pay: (Boolean) -> Unit) {
    val done = r.due == 0L
    var sure by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = if (done) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (done) "✓ Tutto pagato" else "Da incassare", style = if (done) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
                    if (!done) Text(euro(r.due), style = MaterialTheme.typography.titleLarge)
                }
                if (done) TextButton({ sure = true }) { Text("Annulla pagamento") } else Button({ if (ask != null) all = true else pay(true) }) { Text("Segna pagato") }
            }
            if (!done && r.due < r.total) {
                LinearProgressIndicator({ (r.total - r.due).toFloat() / r.total }, Modifier.fillMaxWidth().height(8.dp).clip(CircleShape), drawStopIndicator = {})
                Text("Già incassati ${euro(r.total - r.due)}", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    if (all) Ask("Segnare tutto come pagato?", ask.orEmpty(), "Sì", { all = false }) { pay(true) }
    if (sure) Ask("Annullare il pagamento?", "Tutto quello che vedi in questa pagina torna da pagare: ${euro(r.total)}.", "Annulla pagamento", { sure = false }) { pay(false) }
}
