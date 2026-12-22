package com.callacat.ourplay

import android.net.VpnService

/**
 * libmihomo.so 的 JNI 入口（Go buildmode=c-shared，胶水在 androidcore/jni.c）。
 *
 * 不复用 gomobile：项目里 datapath.aar 也是 gomobile 产物，两个 AAR 会带
 * 同样的 go.Seq 类与 libgojni.so，装不进同一个 APK。
 */
internal object MihomoNative {

    init {
        System.loadLibrary("mihomo")
    }

    /** 注册 VpnService：内核每个出站 socket 都会回调它的 protect(int)。 */
    external fun setVpn(vpn: VpnService?)

    /** 返回错误信息，null 表示成功。 */
    external fun start(configPath: String, tunFd: Int, stack: String, address: String, dns: String): String?

    external fun stop()

    external fun version(): String

    /** 让内核测指定代理的真实延迟（毫秒）；负数表示失败。 */
    external fun probe(name: String): Int

    /** 内核累计流量 "up,down"（字节）。 */
    external fun traffic(): String
}
