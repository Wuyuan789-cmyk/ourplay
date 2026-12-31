package dev.shizzi

import java.io.BufferedReader
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class UpstreamObservation(
    val rawOutput: String,
    val interfaceNames: List<String>,
    val didTimeout: Boolean,
    val authoritative: Boolean = false,
) {

    fun liveInterfaceNames(owned: String): List<String> {
        if (authoritative) return interfaceNames
        val (live, absent) = interfaceNames.partition { it == owned || interfaceExists(it) }
        if (absent.isNotEmpty()) {
            SessionLog.warn("ignoring upstream that no longer exists: $absent")
        }
        return live
    }
}

private fun interfaceExists(name: String): Boolean =
    runCatching { java.io.File("/sys/class/net/$name").exists() }.getOrDefault(true)

class UpstreamInspector(private val deadlineMs: Long = DEFAULT_DEADLINE_MS) {

    fun observe(): UpstreamObservation = run("tethering")

    fun observeWifi(): UpstreamObservation = run("wifi")

    private fun run(service: String): UpstreamObservation {
        val process = ProcessBuilder("dumpsys", service).start()
        // 共享双线程池：observe() 被 SessionWatchdog（5s）/clientCount（10s）/status 多处调用，
        // 每次新建线程池且异常路径不 shutdown 会持续泄漏线程。
        val drainPool = SHARED_POOL
        try {
            val stdout = drainPool.submit<String> { process.inputStream.drain() }
            val stderr = drainPool.submit<String> { process.errorStream.drain() }

            val didExit = process.waitFor(deadlineMs, TimeUnit.MILLISECONDS)
            if (!didExit) process.destroyForcibly()

            val output = collectOutput(stdout, stderr)
            return UpstreamObservation(
                rawOutput = output,
                interfaceNames = parseUpstreamInterfaces(output),
                didTimeout = !didExit,
            )
        } finally {
            process.runCatching { destroyForcibly() }
        }
    }

    private fun collectOutput(
        stdout: java.util.concurrent.Future<String>,
        stderr: java.util.concurrent.Future<String>,
    ): String {
        val out = runCatching { stdout.get(deadlineMs, TimeUnit.MILLISECONDS) }.getOrDefault("")
        val err = runCatching { stderr.get(deadlineMs, TimeUnit.MILLISECONDS) }.getOrDefault("")
        return if (err.isBlank()) out else "$out\n[stderr]\n$err"
    }

    private fun parseUpstreamInterfaces(output: String): List<String> {
        val interesting = output.lineSequence()
            .map(String::trim)
            .filter { line -> UPSTREAM_HINTS.any { hint -> line.startsWith(hint, ignoreCase = true) } }

        return interesting
            .flatMap { line -> INTERFACE_PATTERN.findAll(line).map { it.value } }
            .distinct()
            .toList()
    }

    private fun java.io.InputStream.drain(): String =
        bufferedReader().use(BufferedReader::readText)

    companion object {
        const val DEFAULT_DEADLINE_MS = 3_000L

        /** dumpsys 输出排水线程池：全进程共享，避免每次探测新建/泄漏。 */
        private val SHARED_POOL = Executors.newFixedThreadPool(2) { task ->
            Thread(task, "dumpsys-drain").apply { isDaemon = true }
        }

        private val UPSTREAM_HINTS = listOf(
            "current upstream interface(s):",
            "current upstream:",
            "selected upstream:",
            "upstream network:",
            "mCurrentUpstream",
        )

        private val INTERFACE_PATTERN =
            Regex("""\b(testtun\d+|wlan\d+|rmnet[a-z_]*\d*|eth\d+|ap\d+|swlan\d+)\b""")
    }
}
