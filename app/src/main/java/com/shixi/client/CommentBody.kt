package com.shixi.client

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.em

/** Decoded once; the whole official hdpi set is under 0.5 MB. */
private val emojiPainters = mutableMapOf<String, Painter>()

private fun emojiPainter(context: Context, file: String): Painter = emojiPainters.getOrPut(file) {
    context.assets.open("emojis/$file").use { input ->
        BitmapPainter(checkNotNull(BitmapFactory.decodeStream(input)).asImageBitmap())
    }
}

/** Renders [content] with the official emoji webp set as inline images. */
@Composable
internal fun CommentBody(content: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val segments = remember(content) { commentSegments(content) }
    val files = remember(segments) { segments.filterIsInstance<CommentSegment.Emoji>().map { it.file }.distinct() }
    val inline = remember(files) {
        files.associateWith { file ->
            InlineTextContent(
                Placeholder(width = 1.2.em, height = 1.2.em, placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter),
            ) {
                Image(
                    painter = emojiPainter(context, file),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
            }
        }
    }
    val text = remember(segments) {
        buildAnnotatedString {
            segments.forEach { segment ->
                when (segment) {
                    is CommentSegment.Text -> append(segment.text)
                    is CommentSegment.Emoji -> appendInlineContent(segment.file, segment.token)
                }
            }
        }
    }
    Text(text, modifier = modifier, style = MaterialTheme.typography.bodyMedium, inlineContent = inline)
}
