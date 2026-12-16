#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include "quickjs.h"

// The Java owner serializes entry. JNI references are valid only during run().
typedef struct {
    JSRuntime *rt;
    JSContext *ctx;
    JNIEnv *env;
    jobject owner;
    jmethodID sdk;
    int64_t deadline;
    int timed_out;
} Guest;

static int64_t now_ms(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (int64_t)t.tv_sec * 1000 + t.tv_nsec / 1000000;
}

static int interrupt(JSContext *ctx, void *opaque) {
    Guest *g = opaque;
    if (now_ms() >= g->deadline) g->timed_out = 1;
    return g->timed_out;
}

static jbyteArray bytes(JNIEnv *env, const char *s, size_t n) {
    if (!s || n > 4 * 1024 * 1024) return NULL;
    jbyteArray a = (*env)->NewByteArray(env, (jsize)n);
    if (a) (*env)->SetByteArrayRegion(env, a, 0, (jsize)n, (const jbyte *)s);
    return a;
}

static JSValue sdk_call(JSContext *ctx, JSValueConst self, int argc, JSValueConst *argv) {
    Guest *g = JS_GetContextOpaque(ctx);
    JNIEnv *env = g->env;
    if (argc != 1 || !JS_IsString(argv[0]) || interrupt(ctx, g))
        return JS_ThrowInternalError(ctx, "Invalid or expired SDK request");
    size_t n = 0;
    const char *s = JS_ToCStringLen(ctx, &n, argv[0]);
    if (!s) return JS_EXCEPTION;
    jbyteArray input = bytes(env, s, n);
    JS_FreeCString(ctx, s);
    if (!input) return JS_ThrowInternalError(ctx, "SDK payload too large");
    jbyteArray reply = (*env)->CallObjectMethod(env, g->owner, g->sdk, input);
    (*env)->DeleteLocalRef(env, input);
    if ((*env)->ExceptionCheck(env) || !reply) {
        g->timed_out = 1;
        return JS_ThrowInternalError(ctx, "SDK failure");
    }
    jsize len = (*env)->GetArrayLength(env, reply);
    jbyte *data = (*env)->GetByteArrayElements(env, reply, NULL);
    JSValue result = data ? JS_NewStringLen(ctx, (const char *)data, len) : JS_EXCEPTION;
    if (data) (*env)->ReleaseByteArrayElements(env, reply, data, JNI_ABORT);
    (*env)->DeleteLocalRef(env, reply);
    return result;
}

#define JNI_NAME(fn) Java_org_telegram_utils_lotus_plugins_LotusQuickJs_##fn

static void destroy_guest(Guest *g) {
    if (!g) return;
    if (g->rt) JS_UpdateStackTop(g->rt);
    if (g->ctx) JS_FreeContext(g->ctx);
    if (g->rt) JS_FreeRuntime(g->rt);
    free(g);
}

JNIEXPORT jlong JNICALL JNI_NAME(create)(JNIEnv *env, jobject owner) {
    Guest *g = calloc(1, sizeof(*g));
    if (!g) return 0;
    g->sdk = (*env)->GetMethodID(env, (*env)->GetObjectClass(env, owner), "sdk", "([B)[B");
    if (!g->sdk || !(g->rt = JS_NewRuntime())) goto fail;
    JS_SetCanBlock(g->rt, false);
    JS_SetMemoryLimit(g->rt, 16 * 1024 * 1024);
    JS_SetMaxStackSize(g->rt, 256 * 1024);
    if (!(g->ctx = JS_NewContext(g->rt))) goto fail;
    JS_SetContextOpaque(g->ctx, g);
    JS_SetInterruptHandler(g->rt, interrupt, g);
    JSValue global = JS_GetGlobalObject(g->ctx);
    JSValue fn = JS_NewCFunction(g->ctx, sdk_call, "__hostCall", 1);
    int ok = !JS_IsException(fn) && JS_SetPropertyStr(g->ctx, global, "__hostCall", fn) >= 0;
    JS_FreeValue(g->ctx, global);
    if (ok) return (jlong)(intptr_t)g;
fail:
    destroy_guest(g);
    return 0;
}

JNIEXPORT void JNICALL JNI_NAME(dispose)(JNIEnv *env, jobject owner, jlong ptr) {
    destroy_guest((Guest *)(intptr_t)ptr);
}

JNIEXPORT jbyteArray JNICALL JNI_NAME(run)(JNIEnv *env, jobject owner, jlong ptr, jint mode,
                                          jbyteArray input, jlong budget) {
    Guest *g = (Guest *)(intptr_t)ptr;
    JSContext *ctx = g->ctx;
    JS_UpdateStackTop(g->rt);
    g->env = env;
    g->owner = owner;
    g->timed_out = 0;
    g->deadline = now_ms() + budget;
    jsize len = (*env)->GetArrayLength(env, input);
    char *data = malloc((size_t)len + 1);
    if (!data) {
        g->owner = NULL;
        g->env = NULL;
        return NULL;
    }
    (*env)->GetByteArrayRegion(env, input, 0, len, (jbyte *)data);
    data[len] = 0;
    JSValue value;
    if (mode == 0 || mode == 1) {
        value = JS_Eval(ctx, data, len, mode ? "plugin.lplugin" : "lotus.js", JS_EVAL_TYPE_GLOBAL);
        if (!JS_IsException(value)) {
            JS_FreeValue(ctx, value);
            value = JS_UNDEFINED;
        }
    } else {
        // Chat text and callback payloads are always data, never evaluated as source.
        JSValue global = JS_GetGlobalObject(ctx);
        JSValue fn = JS_GetPropertyStr(ctx, global, "__dispatch");
        JSValue arg = JS_NewStringLen(ctx, data, len);
        value = JS_IsException(fn) || JS_IsException(arg) ? JS_EXCEPTION : JS_Call(ctx, fn, global, 1, &arg);
        JS_FreeValue(ctx, arg);
        JS_FreeValue(ctx, fn);
        JS_FreeValue(ctx, global);
    }
    free(data);
    JSContext *job = ctx;
    while (!JS_IsException(value) && !interrupt(ctx, g)) {
        int status = JS_ExecutePendingJob(g->rt, &job);
        if (status > 0) continue;
        if (status < 0) {
            JS_FreeValue(ctx, value);
            value = JS_EXCEPTION;
        }
        break;
    }
    int failed = JS_IsException(value);
    if (failed) value = JS_GetException(ctx);
    jbyteArray answer = NULL;
    if (!g->timed_out && !(*env)->ExceptionCheck(env)) {
        if (failed) {
            JSValue stack = JS_IsObject(value) ? JS_GetPropertyStr(ctx, value, "stack") : JS_UNDEFINED;
            const char *msg = JS_ToCString(ctx, value);
            const char *trace = JS_IsString(stack) ? JS_ToCString(ctx, stack) : NULL;
            // Keep error strings UTF-8 rather than JNI modified UTF-8.
            char buf[4096];
            snprintf(buf, sizeof(buf), "!%s\n%s", msg ? msg : "QuickJS exception", trace ? trace : "");
            answer = bytes(env, buf, strlen(buf));
            if (trace) JS_FreeCString(ctx, trace);
            if (msg) JS_FreeCString(ctx, msg);
            JS_FreeValue(ctx, stack);
        } else if (mode < 2) {
            answer = bytes(env, "null", 4);
        } else if (JS_IsString(value)) {
            size_t n = 0;
            const char *s = JS_ToCStringLen(ctx, &n, value);
            if (s) answer = bytes(env, s, n);
            if (s) JS_FreeCString(ctx, s);
        }
    }
    JS_FreeValue(ctx, value);
    g->owner = NULL;
    g->env = NULL;
    if (g->timed_out && !(*env)->ExceptionCheck(env)) return bytes(env, "#", 1);
    return answer;
}
