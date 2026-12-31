package io.github.andreiculeva.giornate

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.LocalDate

private val Light = lightColorScheme(
    primary = Color(0xFF0E5A5E), onPrimary = Color.White, primaryContainer = Color(0xFFCBE6E4), onPrimaryContainer = Color(0xFF00201F),
    secondary = Color(0xFF45605F), onSecondary = Color.White, secondaryContainer = Color(0xFFD5E5E3), onSecondaryContainer = Color(0xFF0B1F1E),
    tertiary = Color(0xFF9A4A0C), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFDCC5), onTertiaryContainer = Color(0xFF321300),
    background = Color(0xFFF4F7F6), onBackground = Color(0xFF161D1D), surface = Color(0xFFF4F7F6), onSurface = Color(0xFF161D1D),
    surfaceVariant = Color(0xFFDCE5E3), onSurfaceVariant = Color(0xFF46504F), outline = Color(0xFF76807F), outlineVariant = Color(0xFFC6CFCD),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color(0xFFE9EFED), surfaceContainerHigh = Color(0xFFE3EAE8), surfaceContainerHighest = Color(0xFFDDE5E3),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF8FD3CF), onPrimary = Color(0xFF003736), primaryContainer = Color(0xFF1D4F50), onPrimaryContainer = Color(0xFFCBE6E4),
    secondary = Color(0xFFB0CCC9), onSecondary = Color(0xFF1B3533), secondaryContainer = Color(0xFF304B49), onSecondaryContainer = Color(0xFFD5E5E3),
    tertiary = Color(0xFFFFB785), onTertiary = Color(0xFF522300), tertiaryContainer = Color(0xFF6B3410), onTertiaryContainer = Color(0xFFFFDCC5),
    background = Color(0xFF0E1414), onBackground = Color(0xFFDDE4E3), surface = Color(0xFF0E1414), onSurface = Color(0xFFDDE4E3),
    surfaceVariant = Color(0xFF3B4544), onSurfaceVariant = Color(0xFFB9C4C2), outline = Color(0xFF848E8D), outlineVariant = Color(0xFF3B4544),
    surfaceContainerLowest = Color(0xFF090F0F), surfaceContainerLow = Color(0xFF182020), surfaceContainer = Color(0xFF1A2222), surfaceContainerHigh = Color(0xFF242C2C), surfaceContainerHighest = Color(0xFF2F3737),
)

@Composable
fun Theme(content: @Composable () -> Unit) = MaterialTheme(
    if (isSystemInDarkTheme()) Dark else Light,
    shapes = Shapes(extraSmall = RoundedCornerShape(14.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(20.dp)), content = content,
)

/** A full screen with title, back arrow and, on wide screens, a readable column in the middle. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, bottom: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) = Scaffold(
    topBar = { TopAppBar({ Text(title, maxLines = 2) }, navigationIcon = { IconButton(once(onBack)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro") } }, actions = actions) },
    bottomBar = bottom,
    contentWindowInsets = WindowInsets.safeDrawing,
) { pad ->
    Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), Arrangement.spacedBy(12.dp), content = content)
    }
}

/** False for a page that is sliding away: it no longer answers to anything. */
val LocalActive = compositionLocalOf { true }
/** The same, asked at the very moment of a touch: a second quick one arrives before the screen is drawn again. */
val LocalOnTop = staticCompositionLocalOf<() -> Boolean> { { true } }

@Composable
private fun once(f: () -> Unit): () -> Unit { val top = LocalOnTop.current; return { if (top()) f() } }

/** A form: save at the bottom, and a question before losing what was written. */
@Composable
fun Form(title: String, changed: Boolean, onBack: () -> Unit, onSave: () -> Unit, onDelete: (() -> Unit)? = null, deleteText: String = "", saveText: String = "Salva", content: @Composable ColumnScope.() -> Unit) {
    var leaving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val leave = { if (changed) leaving = true else onBack() }
    BackHandler(LocalActive.current) { leave() }
    Page(title, leave, actions = { if (onDelete != null) IconButton({ deleting = true }) { Icon(Icons.Default.Delete, "Elimina") } }, bottom = {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(16.dp, 8.dp), Alignment.Center) {
                Button(once(onSave), Modifier.widthIn(max = 608.dp).fillMaxWidth().height(52.dp)) { Text(saveText, style = MaterialTheme.typography.titleMedium) }
            }
        }
    }, content = content)
    val delete = once { onDelete?.invoke() }
    if (leaving) Ask("Uscire senza salvare?", "Quello che hai scritto andrà perso.", "Esci", { leaving = false }, once(onBack))
    if (deleting) Ask("Eliminare?", deleteText, "Elimina", { deleting = false }, delete)
}

@Composable
fun Ask(title: String, text: String, yes: String, close: () -> Unit, action: () -> Unit) = AlertDialog(
    close, { TextButton({ close(); action() }) { Text(yes) } }, dismissButton = { TextButton(close) { Text(if (yes.startsWith("Annulla")) "No" else "Annulla") } }, title = { Text(title) }, text = { Text(text) },
)

@Composable
fun Field(label: String, value: String, set: (String) -> Unit, modifier: Modifier = Modifier, type: KeyboardType = KeyboardType.Text, error: String? = null, hint: String? = null, lines: Int = 1, suffix: String? = null, caps: KeyboardCapitalization = KeyboardCapitalization.Sentences) =
    OutlinedTextField(
        value, set, modifier.fillMaxWidth(), label = { Text(label) }, isError = error != null,
        supportingText = (error ?: hint)?.let { { Text(it) } }, singleLine = lines == 1, minLines = lines, suffix = suffix?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(caps, keyboardType = type, imeAction = if (lines == 1) ImeAction.Next else ImeAction.Default),
    )

/** Shown where a list is still empty. */
@Composable
fun Empty(icon: ImageVector, s: String) = Empty(rememberVectorPainter(icon), s)

@Composable
fun Empty(icon: Painter, s: String) = Column(Modifier.fillMaxWidth().padding(24.dp, 72.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = CircleShape) { Icon(icon, null, Modifier.padding(20.dp).size(36.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
    Text(s, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Looks like a field, opens a picker. */
@Composable
fun Pick(label: String, value: String, modifier: Modifier = Modifier, error: Boolean = false, focus: FocusManager = LocalFocusManager.current, click: () -> Unit) = OutlinedCard(
    { focus.clearFocus(); click() }, modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = Color.Transparent),
    border = CardDefaults.outlinedCardBorder().let { if (error) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.error) else it }, shape = MaterialTheme.shapes.extraSmall,
) {
    Row(Modifier.padding(16.dp, 8.dp, 8.dp, 8.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyLarge)
        }
        Icon(Icons.Default.ArrowDropDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(label: String, d: LocalDate, modifier: Modifier = Modifier, text: String = "${long(d)} ${d.year}", set: (LocalDate) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Pick(label, text, modifier) { open = true }
    if (open) {
        val s = rememberDatePickerState(d.toEpochDay() * DAY)
        DatePickerDialog({ open = false }, { TextButton({ open = false; s.selectedDateMillis?.let { set(LocalDate.ofEpochDay(it / DAY)) } }) { Text("OK") } }, dismissButton = { TextButton({ open = false }) { Text("Annulla") } }) { DatePicker(s) }
    }
}
private const val DAY = 86_400_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeField(label: String, v: Int?, first: Int, modifier: Modifier = Modifier, error: Boolean = false, set: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Pick(label, v?.let(::clock) ?: "Scegli", modifier, error) { open = true }
    if (open) {
        val s = rememberTimePickerState((v ?: first) / 60, (v ?: first) % 60, true)
        var mode by remember { mutableStateOf(TimePickerDisplayMode.Picker) }
        TimePickerDialog({ open = false }, { TextButton({ open = false; set(s.hour * 60 + s.minute) }) { Text("OK") } }, title = { Text(label) }, dismissButton = { TextButton({ open = false }) { Text("Annulla") } },
            modeToggleButton = { TimePickerDialogDefaults.DisplayModeToggle({ mode = if (mode == TimePickerDisplayMode.Picker) TimePickerDisplayMode.Input else TimePickerDisplayMode.Picker }, mode) }) {
            if (mode == TimePickerDisplayMode.Picker) TimePicker(s) else TimeInput(s)
        }
    }
}

@Composable
fun ClientField(store: Store, id: Long?, set: (Long?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    Box {
        Pick("Cliente", store.data.client(id)?.name ?: "Nessuno") { open = true }
        DropdownMenu(open, { open = false }) {
            store.data.clients.sortedBy { it.name.lowercase() }.forEach { DropdownMenuItem({ Text(it.name) }, { open = false; set(it.id) }) }
            if (id != null) DropdownMenuItem({ Text("Nessuno") }, { open = false; set(null) })
            HorizontalDivider()
            DropdownMenuItem({ Text("Nuovo cliente", color = MaterialTheme.colorScheme.primary) }, { open = false; adding = true })
        }
    }
    if (adding) {
        var name by remember { mutableStateOf("") }
        AlertDialog({ adding = false }, {
            TextButton({ if (adding && store.change { it.saveClient(Client(0, name.trim())) }) { set(store.data.clients.last().id); adding = false } }, enabled = name.isNotBlank()) { Text("Aggiungi") }
        }, dismissButton = { TextButton({ adding = false }) { Text("Annulla") } }, title = { Text("Nuovo cliente") },
            text = { Field("Nome", name, { name = it }, caps = KeyboardCapitalization.Words, hint = "Gli altri dati li puoi aggiungere dopo") })
    }
}

/** Offers the places already used, so the same place is always written the same way. */
@Composable
fun PlaceField(store: Store, value: String, clientId: Long?, set: (String) -> Unit) = Column {
    Field("Luogo (facoltativo)", value, set, caps = KeyboardCapitalization.Words)
    val mine = store.data.works.filter { it.clientId == clientId && clientId != null }.map { key(it.place) }.toSet()
    val list = store.data.places().filter { key(it) != key(value) && (value.isBlank() || key(value) in key(it)) }.sortedByDescending { key(it) in mine }.take(4)
    if (list.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { list.forEach { p -> SuggestionChip({ set(p) }, { Text(p, maxLines = 1) }) } }
}

@Composable
fun Heading(s: String, modifier: Modifier = Modifier) = Text(s, modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)

@Composable
fun Hint(s: String, modifier: Modifier = Modifier) = Text(s, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun PaidSwitch(paid: LocalDate?, set: (LocalDate?) -> Unit) = Row(Modifier.fillMaxWidth().toggleable(paid != null, role = Role.Switch) { set(if (it) LocalDate.now() else null) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text("Pagato", style = MaterialTheme.typography.titleMedium); Hint(if (paid == null) "Il cliente deve ancora pagare" else "Segnato il ${short(paid)}") }
    Switch(paid != null, null)
}

/** Chooses the final amount: exact, down or up to the ten, or any other. */
@Composable
fun RoundDialog(exact: Long, now: Long, close: () -> Unit, set: (Long?) -> Unit) {
    val ready = roundings(exact)
    var own by remember { mutableStateOf(if (now == exact || now in ready) "" else plain(now)) }
    val v = parseMoney(own)?.takeIf { it > 0 }
    AlertDialog(close, { if (own.isNotBlank()) TextButton({ set(v); close() }, enabled = v != null) { Text("Usa questo importo") } }, dismissButton = { TextButton(close) { Text("Annulla") } }, title = { Text("Arrotonda il totale") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp)) {
            (listOf("Esatto" to exact) + ready.map { (if (it < exact) "Per difetto" else "Per eccesso") to it }).forEach { (name, x) ->
                Row(Modifier.fillMaxWidth().selectable(now == x, role = Role.RadioButton) { set(if (x == exact) null else x); close() }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(now == x, null); Text(name, Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge); Text(euro(x), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            Field("Un altro importo", own, { own = it }, type = KeyboardType.Decimal, suffix = "€", error = if (own.isNotBlank() && v == null) "Scrivi un importo, per esempio 235" else null)
        }
    })
}
