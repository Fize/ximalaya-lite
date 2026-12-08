package com.shixi.client

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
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
    // Visible labels stay at most 2 characters so they fit the evenly split action row;
    // the full meaning is exposed through the accessibility description.
    val (label, description) = when {
        loading -> "稍候" to "请稍候"
        canWriteBlind -> "点赞" to "点赞（状态未知）"
        error -> "重试" to "重试点赞"
        liked == true -> "已赞" to null
        else -> "点赞" to null
    }
    PlayerAction(if (liked == true) AppIcon.HeartFilled else AppIcon.Heart, label, description = description,
        modifier = modifier, enabled = !loading, active = liked == true, onClick = {
        if (!signedIn) { login(); return@PlayerAction }
        val current = liked
        if (current == null && !canWriteBlind) { refresh(); return@PlayerAction }
        val lease = api.lease() ?: return@PlayerAction
        if (lease.session.uid != owner) return@PlayerAction
        loading = true; error = false
        scope.launch { try {
            val target = current != true
            withContext(Dispatchers.IO) { api.like(lease, trackId, target) }
            liked = target; statusFailures = 0
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { liked = null; error = true; statusFailures++ }
        finally { loading = false } }
    })
}
