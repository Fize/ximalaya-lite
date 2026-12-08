package com.shixi.client

/**
 * The comment API returns plain text with emotion tokens such as "[哈哈]" and "[神马]".
 * The official client swaps these for its bundled sticker images; this client has no sticker
 * assets, so map the common tokens to Unicode and leave unknown ones untouched.
 */
internal val COMMENT_EMOJI: Map<String, String> = mapOf(
    "哈哈" to "😄", "大笑" to "😆", "笑" to "😊", "微笑" to "🙂", "傻笑" to "😁",
    "泪" to "😢", "流泪" to "😭", "哭" to "😭", "快哭了" to "🥺",
    "怒" to "😠", "怒骂" to "🤬", "惊讶" to "😲", "吓" to "😱",
    "赞" to "👍", "强" to "👍", "弱" to "👎", "差劲" to "👎",
    "心" to "❤️", "爱心" to "❤️", "心碎" to "💔", "爱你" to "😘",
    "鼓掌" to "👏", "ok" to "👌", "OK" to "👌", "胜利" to "✌️",
    "汗" to "😓", "擦汗" to "😅", "囧" to "😖", "尴尬" to "😅",
    "吐" to "🤮", "吐舌" to "😛", "调皮" to "😜", "可爱" to "🥰",
    "酷" to "😎", "衰" to "😩", "睡" to "😴", "困" to "😪",
    "疑问" to "❓", "嘘" to "🤫", "思考" to "🤔", "抓狂" to "😫",
    "委屈" to "🥺", "可怜" to "🥺", "钱" to "💰", "礼物" to "🎁",
    "花" to "🌸", "玫瑰" to "🌹", "音乐" to "🎵", "话筒" to "🎤",
    "月亮" to "🌙", "太阳" to "☀️", "咖啡" to "☕", "蛋糕" to "🎂",
    "红包" to "🧧", "福" to "🧧", "鞭炮" to "🧨", "灯笼" to "🏮",
    "神马" to "🦄", "给力" to "💪", "握手" to "🤝", "抱拳" to "🙏",
    "祈祷" to "🙏", "星星" to "⭐", "闪电" to "⚡", "火" to "🔥",
    "拜" to "🙇", "鄙视" to "😒", "挖鼻" to "😏", "抠鼻" to "😏",
    "亲亲" to "😘", "亲" to "😘", "口水" to "🤤", "翻白眼" to "🙄",
    "坏笑" to "😏", "哈欠" to "🥱", "再见" to "👋", "拥抱" to "🤗",
    "拳头" to "👊", "勾引" to "😉", "得意" to "😎", "害羞" to "☺️",
    "骷髅" to "💀", "敲打" to "🔨", "菜刀" to "🔪", "炸弹" to "💣",
    "西瓜" to "🍉", "啤酒" to "🍺", "篮球" to "🏀", "足球" to "⚽",
    "饭" to "🍚", "猪" to "🐷", "便便" to "💩", "凋谢" to "🥀",
    "示爱" to "💗", "跳跳" to "💃", "发抖" to "🥶", "发呆" to "😳",
    "爱情" to "💑", "警告" to "⚠️", "找" to "🔍", "不对" to "❌",
    "远离" to "🚫", "左哼哼" to "😤", "右哼哼" to "😤", "阴险" to "😈",
    "咒骂" to "🤬", "晕" to "😵", "疯" to "🤪", "糗大了" to "😳",
)

private val COMMENT_TOKEN = Regex("\\[([^\\[\\]]{1,12})\\]")

/** Replaces known [name] tokens; unknown tokens and all other text stay byte-for-byte identical. */
internal fun expandCommentEmoji(content: String): String {
    if (content.indexOf('[') < 0) return content
    val out = StringBuilder(content.length)
    var index = 0
    for (match in COMMENT_TOKEN.findAll(content)) {
        if (match.range.first > index) out.append(content, index, match.range.first)
        val name = match.groupValues[1]
        out.append(COMMENT_EMOJI[name] ?: match.value)
        index = match.range.last + 1
    }
    if (index < content.length) out.append(content, index, content.length)
    return out.toString()
}
