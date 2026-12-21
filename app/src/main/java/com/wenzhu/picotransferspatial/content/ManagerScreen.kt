package com.wenzhu.picotransferspatial.content

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.wenzhu.picotransferspatial.net.Entry
import com.wenzhu.picotransferspatial.net.FileBrowser
import com.wenzhu.picotransferspatial.net.FileOps
import com.wenzhu.picotransferspatial.net.Hub
import java.io.File

private val MBg = Color(0xFF15161B)
private val MCard = Color(0xFF23252D)
private val MSel = Color(0xFF2F5FD0)
private val MAccent = Color(0xFF5B9BFF)
private val MSub = Color(0xFF9AA0AD)
private val MDanger = Color(0xFFC0463C)

/**
 * 文件管理：像资源管理器一样浏览头显里的所有文件，
 * 可以删除、重命名、新建文件夹、移动、复制，也能勾选多选直接发给电脑。
 */
@Composable
fun ManagerScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val entries = FileBrowser.entries
    val curPath = FileBrowser.path.value
    val granted = FileBrowser.granted.value
    val loading = FileBrowser.loading.value
    val err = FileBrowser.error.value
    val busy = FileOps.busy.value
    val note = FileOps.lastMsg.value
    val peer = Hub.selectedPeer.value

    val sel = remember { mutableStateListOf<String>() }
    val pending = remember { mutableStateListOf<String>() }
    var mode by remember { mutableStateOf("") }      // "" / "move" / "copy"
    var dlg by remember { mutableStateOf("") }       // "" / "new" / "rename" / "delete"
    var nameInput by remember { mutableStateOf(TextFieldValue("")) }
    var free by remember { mutableStateOf(0L) }

    LaunchedEffect(curPath) {
        free = try {
            File(curPath).usableSpace
        } catch (_: Exception) {
            0L
        }
    }

    val selItems = entries.filter { sel.contains(it.path) }
    val selBytes = selItems.sumOf { if (it.dir) 0L else it.size }

    fun toggle(p: String) {
        if (sel.contains(p)) sel.remove(p) else sel.add(p)
    }

    // 没有「所有文件访问」就先引导授权
    if (!granted) {
        Column(
            Modifier.fillMaxSize().background(MBg).padding(20.dp)
        ) {
            PillM("‹ 返回", Color(0xFF3A3D46)) { onClose() }
            Spacer(Modifier.height(16.dp))
            Text("文件管理需要「所有文件访问」", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "打开后可以看到头显里全部文件和文件夹（录屏、图片、音乐、3D 模型、APK、文档…），并做删除、移动、新建文件夹。",
                color = MSub, fontSize = 13.sp
            )
            Spacer(Modifier.height(14.dp))
            Row {
                PillM("去开启", MAccent) { FileBrowser.openSettings(ctx) }
                Spacer(Modifier.width(8.dp))
                PillM("我开好了，刷新", Color(0xFF3A3D46)) {
                    if (FileBrowser.check(ctx)) FileBrowser.open(FileBrowser.currentPath())
                }
            }
        }
        return
    }

    Box(Modifier.fillMaxSize().background(MBg)) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {

            // ---------- 头部 ----------
            Row(verticalAlignment = Alignment.CenterVertically) {
                PillM("‹ 返回", Color(0xFF3A3D46)) {
                    sel.clear()
                    onClose()
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("文件管理", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = curPath, color = MSub, fontSize = 11.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text("剩余 ${Hub.human(free)}", color = MSub, fontSize = 11.sp)
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                PillM("← 上级", Color(0xFF3A3D46)) {
                    if (!FileBrowser.up()) FileOps.lastMsg.value = "已经是最外层了"
                }
                Spacer(Modifier.width(6.dp))
                PillM(if (loading) "读取中…" else "刷新", Color(0xFF3A3D46)) { FileBrowser.refresh() }
                Spacer(Modifier.width(6.dp))
                PillM(if (selItems.isNotEmpty() && selItems.size == entries.size) "全不选" else "全选", Color(0xFF2C3040)) {
                    if (selItems.isNotEmpty() && selItems.size == entries.size) {
                        sel.clear()
                    } else {
                        sel.clear()
                        for (e in entries) sel.add(e.path)
                    }
                }
                Spacer(Modifier.width(6.dp))
                PillM("＋ 新建文件夹", Color(0xFF2C3040)) {
                    val d = "新建文件夹"
                    nameInput = TextFieldValue(d, selection = TextRange(0, d.length))
                    dlg = "new"
                }
                Spacer(Modifier.weight(1f))
                Text("${entries.size} 项", color = MSub, fontSize = 12.sp)
            }

            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                for (s in FileBrowser.shortcuts.take(3)) {
                    PillM(s.first, Color(0xFF20232B)) { sel.clear(); FileBrowser.open(s.second) }
                    Spacer(Modifier.width(6.dp))
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                for (s in FileBrowser.shortcuts.drop(3)) {
                    PillM(s.first, Color(0xFF20232B)) { sel.clear(); FileBrowser.open(s.second) }
                    Spacer(Modifier.width(6.dp))
                }
            }

            if (err.isNotEmpty() || note.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (err.isNotEmpty()) err else if (busy) "正在处理…" else note,
                    color = if (err.isNotEmpty()) Color(0xFFE06C6C) else MAccent,
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }

            // ---------- 列表 ----------
            Spacer(Modifier.height(8.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                if (entries.isEmpty()) {
                    HintM(if (loading) "正在读取目录…" else "这个文件夹是空的")
                } else {
                    for (e in entries) {
                        MgrRow(
                            e = e,
                            selected = sel.contains(e.path),
                            mode = mode,
                            onToggle = { toggle(e.path) },
                            onEnter = { sel.clear(); FileBrowser.open(e.path) }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            // ---------- 底部操作栏 ----------
            Spacer(Modifier.height(8.dp))
            if (mode == "move" || mode == "copy") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(MCard, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (mode == "move") "移动到：$curPath" else "复制到：$curPath",
                            color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "先进入目标文件夹，再点右边按钮（待处理 ${pending.size} 项）",
                            color = MSub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    PillM(if (mode == "move") "移动到这里" else "复制到这里", MAccent) {
                        val paths = pending.toList()
                        val move = mode == "move"
                        mode = ""
                        pending.clear()
                        FileOps.transfer(paths, curPath, move)
                    }
                    Spacer(Modifier.width(6.dp))
                    PillM("取消", Color(0xFF3A3D46)) { mode = ""; pending.clear() }
                }
            } else if (selItems.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(MCard, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "已选 ${selItems.size} 项 · ${Hub.human(selBytes)}",
                            color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = if (selItems.size == 1) selItems[0].name else "勾选文件后可以移动 / 复制 / 删除 / 发送",
                            color = MSub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    PillM("移动", Color(0xFF2C3040)) {
                        pending.clear()
                        pending.addAll(selItems.map { it.path })
                        sel.clear()
                        mode = "move"
                    }
                    Spacer(Modifier.width(5.dp))
                    PillM("复制", Color(0xFF2C3040)) {
                        pending.clear()
                        pending.addAll(selItems.map { it.path })
                        sel.clear()
                        mode = "copy"
                    }
                    if (selItems.size == 1) {
                        Spacer(Modifier.width(5.dp))
                        PillM("重命名", Color(0xFF2C3040)) {
                            val n = selItems[0].name
                            // 选中主体名（不含扩展名），打字直接替换，后缀保留
                            val dot = n.lastIndexOf('.')
                            val end = if (dot > 0) dot else n.length
                            nameInput = TextFieldValue(n, selection = TextRange(0, end))
                            dlg = "rename"
                        }
                    }
                    Spacer(Modifier.width(5.dp))
                    PillM("删除", MDanger) { dlg = "delete" }
                    if (peer != null && selItems.any { !it.dir }) {
                        Spacer(Modifier.width(5.dp))
                        PillM("发给 ${peer.name}", MAccent) {
                            val files = selItems.filter { !it.dir }.map { it.path }
                            sel.clear()
                            Hub.sendPathsTo(files, peer) { _, _ -> }
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    PillM("取消", Color(0xFF3A3D46)) { sel.clear() }
                }
            } else {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF1C1E25), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "点一行勾选；文件夹点右边「进入」；勾上以后可以移动 / 复制 / 删除 / 改名 / 发送",
                        color = MSub, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // ---------- 弹层 ----------
        if (dlg.isNotEmpty()) {
            Box(
                Modifier.fillMaxSize().background(Color(0xCC000000)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier
                        .width(560.dp)
                        .background(MCard, RoundedCornerShape(18.dp))
                        .padding(22.dp)
                ) {
                    when (dlg) {
                        "new" -> {
                            Text("新建文件夹", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(4.dp))
                            Text("建在：$curPath", color = MSub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(14.dp))
                            NameField(nameInput) { nameInput = it }
                            Spacer(Modifier.height(16.dp))
                            Row {
                                PillM("确定新建", MAccent) {
                                    val n = nameInput.text
                                    dlg = ""
                                    FileOps.mkdir(curPath, n)
                                }
                                Spacer(Modifier.width(8.dp))
                                PillM("取消", Color(0xFF3A3D46)) { dlg = "" }
                            }
                        }
                        "rename" -> {
                            Text("重命名", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = if (selItems.size == 1) selItems[0].name else "",
                                color = MSub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(14.dp))
                            NameField(nameInput) { nameInput = it }
                            Spacer(Modifier.height(16.dp))
                            Row {
                                PillM("确定改名", MAccent) {
                                    val target = selItems.firstOrNull()
                                    var n = nameInput.text.trim()
                                    dlg = ""
                                    if (target != null) {
                                        // 只改了主体名时，自动补回原来的扩展名
                                        if (!target.dir) {
                                            val dot = target.name.lastIndexOf('.')
                                            if (dot > 0 && !n.contains('.')) {
                                                n = n + target.name.substring(dot)
                                            }
                                        }
                                        sel.clear()
                                        FileOps.rename(target.path, n)
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                PillM("取消", Color(0xFF3A3D46)) { dlg = "" }
                            }
                        }
                        "delete" -> {
                            Text("确认删除？", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "将删除 ${selItems.size} 个条目（共 ${Hub.human(selBytes)}），文件夹会连里面的文件一起删掉，删除后找不回来。",
                                color = MSub, fontSize = 12.sp
                            )
                            Spacer(Modifier.height(10.dp))
                            Column(Modifier.height(96.dp).verticalScroll(rememberScrollState())) {
                                for (e in selItems.take(50)) {
                                    Text(
                                        text = (if (e.dir) "📁 " else "") + e.name,
                                        color = Color(0xFFDDDDDD), fontSize = 12.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            Row {
                                PillM("确认删除", MDanger) {
                                    val paths = selItems.map { it.path }
                                    dlg = ""
                                    sel.clear()
                                    FileOps.delete(paths)
                                }
                                Spacer(Modifier.width(8.dp))
                                PillM("取消", Color(0xFF3A3D46)) { dlg = "" }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 名字输入框（弹层里用，自动抢焦点弹出键盘） */
@Composable
private fun NameField(value: TextFieldValue, onChange: (TextFieldValue) -> Unit) {
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        try {
            fr.requestFocus()
        } catch (_: Exception) {
        }
    }
    TextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().focusRequester(fr)
    )
}

@Composable
private fun MgrRow(
    e: Entry,
    selected: Boolean,
    mode: String,
    onToggle: () -> Unit,
    onEnter: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .background(if (selected) MSel else MCard, RoundedCornerShape(10.dp))
            .clickable { if (mode == "move" || mode == "copy") { if (e.dir) onEnter() } else onToggle() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 勾选框
        Box(
            Modifier
                .size(26.dp)
                .background(
                    if (selected) MAccent else Color(0xFF3A3D46),
                    RoundedCornerShape(7.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) Text("✓", color = Color.White, fontSize = 14.sp)
        }
        Spacer(Modifier.width(10.dp))

        if (e.thumb != null) {
            Image(
                bitmap = e.thumb,
                contentDescription = null,
                modifier = Modifier.width(46.dp).height(46.dp)
            )
        } else {
            Box(
                Modifier
                    .width(46.dp)
                    .height(46.dp)
                    .background(badgeColorOf(e), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(badgeTextOf(e), color = Color.White, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.width(12.dp))

        Column(Modifier.weight(1f)) {
            Text(
                text = e.name, color = Color.White, fontSize = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (e.dir) "文件夹" else "${Hub.human(e.size)}　${e.ext.uppercase()}　${dateOf(e.time)}",
                color = if (selected) Color(0xFFD7E3FF) else MSub, fontSize = 11.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (e.dir) {
            PillM("进入 ›", Color(0xFF2C3040)) { onEnter() }
        } else {
            Text(if (selected) "已勾选" else "点一下勾选", color = if (selected) Color.White else MSub, fontSize = 11.sp)
        }
    }
}

private fun dateOf(t: Long): String {
    if (t <= 0L) return ""
    return try {
        java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(t))
    } catch (_: Exception) {
        ""
    }
}

@Composable
private fun HintM(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(MCard, RoundedCornerShape(12.dp))
            .padding(14.dp)
    ) {
        Text(text = text, color = MSub, fontSize = 13.sp)
    }
}

@Composable
private fun PillM(text: String, color: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .background(color, RoundedCornerShape(18.dp))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(text = text, color = Color.White, fontSize = 12.sp, maxLines = 1)
    }
}

private fun badgeTextOf(e: Entry): String {
    if (e.dir) return "夹"
    return when (e.ext) {
        "apk", "apks", "xapk" -> "APK"
        "vrm", "vroid", "glb", "gltf", "fbx", "obj", "blend", "pmx", "pmd" -> "模型"
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv" -> "文档"
        "mp4", "mov", "mkv", "avi", "webm" -> "视频"
        "mp3", "wav", "flac", "m4a", "ogg" -> "音频"
        "zip", "rar", "7z", "tar", "gz" -> "压缩"
        "psd", "ai", "sketch" -> "源文件"
        else -> if (e.ext.isEmpty()) "文件" else e.ext.uppercase().take(4)
    }
}

private fun badgeColorOf(e: Entry): Color = when (e.ext) {
    "apk", "apks", "xapk" -> Color(0xFF2E7D32)
    "vrm", "vroid", "glb", "gltf", "fbx", "obj", "blend", "pmx", "pmd" -> Color(0xFF6A3FB5)
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv" -> Color(0xFF1B5E9E)
    "mp4", "mov", "mkv", "avi", "webm" -> Color(0xFFB5462F)
    "mp3", "wav", "flac", "m4a", "ogg" -> Color(0xFFB06A00)
    "zip", "rar", "7z", "tar", "gz" -> Color(0xFF4A4A55)
    else -> if (e.dir) Color(0xFF3C4A66) else Color(0xFF3A3D46)
}
