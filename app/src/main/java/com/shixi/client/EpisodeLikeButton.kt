package com.shixi.client

import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EpisodeLikeButton(trackId: Long, signedIn: Boolean, owner: Long, api: SocialActionsApi, modifier: Modifier = Modifier, login: () -> Unit) {
    val scope = rememberCoroutineScope()
    var liked by remember(trackId, owner) { mutableStateOf<Boolean?>(null) }
    var loading by remember(trackId, owner) { mutableStateOf(false) }
    var error by remember(trackId, owner) { mutableStateOf(false) }
    var statusFailures by remember(trackId, owner) { mutableIntStateOf(0) }
    fun refresh() {
        if (loading || !signedIn) return
        val lease = api.lease() ?: return
        if (lease.session.uid != owner) return
        loading = true; error = false
        scope.launch { try { liked = withContext(Dispatchers.IO) { api.likeStatus(lease, trackId) }; statusFailures = 0; error = false }
            catch (e: CancellationException) { throw e } catch (_: Exception) { liked = null; error = true; statusFailures++ } finally { loading = false } }
    }
    LaunchedEffect(trackId, owner, signedIn) { if (signedIn) refresh() }
    // A failed status read must not trap the user forever: the first retry re-reads, and after a
    // second failure the button lets them write favourite=true (idempotent) without the status.
    val canWriteBlind = error && statusFailures >= 2
    // The button is icon-only; `label` (or the longer `description`) is its accessibility name.
    val (label, description) = when {
        loading -> "稍候" to "请稍候"
        canWriteBlind -> "点赞" to "点赞（状态未知）"
        error -> "重试" to "重试点赞"
        liked == true -> "已赞" to null
        else -> "点赞" to null
    }
    val color = if (liked == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    IconButton(modifier = modifier.size(48.dp), enabled = !loading, colors = IconButtonDefaults.iconButtonColors(contentColor = color), onClick = {
        if (!signedIn) { login(); return@IconButton }
        val current = liked
        if (current == null && !canWriteBlind) { refresh(); return@IconButton }
        val lease = api.lease() ?: return@IconButton
        if (lease.session.uid != owner) return@IconButton
        loading = true; error = false
        scope.launch { try {
            val target = current != true
            withContext(Dispatchers.IO) { api.like(lease, trackId, target) }
            liked = target; statusFailures = 0
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { liked = null; error = true; statusFailures++ }
        finally { loading = false } }
    }) { AppSymbol(if (liked == true) AppIcon.HeartFilled else AppIcon.Heart, description ?: label) }
}
