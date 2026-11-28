// Atlaisvina jau peržiūrėtą torrento failo dalį diske (fallocate PUNCH_HOLE),
// kad 3–4 GB filmas neužimtų vietos televizoriuje.
#define _GNU_SOURCE
#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <unistd.h>
#include <linux/falloc.h>

JNIEXPORT jint JNICALL
Java_lt_manotv_torrent_Hole_punch0(JNIEnv *env, jclass clazz, jstring path, jlong off, jlong len) {
    (void) clazz;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    if (p == NULL) return -EINVAL;
    int fd = open(p, O_WRONLY | O_CLOEXEC);
    (*env)->ReleaseStringUTFChars(env, path, p);
    if (fd < 0) return -errno;
    int r = fallocate64(fd, FALLOC_FL_PUNCH_HOLE | FALLOC_FL_KEEP_SIZE, (off64_t) off, (off64_t) len);
    int e = (r == 0) ? 0 : errno;
    close(fd);
    return -e;
}
