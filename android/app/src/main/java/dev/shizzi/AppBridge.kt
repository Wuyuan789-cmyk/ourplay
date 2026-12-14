package dev.shizzi

import android.app.Application
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * 把 dev.shizzi 层的初始化接入宿主 OurplayApp：
 * 由 OurplayApp.onCreate 调用，不替换宿主 Application。
 */
object AppBridge {
    fun init(app: Application) {
        App.attach(app)
        SessionLog.useAppStorage(app.filesDir)
        SessionLog.setEnabled(true)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            HiddenApiBypass.addHiddenApiExemptions("Landroid/net/", "L")
        }
        dev.shizzi.adb.AdbAccess.initialize()
    }
}
