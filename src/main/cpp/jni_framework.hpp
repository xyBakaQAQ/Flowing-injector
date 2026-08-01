#pragma once

#include <jni.h>

#include <stdexcept>
#include <string>

namespace flowing::jni {

// Thrown when a JNI call fails or a Java exception is pending.
class JniError : public std::runtime_error {
public:
    using std::runtime_error::runtime_error;
};

// Attaches the current thread to the JVM for the lifetime of this object.
// Construct one at the top of every native entry point that touches JNI.
class ThreadGuard {
public:
    explicit ThreadGuard(JavaVM* vm);
    ~ThreadGuard();

    ThreadGuard(const ThreadGuard&) = delete;
    ThreadGuard& operator=(const ThreadGuard&) = delete;

    JNIEnv* env() const { return env_; }

private:
    JavaVM* vm_;
    JNIEnv* env_ = nullptr;
    bool attached_ = false;
};

// Thin checked wrapper around JNIEnv: every operation throws JniError
// (carrying the pending Java exception message) instead of failing silently.
class Env {
public:
    explicit Env(JNIEnv* env) : env_(env) {}

    // Finds a class by binary name, dots or slashes both accepted.
    jclass findClass(std::string name);

    // Returns a class loader that can see game classes: the context class
    // loader of a live game thread if any, otherwise the system class loader.
    // (Threads attached natively have no context class loader of their own.)
    jobject findGameClassLoader();

    // loadClass() via the given class loader. Returns nullptr without
    // throwing when the class is not found.
    jclass loadClass(jobject classLoader, const char* binaryName);

    // Creates a URLClassLoader over the given jar file path, delegating to
    // the given parent class loader.
    jobject createJarClassLoader(jobject parent, const char* jarPath);

    jmethodID staticMethod(jclass cls, const char* name, const char* signature);

    void callStaticVoid(jclass cls, jmethodID method, jstring arg);

    jstring toJavaString(const char* str);

    // Throws JniError with the Java exception message if one is pending.
    void check(const char* what);

private:
    JNIEnv* env_;
};

} // namespace flowing::jni
