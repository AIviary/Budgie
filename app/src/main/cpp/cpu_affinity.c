#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <string.h>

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
    return sched_setaffinity((pid_t) tid, sizeof(set), &set) == 0 ? JNI_TRUE : JNI_FALSE;
}
