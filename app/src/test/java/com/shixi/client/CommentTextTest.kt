package com.shixi.client

import org.junit.Assert.assertEquals
import org.junit.Test

class CommentTextTest {
    @Test fun expandsKnownTokens() {
        assertEquals("你好😄", expandCommentEmoji("你好[哈哈]"))
        assertEquals("#录音# 🦄😓", expandCommentEmoji("#录音# [神马][汗]"))
    }

    @Test fun expandsAdjacentTokens() {
        assertEquals("👍❤️", expandCommentEmoji("[赞][心]"))
    }

    @Test fun keepsUnknownTokens() {
        assertEquals("你好[不存在]", expandCommentEmoji("你好[不存在]"))
    }

    @Test fun leavesPlainTextAlone() {
        assertEquals("普通评论 [不完整", expandCommentEmoji("普通评论 [不完整"))
    }
}
