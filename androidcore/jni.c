// JNI 胶水：Java 侧 MihomoNative 的 native 方法，以及给 Go 用的 protect_fd 回调。
//
// protect_fd 从 Go 的任意线程被调用，所以每次都要确保线程已 attach 到 JVM；
// VpnService 对象用全局引用保存，protect(int) 的 methodID 缓存一次。

#include <jni.h>
#include <pthread.h>
#include <stdlib.h>
#include <android/log.h>

// Go 侧（buildmode=c-shared）导出的符号
extern char *MihomoStart(char *configPath, char *stack, char *address, char *dns, int tunFd);
extern void MihomoStop(void);
extern int MihomoProbe(char *name);
extern char *MihomoTraffic(void);
extern char *MihomoVersion(void);

static JavaVM *g_vm = NULL;
static jobject g_vpn = NULL;
static jmethodID g_protect = NULL;
static pthread_key_t g_attached_key;
static pthread_once_t g_once = PTHREAD_ONCE_INIT;

static void detach_thread(void *unused) {
    (void)unused;
    if (g_vm != NULL) {
        (*g_vm)->DetachCurrentThread(g_vm);
    }
}

static void make_key(void) {
    pthread_key_create(&g_attached_key, detach_thread);
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    g_vm = vm;
    pthread_once(&g_once, make_key);
    return JNI_VERSION_1_6;
}

// 由 Go 在每个出站 socket 上调用；返回 1 表示已 protect。
int protect_fd(int fd) {
    if (g_vm == NULL || g_vpn == NULL || g_protect == NULL) {
        return 0;
    }
    JNIEnv *env = NULL;
    if ((*g_vm)->GetEnv(g_vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) {
        if ((*g_vm)->AttachCurrentThreadAsDaemon(g_vm, (void **)&env, NULL) != JNI_OK) {
            return 0;
        }
        // 线程退出时自动 detach，避免 Go 线程长期占用 JVM 槽位
        pthread_setspecific(g_attached_key, (void *)1);
    }
    jboolean ok = (*env)->CallBooleanMethod(env, g_vpn, g_protect, (jint)fd);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        __android_log_print(ANDROID_LOG_WARN, "ourplay-mihomo", "protect(%d) 抛异常", fd);
        return 0;
    }
    static int logged = 0;
    if (logged < 6) {
        logged++;
        __android_log_print(ANDROID_LOG_INFO, "ourplay-mihomo", "protect(%d)=%d", fd, ok == JNI_TRUE);
    }
    return ok == JNI_TRUE ? 1 : 0;
}

JNIEXPORT void JNICALL
Java_com_callacat_ourplay_MihomoNative_setVpn(JNIEnv *env, jclass clazz, jobject vpn) {
    (void)clazz;
    if (g_vpn != NULL) {
        (*env)->DeleteGlobalRef(env, g_vpn);
        g_vpn = NULL;
    }
    g_protect = NULL;
    if (vpn == NULL) {
        return;
    }
    g_vpn = (*env)->NewGlobalRef(env, vpn);
    jclass cls = (*env)->GetObjectClass(env, vpn);
    // VpnService.protect(int)
    g_protect = (*env)->GetMethodID(env, cls, "protect", "(I)Z");
    (*env)->DeleteLocalRef(env, cls);
    if (g_protect == NULL) {
        (*env)->ExceptionClear(env);
        (*env)->DeleteGlobalRef(env, g_vpn);
        g_vpn = NULL;
    }
}

JNIEXPORT jstring JNICALL
Java_com_callacat_ourplay_MihomoNative_start(JNIEnv *env, jclass clazz, jstring configPath,
                                             jint tunFd, jstring stack, jstring address, jstring dns) {
    (void)clazz;
    const char *cPath = (*env)->GetStringUTFChars(env, configPath, NULL);
    const char *cStack = (*env)->GetStringUTFChars(env, stack, NULL);
    const char *cAddr = (*env)->GetStringUTFChars(env, address, NULL);
    const char *cDns = (*env)->GetStringUTFChars(env, dns, NULL);
    if (cPath == NULL || cStack == NULL || cAddr == NULL || cDns == NULL) {
        if (cPath != NULL) (*env)->ReleaseStringUTFChars(env, configPath, cPath);
        if (cStack != NULL) (*env)->ReleaseStringUTFChars(env, stack, cStack);
        if (cAddr != NULL) (*env)->ReleaseStringUTFChars(env, address, cAddr);
        if (cDns != NULL) (*env)->ReleaseStringUTFChars(env, dns, cDns);
        __android_log_print(ANDROID_LOG_ERROR, "ourplay-mihomo", "MihomoNative.start: OOM reading strings");
        return NULL;
    }
    char *err = MihomoStart((char *)cPath, (char *)cStack, (char *)cAddr, (char *)cDns, (int)tunFd);
    (*env)->ReleaseStringUTFChars(env, configPath, cPath);
    (*env)->ReleaseStringUTFChars(env, stack, cStack);
    (*env)->ReleaseStringUTFChars(env, address, cAddr);
    (*env)->ReleaseStringUTFChars(env, dns, cDns);
    if (err == NULL) {
        return NULL;
    }
    jstring out = (*env)->NewStringUTF(env, err);
    free(err);
    return out;
}

JNIEXPORT void JNICALL
Java_com_callacat_ourplay_MihomoNative_stop(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    MihomoStop();
}

JNIEXPORT jstring JNICALL
Java_com_callacat_ourplay_MihomoNative_version(JNIEnv *env, jclass clazz) {
    (void)clazz;
    char *v = MihomoVersion();
    jstring out = (v == NULL) ? NULL : (*env)->NewStringUTF(env, v);
    free(v);
    return out;
}
JNIEXPORT jstring JNICALL
Java_com_callacat_ourplay_MihomoNative_traffic(JNIEnv *env, jclass clazz) {
    (void)clazz;
    char *t = MihomoTraffic();
    jstring out = (t == NULL) ? NULL : (*env)->NewStringUTF(env, t);
    free(t);
    return out;
}

JNIEXPORT jint JNICALL
Java_com_callacat_ourplay_MihomoNative_probe(JNIEnv *env, jclass clazz, jstring name) {
    (void)clazz;
    const char *n = (*env)->GetStringUTFChars(env, name, NULL);
    if (n == NULL) {
        return 0;
    }
    jint r = (jint) MihomoProbe((char *) n);
    (*env)->ReleaseStringUTFChars(env, name, n);
    return r;
}

// Go 侧日志桥：mihomo 的 log 包在进程内不会写 logcat，必须显式转发。
void alog(int level, const char *msg) {
    int prio = ANDROID_LOG_INFO;
    if (level == 1) prio = ANDROID_LOG_DEBUG;
    else if (level == 2) prio = ANDROID_LOG_WARN;
    else if (level == 3) prio = ANDROID_LOG_ERROR;
    __android_log_write(prio, "ourplay-mihomo", msg);
}
