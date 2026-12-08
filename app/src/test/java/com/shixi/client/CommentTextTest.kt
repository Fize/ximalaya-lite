package com.shixi.client

import org.junit.Assert.assertEquals
import org.junit.Test

class CommentTextTest {
    @Test fun splitsKnownTokens() {
        assertEquals(
            listOf(CommentSegment.Text("你好"), CommentSegment.Emoji("[哈哈]", "d_haha.webp"), CommentSegment.Text("！")),
            commentSegments("你好[哈哈]！"),
        )
    }

    @Test fun splitsAdjacentTokens() {
        assertEquals(
            listOf(CommentSegment.Emoji("[神马]", "f_shenma.webp"), CommentSegment.Emoji("[汗]", "d_han.webp")),
            commentSegments("[神马][汗]"),
        )
    }

    @Test fun keepsUnknownTokens() {
        assertEquals(listOf(CommentSegment.Text("你好[不存在]")), commentSegments("你好[不存在]"))
    }

    @Test fun leavesPlainTextAlone() {
        assertEquals(listOf(CommentSegment.Text("普通评论 [不完整")), commentSegments("普通评论 [不完整"))
    }

    @Test fun tableHasTheOfficialSize() {
        assertEquals(113, COMMENT_EMOJI_FILES.size)
    }
}
