# 评论表情 · 官方资源与实现

> 定稿记录。官方客户端 9.4.74.3（`ximalaya_slim_9.4.74.3_test.apk`）。

## 1. 接口返回

`comment-mobile/v1/track/comment` 的评论正文是**纯文本 + 表情标记**，`richContent` 为空：

```json
{"content":"#喜马拉雅的第一个录音# [神马][汗]","richContent":[]}
```

表情由客户端本地替换，服务端不下发表情图片。

## 2. 官方实现

- 类：`com.ximalaya.ting.android.host.util.view.i`（`EmotionUtil`）
- 正则：`\[[^\[\]]*\]`
- 两张 **113 项**数组按同一顺序配对：
  - `R.array.arg_res_0x7f030000`：`@drawable/d_hehe`、`d_haha`、`f_shenma`、`h_zan`、`o_*`、`w_*`…
  - `R.array.arg_res_0x7f030001`：`@string/arg_res_0x7f120087` → `[呵呵]`、`[哈哈]`、`[神马]`…
- 图片：`res/drawable-hdpi/d_*.webp` 等，官方只提供 hdpi 一套。
- 渲染：`SpannableString` + `ImageSpan`，图标高度约为文字高度的 1/2～1 倍。

## 3. 本项目

- `app/src/main/assets/emojis/`：从官方 APK 原样取出的 113 张 hdpi webp（452 KB）。
- `CommentText.kt`：完整的 `[token] → 文件名` 表 + `commentSegments()` 解析；未知 `[xxx]` 保持原文字。
- `CommentBody.kt`：Compose `AnnotatedString` + `InlineTextContent`，按 1.2em 内联显示图片。
- `EpisodeCommentsSheet` 的评论正文改用 `CommentBody`。

## 4. 验证

- `:app:testDebugUnitTest`：已知标记、相邻标记、未知标记、普通文本、表大小 113。
- 模拟器截图：`前方高能[哈哈][神马][赞][汗]！` 正确显示官方表情，未知 `[不存在]` 保留原文。
