package dev.shizzi.adb

import dev.shizzi.App
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference

object ShellRpc {
    fun token(): String {
        val preferences = App.instance.getSharedPreferences("adb_access", 0)
        synchronized(this) {
            return preferences.getString("rpc_token", null) ?: java.security.SecureRandom().let { random ->
                ByteArray(32).also(random::nextBytes).joinToString("") { "%02x".format(it.toInt() and 255) }
            }.also { check(preferences.edit().putString("rpc_token", it).commit()) }
        }
    }

    fun call(operation: String, arguments: JSONObject = JSONObject(), timeout: Int = 90000): JSONObject =
        callInternal(operation, arguments, timeout, null)

    suspend fun callCancellable(operation: String, arguments: JSONObject = JSONObject(), timeout: Int = 90000): JSONObject =
        withContext(Dispatchers.IO) {
            val activeSocket = AtomicReference<Socket?>(null)
            val context = currentCoroutineContext()
            val handle = context[Job]?.invokeOnCompletion { cause ->
                if (cause != null) activeSocket.getAndSet(null)?.let { runCatching { it.close() } }
            }
            try {
                callInternal(operation, arguments, timeout) { socket ->
                    activeSocket.set(socket)
                    if (socket != null && !context.isActive) {
                        activeSocket.compareAndSet(socket, null)
                        runCatching { socket.close() }
                        throw CancellationException("RPC cancelled")
                    }
                }
            } catch (failure: Throwable) {
                context.ensureActive()
                throw failure
            } finally {
                handle?.dispose()
                activeSocket.set(null)
            }
        }

    private fun callInternal(
        operation: String,
        arguments: JSONObject,
        timeout: Int,
        onSocket: ((Socket?) -> Unit)?,
    ): JSONObject {
        require(operation in ShellProtocol.operations)
        val token = token()
        ShellTransport.connect(token, timeout, onSocket).use { channel ->
            val request = JSONObject().put("op", operation).put("args", arguments)
            channel.write(request.toString())
            val response = JSONObject(channel.read())
            check(response.optBoolean("ok")) { response.optString("error", "本地服务错误") }
            return response
        }
    }
}
