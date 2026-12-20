#define _GNU_SOURCE
#include <android/log.h>
#include <errno.h>
#include <jni.h>
#include <sched.h>

JNIEXPORT jboolean JNICALL
Java_io_github_oorgalorg_budgie_CpuAffinity_nativeSetAffinity(
        JNIEnv *env, jclass cls, jint tid, jintArray cpus) {
    cpu_set_t set;
    CPU_ZERO(&set);
    if (cpus == NULL) return JNI_FALSE;
    jsize n = (*env)->GetArrayLength(env, cpus);
    jint *ids = (*env)->GetIntArrayElements(env, cpus, NULL);
    if (ids == NULL) return JNI_FALSE;
    int any = 0;
    for (jsize i = 0; i < n; i++) {
        int cpu = ids[i];
        if (cpu >= 0 && cpu < CPU_SETSIZE) {
            CPU_SET(cpu, &set);
            any = 1;
        }
    }
    (*env)->ReleaseIntArrayElements(env, cpus, ids, JNI_ABORT);
    if (!any) return JNI_FALSE;
    if (sched_setaffinity((pid_t) tid, sizeof(set), &set) != 0) {
        /* The Kotlin side only sees false; the errno says why (EINVAL: no allowed CPU, ESRCH: thread gone). */
        __android_log_print(ANDROID_LOG_WARN, "Budgie",
                            "sched_setaffinity(%d) failed: errno %d", (int) tid, errno);
        return JNI_FALSE;
    }
    return JNI_TRUE;
}
