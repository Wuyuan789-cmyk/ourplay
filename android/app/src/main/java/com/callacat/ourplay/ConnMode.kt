package com.callacat.ourplay

import android.content.Context
import java.security.SecureRandom

/**
 * 连接模式：VPN 模式（默认，TUN 全流量接管）/ 仅端口模式（只开 SOCKS5 端口给其他应用）。
 * 仅端口模式监听 0.0.0.0，必须带认证——凭据首次生成后持久化，随机密码 12 位。
 */
object ConnMode {
    const val PREFS = "ourplay"
    const val KEY_MODE = "conn_mode"
    const val KEY_PORT = "port"
    const val KEY_AUTH = "port_auth"
    const val MODE_VPN = "vpn"
    const val MODE_PORT = "port"
    const val PORT_DEFAULT = 1080

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mode(ctx: Context): String =
        if (prefs(ctx).getString(KEY_MODE, MODE_VPN) == MODE_PORT) MODE_PORT else MODE_VPN

    fun setMode(ctx: Context, mode: String) {
        prefs(ctx).edit().putString(KEY_MODE, mode).apply()
    }

    fun port(ctx: Context): Int =
        prefs(ctx).getInt(KEY_PORT, PORT_DEFAULT).takeIf { it in 1..65535 } ?: PORT_DEFAULT

    fun setPort(ctx: Context, port: Int) {
        prefs(ctx).edit().putInt(KEY_PORT, port).apply()
    }

    /**
     * 仅端口模式 SOCKS5 认证（user:pass）。首次调用生成并持久化，之后保持不变。
     * 走 SecurePrefs（Keystore AES-GCM）落盘：0.0.0.0 监听凭据不进明文 prefs；
     * 旧版明文值由 SecurePrefs 读取时自动加密迁移。
     */
    @Synchronized
    fun auth(ctx: Context): String {
        SecurePrefs.get(ctx, KEY_AUTH)?.takeIf { it.contains(':') }?.let { return it }
        val bytes = ByteArray(6).also { SecureRandom().nextBytes(it) }
        val auth = "ourplay:" + bytes.joinToString("") { "%02x".format(it) }
        SecurePrefs.put(ctx, KEY_AUTH, auth)
        return auth
    }

    fun listenAddr(ctx: Context): String = "0.0.0.0:${port(ctx)}"
}
