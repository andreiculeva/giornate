package io.github.andreiculeva.giornate

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import java.time.LocalDate
import java.util.Locale
import kotlin.coroutines.resume

private enum class Phase { SPEAKING, LISTENING, IDLE }

/** The phone's own voice and speech recognition. Whatever is missing, writing always works. */
private class Voice(private val c: Context, private val store: Store) : Io {
    var phase by mutableStateOf(Phase.IDLE)
    var question by mutableStateOf("")
    var card by mutableStateOf<Card?>(null)
    var heard by mutableStateOf("")
    var note by mutableStateOf<String?>(null)
    var mic by mutableStateOf(false)
    var visible = true
    /** What was written or touched; an empty text is a touch on the microphone. */
    val input = Channel<String>(Channel.CONFLATED)
    private val ready = CompletableDeferred<Boolean>()
    private var spoken = CompletableDeferred<Unit>()
    private val tts: TextToSpeech = TextToSpeech(c) { ready.complete(it == TextToSpeech.SUCCESS) }
    private val ears = if (SpeechRecognizer.isRecognitionAvailable(c)) SpeechRecognizer.createSpeechRecognizer(c) else null
    private var italian: Boolean? = null

    override val data get() = store.data
    override val today: LocalDate get() = LocalDate.now()
    override fun change(f: (Data) -> Data) = store.change(f)
    override fun report(t: Target, p: Period, each: Boolean) { store.replace(Screen.Sheet(t, Order(p, each))) }

    override suspend fun ask(s: String, card: Card?): String {
        question = s; this.card = card
        var say = s; var missed = 0
        while (input.tryReceive().isSuccess) { /* an old touch is not an answer */ }
        while (true) {
            phase = Phase.SPEAKING
            orInput { speak(say); null }?.takeIf { it.isNotBlank() }?.let { return got(it) }
            if (mic && ears != null && visible) {
                phase = Phase.LISTENING; heard = ""
                var touched = false
                val r = orInput({ touched = it.isBlank() }) { listen() }
                if (!r.isNullOrBlank()) return got(r)
                if (!touched && ++missed < 2 && visible) { say = "Non ho sentito. $s"; continue }
            }
            phase = Phase.IDLE
            val t = input.receive()
            if (t.isNotBlank()) return got(t)
            // Touched again: listen without repeating everything
            say = ""; missed = 0
        }
    }

    private fun got(s: String): String { heard = s; tts.stop(); return s }

    /** Runs [f] unless something is written or touched first. */
    private suspend fun orInput(onInput: (String) -> Unit = {}, f: suspend () -> String?): String? = coroutineScope {
        val a = async { f() }
        select { a.onAwait { it }; input.onReceive { onInput(it); a.cancel(); it } }
    }

    private suspend fun speak(s: String) {
        if (s.isBlank() || !ready.await()) { if (s.isNotBlank()) note = "Questo telefono non ha una voce installata: leggi qui e rispondi a voce."; return }
        if (italian == null) {
            italian = tts.setLanguage(Locale.ITALY) >= TextToSpeech.LANG_AVAILABLE
            if (italian == false) note = "Manca la voce italiana. Si installa dalle impostazioni del telefono, alla voce sintesi vocale."
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { spoken.complete(Unit) }
                override fun onStop(id: String?, interrupted: Boolean) { spoken.complete(Unit) }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) { spoken.complete(Unit) }
                override fun onError(id: String?, code: Int) { spoken.complete(Unit) }
            })
        }
        if (italian == false) return
        val done = CompletableDeferred<Unit>(); spoken = done
        try { if (tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, "g") == TextToSpeech.SUCCESS) done.await() } finally { if (!done.isCompleted) tts.stop() }
    }

    private suspend fun listen(): String? = suspendCancellableCoroutine { k ->
        fun end(s: String?) { if (k.isActive) k.resume(s) }
        ears!!.setRecognitionListener(object : RecognitionListener {
            private fun text(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            override fun onResults(b: Bundle?) = end(text(b))
            override fun onPartialResults(b: Bundle?) { text(b)?.let { if (it.isNotBlank()) heard = it } }
            override fun onError(e: Int) {
                note = when (e) {
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Il riconoscimento vocale ha bisogno di Internet. Puoi scrivere qui sotto."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Il microfono non è permesso. Puoi scrivere qui sotto."
                    12, 13 -> "Manca il riconoscimento vocale italiano. Puoi scrivere qui sotto."
                    else -> note
                }
                end(null)
            }
            override fun onReadyForSpeech(b: Bundle?) { note = null }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(t: Int, b: Bundle?) {}
        })
        ears.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "it-IT").putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true).putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, c.packageName))
        k.invokeOnCancellation { ears.cancel() }
    }

    fun close() { tts.stop(); tts.shutdown(); ears?.destroy() }
}

@Composable
fun VoicePage(store: Store) {
    val c = LocalContext.current
    val v = remember { Voice(c, store) }
    var asked by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { v.mic = it; if (!it) v.note = "Senza microfono puoi scrivere qui sotto."; asked = true }
    LaunchedEffect(Unit) { if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { v.mic = true; asked = true } else permission.launch(Manifest.permission.RECORD_AUDIO) }
    LaunchedEffect(asked) { if (asked) { Talk(v).run(); if (store.stack.lastOrNull() == Screen.Voice) store.back() } }
    DisposableEffect(Unit) { onDispose { v.close() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { v.visible = false; if (v.phase != Phase.IDLE) v.input.trySend("") }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { v.visible = true }
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }

    Page(if (v.card == null) "Comandi vocali" else if (v.card?.yes == "") "Quale?" else "Riassunto", store::back, bottom = { Controls(v) }) {
        val card = v.card
        AnimatedContent(card, label = "card", transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) }) { k ->
            if (k != null) Summary(k, { v.input.trySend(it) }) { store.replace(it) }
            else Column(Modifier.fillMaxWidth().padding(top = 24.dp), Arrangement.spacedBy(16.dp)) {
                Text(v.question, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.headlineSmall)
                if (v.question.startsWith(HELLO) || v.question.endsWith("Cos'altro?")) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Aggiungi lavoro", "Aggiungi materiali", "Cosa ho fatto oggi", "Quante ore questo mese", "Chi deve pagare", "Crea report", "Aiuto").forEach { s -> SuggestionChip({ v.input.trySend(s) }, { Text(s) }) }
                }
            }
        }
        if (card != null) Hint(v.question)
        v.note?.let { Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.small) { Text(it, Modifier.fillMaxWidth().padding(16.dp, 12.dp)) } }
    }
}

@Composable
private fun Summary(k: Card, say: (String) -> Unit, edit: (Screen) -> Unit) = Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) {
        Text(k.title, style = MaterialTheme.typography.titleLarge)
        k.rows.forEach { (a, b) ->
            val pick = k.yes.isEmpty()
            Row(if (pick) Modifier.fillMaxWidth().clickable { say(a) }.padding(vertical = 10.dp) else Modifier) {
                Text(a, if (pick) Modifier.width(32.dp) else Modifier.weight(.4f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(b, Modifier.weight(if (pick) 1f else .6f), style = MaterialTheme.typography.bodyLarge, fontWeight = if (a == "Totale") FontWeight.Bold else null)
            }
        }
        if (k.yes.isNotEmpty()) Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(12.dp)) {
            if (k.edit != null) OutlinedButton({ edit(k.edit) }, Modifier.weight(1f).height(48.dp)) { Text("Modifica") } else OutlinedButton({ say("no") }, Modifier.weight(1f).height(48.dp)) { Text("No") }
            Button({ say("sì") }, Modifier.weight(1f).height(48.dp)) { Text(k.yes) }
        }
    }
}

@Composable
private fun Controls(v: Voice) = Surface(color = MaterialTheme.colorScheme.surface) {
    var text by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    // The keyboard goes away, or it would cover the summary and its buttons
    val send = { if (text.isNotBlank()) { v.input.trySend(text.trim()); text = ""; focus.clearFocus() } }
    Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        if (v.heard.isNotBlank()) Text("«${v.heard}»", textAlign = TextAlign.Center, maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.size(104.dp), Alignment.Center) {
            if (v.phase == Phase.LISTENING) {
                val s by rememberInfiniteTransition(label = "mic").animateFloat(.8f, 1.08f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "mic")
                Box(Modifier.size(96.dp).scale(s).background(MaterialTheme.colorScheme.primaryContainer, CircleShape))
            }
            FilledIconButton({ v.input.trySend("") }, Modifier.size(72.dp), enabled = v.mic) { Icon(painterResource(R.drawable.ic_mic), if (v.phase == Phase.LISTENING) "Ferma" else "Parla", Modifier.size(34.dp)) }
        }
        Text(when { !v.mic -> "Scrivi la risposta"; v.phase == Phase.SPEAKING -> "Sto parlando. Tocca per rispondere subito"; v.phase == Phase.LISTENING -> "Ti ascolto…"; else -> "Tocca il microfono e parla" }, style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(text, { text = it }, Modifier.widthIn(max = 608.dp).fillMaxWidth(), placeholder = { Text("Oppure scrivi") }, singleLine = true, shape = CircleShape,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }),
            trailingIcon = { IconButton({ send() }, enabled = text.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "Invia") } })
    }
}
