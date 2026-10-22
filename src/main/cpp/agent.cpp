// flowing.dll — bootstrap agent for the Flowing client.
//
// Four entry flows (picked automatically):
//   manual map + "|borrow" (injector default): no JNI attach at all — the
//     bootstrap thread inline-hooks JVM_NanoTime/JVM_CurrentTimeMillis in
//     jvm.dll and the first genuine Java thread that calls one runs the
//     client bootstrap (already attached, watchdog-safe). Works on hardened
//     clients that kill foreign threads attaching to the JVM.
//   manual map (injector "manual"): DllMain gets the dll path via `reserved`,
//     bootstrap thread briefly attaches over JNI, loads the JDK's
//     instrument.dll -> Agent_OnAttach, which starts the Java agent.
//   LoadLibrary (injector "loadlib"): DllMain's `reserved` is NULL — the
//     bootstrap thread never touches JNI and instead spawns the official
//     HotSpot attach (java -cp AttachAgent.jar AttachAgent <ownPid>
//     flowing-agent.jar).
//   native agent (injector "enqueue" / -agentpath): Agent_OnAttach runs on
//     the JVM's own attach listener thread and bootstraps directly.
//
// Bytecode patches are applied by the java agent itself via Instrumentation.
//
// All diagnostics are written to flowing-agent.log in the game process'
// working directory, without writing to the game's stdout/stderr.
#include <jni.h>
#include <jvmti.h>
#include <windows.h>

#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <exception>
#include <string>

namespace {
constexpr const char* kLogTag = "[flowing-agent] ";
constexpr const char* kLogFile = "flowing-agent.log";
SRWLOCK g_logLock = SRWLOCK_INIT;
bool g_logStarted = false;

// Full path of this dll, passed by the injector through DllMain's reserved
// argument (manual mapping has no module record, so GetModuleHandleEx fails).
char g_agentDllPath[MAX_PATH] = "";

// Bootstrap variant, parsed from a "|mode" suffix on the dll path.
bool g_borrowMode = false;

JavaVM* g_vm = nullptr;
// A failed attempt returns to idle, allowing a later explicit attach to retry.
LONG g_initializeState = 0; // 0 = idle, 1 = initializing, 2 = initialized

void log(const char* fmt, ...) {
    char buffer[1024];
    va_list args;
    va_start(args, fmt);
    std::vsnprintf(buffer, sizeof(buffer), fmt, args);
    va_end(args);

    AcquireSRWLockExclusive(&g_logLock);
    // A fresh DLL session replaces old diagnostics; subsequent lines append normally.
    if (FILE* file = std::fopen(kLogFile, g_logStarted ? "a" : "w")) {
        g_logStarted = true;
        std::fprintf(file, "%s%s\n", kLogTag, buffer);
        std::fclose(file);
    }
    ReleaseSRWLockExclusive(&g_logLock);
}

// Absolute path of flowing-agent.jar sitting next to this dll.
std::string agentJarPath() {
    std::string fullPath;
    if (g_agentDllPath[0] != '\0') {
        fullPath = g_agentDllPath;
    } else {
        HMODULE self = nullptr;
        GetModuleHandleExA(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS | GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT,
                           reinterpret_cast<LPCSTR>(&agentJarPath), &self);
        char path[MAX_PATH];
        DWORD length = GetModuleFileNameA(self, path, MAX_PATH);
        fullPath.assign(path, length);
    }
    size_t slash = fullPath.find_last_of("\\/");
    return fullPath.substr(0, slash + 1) + "flowing-agent.jar";
}

// Check readiness without making agentmain throw into the game's stdout/stderr.
bool javaAgentReady(JavaVM* vm) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_10) != JNI_OK || env == nullptr) {
        log("cannot read Java agent readiness: no current JNIEnv");
        return false;
    }
    if (env->ExceptionCheck()) {
        // An unexpected exception left by the agent must not escape onto a borrowed game thread.
        env->ExceptionClear();
        log("Java agent left a pending exception; initialization failed");
        return false;
    }
    if (env->PushLocalFrame(8) != JNI_OK) {
        env->ExceptionClear();
        log("cannot allocate local references for Java agent readiness");
        return false;
    }
    bool ready = [&]() {
        jclass system = env->FindClass("java/lang/System");
        if (system == nullptr) return false;
        jmethodID getProperty = env->GetStaticMethodID(system, "getProperty", "(Ljava/lang/String;)Ljava/lang/String;");
        if (getProperty == nullptr) return false;
        jstring key = env->NewStringUTF("flowing.agent.loaded");
        if (key == nullptr) return false;
        auto value = static_cast<jstring>(env->CallStaticObjectMethod(system, getProperty, key));
        if (env->ExceptionCheck() || value == nullptr) return false;
        const char* text = env->GetStringUTFChars(value, nullptr);
        if (text == nullptr) return false;
        bool loaded = std::strcmp(text, "true") == 0;
        env->ReleaseStringUTFChars(value, text);
        return loaded;
    }();
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->PopLocalFrame(nullptr);
    if (!ready) log("Java agent did not become ready; see the Flowing client log for the failure");
    return ready;
}

// Loads the JDK's instrument.dll (next to java.dll) and calls its exported
// Agent_OnAttach, which makes the JVM load flowing-agent.jar as a real java
// agent (java.lang.instrument) — the same mechanism as -javaagent.
int loadJavaAgent(JavaVM* vm, const std::string& jarPath) {
    DWORD attributes = GetFileAttributesA(jarPath.c_str());
    if (attributes == INVALID_FILE_ATTRIBUTES || (attributes & FILE_ATTRIBUTE_DIRECTORY) != 0) {
        log("flowing-agent.jar not found (%s)", jarPath.c_str());
        return -1;
    }
    HMODULE javaDll = GetModuleHandleA("java.dll");
    if (javaDll == nullptr) {
        log("java.dll not loaded in this process");
        return -1;
    }
    char path[MAX_PATH];
    DWORD n = GetModuleFileNameA(javaDll, path, MAX_PATH);
    if (n == 0 || n >= MAX_PATH) {
        log("GetModuleFileNameA(java.dll) failed: %lu", GetLastError());
        return -1;
    }
    char* slash = strrchr(path, '\\');
    if (slash == nullptr) {
        slash = strrchr(path, '/');
    }
    if (slash == nullptr) {
        log("unexpected java.dll path: %s", path);
        return -1;
    }
    slash[1] = '\0';
    std::string instrumentPath = std::string(path) + "instrument.dll";

    HMODULE inst = LoadLibraryA(instrumentPath.c_str());
    if (inst == nullptr) {
        log("LoadLibrary(%s) failed: %lu", instrumentPath.c_str(), GetLastError());
        return -1;
    }
    using Agent_OnAttach_t = jint (JNICALL*)(JavaVM*, char*, void*);
    auto agentOnAttach = reinterpret_cast<Agent_OnAttach_t>(GetProcAddress(inst, "Agent_OnAttach"));
    if (agentOnAttach == nullptr) {
        log("Agent_OnAttach not exported by instrument.dll");
        return -1;
    }
    log("step: instrument Agent_OnAttach(%s)", jarPath.c_str());
    jint rc = agentOnAttach(vm, const_cast<char*>(jarPath.c_str()), nullptr);
    log("step: instrument Agent_OnAttach returned %d", static_cast<int>(rc));
    return rc == JNI_OK && !javaAgentReady(vm) ? JNI_ERR : rc;
}

// PatchAgent owns client class loading and waits for the game-thread bootstrap.
// The native entry only loads that agent; it must not start a second client loader.
bool initialize() {
    LONG previous = InterlockedCompareExchange(&g_initializeState, 1, 0);
    if (previous == 2) {
        log("Flowing is already initialized");
        return true;
    }
    if (previous == 1) {
        log("Flowing initialization is already in progress");
        return false;
    }
    bool initialized = false;
    try {
        log("step: initializing");
        if (g_vm == nullptr) {
            log("error: no JavaVM available for initialization");
        } else {
            int result = loadJavaAgent(g_vm, agentJarPath());
            initialized = result == JNI_OK;
            if (initialized) {
                log("Flowing initialized successfully");
            } else {
                log("error: Java agent initialization failed (%d)", result);
            }
        }
    } catch (const std::exception& e) {
        log("error: %s", e.what());
    } catch (...) {
        // A C++ exception escaping across a JNI call boundary kills the JVM.
        log("error: unknown native exception");
    }
    InterlockedExchange(&g_initializeState, initialized ? 2 : 0);
    return initialized;
}

// Finds the JavaVM of the process this dll was injected into, via jvm.dll.
JavaVM* findJavaVm() {
    HMODULE jvm = GetModuleHandleA("jvm.dll");
    if (jvm == nullptr) {
        return nullptr;
    }
    auto getCreatedVms = reinterpret_cast<jint(JNICALL*)(JavaVM**, jsize, jsize*)>(
            GetProcAddress(jvm, "JNI_GetCreatedJavaVMs"));
    if (getCreatedVms == nullptr) {
        return nullptr;
    }
    JavaVM* vm = nullptr;
    jsize count = 0;
    if (getCreatedVms(&vm, 1, &count) != JNI_OK || count == 0) {
        return nullptr;
    }
    return vm;
}

// NetEase-safe bootstrap used when the dll was loaded with LoadLibrary
// (injector's loadlib mode): this foreign thread must NOT call
// AttachCurrentThread — the NetEase watchdog kills the process the moment a
// foreign thread attaches to the JVM. Instead we spawn the JDK's own attach
// helper (java -cp AttachAgent.jar AttachAgent <ownPid> flowing-agent.jar),
// so the agent is loaded by the JVM's own Attach Listener thread.
std::string javaExePath() {
    HMODULE javaDll = GetModuleHandleA("java.dll");
    if (javaDll == nullptr) {
        return "";
    }
    char path[MAX_PATH];
    DWORD n = GetModuleFileNameA(javaDll, path, MAX_PATH);
    if (n == 0 || n >= MAX_PATH) {
        return "";
    }
    char* slash = strrchr(path, '\\');
    if (slash == nullptr) {
        slash = strrchr(path, '/');
    }
    if (slash == nullptr) {
        return "";
    }
    slash[1] = '\0';
    return std::string(path) + "java.exe";
}

int spawnOfficialAttach() {
    std::string jarPath = agentJarPath();
    std::string attachJar = jarPath.substr(0, jarPath.find_last_of("\\/") + 1) + "AttachAgent.jar";
    std::string java = javaExePath();
    if (java.empty() || GetFileAttributesA(java.c_str()) == INVALID_FILE_ATTRIBUTES) {
        log("java.exe not found next to java.dll");
        return 1;
    }
    if (GetFileAttributesA(attachJar.c_str()) == INVALID_FILE_ATTRIBUTES) {
        log("AttachAgent.jar not found next to the dll (%s)", attachJar.c_str());
        return 1;
    }
    std::string cmd = "\"" + java + "\" -cp \"" + attachJar + "\" AttachAgent " +
                      std::to_string(GetCurrentProcessId()) + " \"" + jarPath + "\"";
    log("step: spawning official attach: %s", cmd.c_str());

    STARTUPINFOA si{};
    si.cb = sizeof(si);
    PROCESS_INFORMATION pi{};
    if (!CreateProcessA(nullptr, cmd.data(), nullptr, nullptr, FALSE, CREATE_NO_WINDOW,
                        nullptr, nullptr, &si, &pi)) {
        log("CreateProcess failed: %lu", GetLastError());
        return 1;
    }
    DWORD wait = WaitForSingleObject(pi.hProcess, 45000);
    if (wait != WAIT_OBJECT_0) {
        log("error: official attach helper %s; agent may still complete", wait == WAIT_TIMEOUT ? "timed out" : "wait failed");
        CloseHandle(pi.hProcess);
        CloseHandle(pi.hThread);
        return 1;
    }
    DWORD exitCode = 1;
    bool gotExit = GetExitCodeProcess(pi.hProcess, &exitCode) != FALSE;
    CloseHandle(pi.hProcess);
    CloseHandle(pi.hThread);
    log("step: official attach helper exited with %lu", exitCode);
    return gotExit && exitCode == 0 ? 0 : 1;
}

// ---- borrow-a-Java-thread bootstrap -----------------------------------
//
// Inline-hooks two JVM time functions inside jvm.dll. The first genuine Java
// thread that calls one runs the whole client bootstrap on the spot: that
// thread is already attached to the JVM (and even hands us its JNIEnv*), so
// no foreign thread ever calls AttachCurrentThread — the exact condition the
// NetEase watchdog kills on. Used when the attach listener is unavailable.

struct InlineHook {
    uintptr_t target = 0;
    uintptr_t handler = 0;
    unsigned char original[12] = {};
    unsigned char jump[12] = {};
    DWORD protection = 0;
};

using NanoTime_t = jlong(JNICALL*)(JNIEnv*, jclass);
using TimeMillis_t = jlong(JNICALL*)(JNIEnv*, jclass);

InlineHook g_nanoHook;
InlineHook g_millisHook;
NanoTime_t g_origNanoTime = nullptr;
TimeMillis_t g_origTimeMillis = nullptr;
LONG g_borrowState = -1; // -1 = inactive/failed, 0 = armed, 1 = restoring, 2 = original entries safe
double g_performanceFrequency = 0;

// Kernel enumeration avoids snapshot/heap allocation while a suspended thread
// may own the process heap lock. If the API/access is unavailable, fail closed.
using NtGetNextThread_t = LONG(NTAPI*)(HANDLE, HANDLE, ACCESS_MASK, ULONG, ULONG, PHANDLE);
NtGetNextThread_t g_getNextThread = nullptr;
struct FrozenThreads {
    static constexpr size_t capacity = 4096;
    HANDLE handles[capacity] = {};
    bool suspended[capacity] = {};
    size_t count = 0;
};

bool resumeThreads(FrozenThreads& threads) {
    bool resumed = true;
    for (size_t i = 0; i < threads.count; ++i) {
        if (threads.suspended[i]) {
            bool restored = false;
            for (int attempt = 0; attempt < 3; ++attempt) {
                if (ResumeThread(threads.handles[i]) != static_cast<DWORD>(-1)
                        || WaitForSingleObject(threads.handles[i], 0) == WAIT_OBJECT_0) {
                    restored = true;
                    break;
                }
            }
            resumed &= restored;
        }
        CloseHandle(threads.handles[i]);
    }
    threads.count = 0;
    return resumed;
}

bool suspendOtherThreads(FrozenThreads& threads) {
    constexpr LONG kNoMoreEntries = static_cast<LONG>(0x8000001AUL);
    HANDLE previous = nullptr;
    DWORD self = GetCurrentThreadId();
    for (;;) {
        HANDLE next = nullptr;
        // Enumerate with no requested rights so inaccessible threads cannot be
        // silently skipped by the native enumeration. Acquire full rights
        // separately; any failure aborts before either entry is written.
        LONG status = g_getNextThread(GetCurrentProcess(), previous, 0, 0, 0, &next);
        if (previous != nullptr) CloseHandle(previous);
        if (status == kNoMoreEntries) return true;
        if (status < 0 || threads.count == FrozenThreads::capacity) {
            if (next != nullptr) CloseHandle(next);
            return false;
        }
        HANDLE accessible = nullptr;
        if (!DuplicateHandle(GetCurrentProcess(), next, GetCurrentProcess(), &accessible,
                THREAD_SUSPEND_RESUME | THREAD_GET_CONTEXT | THREAD_SET_CONTEXT
                | THREAD_QUERY_LIMITED_INFORMATION | SYNCHRONIZE, FALSE, 0)) {
            CloseHandle(next);
            return false;
        }
        size_t index = threads.count++;
        threads.handles[index] = accessible;
        previous = next;
        DWORD id = GetThreadId(accessible);
        if (id == 0) {
            CloseHandle(previous);
            return false;
        }
        if (id == self) continue;
        if (SuspendThread(accessible) == static_cast<DWORD>(-1)) {
            if (WaitForSingleObject(accessible, 0) == WAIT_OBJECT_0) continue;
            CloseHandle(previous);
            return false;
        }
        threads.suspended[index] = true;
        // GetThreadContext also waits for the asynchronous suspend to settle.
        CONTEXT context{};
        context.ContextFlags = CONTEXT_CONTROL;
        if (!GetThreadContext(accessible, &context)
                && WaitForSingleObject(accessible, 0) != WAIT_OBJECT_0) {
            CloseHandle(previous);
            return false;
        }
    }
}

bool prepareHook(uintptr_t target, const void* handler, InlineHook& hook) {
    MEMORY_BASIC_INFORMATION memory{};
    if (VirtualQuery(reinterpret_cast<LPCVOID>(target), &memory, sizeof(memory)) == 0
            || memory.State != MEM_COMMIT || (memory.Protect & (PAGE_GUARD | PAGE_NOACCESS)) != 0
            || target + sizeof(hook.original) > reinterpret_cast<uintptr_t>(memory.BaseAddress) + memory.RegionSize) {
        return false;
    }
    hook.target = target;
    hook.handler = reinterpret_cast<uintptr_t>(handler);
    hook.protection = memory.Protect;
    // 12-byte absolute jump: mov rax, <handler>; jmp rax.
    unsigned char jump[12] = {0x48, 0xB8, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xE0};
    std::memcpy(jump + 2, &hook.handler, sizeof(hook.handler));
    std::memcpy(hook.jump, jump, sizeof(jump));
    return true;
}

bool checkInstructionPointers(FrozenThreads& threads, bool restoring) {
    const InlineHook* hooks[] = {&g_nanoHook, &g_millisHook};
    for (size_t i = 0; i < threads.count; ++i) {
        if (!threads.suspended[i]) continue;
        CONTEXT context{};
        context.ContextFlags = CONTEXT_CONTROL;
        if (!GetThreadContext(threads.handles[i], &context)) {
            if (WaitForSingleObject(threads.handles[i], 0) == WAIT_OBJECT_0) continue;
            return false;
        }
        for (const InlineHook* hook : hooks) {
            if (context.Rip <= hook->target || context.Rip >= hook->target + 12) continue;
            // A suspended thread between the jump's two instructions must finish
            // in our handler, rather than resume at offset 10 of restored code.
            if (!restoring || context.Rip != hook->target + 10) return false;
            context.Rip = hook->handler;
            if (!SetThreadContext(threads.handles[i], &context)) return false;
        }
    }
    return true;
}

void copyEntry(const InlineHook& hook, const unsigned char* bytes) {
    // No CRT, logging, allocation, JNI or loader calls while other threads stop.
    auto* destination = reinterpret_cast<volatile unsigned char*>(hook.target);
    for (size_t i = 0; i < 12; ++i) destination[i] = bytes[i];
}

bool restoreProtection(const InlineHook& hook) {
    DWORD ignored = 0;
    for (int attempt = 0; attempt < 3; ++attempt) {
        if (VirtualProtect(reinterpret_cast<LPVOID>(hook.target), 12, hook.protection, &ignored)) return true;
    }
    return false;
}

bool changeHookEntries(bool restoring) {
    DWORD ignored = 0;
    if (!VirtualProtect(reinterpret_cast<LPVOID>(g_nanoHook.target), 12, PAGE_EXECUTE_READWRITE, &ignored)) return false;
    if (!VirtualProtect(reinterpret_cast<LPVOID>(g_millisHook.target), 12, PAGE_EXECUTE_READWRITE, &ignored)) {
        restoreProtection(g_nanoHook);
        return false;
    }
    if (!restoring) {
        // Original bytes are captured only after all threads have stopped.
        auto* nano = reinterpret_cast<const volatile unsigned char*>(g_nanoHook.target);
        auto* millis = reinterpret_cast<const volatile unsigned char*>(g_millisHook.target);
        for (size_t i = 0; i < 12; ++i) {
            g_nanoHook.original[i] = nano[i];
            g_millisHook.original[i] = millis[i];
        }
    }
    copyEntry(g_nanoHook, restoring ? g_nanoHook.original : g_nanoHook.jump);
    copyEntry(g_millisHook, restoring ? g_millisHook.original : g_millisHook.jump);
    bool nanoFlushed = FlushInstructionCache(GetCurrentProcess(), reinterpret_cast<LPCVOID>(g_nanoHook.target), 12) != FALSE;
    bool millisFlushed = FlushInstructionCache(GetCurrentProcess(), reinterpret_cast<LPCVOID>(g_millisHook.target), 12) != FALSE;
    bool flushed = nanoFlushed && millisFlushed;
    if (!flushed) {
        // Roll back both entries before releasing any suspended caller.
        copyEntry(g_nanoHook, restoring ? g_nanoHook.jump : g_nanoHook.original);
        copyEntry(g_millisHook, restoring ? g_millisHook.jump : g_millisHook.original);
        FlushInstructionCache(GetCurrentProcess(), reinterpret_cast<LPCVOID>(g_nanoHook.target), 12);
        FlushInstructionCache(GetCurrentProcess(), reinterpret_cast<LPCVOID>(g_millisHook.target), 12);
    }
    // Use each region's initial protection, including when both exports share a page.
    bool nanoProtected = restoreProtection(g_nanoHook);
    bool millisProtected = restoreProtection(g_millisHook);
    return flushed && nanoProtected && millisProtected;
}

void borrowedEntry(JNIEnv* env, const char* via) {
    if (env == nullptr || InterlockedCompareExchange(&g_borrowState, 1, 0) != 0) return;
    FrozenThreads threads;
    bool frozen = suspendOtherThreads(threads);
    bool restored = frozen && checkInstructionPointers(threads, true) && changeHookEntries(true);
    InterlockedExchange(&g_borrowState, restored ? 2 : -1);
    bool resumed = resumeThreads(threads);
    // Every suspended thread is resumed before any JVM/CRT/loader initialization.
    if (!resumed) return;
    if (!restored) {
        log("error: borrow entry restoration failed; bootstrap cancelled safely");
        return;
    }
    log("step: borrowed Java thread %lu via %s", GetCurrentThreadId(), via);
    bool initialized = initialize();
    log("step: borrowed bootstrap %s", initialized ? "finished" : "failed");
}

jlong JNICALL nanoTimeHook(JNIEnv* env, jclass cls) {
    borrowedEntry(env, "JVM_NanoTime");
    if (InterlockedCompareExchange(&g_borrowState, 2, 2) == 2) return g_origNanoTime(env, cls);
    // Match Windows HotSpot's platform clock if restoration cannot safely finish.
    // Never recurse into an entry which may still contain our jump, or spin
    // while the winning Java thread is trying to suspend this caller.
    LARGE_INTEGER counter{};
    QueryPerformanceCounter(&counter);
    return static_cast<jlong>((static_cast<double>(counter.QuadPart) / g_performanceFrequency) * 1000000000.0);
}

jlong JNICALL timeMillisHook(JNIEnv* env, jclass cls) {
    borrowedEntry(env, "JVM_CurrentTimeMillis");
    if (InterlockedCompareExchange(&g_borrowState, 2, 2) == 2) return g_origTimeMillis(env, cls);
    FILETIME time{};
    GetSystemTimeAsFileTime(&time);
    ULARGE_INTEGER ticks{};
    ticks.LowPart = time.dwLowDateTime;
    ticks.HighPart = time.dwHighDateTime;
    return static_cast<jlong>((ticks.QuadPart - 116444736000000000ULL) / 10000ULL);
}

DWORD WINAPI bootstrapBorrow(LPVOID) {
    JavaVM* vm = findJavaVm();
    if (vm == nullptr) {
        log("no JavaVM found in this process (not a Java process?)");
        return 1;
    }
    g_vm = vm;
    HMODULE jvm = GetModuleHandleA("jvm.dll");
    g_origNanoTime = reinterpret_cast<NanoTime_t>(GetProcAddress(jvm, "JVM_NanoTime"));
    g_origTimeMillis = reinterpret_cast<TimeMillis_t>(GetProcAddress(jvm, "JVM_CurrentTimeMillis"));
    if (g_origNanoTime == nullptr || g_origTimeMillis == nullptr) {
        log("time functions not exported by jvm.dll");
        return 1;
    }
    g_getNextThread = reinterpret_cast<NtGetNextThread_t>(GetProcAddress(GetModuleHandleA("ntdll.dll"), "NtGetNextThread"));
    LARGE_INTEGER frequency{};
    if (g_getNextThread == nullptr || !QueryPerformanceFrequency(&frequency) || frequency.QuadPart <= 0
            || !prepareHook(reinterpret_cast<uintptr_t>(g_origNanoTime), &nanoTimeHook, g_nanoHook)
            || !prepareHook(reinterpret_cast<uintptr_t>(g_origTimeMillis), &timeMillisHook, g_millisHook)
            || (g_nanoHook.target < g_millisHook.target + 12 && g_millisHook.target < g_nanoHook.target + 12)) {
        log("error: cannot prepare safe borrow hooks");
        return 1;
    }
    g_performanceFrequency = static_cast<double>(frequency.QuadPart);
    bool armed = false;
    // Busy original instruction windows can be retried with every caller resumed.
    for (int attempt = 0; attempt < 8; ++attempt) {
        FrozenThreads threads;
        bool frozen = suspendOtherThreads(threads);
        if (frozen && checkInstructionPointers(threads, false)) {
            armed = changeHookEntries(false);
            InterlockedExchange(&g_borrowState, armed ? 0 : -1);
            bool resumed = resumeThreads(threads);
            if (!resumed) return 1;
            if (!armed) {
                log("error: borrow hook installation failed; bootstrap cancelled");
                return 1;
            }
            break;
        }
        if (!resumeThreads(threads)) return 1;
        if (!frozen) {
            log("error: cannot suspend all callers safely; borrow cancelled");
            return 1;
        }
        SwitchToThread();
    }
    if (!armed) {
        log("error: JVM time functions stayed busy; borrow cancelled without patching");
        return 1;
    }
    log("step: hooks armed, waiting for a Java thread");
    return 0;
}

DWORD WINAPI bootstrap(LPVOID) {
    if (g_borrowMode) {
        return bootstrapBorrow(nullptr);
    }
    if (g_agentDllPath[0] == '\0') {
        // LoadLibrary mode: never touch JNI, hand over to the official attach.
        // When the JVM itself loaded us as a native agent (enqueue mode),
        // Agent_OnAttach runs on the attach listener instead — give it a
        // moment and stand down if it arrived.
        Sleep(1500);
        if (g_vm != nullptr) {
            log("Agent_OnAttach took over, bootstrap thread exits");
            return 0;
        }
        log("injected via LoadLibrary, using no-JNI bootstrap");
        return spawnOfficialAttach();
    }
    log("injected via manual map");
    JavaVM* vm = findJavaVm();
    if (vm == nullptr) {
        log("no JavaVM found in this process (not a Java process?)");
        return 1;
    }
    g_vm = vm;
    log("step: JavaVM found %p", reinterpret_cast<void*>(vm));

    // Run the whole bootstrap on this (briefly attached) thread.
    JNIEnv* env = nullptr;
    if (vm->AttachCurrentThread(reinterpret_cast<void**>(&env), nullptr) != JNI_OK) {
        log("attach failed");
        return 1;
    }
    log("step: thread attached");
    bool initialized = initialize();
    vm->DetachCurrentThread();
    log("step: detached, initialization %s", initialized ? "completed" : "failed");
    return initialized ? 0 : 1;
}
} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* reserved) {
    log("JNI_OnLoad");
    return JNI_VERSION_10;
}

BOOL APIENTRY DllMain(HMODULE module, DWORD reason, LPVOID reserved) {
    if (reason == DLL_PROCESS_ATTACH) {
        // When manual-mapped, the injector passes "dllpath[|mode]" via `reserved`.
        if (reserved != nullptr) {
            strncpy(g_agentDllPath, static_cast<const char*>(reserved), MAX_PATH - 1);
            char* separator = std::strchr(g_agentDllPath, '|');
            if (separator != nullptr) {
                *separator = '\0';
                g_borrowMode = _stricmp(separator + 1, "borrow") == 0;
            }
        }
        DisableThreadLibraryCalls(module);
        // Do the real work on a separate thread: almost everything is
        // off-limits inside DllMain (loader lock).
        HANDLE thread = CreateThread(nullptr, 0, bootstrap, nullptr, 0, nullptr);
        if (thread == nullptr) return FALSE;
        CloseHandle(thread);
    }
    return TRUE;
}

// Called by the JVM when the library is attached to a live process.
extern "C" JNIEXPORT jint JNICALL Agent_OnAttach(JavaVM* vm, char* options, void* reserved) {
    log("Agent_OnAttach(options=%s)", options != nullptr ? options : "");
    g_vm = vm;
    // The attach listener thread is JVM-owned and already attached: bootstrap directly.
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_10) != JNI_OK || env == nullptr) {
        log("Agent_OnAttach: no JNIEnv");
        return JNI_ERR;
    }
    return initialize() ? JNI_OK : JNI_ERR;
}

extern "C" JNIEXPORT void JNICALL Agent_OnUnload(JavaVM* vm) {
    log("Agent_OnUnload");
}
