package com.shixi.client

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import com.shixi.protocol.DiscoveryApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * Drives the real Activity against a fixture-backed transport: five discovery
 * tabs, category tab → tag wall → filtered tag page, and the guarantee that ad modules never render.
 */
class DiscoveryUiVerification : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        val result = Bundle()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var activity: ComponentActivity? = null
        val field = DiscoveryRepository::class.java.getDeclaredField("instance").apply { isAccessible = true }
        val original = field.get(null)

        fun body(text: String): Response = Response.Builder()
            .request(okhttp3.Request.Builder().url("https://fixture.invalid/").build())
            .protocol(Protocol.HTTP_1_1).code(200).message("fixture")
            .body(text.toResponseBody("application/json".toMediaType())).build()

        val api = DiscoveryApi(transport = { request ->
            val url = request.url.toString()
            when {
                url.contains("explore/v2/getRecommend") -> body("""{"ret":200,"data":{"cards":[
                    {"categoryId":3,"title":"有声书","name":"youshengshu","hotWord":["测试"],"rankTitle":"有声书新品榜","albumList":[
                        {"albumId":101,"albumTitle":"推荐专辑甲","albumCoverPath":"a.jpg","albumUserNickName":"主播甲","albumPlayCount":12000,"albumTrackCount":30,"isPaid":false}]}]}}""")
                url.contains("explore/guessYouLike") -> body("""{"ret":200,"data":{"count":1,"recommendInfoList":[
                    {"albumId":102,"albumTitle":"猜你喜欢乙","albumCoverPath":"b.jpg","albumUserNickName":"主播乙","albumPlayCount":34000,"albumTrackCount":12,"isPaid":true}]}}""")
                url.contains("queryCardList/all_category") -> body("""{"ret":0,"data":{"cards":[{"cardType":"tagList","body":[
                    {"id":9,"title":"历史","refId":1,"extraInfo":{"categoryId":"9"},"subElements":[
                        {"id":501,"categoryId":9,"title":"正史","subTitle":"1万+部","landingPage":"iting://open?msg_type=445&categoryId=9&metaTitle=11564:题材,11600:正史&metaValueId=501"},
                        {"id":0,"categoryId":9,"title":"全部","landingPage":"iting://open?msg_type=445&categoryId=9"}]},
                    {"id":2,"title":"音乐","refId":2,"extraInfo":{"categoryId":"2"}}]}]}}""")
                url.contains("tagListByCategoryId") -> body("""{"ret":0,"data":{"body":[
                    {"id":601,"categoryId":2,"title":"民谣","subTitle":"5千+部","landingPage":"iting://open?msg_type=445&categoryId=2&metaTitle=11564:风格,11700:民谣&metaValueId=601"}]}}""")
                url.contains("meta/searchParams") -> body("""{"ret":0,"data":{
                    "hotTags":[{"id":11600,"refId":501,"title":"11564:题材,11600:正史","summary":"正史"}],
                    "sortTypeKvs":[{"k":"综合排序","v":0},{"k":"最新上架","v":1}],
                    "paidTypeKvs":[{"k":"不限","v":0},{"k":"免费","v":1}],
                    "finishedTypeKvs":[{"k":"全部状态","v":0},{"k":"已完本","v":2}]}}""")
                url.contains("mobile-category/v1/search") -> {
                    val sent = okio.Buffer().also { request.body?.writeTo(it) }.readUtf8()
                    val (id, title) = if (sent.contains("\"finishedType\":2")) 202 to "分类分页丁" else 201 to "分类专辑丙"
                    body("""{"ret":0,"data":{"hasMore":false,"body":[
                        {"bizType":"Album","refId":$id,"title":"$title","cover":"c.jpg","subTitle":"简介","anchor":{"uid":9},"status":{"isPaid":0}}]}}""")
                }
                url.contains("rank/queryRankClusterDetail") -> body("""{"ret":0,"data":[
                    {"clusterCode":"hotplay","categoryInfos":[{"title":"热门","categoryCode":"all","rankId":47}]},
                    {"clusterCode":"anchorInfluence","categoryInfos":[{"title":"有声书主播","categoryCode":"voiceActor74","rankId":95}]}]}""")
                url.contains("rank/queryRankCluster") -> body("""{"ret":0,"data":[
                    {"clusterCode":"hotplay","clusterName":"热播榜"},{"clusterCode":"anchorInfluence","clusterName":"主播势力榜"}]}""")
                url.contains("rank/queryRank") -> {
                    if (url.contains("anchorInfluence")) body("""{"ret":0,"data":{"title":"有声书主播榜","rankModuleInfoList":[
                        {"id":301,"userInfo":{"id":301,"nickname":"主播戊","logo":"e.jpg","verifyStatus":3},"statCountInfo":{"followerCount":9999,"albumCount":8}}]}}""")
                    else body("""{"ret":0,"data":{"title":"热播榜","rankModuleInfoList":[
                        {"id":401,"albumInfo":{"id":401,"title":"榜单专辑己","cover":"f.jpg"},"statCountInfo":{"playCount":7000,"trackCount":22}}]}}""")
                }
                url.contains("revision/user/basic") -> body("""{"ret":200,"data":{"uid":301,"nickName":"主播戊","cover":"e.jpg","fansCount":9999,"albumsCount":8,"personalSignature":"简介"}}""")
                url.contains("revision/user?") -> body("""{"ret":200,"data":{"uid":301,"pubPageInfo":{"totalCount":8,"pubInfoList":[
                    {"id":501,"title":"主播专辑庚","coverPath":"g.jpg","anchorNickName":"主播戊","playCount":8000,"trackCount":23}]}}}""")
                url.contains("radio-first-page-app/homePage") -> body("""{"ret":0,"data":{"location":"北京","modules":[
                    {"type":"FOCUS","name":"头部调频","radios":[{"id":601,"name":"测试电台","coverLarge":"h.jpg","programName":"节目","playUrl":{"aac64":"https://live.example/601/64.m3u8"}}]}]}}""")
                url.contains("recommend/album") -> body("""{"ret":0,"list":[
                    {"moduleType":"ad","list":[{"albumId":1,"title":"sponsored"}]},
                    {"moduleType":"guessYouLike","list":[{"albumId":102,"title":"猜你喜欢乙","pic":"b.jpg"}]},
                    {"moduleType":"live","list":[{"roomId":701,"id":702,"name":"测试直播间","nickname":"主播辛","coverMiddle":"i.jpg","status":9,"playCount":123}]}]}""")
                else -> body("""{"ret":0,"data":{}}""")
            }
        })
        val repo = DiscoveryRepository(api, null, { null }, System::currentTimeMillis, Dispatchers.IO, scope)

        fun nodes(text: String): List<AccessibilityNodeInfo> {
            if (android.os.Build.VERSION.SDK_INT >= 33) uiAutomation.clearCache()
            val found = mutableListOf<AccessibilityNodeInfo>()
            fun visit(node: AccessibilityNodeInfo?) {
                if (node == null) return
                if (node.text?.toString() == text || node.contentDescription?.toString() == text) found.add(node)
                for (index in 0 until node.childCount) visit(node.getChild(index))
            }
            visit(uiAutomation.rootInActiveWindow)
            return found
        }
        fun waitFor(label: String, timeoutMs: Long = 15_000, test: () -> Boolean) {
            val end = SystemClock.uptimeMillis() + timeoutMs
            while (!test() && SystemClock.uptimeMillis() < end) Thread.sleep(50)
            check(test()) { label }
        }
        fun click(text: String) {
            var done = false
            waitFor(text) {
                if (!done) for (node in nodes(text)) {
                    var parent: AccessibilityNodeInfo? = node
                    while (parent != null) {
                        if (parent.isClickable && parent.isEnabled && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { done = true; break }
                        parent = parent.parent
                    }
                    if (done) break
                }
                done
            }
        }
        fun back() { runOnMainSync { activity!!.onBackPressedDispatcher.onBackPressed() }; Thread.sleep(400) }

        try {
            field.set(null, repo)
            activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ComponentActivity
            waitFor("home ready") { nodes("继续收听").isNotEmpty() }
            click("发现")
            waitFor("recommend loaded") { nodes("猜你喜欢").isNotEmpty() && nodes("推荐专辑甲").isNotEmpty() }
            check(nodes("sponsored").isEmpty()) // ad module never rendered

            click("分类")
            waitFor("category tabs") { nodes("历史").isNotEmpty() && nodes("正史").isNotEmpty() }
            click("正史")
            waitFor("tag page") { nodes("分类专辑丙").isNotEmpty() && nodes("综合排序").isNotEmpty() }
            click("筛选")
            waitFor("filter sheet") { nodes("状态").isNotEmpty() }
            click("已完本")
            click("应用")
            waitFor("filtered page") { nodes("分类分页丁").isNotEmpty() }
            back()
            waitFor("back to tag wall") { nodes("正史").isNotEmpty() && nodes("分类分页丁").isEmpty() }
            click("音乐")
            waitFor("lazily loaded tag wall") { nodes("民谣").isNotEmpty() }

            click("广播")
            waitFor("radio modules") { nodes("头部调频").isNotEmpty() && nodes("测试电台").isNotEmpty() }
            // The recommendation fixture still carries a live module; live rooms must not render.
            check(nodes("正在直播").isEmpty())
            check(nodes("测试直播间").isEmpty())

            click("榜单")
            waitFor("rank list") { nodes("热播榜").isNotEmpty() && nodes("榜单专辑己").isNotEmpty() }

            click("主播")
            waitFor("anchor board") { nodes("有声书主播").isNotEmpty() && nodes("主播戊").isNotEmpty() }
            click("主播戊")
            waitFor("anchor detail") { nodes("主播专辑庚").isNotEmpty() && nodes("共 8 张，展示前 1 张").isNotEmpty() }

            result.putString("result", "PASS")
            finish(-1, result)
        } catch (failure: Throwable) {
            result.putString("failure", failure.stackTraceToString())
            finish(0, result)
        } finally {
            activity?.let { runOnMainSync { it.finish() } }
            scope.cancel()
            field.set(null, original)
        }
    }
}
