package com.wenzhu.picotransferspatial.content

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.wenzhu.picotransferspatial.UiScale
import com.wenzhu.picotransferspatial.net.AutoSend
import com.wenzhu.picotransferspatial.net.Entry
import com.wenzhu.picotransferspatial.net.FileBrowser
import com.wenzhu.picotransferspatial.net.FileItem
import com.wenzhu.picotransferspatial.net.Hub
import com.wenzhu.picotransferspatial.net.LocalFiles
import com.wenzhu.picotransferspatial.net.LocalItem
import com.wenzhu.picotransferspatial.net.Peer
import com.wenzhu.picotransferspatial.net.PcFolder
import com.wenzhu.picotransferspatial.net.RemoteEntry
import com.wenzhu.picotransferspatial.net.RemoteKind
import com.wenzhu.picotransferspatial.net.RemoteStore
import com.wenzhu.picotransferspatial.net.RemoteTarget
import com.wenzhu.picotransferspatial.net.openRemote
import com.wenzhu.picotransferspatial.net.remoteTest
import java.io.File
import kotlinx.coroutines.launch

private val Bg = Color(0xFF15161B)
private val CardBg = Color(0xFF23252D)
private val CardSel = Color(0xFF2F5FD0)
private val Accent = Color(0xFF5B9BFF)
private val Sub = Color(0xFF9AA0AD)

@Composable
fun HomePage() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        Hub.init(ctx)
        FileBrowser.check(ctx)
        if (FileBrowser.granted.value) FileBrowser.open(FileBrowser.path.value)
        // 从设置页回来（打开「所有文件访问」）后自动刷新，最多等 60 秒
        var n = 0
        while (n < 60 && !FileBrowser.granted.value) {
            kotlinx.coroutines.delay(1000)
            if (FileBrowser.check(ctx)) FileBrowser.open(FileBrowser.path.value)
            n++
        }
    }
    val fbGranted = FileBrowser.granted.value
    val fbLoading = FileBrowser.loading.value

    val peers = Hub.peers
    val files = Hub.files
    val selected = Hub.selectedPeer.value
    val autoOn = AutoSend.enabled.value
    val autoTarget = AutoSend.targetName.value
    val autoResult = AutoSend.lastResult.value
    val remoteDir = AutoSend.remoteDir.value
    val dateOn = AutoSend.dateFolders.value
    val sentN = AutoSend.sentCount.value
    val bulkRunningNow = AutoSend.bulkRunning.value
    val bulkDoneN = AutoSend.bulkDone.value
    val bulkTotalN = AutoSend.bulkTotal.value
    val prog = Hub.progress.value
    val msg = Hub.message.value
    val picking = Hub.picking.value

    if (picking) {
        PickerScreen(
            selected = selected,
            onClose = { Hub.picking.value = false },
            onPick = { e, peer -> Hub.sendPathTo(e.path, peer) { _, _ -> } }
        )
    } else if (RemoteStore.sendTargetId.value.isNotEmpty()) {
        RemoteSendScreen(onClose = { RemoteStore.sendTargetId.value = "" })
    } else if (RemoteStore.formOpen.value) {
        StorageFormScreen(onClose = { RemoteStore.closeForm() })
    } else if (RemoteStore.dirPickingId.value.isNotEmpty()) {
        RemoteDirScreen(onClose = { RemoteStore.dirPickingId.value = "" })
    } else if (RemoteStore.listOpen.value) {
        StorageListScreen(onClose = { RemoteStore.listOpen.value = false })
    } else if (Hub.dirPicking.value) {
        DirPickerScreen(onClose = { Hub.dirPicking.value = false })
    } else if (Hub.managing.value) {
        ManagerScreen(onClose = { Hub.managing.value = false })
    } else {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            .padding(20.dp)
            .verticalScroll(rememberScrollState())
    ) {
        // 标题 + 界面大小档位
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "乐传XR",
                color = Color.White,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.weight(1f))
            UiScaleBar(ctx)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "${Hub.selfName} · ${Hub.selfIp}:${Hub.httpPort}",
            color = Sub,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        // 功能条：一眼看出这个软件能往哪传
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tag("电脑互传")
            Spacer(Modifier.width(6.dp))
            Tag("NAS 存储（SMB）") { RemoteStore.listOpen.value = true }
            Spacer(Modifier.width(6.dp))
            Tag("网盘 WebDAV") { RemoteStore.listOpen.value = true }
            Spacer(Modifier.width(6.dp))
            Tag("FTP / SFTP") { RemoteStore.listOpen.value = true }
            Spacer(Modifier.width(6.dp))
            Tag("自动上传")
        }
        Spacer(Modifier.height(2.dp))

        // 进度 / 提示
        if (prog.total > 0 || prog.done > 0) {
            Spacer(Modifier.height(12.dp))
            val ratio = if (prog.total > 0) (prog.done.toFloat() / prog.total) else 0f
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(CardBg, RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                Text(
                    text = "${prog.name}　${Hub.human(prog.done)} / ${Hub.human(prog.total)}",
                    color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .background(Color(0xFF3A3D46), RoundedCornerShape(4.dp))
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(ratio.coerceIn(0f, 1f))
                            .height(8.dp)
                            .background(Accent, RoundedCornerShape(4.dp))
                    )
                }
            }
        }
        if (msg.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(text = msg, color = Accent, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }

        // 设备
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("设备（点一下选中）", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(10.dp))
            Text("${peers.size} 台在线", color = Sub, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Button(onClick = { Hub.refreshFiles() }) {
                Text("刷新", fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        if (peers.isEmpty()) {
            Hint("还没有发现设备。电脑端打开「Pico传输助手」后 5～10 秒内会自动出现；也可以在电脑上手动添加本机 IP。")
        } else {
            for (chunk in peers.chunked(2)) {
                Row(Modifier.fillMaxWidth()) {
                    for ((i, p) in chunk.withIndex()) {
                        if (i > 0) Spacer(Modifier.width(8.dp))
                        PeerRow(p, selected?.id == p.id, Modifier.weight(1f)) {
                            Hub.selectedPeer.value = p
                        }
                    }
                    if (chunk.size == 1) {
                        Spacer(Modifier.width(8.dp))
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        // NAS / 网盘：独立入口，一眼能看到这个软件能往哪传
        Spacer(Modifier.height(10.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .background(CardBg, RoundedCornerShape(14.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "传到 NAS / 网盘", color = Color.White, fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "WebDAV（坚果云 · 群晖 · 极空间 · Alist）　局域网 NAS（SMB）　FTP / SFTP",
                        color = Sub, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(12.dp))
                Pill(if (RemoteStore.items.isEmpty()) "添加" else "管理 ›", Accent) {
                    RemoteStore.listOpen.value = true
                }
            }
            if (RemoteStore.items.isEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "还没配置。点「添加」填上 NAS 或网盘的地址和账号，就能把文件直接传上去。",
                    color = Sub, fontSize = 12.sp
                )
            } else {
                Spacer(Modifier.height(8.dp))
                for (s in RemoteStore.items) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .background(Color(0xFF1C1E25), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                s.name.ifEmpty { s.host }, color = Color.White, fontSize = 14.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                s.detail(), color = Sub, fontSize = 11.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Pill(
                            "发文件", Accent
                        ) {
                            if (!FileBrowser.granted.value) {
                                FileBrowser.openSettings(ctx)
                                return@Pill
                            }
                            FileBrowser.open(FileBrowser.currentPath())
                            RemoteStore.sendTargetId.value = s.id
                        }
                    }
                }
            }
        }

        // 自动上传：从局域网里发现的电脑中挑一台，截图 / 录屏保存后自动推过去
        Spacer(Modifier.height(12.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .background(CardBg, RoundedCornerShape(14.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "自动上传截图 / 录屏", color = Color.White, fontSize = 15.sp,
                    fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (!autoOn) "未开启" else "已开启",
                    color = if (autoOn) Color(0xFF7BE08A) else Sub,
                    fontSize = 12.sp
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "勾一个目标。在同一个局域网里，截图 / 录屏一保存就立刻传过去；不在网络里就不传、不排队，要补用下面的「一键上传」。",
                color = Sub, fontSize = 12.sp
            )
            Spacer(Modifier.height(10.dp))
            if (peers.isEmpty()) {
                Text(
                    "局域网里还没发现电脑。电脑端打开「乐传」后 5～10 秒会自动出现在这里。",
                    color = Sub, fontSize = 12.sp
                )
                Spacer(Modifier.height(8.dp))
            }
            for (chunk in peers.chunked(2)) {
                Row(Modifier.fillMaxWidth()) {
                    for ((i, p) in chunk.withIndex()) {
                        if (i > 0) Spacer(Modifier.width(8.dp))
                        val d = AutoSend.dirOf(p.name)
                        AutoTargetRow(
                            name = p.name,
                            detail = "${p.ip}:${p.port}　" + (if (d.isEmpty()) "读取中…" else d),
                            checked = autoOn && AutoSend.isTarget(p),
                            modifier = Modifier.weight(1f)
                        ) { AutoSend.setTarget(ctx, p) }
                    }
                    if (chunk.size == 1) {
                        Spacer(Modifier.width(8.dp))
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
            val storages = RemoteStore.items
            if (storages.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("网络存储", color = Sub, fontSize = 11.sp)
                Spacer(Modifier.height(2.dp))
                for (s in storages) {
                    AutoTargetRow(
                        name = s.name.ifEmpty { s.host },
                        detail = s.detail(),
                        checked = autoOn && AutoSend.isStorageTarget(s),
                        trailing = {
                            Pill("位置", Color(0xFF3A3D46)) { RemoteStore.dirPickingId.value = s.id }
                            Spacer(Modifier.width(8.dp))
                            Pill("编辑", Color(0xFF3A3D46)) { RemoteStore.openForm(s) }
                        }
                    ) { AutoSend.setStorage(ctx, s) }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth()) {
                AutoTargetRow(
                    name = "+ 添加 NAS / 网盘",
                    detail = "SMB、WebDAV、FTP、SFTP",
                    checked = false,
                    modifier = Modifier.weight(1f)
                ) { RemoteStore.openForm(null) }
                Spacer(Modifier.width(8.dp))
                AutoTargetRow(
                    name = "不自动上传",
                    detail = "只在头显里，需要时再手动发",
                    checked = !autoOn || (autoTarget.isEmpty() && AutoSend.storage.value == null),
                    modifier = Modifier.weight(1f)
                ) { AutoSend.setTarget(ctx, null) }
            }
            val curStorage = AutoSend.storage.value
            if (autoOn && curStorage != null) {
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF1C1E25), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("存到 ${curStorage.name} 的这个位置", color = Sub, fontSize = 11.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (curStorage.dir.isEmpty()) "/" else curStorage.dir,
                            color = Color.White, fontSize = 13.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Pill("更改", Accent) { RemoteStore.dirPickingId.value = curStorage.id }
                }
            } else if (autoOn && autoTarget.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF1C1E25), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("这台电脑的保存位置（$autoTarget）", color = Sub, fontSize = 11.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = when {
                                remoteDir.isNotEmpty() -> remoteDir
                                AutoSend.dirOf(autoTarget).isNotEmpty() -> AutoSend.dirOf(autoTarget)
                                else -> "还没读到（电脑没开乐传？）"
                            },
                            color = Color.White, fontSize = 13.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Pill("更改", Accent) { Hub.dirPicking.value = true }
                }
            }
            if (autoOn) {
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            if (dateOn) Color(0xFF2B3B55) else Color(0xFF1C1E25),
                            RoundedCornerShape(10.dp)
                        )
                        .clickable { AutoSend.setDateFolders(ctx, !dateOn) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("按日期分文件夹", color = Color.White, fontSize = 14.sp)
                        Text(
                            text = if (dateOn)
                                "打开：按「${AutoSend.today()} / 截图」这种「日期 + 类型」分"
                            else
                                "关着：文件直接放在上面的目录里",
                            color = Sub, fontSize = 11.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Pill(
                        if (dateOn) "开" else "关",
                        if (dateOn) Accent else Color(0xFF3A3D46)
                    ) { AutoSend.setDateFolders(ctx, !dateOn) }
                }
            }
            if (autoResult.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    autoResult, color = Accent, fontSize = 11.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            val qs = AutoSend.queueSize.value
            if (qs > 0) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "有 $qs 个文件在排队，连上目标会自动补传",
                    color = Color(0xFFF0B45B), fontSize = 11.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            } else if (autoOn && sentN > 0) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "已记账 $sentN 个文件，传过的不再重复传",
                    color = Color(0xFF7BE08A), fontSize = 11.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }

        // 一键上传：先勾要传哪几类（勾选会记住），再点一次按钮一起传
        Spacer(Modifier.height(16.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .background(CardBg, RoundedCornerShape(14.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "一键上传", color = Color.White, fontSize = 15.sp,
                    fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f)
                )
                if (bulkRunningNow) {
                    Text(
                        "正在传 $bulkDoneN / $bulkTotalN",
                        color = Color(0xFF7BE08A), fontSize = 12.sp
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "勾上要传的类型，再点下面的按钮一次传完。传过的自动跳过；打开「按日期分文件夹」时，会落进 2026-12-21 / 截图 这种两层目录。",
                color = Sub, fontSize = 12.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                val cats = listOf(
                    AutoSend.Cat.SHOT, AutoSend.Cat.REC,
                    AutoSend.Cat.CAM_PHOTO, AutoSend.Cat.CAM_VIDEO
                )
                for ((i, cat) in cats.withIndex()) {
                    if (i > 0) Spacer(Modifier.width(8.dp))
                    CheckTile(
                        name = cat.label,
                        left = AutoSend.unsentByCat[cat.name] ?: 0,
                        checked = AutoSend.isBulkOn(cat),
                        enabled = !bulkRunningNow,
                        modifier = Modifier.weight(1f)
                    ) { AutoSend.setBulkCat(ctx, cat, !AutoSend.isBulkOn(cat)) }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill(
                    if (bulkRunningNow) "正在传 $bulkDoneN / $bulkTotalN" else "一键上传",
                    if (bulkRunningNow) Color(0xFF3A3D46) else Accent
                ) { if (!bulkRunningNow) AutoSend.uploadAll(ctx) }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = if (bulkRunningNow) "按拍摄时间从早到晚"
                    else "只传勾上的那几类",
                    color = Sub, fontSize = 11.sp
                )
            }
        }

        // 选择发送的文件（全盘浏览，带缩略图）
        // 选择发送的文件（点按钮打开独立选择器）
        Spacer(Modifier.height(20.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .background(CardBg, RoundedCornerShape(14.dp))
                .clickable { Hub.picking.value = true }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("选择发送的文件", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (!fbGranted) "需要先开启「所有文件访问」"
                    else if (selected != null) "已选：${selected.name}　点这里挑文件（图片/录屏/文档/Apk/3D 模型…）"
                    else "先在上面点一台电脑，再点这里挑文件",
                    color = if (selected != null) Sub else Sub, fontSize = 12.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(12.dp))
            if (!fbGranted) {
                Pill("去开启", Accent) { FileBrowser.openSettings(ctx) }
            } else {
                Pill("打开 ›", Accent) { Hub.picking.value = true }
            }
        }
        if (fbGranted) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "上次位置：${FileBrowser.path.value}",
                color = Sub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }

        // 文件管理（删除 / 移动 / 新建文件夹）
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .background(CardBg, RoundedCornerShape(14.dp))
                .clickable { if (fbGranted) Hub.managing.value = true else FileBrowser.openSettings(ctx) }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("文件管理", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "浏览头显里全部文件：删除、重命名、新建文件夹、移动到别的文件夹",
                    color = Sub, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(12.dp))
            if (!fbGranted) {
                Pill("去开启", Accent) { FileBrowser.openSettings(ctx) }
            } else {
                Pill("打开 ›", Accent) { Hub.managing.value = true }
            }
        }

        // 收到的文件
        Spacer(Modifier.height(20.dp))
        Text("收到的文件", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(4.dp))
        Text("点「发送」把文件推给选中的设备；在电脑端拖进文件夹会保留子目录", color = Sub, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        if (files.isEmpty()) {
            Hint("还没有文件。在电脑端页面把文件拖到这台设备上，就会出现在这里。")
        } else {
            for (f in files) {
                FileRow(f, selected) { peer ->
                    Hub.sendFileTo(f, peer) { ok, err ->
                        if (!ok) Hub.message.value = "发送失败：$err"
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        Text("提示：本机同时开 8899 TCP + 8898 UDP 广播，和电脑端、另一台电脑同一套协议。", color = Sub, fontSize = 11.sp)
        Spacer(Modifier.height(12.dp))
    }
    }
}

/** 「选择发送的文件」——独立的全盘文件选择器 */
@Composable
private fun PickerScreen(selected: Peer?, onClose: () -> Unit, onPick: (Entry, Peer) -> Unit) {
    val ctx = LocalContext.current
    val granted = FileBrowser.granted.value
    val loading = FileBrowser.loading.value
    val list = FileBrowser.entries
    val curPath = FileBrowser.path.value

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            .padding(18.dp)
    ) {
        // 头部
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill("‹ 返回", Color(0xFF3A3D46)) { onClose() }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("选择要发的文件", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = curPath, color = Sub, fontSize = 11.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = if (selected != null) "发给：${selected.name}" else "未选设备",
                color = if (selected != null) Accent else Color(0xFFE06C6C), fontSize = 12.sp,
                maxLines = 1
            )
        }
        Spacer(Modifier.height(10.dp))

        if (!granted) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(CardBg, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("需要「所有文件访问」", color = Color.White, fontSize = 14.sp)
                    Text("打开后就能看到头显里全部文件和文件夹", color = Sub, fontSize = 12.sp)
                }
                Pill("去开启", Accent) { FileBrowser.openSettings(ctx) }
            }
            Spacer(Modifier.height(8.dp))
            Pill("我开好了，刷新", Color(0xFF3A3D46)) {
                if (FileBrowser.check(ctx)) FileBrowser.open(curPath)
            }
            return@Column
        }

        // 快捷位置
        Row(verticalAlignment = Alignment.CenterVertically) {
            for (s in FileBrowser.shortcuts) {
                Pill(s.first, Color(0xFF2C3040)) { FileBrowser.open(s.second) }
                Spacer(Modifier.width(6.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill("← 上级", Color(0xFF3A3D46)) { if (!FileBrowser.up()) Hub.message.value = "已经是最外层了" }
            Spacer(Modifier.width(8.dp))
            Pill(if (loading) "读取中…" else "刷新", Color(0xFF3A3D46)) { FileBrowser.open(curPath) }
            Spacer(Modifier.weight(1f))
            Text("${list.size} 项", color = Sub, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))

        // 列表
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (list.isEmpty()) {
                Hint(if (loading) "正在读取目录…" else "这个文件夹是空的，点「← 上级」或上面的快捷位置。")
            } else {
                for (e in list) {
                    PickerRow(e, selected) { peer -> onPick(e, peer) }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun PickerRow(e: Entry, peer: Peer?, onSend: (Peer) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .background(CardBg, RoundedCornerShape(10.dp))
            .clickable {
                if (e.dir) FileBrowser.open(e.path) else peer?.let { onSend(it) }
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (e.thumb != null) {
            Image(
                bitmap = e.thumb,
                contentDescription = null,
                modifier = Modifier.width(56.dp).height(56.dp)
            )
        } else {
            Box(
                Modifier
                    .width(56.dp)
                    .height(56.dp)
                    .background(badgeColor(e), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(badgeText(e), color = Color.White, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = e.name, color = Color.White, fontSize = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (e.dir) "文件夹" else "${Hub.human(e.size)}　${e.ext.uppercase()}",
                color = Sub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (e.dir) {
            Text("进入 ›", color = Accent, fontSize = 13.sp)
        } else if (peer != null) {
            Pill("发送", Accent) { onSend(peer) }
        } else {
            Text("先选设备", color = Sub, fontSize = 11.sp)
        }
    }
}

@Composable
private fun Badge(text: String) {
    Box(
        Modifier
            .background(Color(0x332F5FD0), RoundedCornerShape(20.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(text = text, color = Accent, fontSize = 11.sp)
    }
}

@Composable
private fun Hint(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(CardBg, RoundedCornerShape(12.dp))
            .padding(14.dp)
    ) {
        Text(text = text, color = Sub, fontSize = 13.sp)
    }
}

@Composable
private fun AutoTargetRow(
    name: String,
    detail: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .background(if (checked) Color(0xFF2B3B55) else Color(0xFF1C1E25), RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(18.dp)
                .background(if (checked) Accent else Color(0xFF3A3D46), RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                Box(Modifier.size(7.dp).background(Color.White, RoundedCornerShape(4.dp)))
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = name, color = Color.White, fontSize = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(text = detail, color = Sub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

/** 一键上传的一格：横排四格之一，打勾表示这次要传这一类，下面写着还剩几个 */
@Composable
private fun CheckTile(
    name: String,
    left: Int,
    checked: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .background(if (checked) Color(0xFF2B3B55) else Color(0xFF1C1E25), RoundedCornerShape(10.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 10.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(15.dp)
                    .background(if (checked) Accent else Color(0xFF3A3D46), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (checked) {
                    Box(Modifier.size(6.dp).background(Color.White, RoundedCornerShape(3.dp)))
                }
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = name, color = Color.White, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = if (left > 0) "$left 个没传" else "都传过了",
            color = Sub, fontSize = 11.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DirPickerScreen(onClose: () -> Unit) {
    val peer = AutoSend.currentTarget()
    var path by remember { mutableStateOf("") }
    var parent by remember { mutableStateOf("") }
    var dirs by remember { mutableStateOf(listOf<PcFolder.Entry>()) }
    var loading by remember { mutableStateOf(true) }
    var tip by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf(TextFieldValue("")) }
    var reload by remember { mutableStateOf(0) }
    val knownDir = AutoSend.dirOf(peer?.name ?: "")

    LaunchedEffect(path, reload) {
        loading = true
        tip = ""
        if (peer == null) {
            loading = false
            tip = "还没有选电脑，先在首页勾一台"
            return@LaunchedEffect
        }
        // 进第一层时先问一句「这台电脑的乐传支不支持从头显改目录」
        if (path.isEmpty()) {
            val can = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                PcFolder.canSetDir(peer)
            }
            if (!can) {
                loading = false
                dirs = emptyList()
                tip = "「${peer.name}」上的乐传还是旧版，没开放「改保存位置」的接口。\n到这台电脑上把它换成本目录里的新版「乐传PC.exe」，再回来点一次就行。"
                return@LaunchedEffect
            }
        }
        val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            PcFolder.list(peer, path)
        }
        loading = false
        if (r == null) {
            tip = "连不上 ${peer.name}：电脑端乐传没开，或者两台设备不在同一网络"
            dirs = emptyList()
        } else {
            dirs = r.dirs
            parent = r.parent
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("选择电脑上的保存文件夹", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when {
                        peer == null -> "未选电脑"
                        path.isEmpty() -> "${peer.name} · 快捷入口"
                        else -> "${peer.name} · $path"
                    },
                    color = Sub, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "现在存到：" + (if (knownDir.isEmpty()) "未读到" else knownDir),
                    color = Color(0xFF8AB4F8), fontSize = 12.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Pill("返回", Color(0xFF3A3D46)) { onClose() }
        }
        Spacer(Modifier.height(12.dp))

        if (tip.isNotEmpty()) {
            Hint(tip)
            Spacer(Modifier.height(10.dp))
        }
        if (loading) {
            Hint("读取中…")
            Spacer(Modifier.height(10.dp))
        }
        if (creating) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    TextField(
                        value = newName,
                        onValueChange = { newName = it },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.width(10.dp))
                Pill("建", Color(0xFF2E7D32)) {
                    val n = newName.text.trim()
                    val p = peer
                    if (n.isEmpty() || p == null) return@Pill
                    val base = if (path.isEmpty()) knownDir else path
                    if (base.isEmpty()) {
                        tip = "先点进一个盘符或文件夹，再在这里新建"
                        return@Pill
                    }
                    kotlinx.coroutines.MainScope().launch {
                        val (ok, info) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            PcFolder.mkdir(p, base, n)
                        }
                        creating = false
                        newName = TextFieldValue("")
                        if (ok) {
                            tip = "已新建并进入：$info"
                            path = info
                            reload++
                        } else {
                            tip = info
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Pill("取消", Color(0xFF3A3D46)) {
                    creating = false
                    newName = TextFieldValue("")
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            if (parent.isNotEmpty()) {
                AutoTargetRow("..", "上一层", false) { path = parent }
            }
            for (d in dirs) {
                AutoTargetRow(d.name, d.path, false) { path = d.path }
            }
            if (!loading && dirs.isEmpty() && tip.isEmpty()) {
                Hint("这个文件夹里没有子文件夹，可以直接存到这里")
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (path.isNotEmpty()) {
                Pill(if (saving) "保存中…" else "存到这个文件夹", Color(0xFF2E7D32)) {
                    if (saving || peer == null) return@Pill
                    saving = true
                    kotlinx.coroutines.MainScope().launch {
                        val (ok, info) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            PcFolder.setSaveDir(peer, path)
                        }
                        saving = false
                        if (ok) {
                            AutoSend.setDirCached(peer.name, info)
                            Hub.message.value = "「${peer.name}」的保存位置已改为 $info（已记住，下次打开还是这里）"
                            onClose()
                        } else {
                            tip = info
                        }
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            Pill("＋ 新建文件夹", Color(0xFF3A3D46)) {
                creating = true
                newName = TextFieldValue("")
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (path.isEmpty()) "点文件夹进去选，最后点「存到这个文件夹」" else path,
                color = Sub, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PeerRow(p: Peer, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .background(if (selected) CardSel else CardBg, RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = p.name,
                color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(text = "${p.ip}:${p.port}", color = if (selected) Color(0xFFD7E3FF) else Sub, fontSize = 12.sp)
        }
        Text(text = if (selected) "已选中" else "选择", color = Color.White, fontSize = 12.sp)
    }
}

@Composable
private fun Pill(text: String, color: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .background(color, RoundedCornerShape(18.dp))
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Text(text = text, color = Color.White, fontSize = 13.sp)
    }
}

@Composable
private fun LocalRow(item: LocalItem, peer: Peer?, onSend: (Peer) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .background(CardBg, RoundedCornerShape(10.dp))
            .clickable { peer?.let { onSend(it) } }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = item.name, color = Color.White, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${Hub.human(item.size)}　${item.folder}",
                color = Sub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (peer != null) {
            Pill("发送", Accent) { onSend(peer) }
        } else {
            Text("先选设备", color = Sub, fontSize = 11.sp)
        }
    }
}

/** 从 Compose 的 Context 里取出 Activity，用于申请权限 */
private fun findActivity(ctx: Context): Activity? {
    var c: Context? = ctx
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

@Composable
private fun EntryRow(e: Entry, peer: Peer?, onSend: (Peer) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .background(CardBg, RoundedCornerShape(10.dp))
            .clickable {
                if (e.dir) FileBrowser.open(e.path) else peer?.let { onSend(it) }
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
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
                    .background(badgeColor(e), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(badgeText(e), color = Color.White, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = e.name, color = Color.White, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (e.dir) "文件夹" else "${Hub.human(e.size)}　${e.ext.uppercase()}",
                color = Sub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (e.dir) {
            Text("进入 ›", color = Accent, fontSize = 12.sp)
        } else if (peer != null) {
            Pill("发送", Accent) { onSend(peer) }
        } else {
            Text("先选设备", color = Sub, fontSize = 11.sp)
        }
    }
}

private fun badgeText(e: Entry): String {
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

private fun badgeColor(e: Entry): Color = when (e.ext) {
    "apk", "apks", "xapk" -> Color(0xFF2E7D32)
    "vrm", "vroid", "glb", "gltf", "fbx", "obj", "blend", "pmx", "pmd" -> Color(0xFF6A3FB5)
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv" -> Color(0xFF1B5E9E)
    "mp4", "mov", "mkv", "avi", "webm" -> Color(0xFFB5462F)
    "mp3", "wav", "flac", "m4a", "ogg" -> Color(0xFFB06A00)
    "zip", "rar", "7z", "tar", "gz" -> Color(0xFF4A4A55)
    else -> if (e.dir) Color(0xFF3C4A66) else Color(0xFF3A3D46)
}

@Composable
private fun FileRow(f: FileItem, peer: Peer?, onSend: (Peer) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .background(CardBg, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = f.name, color = Color.White, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(text = Hub.human(f.size), color = Sub, fontSize = 11.sp)
        }
        Spacer(Modifier.width(8.dp))
        if (peer != null) {
            Box(
                Modifier
                    .background(Accent, RoundedCornerShape(18.dp))
                    .clickable { onSend(peer) }
                    .padding(horizontal = 18.dp, vertical = 9.dp)
            ) {
                Text("发送", color = Color.White, fontSize = 13.sp)
            }
        } else {
            Text("先选设备", color = Sub, fontSize = 11.sp)
        }
    }
}

// ------------------------------------------------------------ 网络存储：表单

@Composable
private fun StorageFormScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val editing = RemoteStore.editing.value
    var kind by remember { mutableStateOf(editing?.kindEnum ?: RemoteKind.WEBDAV) }
    var name by remember { mutableStateOf(TextFieldValue(editing?.name ?: "")) }
    var host by remember { mutableStateOf(TextFieldValue(editing?.host ?: "")) }
    var port by remember {
        mutableStateOf(TextFieldValue(if ((editing?.port ?: 0) > 0) "${editing!!.port}" else ""))
    }
    var user by remember { mutableStateOf(TextFieldValue(editing?.user ?: "")) }
    var pass by remember { mutableStateOf(TextFieldValue(editing?.pass ?: "")) }
    var share by remember { mutableStateOf(TextFieldValue(editing?.share ?: "")) }
    var testing by remember { mutableStateOf(false) }
    var tip by remember { mutableStateOf("") }
    var okColor by remember { mutableStateOf(false) }

    fun build(): RemoteTarget {
        val base = editing ?: RemoteTarget(kind = kind.key)
        return base.copy(
            kind = kind.key,
            name = name.text.trim().ifEmpty { host.text.trim() },
            host = host.text.trim(),
            port = port.text.trim().toIntOrNull() ?: 0,
            user = user.text.trim(),
            pass = pass.text,
            share = share.text.trim()
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .padding(20.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (editing == null) "添加网络存储" else "修改网络存储",
                    color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "填好地址和账号，点「测试连接」通了再保存",
                    color = Sub, fontSize = 12.sp
                )
            }
            Pill("返回", Color(0xFF3A3D46)) { onClose() }
        }
        Spacer(Modifier.height(14.dp))

        Text("类型", color = Sub, fontSize = 11.sp)
        Spacer(Modifier.height(6.dp))
        Row {
            for (k in RemoteKind.entries) {
                if (k != RemoteKind.entries.first()) Spacer(Modifier.width(8.dp))
                Pill(
                    k.short,
                    if (kind == k) Accent else Color(0xFF3A3D46)
                ) {
                    kind = k
                    if (port.text.isBlank()) port = TextFieldValue("${k.defPort}")
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Hint(
            when (kind) {
                RemoteKind.WEBDAV -> "地址填 WebDAV 根地址：坚果云是 https://dav.jianguoyun.com/dav，群晖一般是 http://IP:5005。用户名密码填网盘 / NAS 的登录账号。"
                RemoteKind.SMB -> "地址填 NAS 的 IP；共享名填共享文件夹名（如 photos）。账号填 NAS 用户名，域账号可写成 域名\\用户名。"
                RemoteKind.FTP -> "地址填 NAS 或服务器 IP / 域名，端口默认 21。建议在 NAS 上开被动模式。"
                RemoteKind.SFTP -> "地址填 NAS 或服务器 IP / 域名，端口默认 22，用系统账号密码登录。"
            }
        )

        Spacer(Modifier.height(10.dp))
        FormField("名称（随便起，比如「群晖」）", name) { name = it }
        Spacer(Modifier.height(8.dp))
        FormField(
            when (kind) {
                RemoteKind.WEBDAV -> "地址（可带 https:// 和路径）"
                else -> "地址（IP 或域名）"
            }, host
        ) { host = it }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                FormField("端口（留空用默认）", port) { port = it }
            }
            if (kind == RemoteKind.SMB) {
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    FormField("共享名（如 photos）", share) { share = it }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        FormField("用户名", user) { user = it }
        Spacer(Modifier.height(8.dp))
        FormField("密码", pass) { pass = it }

        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill(if (testing) "连接中…" else "测试连接", Color(0xFF3A3D46)) {
                if (testing) return@Pill
                if (host.text.isBlank()) {
                    tip = "地址还没填"
                    okColor = false
                    return@Pill
                }
                testing = true
                tip = "连接中…"
                okColor = false
                kotlinx.coroutines.MainScope().launch {
                    val (good, msg) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        remoteTest(build())
                    }
                    testing = false
                    okColor = good
                    tip = msg
                }
            }
            Spacer(Modifier.width(12.dp))
            Pill("保存", Color(0xFF2E7D32)) {
                if (host.text.isBlank()) {
                    tip = "地址还没填"
                    okColor = false
                    return@Pill
                }
                val t = build()
                RemoteStore.upsert(t)
                Hub.message.value = "已保存「${t.name}」，点它后面的「位置」选存到哪个文件夹"
                onClose()
            }
            if (editing != null) {
                Spacer(Modifier.width(12.dp))
                Pill("删除", Color(0xFF8E3B3B)) {
                    RemoteStore.remove(editing.id)
                    Hub.message.value = "已删除「${editing.name}」"
                    onClose()
                }
            }
        }
        if (tip.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                tip,
                color = if (okColor) Color(0xFF7BE08A) else Color(0xFFF0B45B),
                fontSize = 12.sp, maxLines = 4, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            "说明：账号密码只存在这台头显里（做了简单混淆），别的设备看不到；" +
                "百度 / 夸克 / 115 这类网盘没有对外的上传接口，可以在 NAS 或电脑上用 Alist 挂成 WebDAV，再在这里选 WebDAV 填 Alist 的地址即可。",
            color = Sub, fontSize = 11.sp
        )
    }
}

@Composable
private fun FormField(label: String, value: TextFieldValue, onChange: (TextFieldValue) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, color = Sub, fontSize = 11.sp)
        Spacer(Modifier.height(3.dp))
        TextField(value = value, onValueChange = onChange, modifier = Modifier.fillMaxWidth())
    }
}

// ------------------------------------------------------------ 网络存储：选目录

@Composable
private fun RemoteDirScreen(onClose: () -> Unit) {
    val id = RemoteStore.dirPickingId.value
    val live = RemoteStore.items.firstOrNull { it.id == id }
    var path by remember(id) { mutableStateOf(live?.dir?.ifBlank { "/" } ?: "/") }
    var dirs by remember { mutableStateOf(listOf<RemoteEntry>()) }
    var loading by remember { mutableStateOf(true) }
    var tip by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf(TextFieldValue("")) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(path, id) {
        loading = true
        tip = ""
        val t = RemoteStore.get(id)
        if (t == null) {
            loading = false
            tip = "这条存储已经删掉了"
            return@LaunchedEffect
        }
        val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val fs = openRemote(t)
                try {
                    fs.list(path)
                } finally {
                    fs.close()
                }
            } catch (e: Throwable) {
                tip = "读不到目录：" + (e.message ?: e.javaClass.simpleName).take(90)
                emptyList()
            }
        }
        dirs = r
        loading = false
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("选择网络存储里的文件夹", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "${live?.name ?: "-"} · $path",
                    color = Sub, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            Pill("返回", Color(0xFF3A3D46)) { onClose() }
        }
        Spacer(Modifier.height(12.dp))

        if (tip.isNotEmpty()) {
            Hint(tip)
            Spacer(Modifier.height(10.dp))
        }
        if (loading) {
            Hint("读取中…")
            Spacer(Modifier.height(10.dp))
        }
        if (creating) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    TextField(
                        value = newName,
                        onValueChange = { newName = it },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.width(10.dp))
                Pill("建", Color(0xFF2E7D32)) {
                    val n = newName.text.trim()
                    if (n.isEmpty()) return@Pill
                    val base = path.trimEnd('/')
                    val target = "$base/$n"
                    kotlinx.coroutines.MainScope().launch {
                        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val t = RemoteStore.get(id) ?: return@withContext false
                            try {
                                val fs = openRemote(t)
                                try {
                                    fs.mkdir(target)
                                } finally {
                                    fs.close()
                                }
                            } catch (e: Throwable) {
                                false
                            }
                        }
                        if (ok) {
                            creating = false
                            newName = TextFieldValue("")
                            path = target
                        } else {
                            tip = "建不了这个文件夹（可能没权限或已存在）"
                            creating = false
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Pill("取消", Color(0xFF3A3D46)) {
                    creating = false
                    newName = TextFieldValue("")
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            if (path != "/" && path.isNotEmpty()) {
                AutoTargetRow("..", "上一层", false) {
                    path = path.trimEnd('/').substringBeforeLast('/').ifEmpty { "/" }
                }
            }
            for (d in dirs) {
                AutoTargetRow(d.name, d.path, false) { path = d.path }
            }
            if (!loading && dirs.isEmpty() && tip.isEmpty()) {
                Hint("这里没有子文件夹，可以直接存到这个位置")
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Pill(if (saving) "保存中…" else "存到这个位置", Color(0xFF2E7D32)) {
                if (saving || live == null) return@Pill
                saving = true
                RemoteStore.setDir(id, path)
                Hub.message.value = "「${live.name}」存到 $path"
                saving = false
                onClose()
            }
            Spacer(Modifier.width(10.dp))
            Pill("新建文件夹", Color(0xFF3A3D46)) {
                creating = true
                newName = TextFieldValue("")
            }
            Spacer(Modifier.width(10.dp))
            Text(path, color = Sub, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ------------------------------------------------------------ NAS / 网盘：管理页

@Composable
private fun StorageListScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("NAS / 网盘", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "WebDAV（坚果云 · 群晖 · 极空间 · Alist）· 局域网 NAS（SMB）· FTP · SFTP。" +
                        "填好地址账号就能传，也能勾成自动上传目标。",
                    color = Sub, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            Pill("返回", Color(0xFF3A3D46)) { onClose() }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill("+ 添加 NAS / 网盘", Accent) { RemoteStore.openForm(null) }
            Spacer(Modifier.width(12.dp))
            Text("${RemoteStore.items.size} 个已配置", color = Sub, fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            if (RemoteStore.items.isEmpty()) {
                Hint(
                    "还没有配置。点上面「+ 添加 NAS / 网盘」，选类型（WebDAV / SMB / FTP / SFTP）后填地址和账号，" +
                        "点「测试连接」通了再保存。"
                )
            }
            for (s in RemoteStore.items) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .background(CardBg, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Text(
                        s.name.ifEmpty { s.host }, color = Color.White, fontSize = 15.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        s.detail(), color = Sub, fontSize = 11.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(8.dp))
                    Row {
                        Pill("存到哪", Color(0xFF3A3D46)) { RemoteStore.dirPickingId.value = s.id }
                        Spacer(Modifier.width(8.dp))
                        Pill("发文件", Accent) {
                            if (!FileBrowser.granted.value) {
                                FileBrowser.openSettings(ctx)
                                return@Pill
                            }
                            FileBrowser.open(FileBrowser.currentPath())
                            RemoteStore.sendTargetId.value = s.id
                        }
                        Spacer(Modifier.width(8.dp))
                        Pill("编辑", Color(0xFF3A3D46)) { RemoteStore.openForm(s) }
                        Spacer(Modifier.width(8.dp))
                        Pill("删除", Color(0xFF8E3B3B)) {
                            RemoteStore.remove(s.id)
                            Hub.message.value = "已删除「${s.name.ifEmpty { s.host }}」"
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------ NAS / 网盘：挑文件上传

@Composable
private fun RemoteSendScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val id = RemoteStore.sendTargetId.value
    val target = RemoteStore.items.firstOrNull { it.id == id }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val granted = FileBrowser.granted.value
    val loading = FileBrowser.loading.value
    val list = FileBrowser.entries
    val curPath = FileBrowser.path.value

    fun send(e: Entry) {
        if (busy) return
        val t = RemoteStore.get(id) ?: return
        busy = true
        status = "正在上传 ${e.name}（${Hub.human(e.size)}）…"
        kotlinx.coroutines.MainScope().launch {
            val (ok, err) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    val fs = openRemote(t)
                    try {
                        fs.upload(File(e.path), t.dir)
                    } finally {
                        fs.close()
                    }
                } catch (ex: Throwable) {
                    false to (ex.message ?: ex.javaClass.simpleName)
                }
            }
            busy = false
            status = if (ok) "已上传 ${e.name} → ${t.name} ${t.dir}"
            else "上传失败：${err.take(120)}"
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill("‹ 返回", Color(0xFF3A3D46)) { onClose() }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "发到 ${target?.name?.ifEmpty { target.host } ?: "-"}",
                    color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold
                )
                Text(
                    text = "目标目录：${target?.dir?.ifEmpty { "/" } ?: "/"}　点文件即上传，点文件夹进去",
                    color = Sub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (!busy) {
                Pill("存到哪", Color(0xFF3A3D46)) {
                    RemoteStore.sendTargetId.value = ""
                    RemoteStore.dirPickingId.value = id
                }
            }
        }
        Spacer(Modifier.height(8.dp))

        if (status.isNotEmpty()) {
            Text(
                status,
                color = if (status.startsWith("上传失败")) Color(0xFFE06C6C) else Accent,
                fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
        }

        if (!granted) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(CardBg, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("需要「所有文件访问」", color = Color.White, fontSize = 14.sp)
                    Text("打开后就能挑头显里任意文件传上去", color = Sub, fontSize = 12.sp)
                }
                Pill("去开启", Accent) { FileBrowser.openSettings(ctx) }
            }
            return@Column
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            for (s in FileBrowser.shortcuts) {
                Pill(s.first, Color(0xFF2C3040)) { FileBrowser.open(s.second) }
                Spacer(Modifier.width(6.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill("← 上级", Color(0xFF3A3D46)) { if (!FileBrowser.up()) Hub.message.value = "已经是最外层了" }
            Spacer(Modifier.width(8.dp))
            Pill(if (loading) "读取中…" else "刷新", Color(0xFF3A3D46)) { FileBrowser.open(curPath) }
            Spacer(Modifier.weight(1f))
            Text(curPath, color = Sub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(8.dp))

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (list.isEmpty()) {
                Hint(if (loading) "正在读取目录…" else "这个文件夹是空的，点「← 上级」或上面的快捷位置。")
            } else {
                for (e in list) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .background(CardBg, RoundedCornerShape(10.dp))
                            .clickable {
                                if (e.dir) FileBrowser.open(e.path) else send(e)
                            }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (e.dir) "📁" else "📄", fontSize = 18.sp
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                e.name, color = Color.White, fontSize = 14.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                if (e.dir) "文件夹" else Hub.human(e.size),
                                color = Sub, fontSize = 11.sp
                            )
                        }
                        if (!e.dir) {
                            Text(
                                if (busy) "…" else "上传 ›",
                                color = Accent, fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 功能条上的小标签：onClick 为空就只是展示 */
@Composable
private fun Tag(text: String, onClick: (() -> Unit)? = null) {
    val base = Modifier
        .background(
            if (onClick != null) Color(0xFF2B3B55) else Color(0xFF23252D),
            RoundedCornerShape(14.dp)
        )
        .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
        .padding(horizontal = 10.dp, vertical = 6.dp)
    Row(base) {
        Text(
            text, color = if (onClick != null) Accent else Sub, fontSize = 12.sp,
            maxLines = 1
        )
    }
}

/** 界面大小档位：小 / 标准 / 大 / 特大，点了立即生效并记住 */
@Composable
private fun UiScaleBar(ctx: Context) {
    val cur = UiScale.index()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("界面大小", color = Sub, fontSize = 12.sp)
        Spacer(Modifier.width(8.dp))
        UiScale.labels.forEachIndexed { i, label ->
            if (i > 0) Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .background(
                        if (i == cur) CardSel else CardBg,
                        RoundedCornerShape(8.dp)
                    )
                    .clickable { UiScale.set(ctx, UiScale.steps[i]) }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    label,
                    color = if (i == cur) Color.White else Sub,
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }
        }
    }
}