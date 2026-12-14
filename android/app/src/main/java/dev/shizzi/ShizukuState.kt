package dev.shizzi

/** 兼容旧会话控制器里的状态命名；真实连接状态以 AdbAccess.state 为准。 */
sealed interface ShizukuState {
    data object NotInstalled : ShizukuState
    data object NotRunning : ShizukuState
    data object PermissionRequired : ShizukuState
    data class Ready(val uid: Int, val isRoot: Boolean) : ShizukuState
}
