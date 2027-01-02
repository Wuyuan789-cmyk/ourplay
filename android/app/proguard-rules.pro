# ---- OurPlay 正式版 R8 规则 ----
# Manifest 里声明的组件（MainActivity / NodesActivity / PerAppProxyActivity / OurplayVpnService）
# 由 AGP 自动 keep，这里只固定住 native/JNI 与反射相关的面。

# hev (libhev-socks5-tunnel) 的 JNI 回调面：native 方法按名字绑定，混淆后会 UnsatisfiedLinkError
-keep class hev.htproxy.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# VpnService 子类与运行时入口：只需要类名（系统按 manifest 类名实例化、shell 进程按名字找类），
# 成员可以照常压缩/改名；-keepnames 比 { *; } 少保一大片成员。
-keepnames class com.callacat.ourplay.OurplayVpnService
-keepnames class com.callacat.ourplay.OurplayRuntime
-keepnames class com.callacat.ourplay.OurplayApp

# 数据类用于状态比较/序列化语义，保留字段名便于排查（体积可忽略）
-keepclassmembers class com.callacat.ourplay.Region { *; }

# 协程/Compose 由各自的 consumer rules 处理；这里只压掉无关键告警
-dontwarn org.jetbrains.annotations.**
-dontwarn kotlinx.coroutines.**

# ---- 热点共享（dev.shizzi 层，移植自 VPN-share） ----
# ADB shell 进程用 app_process 按类名加载，类名/入口方法不能混淆
-keepnames class dev.shizzi.TetherService
-keep class dev.shizzi.adb.ShellBootstrap { public static void main(java.lang.String[]); }
-keep class dev.shizzi.adb.ShellServerMain { public static void main(java.lang.String[]); }
-keepnames class dev.shizzi.SessionService
-keepnames class dev.shizzi.AdbPairingService
-keep class dev.shizzi.App
-keep class org.lsposed.hiddenapibypass.** { *; }
-dontwarn org.lsposed.hiddenapibypass.**
-keep class io.github.muntashirakon.crypto.spake2.Spake2Context { *; }
-keep class go.** { *; }
-dontwarn go.**
-keep class datapath.** { *; }
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations
-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes SourceFile,LineNumberTable

# 跨包访问修饰符可改：让 R8 能做更多的内联/合并（full mode 下本来就该开）
-allowaccessmodification

# SnakeYAML 的 JavaBean introspection（java.beans.*）在 Android 上不存在。
# 我们只用 SafeConstructor 解析 Map/List、用 Representer dump Map，不涉及 bean 反射。
-dontwarn java.beans.**
