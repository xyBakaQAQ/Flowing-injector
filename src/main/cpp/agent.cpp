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
#include <tlhelp32.h>

#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <exception>
#include <string>
#include <vector>

namespace {
constexpr const char* kLogTag = "[flowing-agent] ";
constexpr const char* kLogFile = "flowing-agent.log";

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

    if (FILE* file = std::fopen(kLogFile, "a")) {
        std::fprintf(file, "%s%s\n", kLogTag, buffer);
        std::fclose(file);
    }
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
    return rc;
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
    WaitForSingleObject(pi.hProcess, INFINITE);
    DWORD exitCode = 1;
    GetExitCodeProcess(pi.hProcess, &exitCode);
    CloseHandle(pi.hProcess);
    CloseHandle(pi.hThread);
    log("step: official attach helper exited with %lu", exitCode);
    return exitCode == 0 ? 0 : 1;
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
    unsigned char original[12] = {};
};

using NanoTime_t = jlong(JNICALL*)(JNIEnv*, jclass);
using TimeMillis_t = jlong(JNICALL*)(JNIEnv*, jclass);

InlineHook g_nanoHook;
InlineHook g_millisHook;
NanoTime_t g_origNanoTime = nullptr;
TimeMillis_t g_origTimeMillis = nullptr;
LONG g_borrowState = 0; // 0 = armed, 1 = winner is unhooking, 2 = unhooked (originals callable)

void patch12(const InlineHook& hook, const unsigned char* bytes) {
    DWORD oldProtect;
    VirtualProtect(reinterpret_cast<LPVOID>(hook.target), 12, PAGE_EXECUTE_READWRITE, &oldProtect);
    std::memcpy(reinterpret_cast<void*>(hook.target), bytes, 12);
    VirtualProtect(reinterpret_cast<LPVOID>(hook.target), 12, oldProtect, &oldProtect);
}

// 12-byte absolute jump: mov rax, <handler>; jmp rax
void installHook(uintptr_t target, const void* handler, InlineHook& out) {
    out.target = target;
    std::memcpy(out.original, reinterpret_cast<const void*>(target), 12);
    unsigned char patch[12] = {0x48, 0xB8, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xE0};
    *reinterpret_cast<uintptr_t*>(patch + 2) = reinterpret_cast<uintptr_t>(handler);
    patch12(out, patch);
}

void removeHook(const InlineHook& hook) {
    patch12(hook, hook.original);
}

void borrowedEntry(JNIEnv* env, const char* via) {
    if (InterlockedCompareExchange(&g_borrowState, 1, 0) == 0) {
        removeHook(g_nanoHook);
        removeHook(g_millisHook);
        // Other threads may already sit inside a hook stub; only let them call
        // the original after the bytes are restored, or they'd recurse.
        InterlockedExchange(&g_borrowState, 2);
        log("step: borrowed Java thread %lu via %s", GetCurrentThreadId(), via);
        bool initialized = initialize();
        log("step: borrowed bootstrap %s", initialized ? "finished" : "failed");
        return;
    }
    while (g_borrowState == 1) {
        SwitchToThread();
    }
}

jlong JNICALL nanoTimeHook(JNIEnv* env, jclass cls) {
    borrowedEntry(env, "JVM_NanoTime");
    return g_origNanoTime(env, cls);
}

jlong JNICALL timeMillisHook(JNIEnv* env, jclass cls) {
    borrowedEntry(env, "JVM_CurrentTimeMillis");
    return g_origTimeMillis(env, cls);
}

// Patching jvm.dll's .text while Java threads hammer these functions is a
// race; suspending every other thread for the few microseconds it takes
// makes it safe.
std::vector<HANDLE> suspendOtherThreads() {
    std::vector<HANDLE> handles;
    HANDLE snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPTHREAD, 0);
    if (snapshot == INVALID_HANDLE_VALUE) {
        return handles;
    }
    THREADENTRY32 entry{};
    entry.dwSize = sizeof(entry);
    DWORD self = GetCurrentThreadId();
    DWORD pid = GetCurrentProcessId();
    if (Thread32First(snapshot, &entry)) {
        do {
            if (entry.th32OwnerProcessID != pid || entry.th32ThreadID == self) {
                continue;
            }
            HANDLE thread = OpenThread(THREAD_SUSPEND_RESUME, FALSE, entry.th32ThreadID);
            if (thread == nullptr) {
                continue;
            }
            if (SuspendThread(thread) != static_cast<DWORD>(-1)) {
                handles.push_back(thread);
            } else {
                CloseHandle(thread);
            }
        } while (Thread32Next(snapshot, &entry));
    }
    CloseHandle(snapshot);
    return handles;
}

void resumeThreads(std::vector<HANDLE>& handles) {
    for (HANDLE thread : handles) {
        ResumeThread(thread);
        CloseHandle(thread);
    }
    handles.clear();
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
    std::vector<HANDLE> suspended = suspendOtherThreads();
    installHook(reinterpret_cast<uintptr_t>(g_origNanoTime), &nanoTimeHook, g_nanoHook);
    installHook(reinterpret_cast<uintptr_t>(g_origTimeMillis), &timeMillisHook, g_millisHook);
    resumeThreads(suspended);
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
        if (thread != nullptr) {
            CloseHandle(thread);
        }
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
