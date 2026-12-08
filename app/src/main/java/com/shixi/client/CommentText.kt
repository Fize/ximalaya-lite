package com.shixi.client

/**
 * Complete emotion table extracted from the official 9.4.74.3 client:
 * `EmotionUtil` pairs two 113-item arrays (string tokens and drawable ids).
 * The drawables are copied verbatim from `res/drawable-hdpi/d_*.webp`.
 */
internal val COMMENT_EMOJI_FILES: Map<String, String> = mapOf(
    "[呵呵]" to "d_hehe.webp",
    "[嘻嘻]" to "d_xixi.webp",
    "[哈哈]" to "d_haha.webp",
    "[太开心]" to "d_taikaixin.webp",
    "[亲亲]" to "d_qinqin.webp",
    "[酷]" to "d_ku.webp",
    "[拜拜]" to "d_baibai.webp",
    "[可爱]" to "d_keai.webp",
    "[馋嘴]" to "d_chanzui.webp",
    "[花心]" to "d_huaxin.webp",
    "[爱你]" to "d_aini.webp",
    "[汗]" to "d_han.webp",
    "[鄙视]" to "d_bishi.webp",
    "[怒]" to "d_nu.webp",
    "[失望]" to "d_shiwang.webp",
    "[害羞]" to "d_haixiu.webp",
    "[可怜]" to "d_kelian.webp",
    "[悲伤]" to "d_beishang.webp",
    "[泪]" to "d_lei.webp",
    "[闭嘴]" to "d_bizui.webp",
    "[委屈]" to "d_weiqu.webp",
    "[挖鼻屎]" to "d_wabishi.webp",
    "[思考]" to "d_sikao.webp",
    "[疑问]" to "d_yiwen.webp",
    "[嘘]" to "d_xu.webp",
    "[晕]" to "d_yun.webp",
    "[书呆子]" to "d_shudaizi.webp",
    "[阴险]" to "d_yinxian.webp",
    "[做鬼脸]" to "d_zuoguilian.webp",
    "[黑线]" to "d_heixian.webp",
    "[吃惊]" to "d_chijing.webp",
    "[衰]" to "d_shuai.webp",
    "[怒骂]" to "d_numa.webp",
    "[愤怒]" to "d_fennu.webp",
    "[左哼哼]" to "d_zuohengheng.webp",
    "[右哼哼]" to "d_youhengheng.webp",
    "[哼]" to "d_heng.webp",
    "[懒得理你]" to "d_landelini.webp",
    "[打哈气]" to "d_dahaqi.webp",
    "[钱]" to "d_qian.webp",
    "[偷笑]" to "d_touxiao.webp",
    "[鼓掌]" to "d_guzhang.webp",
    "[生病]" to "d_shengbing.webp",
    "[感冒]" to "d_ganmao.webp",
    "[困]" to "d_kun.webp",
    "[睡觉]" to "d_shuijiao.webp",
    "[抓狂]" to "d_zhuakuang.webp",
    "[吐]" to "d_tu.webp",
    "[顶]" to "d_ding.webp",
    "[男孩儿]" to "d_nanhaier.webp",
    "[女孩儿]" to "d_nvhaier.webp",
    "[兔子]" to "d_tuzi.webp",
    "[熊猫]" to "d_xiongmao.webp",
    "[猪头]" to "d_zhutou.webp",
    "[奥特曼]" to "d_aoteman.webp",
    "[互粉]" to "f_hufen.webp",
    "[神马]" to "f_shenma.webp",
    "[萌]" to "f_meng.webp",
    "[囧]" to "f_jiong.webp",
    "[给力]" to "f_geili.webp",
    "[心]" to "l_xin.webp",
    "[爱心传递]" to "l_aixinchuandi.webp",
    "[伤心]" to "l_shangxin.webp",
    "[帅]" to "f_shuai.webp",
    "[威武]" to "f_v5.webp",
    "[喜]" to "f_xi.webp",
    "[发红包]" to "o_fahongbao.webp",
    "[握手]" to "h_woshou.webp",
    "[耶]" to "h_ye.webp",
    "[赞]" to "h_zan.webp",
    "[ok]" to "h_ok.webp",
    "[good]" to "h_good.webp",
    "[弱]" to "h_ruo.webp",
    "[最差]" to "h_zuicha.webp",
    "[来]" to "h_lai.webp",
    "[不要]" to "h_buyao.webp",
    "[拳头]" to "h_quantou.webp",
    "[haha]" to "h_haha.webp",
    "[太阳]" to "w_taiyang.webp",
    "[月亮]" to "w_yueliang.webp",
    "[蛋糕]" to "o_dangao.webp",
    "[咖啡]" to "o_kafei.webp",
    "[干杯]" to "o_ganbei.webp",
    "[冰棍]" to "o_binggun.webp",
    "[西瓜]" to "o_xigua.webp",
    "[礼物]" to "o_liwu.webp",
    "[鲜花]" to "w_xianhua.webp",
    "[落叶]" to "w_luoye.webp",
    "[绿丝带]" to "o_lvsidai.webp",
    "[红丝带]" to "o_hongsidai.webp",
    "[围观]" to "o_weiguan.webp",
    "[雪人]" to "w_xueren.webp",
    "[钟]" to "o_zhong.webp",
    "[微风]" to "w_weifeng.webp",
    "[下雨]" to "w_xiayu.webp",
    "[雪]" to "w_xue.webp",
    "[沙尘暴]" to "w_shachenbao.webp",
    "[浮云]" to "w_fuyun.webp",
    "[足球]" to "o_zuqiu.webp",
    "[手套]" to "o_shoutao.webp",
    "[围脖]" to "o_weibo.webp",
    "[温暖帽子]" to "o_wennuanmaozi.webp",
    "[自行车]" to "o_zixingche.webp",
    "[汽车]" to "o_qiche.webp",
    "[飞机]" to "o_feiji.webp",
    "[手机]" to "o_shouji.webp",
    "[音乐]" to "o_yinyue.webp",
    "[话筒]" to "o_huatong.webp",
    "[照相机]" to "o_zhaoxiangji.webp",
    "[电影]" to "o_dianying.webp",
    "[风扇]" to "o_fengshan.webp",
    "[实习]" to "o_shixi.webp",
    "[撒花]" to "o_sahua.webp",
)

internal sealed interface CommentSegment {
    data class Text(val text: String) : CommentSegment
    data class Emoji(val token: String, val file: String) : CommentSegment
}

private val COMMENT_TOKEN = Regex("\\[[^\\[\\]]{1,16}\\]")

/** Splits a comment into plain text and official emoji runs; unknown tokens stay as text. */
internal fun commentSegments(content: String): List<CommentSegment> {
    if (content.indexOf('[') < 0) return listOf(CommentSegment.Text(content))
    val out = mutableListOf<CommentSegment>()
    fun addText(value: String) {
        if (value.isEmpty()) return
        val last = out.lastOrNull()
        if (last is CommentSegment.Text) out[out.size - 1] = CommentSegment.Text(last.text + value)
        else out += CommentSegment.Text(value)
    }
    var index = 0
    for (match in COMMENT_TOKEN.findAll(content)) {
        if (match.range.first > index) addText(content.substring(index, match.range.first))
        val token = match.value
        val file = COMMENT_EMOJI_FILES[token]
        if (file != null) out += CommentSegment.Emoji(token, file) else addText(token)
        index = match.range.last + 1
    }
    if (index < content.length) addText(content.substring(index))
    return out
}
