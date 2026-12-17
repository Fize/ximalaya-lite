package com.shixi.client

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private fun UpdateCandidate.label() = manifest.versionName + if (manifest.channel == UpdateChannel.BETA) "（测试版）" else ""

/** Short status for the settings row; the sheet shows the full message. */
fun updateStatusText(state: UpdateState, currentName: String): String = when (state) {
    UpdateState.Idle -> "当前 $currentName"
    UpdateState.Checking -> "正在检查…"
    UpdateState.UpToDate -> "已是最新"
    UpdateState.AheadOfChannel -> "当前版本较新"
    is UpdateState.Available -> "发现 ${state.candidate.manifest.versionName}"
    is UpdateState.Downloading -> "下载中 ${(state.progress * 100).toInt()}%"
    is UpdateState.Ready -> "可安装 ${state.candidate.manifest.versionName}"
    is UpdateState.Installing -> "正在安装…"
    is UpdateState.Failed -> if (state.candidate != null) "更新未完成" else "检查失败"
}

/** Rows of the "应用更新" settings group. [onOpen] shows the update sheet. */
@Composable fun ColumnScope.UpdateSettingsRows(onOpen: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by AppUpdater.state.collectAsState()
    var auto by remember { mutableStateOf(AppUpdater.autoUpdate(context)) }
    var wifiOnly by remember { mutableStateOf(AppUpdater.wifiOnly(context)) }
    var channel by remember { mutableStateOf(AppUpdater.channel(context)) }
    var choosingChannel by remember { mutableStateOf(false) }
    val currentName = remember { AppUpdater.currentVersionName(context) }

    SettingSwitchRow("自动更新", if (auto) "每天检查一次，有新版本时在后台下载" else "关闭后只能手动检查更新", auto) {
        auto = it; AppUpdater.setAutoUpdate(context, it)
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
    SettingRow("更新渠道", channel.label, AppIcon.Info) { choosingChannel = true }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
    SettingSwitchRow("仅 Wi-Fi 下载", if (wifiOnly) "使用移动数据时不自动下载" else "使用移动数据时也会自动下载", wifiOnly, enabled = auto) {
        wifiOnly = it; AppUpdater.setWifiOnly(context, it)
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
    SettingRow("检查更新", updateStatusText(state, currentName), AppIcon.Update, enabled = state != UpdateState.Checking && state !is UpdateState.Installing) {
        when (val s = state) {
            is UpdateState.Available, is UpdateState.Downloading, is UpdateState.Ready -> onOpen()
            is UpdateState.Failed -> if (s.candidate != null) onOpen() else scope.launch { if (runCatching { AppUpdater.check(context, manual = true) }.getOrNull() != null) onOpen() }
            else -> scope.launch { if (runCatching { AppUpdater.check(context, manual = true) }.getOrNull() != null) onOpen() }
        }
    }
    if (state is UpdateState.Failed && (state as UpdateState.Failed).candidate == null) Text((state as UpdateState.Failed).message,
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    if (state == UpdateState.AheadOfChannel) Text("当前测试版比最新正式版新，正式版超过当前版本后会自动更新",
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    if (choosingChannel) AlertDialog(onDismissRequest = { choosingChannel = false }, title = { Text("更新渠道") },
        text = { Column {
            UpdateChannel.entries.forEach { option ->
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(option == channel, role = Role.RadioButton) {
                    channel = option; AppUpdater.setChannel(context, option); choosingChannel = false
                }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = option == channel, onClick = null)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(option.label, style = MaterialTheme.typography.bodyLarge)
                        Text(if (option == UpdateChannel.STABLE) "只接收经过验证的正式版本" else "抢先体验测试版，也会收到正式版",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } },
        confirmButton = { TextButton(onClick = { choosingChannel = false }) { Text("取消") } })
}

/** Release notes, download progress and the install action. [playing] warns that installing stops playback. */
@Composable fun UpdateSheet(playing: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by AppUpdater.state.collectAsState()
    // The user asked for "download and install": continue to install once the download is verified.
    var installWhenReady by rememberSaveable { mutableStateOf(false) }
    val candidate = when (val s = state) {
        is UpdateState.Available -> s.candidate
        is UpdateState.Downloading -> s.candidate
        is UpdateState.Ready -> s.candidate
        is UpdateState.Installing -> s.candidate
        is UpdateState.Failed -> s.candidate
        else -> null
    }
    fun install() = scope.launch {
        if (!AppUpdater.canInstall(context)) { AppUpdater.openInstallPermission(context); return@launch }
        AppUpdater.install(context)
    }
    LaunchedEffect(state) { if (state is UpdateState.Ready && installWhenReady) { installWhenReady = false; install() } }

    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (candidate == null) {
            Text(updateStatusText(state, AppUpdater.currentVersionName(context)), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onDismiss) { Text("关闭") }
            return@Column
        }
        Text("新版本 ${candidate.label()}", style = MaterialTheme.typography.titleLarge)
        Text("当前 ${AppUpdater.currentVersionName(context)} · 安装包 ${"%.1f".format(candidate.manifest.size / 1048576.0)} MB",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val notes = candidate.release.body.lines().joinToString("\n") { it.trimStart('#', ' ').replace("**", "") }.trim()
        if (notes.isNotBlank()) Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
            Text(notes, Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()).padding(12.dp), style = MaterialTheme.typography.bodyMedium)
        }
        when (val s = state) {
            is UpdateState.Downloading -> {
                LinearProgressIndicator(progress = { s.progress }, Modifier.fillMaxWidth())
                Text("下载中 ${(s.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            is UpdateState.Failed -> Text(s.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            is UpdateState.Ready -> if (playing) Text("安装会停止当前播放", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> Unit
        }
        if (state is UpdateState.Ready && !AppUpdater.canInstall(context)) Text("需要先在系统设置里允许本应用安装更新", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { AppUpdater.ignore(context, candidate); onDismiss() }, enabled = state !is UpdateState.Installing) { Text("忽略此版本") }
            when (state) {
                is UpdateState.Ready -> Button(onClick = { install() }) { Text(if (AppUpdater.canInstall(context)) "立即安装" else "去允许安装") }
                is UpdateState.Downloading -> Button(onClick = {}, enabled = false) { Text("下载中…") }
                is UpdateState.Installing -> Button(onClick = {}, enabled = false) { Text("正在安装…") }
                else -> Button(onClick = { installWhenReady = true; UpdateWork.download(context, userRequested = true) }) { Text("下载并安装") }
            }
        }
    }
}
