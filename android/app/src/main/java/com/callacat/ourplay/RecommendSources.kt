package com.callacat.ourplay

/**
 * 「推荐节点」的公开来源。
 *
 * ⚠️ 安全提示：这些是网上公开维护的免费/试用订阅列表，节点由**陌生人**运营，
 * 理论上可记录、篡改你的流量。因此：
 *   - 只在用户手动点「试用」时才切换过去，绝不自动连接
 *   - UI 顶部固定显示警示
 *
 * 维护策略：只放长期更新、纯文本/base64 的公开列表；某个源失效不会影响其它源。
 * 用户也可以在「订阅」里粘贴自己的机场链接，那条路径不依赖这里。
 */
object RecommendSources {

    /** 默认公开源（2026-12 实测可用、持续更新；多为 base64 列表，内核只取其中的 ss:// 节点）。 */
    val DEFAULT: List<String> = listOf(
        "https://raw.githubusercontent.com/ermaozi/get_subscribe/main/subscribe/v2ray.txt",
        "https://raw.githubusercontent.com/peasoft/NoMoreWalls/master/list.txt",
        "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/Eternity.txt",
        "https://raw.githubusercontent.com/roosterkid/openproxylist/main/V2RAY_RAW.txt",
        "https://raw.githubusercontent.com/free-nodes/v2rayfree/main/sub",
        "https://radarhub.top/v2ray.txt",
    )

    private const val PREF_EXTRA = "recommend_extra_sources"

    /** 用户自己加的源。 */
    fun addSource(ctx: android.content.Context, url: String) {
        val cur = userSources(ctx)
        saveUser(ctx, (cur + url.trim()).distinct())
    }

    fun removeSource(ctx: android.content.Context, url: String) {
        saveUser(ctx, userSources(ctx).filterNot { it == url })
    }

    fun userSources(ctx: android.content.Context): List<String> {
        val raw = ctx.getSharedPreferences("ourplay", android.content.Context.MODE_PRIVATE)
            .getString(PREF_EXTRA, "[]") ?: "[]"
        val arr = runCatching { org.json.JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.startsWith("http") } }
    }

    private fun saveUser(ctx: android.content.Context, list: List<String>) {
        val arr = org.json.JSONArray()
        list.forEach { arr.put(it) }
        ctx.getSharedPreferences("ourplay", android.content.Context.MODE_PRIVATE)
            .edit().putString(PREF_EXTRA, arr.toString()).apply()
    }

    /** 全部源（默认 + 用户）。 */
    fun sources(ctx: android.content.Context): List<String> {
        val extra = ctx.getSharedPreferences("ourplay", android.content.Context.MODE_PRIVATE)
            .getString(PREF_EXTRA, "[]") ?: "[]"
        val list = runCatching { org.json.JSONArray(extra) }.getOrNull()
        val user = (0 until (list?.length() ?: 0)).mapNotNull { i ->
            list?.optString(i)?.takeIf { it.startsWith("http") }
        }
        return DEFAULT + user
    }
}

/** 推荐面板里的一条：解析出的节点 + 实测延迟（null = 未测/不可达）。 */
data class RecommendedNode(
    val node: CustomNode,
    val latencyMs: Long?,
    val source: String,
)
