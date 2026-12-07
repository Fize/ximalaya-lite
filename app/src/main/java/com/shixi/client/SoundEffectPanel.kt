package com.shixi.client

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The effects shipped with the app; ids match the server's effect ids. */
internal val BUNDLED_EFFECTS = listOf(
    2 to "清澈人声",
    4 to "音量均衡",
    12 to "高频修复",
    15 to "快节奏",
    7 to "恐怖悬疑",
    5 to "智能降噪",
    10 to "人声独享",
)

@Composable
fun SoundEffectPanel(
    current: Int?,
    entries: List<SoundEffectApi.Entry>?,
    failed: Boolean,
    enabled: Boolean,
    onSelect: (Int?) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        EffectRow("关闭", current == null, enabled, null) { onSelect(null) }
        if (entries == null && !failed) {
            Text("正在获取可用音效…", modifier = Modifier.padding(vertical = 12.dp))
            return@Column
        }
        if (entries == null) {
            Text(
                if (failed) "暂时无法获取可用音效，请稍后重试" else "正在获取可用音效…",
                modifier = Modifier.padding(vertical = 12.dp),
            )
            return@Column
        }
        // Only packs we actually ship can be applied; the rest are listed as unavailable.
        val bundled = entries.filter { it.id in BUNDLED_EFFECTS.map(Pair<Int, String>::first) }
        if (bundled.isEmpty()) {
            Text("当前节目暂无可用的内置音效", modifier = Modifier.padding(vertical = 12.dp))
            return@Column
        }
        bundled.forEach { entry ->
            val usable = !entry.needVip || entry.authorized
            EffectRow(
                label = if (usable) entry.name else "${entry.name}（会员）",
                selected = current == entry.id,
                enabled = enabled && usable,
                hint = if (usable) null else "开通会员后可用",
            ) { onSelect(entry.id) }
        }
    }
}

@Composable
private fun EffectRow(label: String, selected: Boolean, enabled: Boolean, hint: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick, enabled = enabled)
        Text(label, modifier = Modifier.padding(start = 4.dp))
        if (hint != null) Text("  $hint", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 4.dp))
    }
}
