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

/** The effects shipped with the app; ids match the original client's effect ids. */
internal data class BundledEffect(val id: Int, val name: String, val needVip: Boolean = false)

/**
 * Every pack is bundled, so the panel can list them without asking the server. Entitlement is
 * the only thing the client still decides: the member-only packs are greyed out until the
 * account's membership is known to be active.
 */
internal val BUNDLED_EFFECTS = listOf(
    BundledEffect(2, "清澈人声"),
    BundledEffect(4, "音量均衡", needVip = true),
    BundledEffect(12, "高频修复", needVip = true),
    BundledEffect(15, "快节奏", needVip = true),
    BundledEffect(7, "恐怖悬疑", needVip = true),
    BundledEffect(5, "智能降噪", needVip = true),
    BundledEffect(10, "人声独享", needVip = true),
)

@Composable
fun SoundEffectPanel(
    current: Int?,
    vip: Boolean,
    vipPending: Boolean,
    enabled: Boolean,
    notApplied: Boolean = false,
    notAppliedReason: String? = null,
    onSelect: (Int?) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        EffectRow("关闭", current == null, enabled, null) { onSelect(null) }
        if (current != null && notApplied) {
            val message = when (notAppliedReason) {
                "init" -> "音效引擎初始化失败，已回退原始音频"
                "no_output" -> "该音效没有输出，已回退原始音频"
                "no_change" -> "该音效对当前节目没有产生变化，保留原始音频"
                else -> "当前节目未检测到该音效的效果，已回退原始音频"
            }
            Text(
                message,
                modifier = Modifier.padding(vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (vipPending) {
            Text(
                "正在确认会员状态…",
                modifier = Modifier.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        BUNDLED_EFFECTS.forEach { effect ->
            val usable = !effect.needVip || vip
            EffectRow(
                label = when {
                    !usable -> "${effect.name}（会员）"
                    effect.id == current && notApplied -> "${effect.name}（未生效）"
                    else -> effect.name
                },
                selected = current == effect.id,
                enabled = enabled && usable,
                hint = if (usable) null else "开通会员后可用",
            ) { onSelect(effect.id) }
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
