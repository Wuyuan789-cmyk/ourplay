package dev.shizzi

/** 把宿主 Application 交给 shizzi 层；初始化在 AppBridge.init。 */
object App {
    lateinit var instance: android.app.Application
        private set

    fun attach(app: android.app.Application) { instance = app }
}
