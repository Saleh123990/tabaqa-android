#include <jni.h>
#include <exception>
#include <string>
#include "slicer.hpp"
static std::string str(JNIEnv *e, jbyteArray a) { std::string s(e->GetArrayLength(a), 0); e->GetByteArrayRegion(a, 0, s.size(), (jbyte *) &s[0]); return s; }
static jbyteArray arr(JNIEnv *e, const std::string &s) { jbyteArray a = e->NewByteArray(s.size()); if (a) e->SetByteArrayRegion(a, 0, s.size(), (const jbyte *) s.data()); return a; } // bytes: JNI's own text is not real UTF-8
template<class F> static jbyteArray run(JNIEnv *e, F f)
{
    std::string error;
    try { return arr(e, f()); }
    catch (const std::exception &x) { error = x.what(); }
    catch (...) { error = "unknown engine error"; }
    if (!e->ExceptionCheck()) {
        jclass c = e->FindClass("app/tabaqa/EngineException");
        e->Throw((jthrowable) e->NewObject(c, e->GetMethodID(c, "<init>", "([B)V"), arr(e, error)));
    }
    return nullptr;
}
#define API(ret, name) extern "C" JNIEXPORT ret JNICALL Java_app_tabaqa_Engine_##name
API(void, init)(JNIEnv *e, jobject, jbyteArray d, jbyteArray t) { app::init(str(e, d), str(e, t)); }
API(jbyteArray, load)(JNIEnv *e, jobject, jbyteArray q) { return run(e, [&] { return app::load(str(e, q)); }); }
API(jbyteArray, orient)(JNIEnv *e, jobject, jbyteArray q) { return run(e, [&] { return app::orient(str(e, q)); }); }
API(jbyteArray, arrange)(JNIEnv *e, jobject, jbyteArray q) { return run(e, [&] { return app::arrange(str(e, q)); }); }
API(jbyteArray, slice)(JNIEnv *e, jobject, jbyteArray q, jobject cb)
{
    JavaVM *vm; e->GetJavaVM(&vm);
    jobject g = e->NewGlobalRef(cb);
    jmethodID m = e->GetMethodID(e->GetObjectClass(cb), "step", "(I[B)Z");
    jbyteArray r = run(e, [&] {
        return app::slice(str(e, q), [&](int p, const std::string &t) { // may come from a worker thread
            JNIEnv *w = nullptr; bool attached = false;
            if (vm->GetEnv((void **) &w, JNI_VERSION_1_6) != JNI_OK) { if (vm->AttachCurrentThread(&w, nullptr) != JNI_OK) return true; attached = true; }
            jbyteArray s = arr(w, t);
            bool go = w->CallBooleanMethod(g, m, p, s);
            if (w->ExceptionCheck()) { w->ExceptionClear(); go = false; }
            w->DeleteLocalRef(s);
            if (attached) vm->DetachCurrentThread();
            return go;
        });
    });
    e->DeleteGlobalRef(g);
    return r;
}
