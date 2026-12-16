#include "sprigs.h"
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <limits.h>

JNIEXPORT jbyteArray JNICALL
Java_messaging_foundation_Engine_apply(JNIEnv *env, jobject self, jbyteArray input) {
    (void)self;
    if (!input) return NULL;
    jsize n = (*env)->GetArrayLength(env, input);
    char *utf8 = calloc((size_t)n + 1, 1);
    if (!utf8) return NULL;
    (*env)->GetByteArrayRegion(env, input, 0, n, (jbyte *)utf8);
    char *result = NULL;
    if (!(*env)->ExceptionCheck(env) && !memchr(utf8, 0, n))
        result = sprigs_transition(utf8);
    free(utf8);
    if (!result) return NULL;
    size_t size = strlen(result);
    jbyteArray output = size <= INT_MAX ? (*env)->NewByteArray(env, (jsize)size) : NULL;
    if (output) (*env)->SetByteArrayRegion(env, output, 0, (jsize)size, (const jbyte *)result);
    sprigs_free(result);
    return output;
}
