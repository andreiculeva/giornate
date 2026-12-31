package io.github.andreiculeva.giornate

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.AtomicFile
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

data class WorkDraft(val work: Work, val materials: List<Expense>)
data class Order(val period: Period, val each: Boolean)

sealed interface Screen {
    data class EditWork(val id: Long, val date: LocalDate, val clientId: Long? = null, val place: String = "", val draft: WorkDraft? = null) : Screen
    data class EditClient(val id: Long, val draft: Client? = null) : Screen
    data class EditExpense(val id: Long, val target: Target, val draft: Expense? = null) : Screen
    /** With [order], the PDF is made at once. */
    data class Sheet(val target: Target, val order: Order? = null) : Screen
    data object Voice : Screen
    /** Shows [Store.day]. */
    data object Day : Screen
    data object Settings : Screen
    data object Company : Screen
    data object Rate : Screen
}

fun picture(logo: String): Bitmap? = if (logo.isEmpty()) null else try { Base64.decode(logo, Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) } } catch (_: Exception) { null }

/** All data in memory, written to one file at every change. */
class Store(app: Application) : AndroidViewModel(app) {
    private val file = AtomicFile(File(app.filesDir, "giornate.json"))
    var data by mutableStateOf(Data()); private set
    /** Takes back what [message] says was done. */
    var undo: ((Data) -> Data)? = null
    var message by mutableStateOf<String?>(null)
    /** Sections in the order they were opened, the calendar always first: back goes through them. */
    private val tabs = mutableStateListOf(0)
    val tab get() = tabs.last()
    var month by mutableStateOf(YearMonth.now())
    var day by mutableStateOf(LocalDate.now())
    val stack = mutableStateListOf<Screen>()

    init {
        if (file.baseFile.exists()) try { data = parseData(String(file.readFully())) } catch (_: Exception) {
            // Never write over something that can't be read
            file.baseFile.copyTo(File(app.filesDir, "giornate-illeggibile-${System.currentTimeMillis()}.json"))
            message = "I dati salvati non si leggono. Ne ho tenuto una copia; puoi ripristinare un tuo backup dalle impostazioni."
        }
    }

    fun change(f: (Data) -> Data): Boolean {
        val new = f(data)
        val out = try { file.startWrite() } catch (_: Exception) { message = "Non riesco a salvare: controlla lo spazio libero."; return false }
        return try { out.write(new.toJson().toByteArray()); file.finishWrite(out); data = new; true }
        catch (_: Exception) { file.failWrite(out); message = "Non riesco a salvare: controlla lo spazio libero."; false }
    }

    fun open(s: Screen) { stack.add(s) }
    fun replace(s: Screen) { stack[stack.lastIndex] = s }
    fun show(t: Int) { if (t == 0) tabs.removeRange(1, tabs.size) else { tabs.remove(t); tabs.add(t) } }
    val canGoBack get() = stack.isNotEmpty() || tabs.size > 1
    fun back() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) else if (tabs.size > 1) tabs.removeAt(tabs.lastIndex) }

    /** Reads a picture and makes it small enough to live in the data file. Null when it isn't one. */
    fun logo(from: Uri): String? = try {
        val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getApplication<Application>().contentResolver, from)) { d, info, _ ->
            val k = minOf(1f, 600f / maxOf(info.size.width, info.size.height))
            d.setTargetSize(maxOf(1, (info.size.width * k).toInt()), maxOf(1, (info.size.height * k).toInt()))
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val out = ByteArrayOutputStream()
        b.compress(if (b.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, out)
        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    } catch (_: Exception) { null }

    /** Marks as paid (or not) and offers to take it back. */
    fun pay(r: Report, paid: Boolean) {
        val works = data.works.associate { it.id to it.paid }; val costs = data.expenses.associate { it.id to it.paid }
        if (change { it.setPaid(r, if (paid) LocalDate.now() else null) }) {
            undo = { d -> d.copy(works = d.works.map { if (it.id in works) it.copy(paid = works[it.id]) else it }, expenses = d.expenses.map { if (it.id in costs) it.copy(paid = costs[it.id]) else it }) }
            message = if (paid) "Segnato come pagato" else "Segnato da pagare"
        }
    }

    fun backup(to: Uri) = try {
        getApplication<Application>().contentResolver.openOutputStream(to, "wt")!!.use { it.write(data.toJson().toByteArray()) }; message = "Backup salvato"
    } catch (_: Exception) { message = "Backup non riuscito" }

    fun read(from: Uri): Data? = try {
        parseData(getApplication<Application>().contentResolver.openInputStream(from)!!.use { String(it.readBytes()) })
    } catch (_: Exception) { message = "Questo file non è un backup di Giornate"; null }

    suspend fun pdf(t: Target, r: Report, period: String, each: Boolean): File? = data.let { data -> withContext(Dispatchers.IO) { try {
        val name = when (t) { is Target.OfClient -> data.client(t.id)?.name.orEmpty(); is Target.OfPlace -> t.name }
        val dir = File(getApplication<Application>().cacheDir, "report").apply { listFiles()?.forEach { it.delete() } }
        File(dir, "Report ${name.replace(Regex("""[^\p{L}\p{N} ._-]"""), " ").trim().take(60)} ${LocalDate.now()}.pdf").also { Pdf(data, t, r, period, each).write(it) }
    } catch (_: Exception) { message = "Non riesco a creare il PDF"; null } } }
}
