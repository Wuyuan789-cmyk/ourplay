package dev.shizzi.adb

import android.content.Context
import java.net.Socket
import android.os.Looper
import android.os.Process
import dev.shizzi.TetherService
import org.json.JSONObject
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

object ShellServerMain {
    @JvmStatic
    fun main(args: Array<String>) {
        require(Process.myUid() == 2000) { "ADB shell required" }
        require(args.size == 4 || args.size == 5)
        HiddenApiBypass.addHiddenApiExemptions("L")
        if (Looper.myLooper() == null) Looper.prepareMainLooper()
        val activityThread = Class.forName("android.app.ActivityThread")
        val main = activityThread.getMethod("systemMain").invoke(null)
        val context = activityThread.getMethod("getSystemContext").invoke(main) as Context
        val packageName = args[2]
        val token = if (args.size == 5) args[3] else requireNotNull(System.getenv(ShellProtocol.TOKEN_ENV)) { "Missing RPC token" }
        val ownerUid = args.last().toInt()
        val installed = context.packageManager.getApplicationInfo(packageName, 0)
        require(installed.uid == ownerUid && installed.sourceDir == args[0])
        val service = TetherService(context)
        val server = ShellTransport.listen(token)
        val requests = java.util.concurrent.ThreadPoolExecutor(4, 4, 0L, TimeUnit.MILLISECONDS,
            java.util.concurrent.ArrayBlockingQueue<Runnable>(8))
        val lifecycle = Executors.newSingleThreadScheduledExecutor()
        fun shutdown() {
            service.requestStop()
            runCatching { synchronized(service) { service.stop() } }
            runCatching { server.close() }
            requests.shutdownNow(); lifecycle.shutdownNow()
            exitProcess(0)
        }
        Runtime.getRuntime().addShutdownHook(Thread {
            service.requestStop()
            runCatching { service.stop() }
        })
        lifecycle.scheduleWithFixedDelay({
            val lookup = runCatching { context.packageManager.getApplicationInfo(packageName, 0) }
            val current = lookup.getOrNull()
            // A transient PackageManager/Binder failure does not mean the owner was removed.
            if (lookup.exceptionOrNull() is android.content.pm.PackageManager.NameNotFoundException ||
                (current != null && (current.uid != ownerUid || current.sourceDir != args[0]))) shutdown()
        }, 5, 5, TimeUnit.SECONDS)
        Thread({
            while (true) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                try {
                    requests.execute {
                        serve(socket, service, token) { lifecycle.schedule({ shutdown() }, 200, TimeUnit.MILLISECONDS) }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) { socket.close() }
            }
        }, "vpnshare-rpc").start()
        Looper.loop()
    }

    private fun serve(socket: Socket, service: TetherService, token: String, shutdown: () -> Unit) {
        socket.use {
            it.soTimeout = 3000
            val channel = runCatching { ShellTransport.accept(it, token) }.getOrNull() ?: return
            it.soTimeout = 90000
            channel.use {
            val response = runCatching {
                val request = JSONObject(channel.read())
                val op = request.getString("op")
                require(op in ShellProtocol.operations)
                val args = request.optJSONObject("args") ?: JSONObject()
                if (op == "stop" || op == "shutdown") service.requestStop()
                val result = if (op == "ping") service.getContractVersion().toString() else synchronized(service) {
                    when (op) {
                        "start" -> service.start(args.optBoolean("logging", true))
                        "stop" -> service.stop()
                        "status" -> service.getStatus()
                        "compatibility" -> service.checkCompatibility()
                        "wireless_debugging" -> service.enableWirelessDebugging()
                        "shutdown" -> { val stopped = service.stop(); shutdown(); stopped }
                        else -> error("Operation")
                    }
                }
                JSONObject().put("ok", true).put("result", result)
            }.getOrElse { failure ->
                JSONObject().put("ok", false).put("error", "${failure.javaClass.simpleName}: ${failure.message}")
            }
            runCatching { channel.write(response.toString()) }
            }
        }
    }
}
