package dev.shizzi

/** Rebuild the downstream first, then confirm its upstream without a second restart. */
fun restartAndConfirmTetheringUpstream(restartHotspot: () -> Unit, checkSelected: () -> Boolean): Boolean {
    restartHotspot()
    return checkSelected()
}

internal fun awaitHotspotStopped(
    readState: () -> WifiHotspotState,
    stopHotspot: () -> Boolean,
    isCancelled: () -> Boolean = { false },
    nowMs: () -> Long,
    sleepMs: (Long) -> Unit,
    timeoutMs: Long,
    pollMs: Long,
) {
    val current = readState()
    if (current == WifiHotspotState.DISABLED || current == WifiHotspotState.FAILED) return
    if (isCancelled()) throw StartCancelledException()
    check(stopHotspot()) { "热点重启失败：无法关闭热点" }
    if (current == WifiHotspotState.UNKNOWN) return

    val deadline = nowMs() + timeoutMs
    var observed = readState()
    while (
        observed != WifiHotspotState.DISABLED &&
        observed != WifiHotspotState.FAILED &&
        observed != WifiHotspotState.UNKNOWN &&
        nowMs() < deadline
    ) {
        if (isCancelled()) throw StartCancelledException()
        sleepMs(pollMs)
        observed = readState()
    }
    check(
        observed == WifiHotspotState.DISABLED ||
            observed == WifiHotspotState.FAILED ||
            observed == WifiHotspotState.UNKNOWN,
    ) { "热点重启失败：等待热点关闭超时" }
}
