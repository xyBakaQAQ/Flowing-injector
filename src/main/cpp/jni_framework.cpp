#include "jni_framework.hpp"

#include <algorithm>

namespace flowing::jni {

ThreadGuard::ThreadGuard(JavaVM* vm) : vm_(vm) {
    jint rc = vm->GetEnv(reinterpret_cast<void**>(&env_), JNI_VERSION_10);
    if (rc == JNI_EDETACHED) {
        if (vm->AttachCurrentThread(reinterpret_cast<void**>(&env_), nullptr) == JNI_OK) {
            attached_ = true;
        }
    }
    if (env_ == nullptr) {
        throw JniError("failed to attach the current thread to the JVM");
    }
}

ThreadGuard::~ThreadGuard() {
    if (attached_) {
        vm_->DetachCurrentThread();
    }
}

jclass Env::findClass(std::string name) {
    std::replace(name.begin(), name.end(), '.', '/');
    jclass cls = env_->FindClass(name.c_str());
    check(("FindClass(" + name + ")").c_str());
    if (cls == nullptr) {
        throw JniError("class not found: " + name);
    }
    return cls;
}

jobject Env::findGameClassLoader() {
    // Enumerate all live threads and probe their context class loaders for
    // one that can actually see Minecraft classes. Natively attached threads
    // have no context class loader of their own, and the system class loader
    // cannot see game classes in a modular (production) runtime.
    jclass threadClass = env_->FindClass("java/lang/Thread");
    jmethodID getAllStackTraces =
            env_->GetStaticMethodID(threadClass, "getAllStackTraces", "()Ljava/util/Map;");
    jobject map = env_->CallStaticObjectMethod(threadClass, getAllStackTraces);
    jclass mapClass = env_->FindClass("java/util/Map");
    jmethodID keySet = env_->GetMethodID(mapClass, "keySet", "()Ljava/util/Set;");
    jobject threads = env_->CallObjectMethod(map, keySet);
    jclass setClass = env_->FindClass("java/util/Set");
    jmethodID toArray = env_->GetMethodID(setClass, "toArray", "()[Ljava/lang/Object;");
    auto threadArray = static_cast<jobjectArray>(env_->CallObjectMethod(threads, toArray));
    jmethodID getContextClassLoader =
            env_->GetMethodID(threadClass, "getContextClassLoader", "()Ljava/lang/ClassLoader;");
    jclass classLoaderClass = env_->FindClass("java/lang/ClassLoader");
    jmethodID loadClass =
            env_->GetMethodID(classLoaderClass, "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;");
    jstring probe = env_->NewStringUTF("net.minecraft.client.Minecraft");
    check("findGameClassLoader");

    // Not every thread's context loader can see game classes; probe each one
    // and keep the first that actually loads a Minecraft class.
    jobject result = nullptr;
    jsize count = env_->GetArrayLength(threadArray);
    for (jsize i = 0; i < count; i++) {
        jobject thread = env_->GetObjectArrayElement(threadArray, i);
        jobject classLoader = env_->CallObjectMethod(thread, getContextClassLoader);
        env_->DeleteLocalRef(thread);
        if (classLoader == nullptr) {
            continue;
        }
        jobject probeResult = env_->CallObjectMethod(classLoader, loadClass, probe);
        if (env_->ExceptionCheck()) {
            env_->ExceptionClear();
            probeResult = nullptr;
        }
        if (probeResult != nullptr) {
            env_->DeleteLocalRef(probeResult);
            result = classLoader;
            break;
        }
        env_->DeleteLocalRef(classLoader);
    }

    env_->DeleteLocalRef(probe);
    env_->DeleteLocalRef(classLoaderClass);

    env_->DeleteLocalRef(threadArray);
    env_->DeleteLocalRef(threads);
    env_->DeleteLocalRef(setClass);
    env_->DeleteLocalRef(map);
    env_->DeleteLocalRef(mapClass);
    env_->DeleteLocalRef(threadClass);

    if (result == nullptr) {
        jclass classLoaderClass = env_->FindClass("java/lang/ClassLoader");
        jmethodID getSystemClassLoader =
                env_->GetStaticMethodID(classLoaderClass, "getSystemClassLoader", "()Ljava/lang/ClassLoader;");
        result = env_->CallStaticObjectMethod(classLoaderClass, getSystemClassLoader);
        check("getSystemClassLoader");
        env_->DeleteLocalRef(classLoaderClass);
    }
    if (result == nullptr) {
        throw JniError("no usable class loader found");
    }
    return result;
}

jclass Env::loadClass(jobject classLoader, const char* binaryName) {
    jclass classLoaderClass = env_->FindClass("java/lang/ClassLoader");
    jmethodID loadClass =
            env_->GetMethodID(classLoaderClass, "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;");
    jstring jName = env_->NewStringUTF(binaryName);
    jobject loaded = env_->CallObjectMethod(classLoader, loadClass, jName);
    // "not found" is an expected outcome for the caller: clear and report via nullptr
    if (env_->ExceptionCheck()) {
        env_->ExceptionClear();
        loaded = nullptr;
    }
    env_->DeleteLocalRef(jName);
    env_->DeleteLocalRef(classLoaderClass);
    return static_cast<jclass>(loaded);
}

jobject Env::createJarClassLoader(jobject parent, const char* jarPath) {
    // new URLClassLoader(new URL[]{ new File(jarPath).toURI().toURL() }, parent)
    jclass fileClass = env_->FindClass("java/io/File");
    jmethodID fileCtor = env_->GetMethodID(fileClass, "<init>", "(Ljava/lang/String;)V");
    jobject file = env_->NewObject(fileClass, fileCtor, env_->NewStringUTF(jarPath));
    jmethodID toURI = env_->GetMethodID(fileClass, "toURI", "()Ljava/net/URI;");
    jobject uri = env_->CallObjectMethod(file, toURI);
    jclass uriClass = env_->FindClass("java/net/URI");
    jmethodID toURL = env_->GetMethodID(uriClass, "toURL", "()Ljava/net/URL;");
    jobject url = env_->CallObjectMethod(uri, toURL);
    jclass urlClass = env_->FindClass("java/net/URL");
    jobjectArray urls = env_->NewObjectArray(1, urlClass, url);

    jclass uclClass = env_->FindClass("java/net/URLClassLoader");
    jmethodID newInstance = env_->GetStaticMethodID(
            uclClass, "newInstance", "([Ljava/net/URL;Ljava/lang/ClassLoader;)Ljava/net/URLClassLoader;");
    jobject classLoader = env_->CallStaticObjectMethod(uclClass, newInstance, urls, parent);
    check("URLClassLoader.newInstance");

    env_->DeleteLocalRef(uclClass);
    env_->DeleteLocalRef(urls);
    env_->DeleteLocalRef(url);
    env_->DeleteLocalRef(urlClass);
    env_->DeleteLocalRef(uri);
    env_->DeleteLocalRef(uriClass);
    env_->DeleteLocalRef(file);
    env_->DeleteLocalRef(fileClass);

    if (classLoader == nullptr) {
        throw JniError(std::string("failed to create class loader for ") + jarPath);
    }
    return classLoader;
}

jmethodID Env::staticMethod(jclass cls, const char* name, const char* signature) {
    jmethodID method = env_->GetStaticMethodID(cls, name, signature);
    check((std::string("GetStaticMethodID(") + name + signature + ")").c_str());
    if (method == nullptr) {
        throw JniError(std::string("static method not found: ") + name + signature);
    }
    return method;
}

void Env::callStaticVoid(jclass cls, jmethodID method, jstring arg) {
    env_->CallStaticVoidMethod(cls, method, arg);
    check("CallStaticVoidMethod");
}

jstring Env::toJavaString(const char* str) {
    jstring javaString = env_->NewStringUTF(str);
    check("NewStringUTF");
    return javaString;
}

void Env::check(const char* what) {
    if (!env_->ExceptionCheck()) {
        return;
    }
    jthrowable throwable = env_->ExceptionOccurred();
    env_->ExceptionClear();

    std::string message = what;
    jclass throwableClass = env_->GetObjectClass(throwable);
    jmethodID toString = env_->GetMethodID(throwableClass, "toString", "()Ljava/lang/String;");
    if (toString != nullptr) {
        auto javaMessage = static_cast<jstring>(env_->CallObjectMethod(throwable, toString));
        if (javaMessage != nullptr && !env_->ExceptionCheck()) {
            const char* chars = env_->GetStringUTFChars(javaMessage, nullptr);
            message += ": ";
            message += chars;
            env_->ReleaseStringUTFChars(javaMessage, chars);
            env_->DeleteLocalRef(javaMessage);
        } else {
            env_->ExceptionClear();
        }
    }
    env_->DeleteLocalRef(throwableClass);
    env_->DeleteLocalRef(throwable);
    throw JniError(message);
}

} // namespace flowing::jni
