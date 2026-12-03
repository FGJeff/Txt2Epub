package com.txt2epub.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

class AppState {
    var fileName by mutableStateOf("")
    var raw by mutableStateOf("")
    var title by mutableStateOf("")
    var author by mutableStateOf("")
    var desc by mutableStateOf("")
    var cover by mutableStateOf<ByteArray?>(null)
    var customRegex by mutableStateOf("")
    var indent by mutableStateOf(true)
    var centerTitle by mutableStateOf(true)
    var lineHeight by mutableStateOf(1.6f)
    var editing by mutableStateOf(-1)
    var message by mutableStateOf<String?>(null)
    val chapters = mutableStateListOf<Chapter>()

    fun snapshot() = BookData(
        title, author, desc, cover, chapters.toList(), indent, lineHeight, centerTitle
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                Surface(modifier = Modifier.fillMaxWidth()) { App() }
            }
        }
    }
}

private fun readTxt(ctx: Context, uri: Uri): Pair<String, String> {
    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        ?: throw IOException("无法打开文件")
    var name = "未命名.txt"
    ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0) name = c.getString(i) ?: name
        }
    }
    return name to TxtParser.decode(bytes)
}

private fun loadCover(ctx: Context, uri: Uri): ByteArray? {
    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    var s = 1
    while (o.outHeight / s > 2400 || o.outWidth / s > 2400) s *= 2
    val o2 = BitmapFactory.Options().apply { inSampleSize = s }
    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o2) ?: return null
    val bos = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.JPEG, 90, bos)
    return bos.toByteArray()
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val st = remember { AppState() }
    val scope = rememberCoroutineScope()

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            try {
                val r = withContext(Dispatchers.IO) {
                    val (name, text) = readTxt(ctx, uri)
                    val title = name.substringBeforeLast('.')
                    Triple(name, text, TxtParser.parse(text, null, title))
                }
                st.fileName = r.first
                st.raw = r.second
                st.title = r.first.substringBeforeLast('.')
                st.chapters.clear()
                st.chapters.addAll(r.third)
                st.message = "已识别 ${r.third.size} 个章节"
            } catch (e: Exception) {
                st.message = "读取失败：${e.message}"
            }
        }
    }

    val coverLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            try {
                val b = withContext(Dispatchers.IO) { loadCover(ctx, uri) }
                if (b != null) st.cover = b else st.message = "无法读取这张图片"
            } catch (e: Exception) {
                st.message = "封面读取失败：${e.message}"
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/epub+zip")
    ) { uri: Uri? ->
        if (uri != null) {
            val book = st.snapshot()
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val os = ctx.contentResolver.openOutputStream(uri) ?: throw IOException("无法写入文件")
                        os.use { EpubWriter.write(book, it) }
                    }
                    st.message = "导出成功，共 ${book.chapters.size} 章"
                } catch (e: Exception) {
                    st.message = "导出失败：${e.message}"
                }
            }
        }
    }

    val reparse: () -> Unit = {
        scope.launch {
            try {
                val rx = st.customRegex.trim().takeIf { it.isNotEmpty() }?.let { Regex(it) }
                val r = withContext(Dispatchers.IO) { TxtParser.parse(st.raw, rx, st.title) }
                st.chapters.clear()
                st.chapters.addAll(r)
                st.message = "已重新识别 ${r.size} 个章节"
            } catch (e: Exception) {
                st.message = "规则有误：${e.message}"
            }
        }
    }

    LaunchedEffect(st.message) {
        val m = st.message
        if (m != null) {
            Toast.makeText(ctx, m, Toast.LENGTH_SHORT).show()
            st.message = null
        }
    }

    BackHandler(enabled = st.editing >= 0) { st.editing = -1 }

    if (st.editing in st.chapters.indices) {
        ChapterEditor(st)
    } else {
        MainScreen(
            st = st,
            onImport = { importLauncher.launch(arrayOf("*/*")) },
            onCover = { coverLauncher.launch("image/*") },
            onReparse = reparse,
            onExport = {
                val safe = st.title.trim().ifEmpty { "book" }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                exportLauncher.launch("$safe.epub")
            }
        )
    }
}

@Composable
fun MainScreen(
    st: AppState,
    onImport: () -> Unit,
    onCover: () -> Unit,
    onReparse: () -> Unit,
    onExport: () -> Unit
) {
    Scaffold(bottomBar = {
        Surface(tonalElevation = 3.dp) {
            Button(
                onClick = onExport,
                enabled = st.chapters.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().padding(12.dp)
            ) { Text("导出 EPUB") }
        }
    }) { pad ->
        LazyColumn(
            modifier = Modifier.padding(pad).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text(
                    "TXT 转 EPUB",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(top = 12.dp)
                )
            }
            item {
                Button(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                    Text(if (st.fileName.isEmpty()) "导入 TXT 文件" else "重新导入（当前：${st.fileName}）")
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("书籍信息", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = st.title, onValueChange = { st.title = it },
                            label = { Text("书名") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = st.author, onValueChange = { st.author = it },
                            label = { Text("作者") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = st.desc, onValueChange = { st.desc = it },
                            label = { Text("简介") }, minLines = 2, modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val bmp = remember(st.cover) {
                                st.cover?.let { b ->
                                    val o = BitmapFactory.Options().apply { inSampleSize = 4 }
                                    BitmapFactory.decodeByteArray(b, 0, b.size, o)?.asImageBitmap()
                                }
                            }
                            if (bmp != null) {
                                Image(bitmap = bmp, contentDescription = "封面", modifier = Modifier.height(120.dp))
                            } else {
                                Text("未设置封面")
                            }
                            Column {
                                OutlinedButton(onClick = onCover) { Text("选择封面") }
                                if (st.cover != null) TextButton(onClick = { st.cover = null }) { Text("移除封面") }
                            }
                        }
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("章节识别", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "默认自动识别：第X章/回/节/卷、序章、楔子、番外、后记、Chapter N 等。识别不准时，可填自定义规则（正则表达式）。",
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedTextField(
                            value = st.customRegex, onValueChange = { st.customRegex = it },
                            label = { Text("自定义规则（留空=自动）") },
                            placeholder = { Text("例如 ^第.{1,6}章") },
                            singleLine = true, modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(
                            onClick = onReparse, enabled = st.raw.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("重新识别（会覆盖已做的修改）") }
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("全书排版", style = MaterialTheme.typography.titleMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("首行缩进 2 字", Modifier.weight(1f))
                            Switch(checked = st.indent, onCheckedChange = { st.indent = it })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("章节标题居中", Modifier.weight(1f))
                            Switch(checked = st.centerTitle, onCheckedChange = { st.centerTitle = it })
                        }
                        Text("行距 ${"%.1f".format(st.lineHeight)}")
                        Slider(
                            value = st.lineHeight, onValueChange = { st.lineHeight = it },
                            valueRange = 1.2f..2.4f
                        )
                    }
                }
            }
            item {
                Text(
                    "章节（${st.chapters.size}）— 点击章节可编辑",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            itemsIndexed(st.chapters) { i, ch ->
                Card(Modifier.fillMaxWidth().clickable { st.editing = i }) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            (if (ch.level == 1) "【卷】" else "") + ch.title,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (ch.level == 1) FontWeight.Bold else FontWeight.Normal
                        )
                        Text("${ch.text.length}字", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
fun ChapterEditor(st: AppState) {
    val idx = st.editing
    val ch = st.chapters[idx]
    var title by remember(idx) { mutableStateOf(ch.title) }
    var level by remember(idx) { mutableStateOf(ch.level) }
    var tf by remember(idx) { mutableStateOf(TextFieldValue(ch.text)) }
    var confirmDelete by remember(idx) { mutableStateOf(false) }

    fun cleanTitle() = title.trim().ifEmpty { "未命名" }

    Scaffold(bottomBar = {
        Surface(tonalElevation = 3.dp) {
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(onClick = { st.editing = -1 }, modifier = Modifier.weight(1f)) { Text("取消") }
                Button(
                    onClick = {
                        st.chapters[idx] = Chapter(cleanTitle(), level, tf.text)
                        st.editing = -1
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("保存") }
            }
        }
    }) { pad ->
        Column(
            Modifier.padding(pad).padding(12.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("编辑章节 ${idx + 1} / ${st.chapters.size}", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = title, onValueChange = { title = it },
                label = { Text("章节标题") }, singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(2 to "章", 1 to "卷（目录一级）").forEach { (lv, label) ->
                    if (level == lv) Button(onClick = { level = lv }) { Text(label) }
                    else OutlinedButton(onClick = { level = lv }) { Text(label) }
                }
            }
            OutlinedTextField(
                value = tf, onValueChange = { tf = it },
                label = { Text("正文（光标位置可用于拆分）") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 300.dp)
            )
            OutlinedButton(
                onClick = {
                    val pos = tf.selection.start.coerceIn(0, tf.text.length)
                    val a = tf.text.substring(0, pos).trimEnd()
                    val b = tf.text.substring(pos).trimStart()
                    st.chapters[idx] = Chapter(cleanTitle(), level, a)
                    st.chapters.add(idx + 1, Chapter("新章节", 2, b))
                    st.editing = idx + 1
                    st.message = "已拆分，请给新章节命名"
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("在光标处拆分成两章") }
            OutlinedButton(
                onClick = {
                    if (idx > 0) {
                        val prev = st.chapters[idx - 1]
                        st.chapters[idx - 1] = prev.copy(text = prev.text + "\n" + tf.text)
                        st.chapters.removeAt(idx)
                        st.editing = -1
                        st.message = "已并入上一章"
                    }
                },
                enabled = idx > 0,
                modifier = Modifier.fillMaxWidth()
            ) { Text("并入上一章") }
            OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                Text("删除这一章")
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除这一章？") },
            text = { Text("正文也会一并删除，无法撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    st.chapters.removeAt(idx)
                    st.editing = -1
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } }
        )
    }
}
