package com.callacat.ourplay

/** 加速地区（与服务端 region 代码一致，见 `ourplay-cli -list-regions`）。 */
data class Region(val code: String, val flag: String, val name: String)

/** 官方源：OurPlay 官方（zs 隧道）与 CC 官方（ccspeed 内置公共节点，内核 -cc-nodes）。 */
enum class OfficialSource(val id: String, val label: String) {
    OURPLAY("ourplay", "OurPlay"),
    CC("cc", "CC"),
}

object Regions {
    val ALL = listOf(
        Region("hk", "🇭🇰", "香港"),
        Region("jp", "🇯🇵", "日本"),
        Region("tw", "🇹🇼", "台湾"),
        Region("us", "🇺🇸", "美国"),
        Region("kr", "🇰🇷", "韩国"),
        // 服务端 -list-regions 实测已提供 sea/eu；出口实测 sea=SG、eu=DE
        Region("sea", "🌏", "东南亚"),
        Region("eu", "🇪🇺", "欧洲"),
    )

    /** CC 官方源的地区（对应内核 ccspeed.go ccFallbackNodes 的 region 值，无台湾）。 */
    val CC = listOf(
        Region("hk", "🇭🇰", "香港"),
        Region("jp", "🇯🇵", "日本"),
        Region("us", "🇺🇸", "美国"),
        Region("kr", "🇰🇷", "韩国"),
        Region("sea", "🌏", "东南亚"),
        Region("eu", "🇪🇺", "欧洲"),
    )

    fun all(source: OfficialSource): List<Region> =
        if (source == OfficialSource.CC) CC else ALL

    fun byCode(code: String?, source: OfficialSource = OfficialSource.OURPLAY): Region {
        val list = all(source)
        return list.firstOrNull { it.code == code } ?: list.first()
    }
}
