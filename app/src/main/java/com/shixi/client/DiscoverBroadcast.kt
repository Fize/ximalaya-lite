package com.shixi.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.shixi.protocol.RadioHome
import com.shixi.protocol.RadioStation
import kotlinx.coroutines.CancellationException

@Composable
fun DiscoverBroadcast(
    repo: DiscoveryRepository,
    onPlayRadio: (RadioStation) -> Unit,
    playingRadioId: Long? = null,
) {
    var radio by remember { mutableStateOf<RadioHome?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }

    LaunchedEffect(retry) {
        loading = true
        error = ""
        try {
            radio = repo.radioHome()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = discoveryMessage(failure)
        }
        loading = false
    }

    val home = radio
    if (home == null) {
        when {
            loading -> Box(Modifier.fillMaxSize()) { SkeletonRows(5) }
            else -> EmptyBlock("广播加载失败", error.ifBlank { "请检查网络后重试" }, actionLabel = "重试") { retry++ }
        }
        return
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (error.isNotBlank()) item(key = "broadcast-error") { DiscoverErrorBanner(error) { retry++ } }
        home.modules.forEach { module ->
            item(key = "radio-${module.type}-${module.title}") {
                val suffix = if (module.type == "LOCAL" && home.location.isNotBlank()) " · ${home.location}" else ""
                DiscoverSectionHeader(module.title + suffix)
            }
            item(key = "radio-${module.type}-${module.title}-rail") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(module.stations, key = { it.id }) { station ->
                        RadioCard(station, Modifier.width(DiscoverRailWidth), playing = playingRadioId == station.id) {
                            onPlayRadio(station)
                        }
                    }
                }
            }
        }
    }
}
