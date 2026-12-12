package io.github.xnick417x.hatch.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.WrapText
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.xnick417x.hatch.ui.R
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Every STEPth line start, so a huge log indexes cheaply.
class TextLineIndex private constructor(
    private val file: File,
    val charset: Charset,
    private val starts: LongArray,
    val lineCount: Int,
) {
    // Reads count lines from from; very long lines are cut.
    fun read(from: Int, count: Int): List<String> {
        if (from >= lineCount) return emptyList()
        val out = ArrayList<String>(count)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(starts[from / STEP])
            val reader = LineReader(raf)
            repeat(from % STEP) { reader.skipLine() }
            repeat(count.coerceAtMost(lineCount - from)) {
                out += reader.readLine(charset) ?: return out
            }
        }
        return out
    }

    // Next line from from containing query, wrapping; null if none.
    fun find(query: String, from: Int): Int? {
        if (query.isEmpty() || lineCount == 0) return null
        val start = from.coerceIn(0, lineCount - 1)
        fun scan(first: Int, last: Int): Int? {
            var line = first
            while (line <= last) {
                val chunk = read(line, SCAN_CHUNK.coerceAtMost(last - line + 1))
                chunk.forEachIndexed { i, text -> if (text.contains(query, ignoreCase = true)) return line + i }
                line += chunk.size.coerceAtLeast(1)
            }
            return null
        }
        return scan(start, lineCount - 1) ?: if (start > 0) scan(0, start - 1) else null
    }

    // Streams the file to out with edits; other lines pass unchanged.
    fun writeWithEdits(out: File, edits: Map<Int, List<String>>) {
        java.io.BufferedOutputStream(out.outputStream(), 1024 * 1024).use { output ->
            var line = 0
            var editing = line in edits
            var previous = 0
            fun replacement(ending: ByteArray?) {
                val lines = edits[line].orEmpty()
                lines.forEachIndexed { i, text ->
                    output.write(text.toByteArray(charset))
                    if (i < lines.lastIndex || ending != null) output.write(ending ?: "\n".toByteArray())
                }
            }
            file.inputStream().buffered(1024 * 1024).use { input ->
                val buf = ByteArray(1024 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    for (i in 0 until n) {
                        val b = buf[i].toInt()
                        if (b == '\n'.code) {
                            if (editing) replacement(if (previous == '\r'.code) "\r\n".toByteArray() else "\n".toByteArray()) else output.write(b)
                            line++
                            editing = line in edits
                        } else if (!editing) {
                            output.write(b)
                        }
                        previous = b
                    }
                }
            }
            // A last line with no newline after it.
            if (editing && line < lineCount) replacement(null)
            output.flush()
        }
    }

    private class LineReader(private val raf: RandomAccessFile) {
        private val buf = ByteArray(64 * 1024)
        private var len = 0
        private var pos = 0

        private fun fill(): Boolean {
            len = raf.read(buf)
            pos = 0
            return len > 0
        }

        fun skipLine() {
            while (true) {
                if (pos >= len && !fill()) return
                val b = buf[pos++]
                if (b == '\n'.code.toByte()) return
            }
        }

        fun readLine(charset: Charset): String? {
            val bytes = java.io.ByteArrayOutputStream()
            var any = false
            while (true) {
                if (pos >= len && !fill()) break
                any = true
                val b = buf[pos++]
                if (b == '\n'.code.toByte()) break
                if (bytes.size() < MAX_LINE_BYTES) bytes.write(b.toInt())
            }
            if (!any) return null
            val text = String(bytes.toByteArray(), charset).trimEnd('\r')
            return if (bytes.size() >= MAX_LINE_BYTES) text + CLIPPED else text
        }
    }

    companion object {
        const val STEP = 64
        private const val SCAN_CHUNK = 2048
        private const val MAX_LINE_BYTES = 16 * 1024
        // Ends a shortened line, unlike a real "…" in the text.
        const val CLIPPED = "…\u200B"

        fun isUtf16(file: File): Boolean {
            val head = ByteArray(2)
            val n = file.inputStream().use { it.read(head) }
            return n == 2 && ((head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte()) || (head[0] == 0xFE.toByte() && head[1] == 0xFF.toByte()))
        }

        // Null for UTF-16, which the regular editor handles.
        fun build(file: File, onProgress: (Float) -> Unit = {}): TextLineIndex? {
            val total = file.length().coerceAtLeast(1)
            val head = ByteArray(minOf(total, 64 * 1024L).toInt())
            file.inputStream().use { it.read(head) }
            if (head.size >= 2 && ((head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte()) || (head[0] == 0xFE.toByte() && head[1] == 0xFF.toByte()))) return null
            // Non-UTF-8 is read as Windows text, else Latin-1.
            val windowsHoles = setOf(0x81, 0x8D, 0x8F, 0x90, 0x9D)
            val charset = when {
                isUtf8(head) -> Charsets.UTF_8
                head.none { (it.toInt() and 0xFF) in windowsHoles } -> Charset.forName("windows-1252")
                else -> Charsets.ISO_8859_1
            }
            val starts = LongArrayBuilder()
            starts.add(0L)
            var lines = 0
            var offset = 0L
            var lastByte: Byte = '\n'.code.toByte()
            val buf = ByteArray(1024 * 1024)
            file.inputStream().buffered(1024 * 1024).use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    for (i in 0 until n) {
                        if (buf[i] == '\n'.code.toByte()) {
                            lines++
                            if (lines % STEP == 0) starts.add(offset + i + 1)
                        }
                    }
                    lastByte = buf[n - 1]
                    offset += n
                    onProgress(offset.toFloat() / total)
                }
            }
            // A last line without a newline still counts.
            if (offset > 0 && lastByte != '\n'.code.toByte()) lines++
            return TextLineIndex(file, charset, starts.toArray(), lines)
        }

        // Strict UTF-8 check; a cut character at the end is allowed.
        private fun isUtf8(bytes: ByteArray): Boolean {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            val safe = bytes.size.let { n -> if (n > 4) n - 4 else n }
            return runCatching { decoder.decode(java.nio.ByteBuffer.wrap(bytes, 0, safe)) }.isSuccess
        }
    }

    private class LongArrayBuilder {
        private var data = LongArray(1024)
        private var size = 0
        fun add(v: Long) {
            if (size == data.size) data = data.copyOf(size * 2)
            data[size++] = v
        }
        fun toArray(): LongArray = data.copyOf(size)
    }
}

private const val PAGE = 200

// Read-only viewer for huge text, reading only visible lines.
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LargeTextViewer(path: String, editable: Boolean = false, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val file = remember(path) { File(path) }
    var progress by remember(path) { mutableStateOf(0f) }
    var index by remember(path) { mutableStateOf<TextLineIndex?>(null) }
    var failed by remember(path) { mutableStateOf(false) }
    // Says plainly that big UTF-16 text can't be read here.
    var utf16 by remember(path) { mutableStateOf(false) }
    // Bumped after saving, so the file is indexed and read again.
    var version by remember(path) { mutableStateOf(0) }
    LaunchedEffect(path, version) {
        val built = withContext(Dispatchers.IO) { runCatching { TextLineIndex.build(file) { progress = it } }.getOrNull() }
        if (built == null) {
            utf16 = withContext(Dispatchers.IO) { runCatching { TextLineIndex.isUtf16(file) }.getOrDefault(false) }
            failed = true
        } else {
            index = built
        }
    }
    val pages = remember(path, version) { LruCache<Int, List<String>>(40) }
    // One read per page, shared by every row that waits for it.
    val pageLoads = remember(path, version) { HashMap<Int, kotlinx.coroutines.Deferred<List<String>>>() }
    val readScope = rememberCoroutineScope()
    // Line-by-line editing; saving streams, so any size works.
    val canWrite by produceState(false, path) { value = editable && withContext(Dispatchers.IO) { file.canWrite() } }
    var editing by remember(path) { mutableStateOf(false) }
    val edits = remember(path, version) { androidx.compose.runtime.mutableStateMapOf<Int, List<String>>() }
    var editLine by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    var askDiscard by remember { mutableStateOf(false) }
    val close = { if (edits.isNotEmpty()) askDiscard = true else onDismiss() }
    val saveScope = rememberCoroutineScope()
    val saveFailed = stringResource(R.string.ui_large_text_save_failed)
    var saveError by remember { mutableStateOf<String?>(null) }
    fun save() {
        val idx = index ?: return
        val snapshot = edits.toMap()
        saving = true
        saveScope.launch {
            val ok = withContext(Dispatchers.IO) {
                val temp = File(file.parentFile, ".${java.util.UUID.randomUUID()}.hatch-edit")
                try {
                    runCatching {
                        idx.writeWithEdits(temp, snapshot)
                        java.io.FileOutputStream(temp, true).use { it.fd.sync() }
                        if (!temp.renameTo(file)) error("rename")
                    }.isSuccess
                } finally {
                    if (temp.exists()) temp.delete()
                }
            }
            saving = false
            if (ok) {
                index = null
                version++
            } else {
                saveError = saveFailed
            }
        }
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var wrap by remember { mutableStateOf(true) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var searchNote by remember { mutableStateOf<String?>(null) }
    var askLine by remember { mutableStateOf(false) }
    val noMatch = stringResource(R.string.ui_large_text_no_match)

    fun findNext() {
        val idx = index ?: return
        val from = listState.firstVisibleItemIndex + if (searchNote == null) 0 else 1
        scope.launch {
            val hit = withContext(Dispatchers.IO) { idx.find(query, from) }
            if (hit == null) {
                searchNote = noMatch
            } else {
                searchNote = ""
                listState.scrollToItem(hit)
            }
        }
    }

    // Every way out goes through close, so unsaved edits are always asked about.
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        BackHandler { close() }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(4.dp)) {
                    IconButton(onClick = close) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.ui_large_text_close))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(file.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val idx = index
                        val line by remember { derivedStateOf { listState.firstVisibleItemIndex + 1 } }
                        Text(
                            if (idx != null) {
                                stringResource(R.string.ui_large_text_lines, line, idx.lineCount, idx.charset.displayName())
                            } else {
                                stringResource(R.string.ui_large_text_read_only)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { searching = !searching }, enabled = index != null) {
                        Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.ui_large_text_search))
                    }
                    IconButton(onClick = { askLine = true }, enabled = index != null) {
                        Icon(Icons.Outlined.Tag, contentDescription = stringResource(R.string.ui_large_text_go_to_line))
                    }
                    if (canWrite) {
                        IconButton(onClick = { editing = !editing }) {
                            Icon(
                                Icons.Outlined.Edit,
                                contentDescription = stringResource(R.string.ui_large_text_edit),
                                tint = if (editing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (edits.isNotEmpty()) {
                        IconButton(onClick = { save() }, enabled = !saving) {
                            if (saving) {
                                CircularProgressIndicator(Modifier.width(20.dp))
                            } else {
                                Icon(Icons.Outlined.Save, contentDescription = stringResource(R.string.ui_large_text_save))
                            }
                        }
                    }
                    IconButton(onClick = { wrap = !wrap }) {
                        Icon(
                            Icons.AutoMirrored.Outlined.WrapText,
                            contentDescription = stringResource(R.string.ui_large_text_wrap),
                            tint = if (wrap) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (searching) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp)) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = {
                                query = it
                                searchNote = null
                            },
                            label = { Text(stringResource(R.string.ui_large_text_search)) },
                            supportingText = searchNote?.takeIf { it.isNotEmpty() }?.let { { Text(it) } },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { findNext() }),
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { findNext() }, enabled = query.isNotEmpty()) {
                            Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = stringResource(R.string.ui_large_text_next))
                        }
                    }
                }
                val idx = index
                when {
                    idx != null -> Box(Modifier.fillMaxSize()) {
                        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                            items(idx.lineCount) { line ->
                                val page = line / PAGE
                                val text by produceState(pages.get(page)?.getOrNull(line % PAGE), page) {
                                    if (value == null) {
                                        val load = pageLoads.getOrPut(page) { readScope.async(Dispatchers.IO) { idx.read(page * PAGE, PAGE) } }
                                        val loaded = load.await()
                                        pageLoads.remove(page)
                                        pages.put(page, loaded)
                                        value = loaded.getOrNull(line % PAGE)
                                    }
                                }
                                val edited = edits[line]
                                val removed = stringResource(R.string.ui_large_text_deleted)
                                val shown = when {
                                    edited == null -> text
                                    edited.isEmpty() -> removed
                                    else -> edited.joinToString("\n")
                                }
                                val hit = query.isNotEmpty() && shown?.contains(query, ignoreCase = true) == true
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(
                                            when {
                                                edited != null -> MaterialTheme.colorScheme.tertiaryContainer
                                                hit -> MaterialTheme.colorScheme.secondaryContainer
                                                else -> MaterialTheme.colorScheme.surface
                                            },
                                        )
                                        .combinedClickable(
                                            onClick = {
                                                // No edits while saving; they would be lost in renumbering.
                                                if (editing && text != null && !saving) {
                                                    // Saving a shortened line would cut the rest of it off the file.
                                                    if (text.orEmpty().endsWith(TextLineIndex.CLIPPED)) {
                                                        android.widget.Toast.makeText(context, R.string.ui_large_text_line_too_long, android.widget.Toast.LENGTH_LONG).show()
                                                    } else {
                                                        editLine = line
                                                    }
                                                }
                                            },
                                            onLongClick = {
                                                val cm = context.getSystemService(ClipboardManager::class.java)
                                                cm?.setPrimaryClip(ClipData.newPlainText(file.name, text.orEmpty()))
                                            },
                                        )
                                        .padding(start = 2.dp, end = 8.dp, top = 1.dp, bottom = 1.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        (line + 1).toString(),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Start,
                                        modifier = Modifier.width(56.dp),
                                    )
                                    Text(
                                        shown ?: "",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        softWrap = wrap,
                                        maxLines = if (wrap) Int.MAX_VALUE else 1,
                                        overflow = if (wrap) TextOverflow.Clip else TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                        LazyListFastScrollbar(listState, Modifier.align(Alignment.TopEnd))
                    }
                    failed -> Text(
                        stringResource(if (utf16) R.string.ui_large_text_utf16 else R.string.ui_large_text_failed),
                        modifier = Modifier.padding(24.dp),
                    )
                    else -> Column(
                        Modifier.fillMaxSize().padding(32.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.ui_large_text_indexing), modifier = Modifier.padding(top = 16.dp))
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    }
                }
            }
        }
    }

    val idx = index
    if (askLine && idx != null) {
        var text by remember { mutableStateOf("") }
        val target = text.toIntOrNull()?.takeIf { it in 1..idx.lineCount }
        AlertDialog(
            onDismissRequest = { askLine = false },
            title = { Text(stringResource(R.string.ui_large_text_go_to_line)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> text = v.filter { it.isDigit() }.take(10) },
                    label = { Text(stringResource(R.string.ui_large_text_line_range, idx.lineCount)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(enabled = target != null, onClick = {
                    askLine = false
                    target?.let { scope.launch { listState.scrollToItem(it - 1) } }
                }) { Text(stringResource(R.string.ui_large_text_go)) }
            },
            dismissButton = { TextButton(onClick = { askLine = false }) { Text(stringResource(R.string.ui_large_text_cancel)) } },
        )
    }

    editLine?.let { line ->
        val original = remember(line) { pages.get(line / PAGE)?.getOrNull(line % PAGE) ?: "" }
        var draft by remember(line) { mutableStateOf(edits[line]?.joinToString("\n") ?: original) }
        // A Latin or Windows file can't hold emoji; they'd become "?".
        val draftFits = remember(draft, index) { index?.charset?.newEncoder()?.canEncode(draft) ?: true }
        AlertDialog(
            onDismissRequest = { editLine = null },
            title = { Text(stringResource(R.string.ui_large_text_edit_line, line + 1)) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                    isError = !draftFits,
                    supportingText = if (draftFits) null else { { Text(stringResource(R.string.ui_large_text_cant_encode, index?.charset?.displayName().orEmpty())) } },
                )
            },
            confirmButton = {
                TextButton(enabled = draftFits, onClick = {
                    // A newline in the box adds lines below this one.
                    edits[line] = draft.split("\n")
                    editLine = null
                }) { Text(stringResource(R.string.ui_large_text_apply)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        edits[line] = emptyList()
                        editLine = null
                    }) { Text(stringResource(R.string.ui_large_text_delete_line)) }
                    TextButton(onClick = { editLine = null }) { Text(stringResource(R.string.ui_large_text_cancel)) }
                }
            },
        )
    }
    if (askDiscard) {
        AlertDialog(
            onDismissRequest = { askDiscard = false },
            text = { Text(stringResource(R.string.ui_large_text_discard)) },
            confirmButton = {
                TextButton(onClick = {
                    askDiscard = false
                    onDismiss()
                }) { Text(stringResource(R.string.ui_large_text_discard_yes)) }
            },
            dismissButton = { TextButton(onClick = { askDiscard = false }) { Text(stringResource(R.string.ui_large_text_cancel)) } },
        )
    }
    saveError?.let { message ->
        AlertDialog(
            onDismissRequest = { saveError = null },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { saveError = null }) { Text(stringResource(R.string.ui_large_text_ok)) } },
        )
    }
}

// Too big for the editor: these open in [LargeTextViewer] instead.
fun isLargeTextFile(path: String): Boolean = File(path).length() > MAX_EDITOR_BYTES
