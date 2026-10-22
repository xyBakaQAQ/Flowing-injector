// flowing-injector.exe: gets the Flowing agent into a running game process.
//
// Modes:
//   flowing-injector.exe                              auto-selects one game; multiple
//                                                     games use Up/Down + Enter
//   flowing-injector.exe attach [pid|name]            official JVM attach, nothing is
//                                                     injected into the game (NetEase-safe)
//   flowing-injector.exe <pid|process-name> <dll> [borrow|manual|loadlib|enqueue]
//     borrow  (default): manual-map + hook jvm.dll time functions; the first
//              Java thread that calls one runs the bootstrap (no foreign-thread
//              JNI attach — works on hardened clients like NetEase)
//     manual:  manual-map flowing.dll, it bootstraps over JNI
//     loadlib: LoadLibrary flowing.dll, it spawns the official attach itself (no JNI)
//     enqueue: JVM_EnqueueOperation shellcode, flowing.dll loads as a native agent
#include <windows.h>
#include <tlhelp32.h>

#include <cerrno>
#include <algorithm>
#include <cwchar>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <initializer_list>
#include <iterator>
#include <iostream>
#include <stdexcept>
#include <string>
#include <utility>
#include <vector>

#pragma comment(lib, "user32.lib")

namespace {

bool isDigits(const char* s) {
    if (*s == '\0') {
        return false;
    }
    for (; *s != '\0'; ++s) {
        if (*s < '0' || *s > '9') {
            return false;
        }
    }
    return true;
}

// Executable names are not reliable: launchers and renamed game runtimes can both host a JVM.
bool hasJvm(DWORD pid) {
    HANDLE snapshot = INVALID_HANDLE_VALUE;
    for (int attempt = 0; attempt < 3; ++attempt) {
        snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPMODULE | TH32CS_SNAPMODULE32, pid);
        if (snapshot != INVALID_HANDLE_VALUE || GetLastError() != ERROR_BAD_LENGTH) break;
    }
    if (snapshot == INVALID_HANDLE_VALUE) return false;
    MODULEENTRY32W entry{};
    entry.dwSize = sizeof(entry);
    bool found = false;
    if (Module32FirstW(snapshot, &entry)) {
        do {
            if (_wcsicmp(entry.szModule, L"jvm.dll") == 0) {
                found = true;
                break;
            }
        } while (Module32NextW(snapshot, &entry));
    }
    CloseHandle(snapshot);
    return found;
}

// Prefer the game window over launcher/helper windows owned by the same process.
std::wstring windowTitleForPid(DWORD pid, bool& gameWindow) {
    struct Context {
        DWORD pid;
        std::wstring title;
        bool game = false;
    } context{pid, L""};
    EnumWindows([](HWND hwnd, LPARAM lParam) -> BOOL {
        auto* ctx = reinterpret_cast<Context*>(lParam);
        DWORD windowPid = 0;
        GetWindowThreadProcessId(hwnd, &windowPid);
        if (windowPid == ctx->pid && IsWindowVisible(hwnd)) {
            wchar_t title[512]{};
            wchar_t windowClass[64]{};
            GetWindowTextW(hwnd, title, static_cast<int>(std::size(title)));
            GetClassNameW(hwnd, windowClass, static_cast<int>(std::size(windowClass)));
            bool game = std::wcscmp(windowClass, L"GLFW30") == 0
                    || std::wcscmp(windowClass, L"LWJGL") == 0;
            if (game || ctx->title.empty()) ctx->title = title;
            if (game) { ctx->game = true; return FALSE; }
        }
        return TRUE;
    }, reinterpret_cast<LPARAM>(&context));
    gameWindow = context.game;
    return context.title;
}

struct JvmProcess {
    DWORD pid;
    std::wstring executable;
    std::wstring title;
    bool gameWindow;
};

std::vector<JvmProcess> listJvmProcesses(const char* processName) {
    std::vector<JvmProcess> result;
    std::wstring filter;
    if (processName != nullptr) {
        int length = MultiByteToWideChar(CP_ACP, 0, processName, -1, nullptr, 0);
        if (length <= 0) return result;
        filter.resize(length);
        MultiByteToWideChar(CP_ACP, 0, processName, -1, filter.data(), length);
        filter.pop_back();
    }
    HANDLE snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
    if (snapshot == INVALID_HANDLE_VALUE) {
        return result;
    }
    PROCESSENTRY32W entry{};
    entry.dwSize = sizeof(entry);
    if (Process32FirstW(snapshot, &entry)) {
        do {
            if ((filter.empty() || _wcsicmp(entry.szExeFile, filter.c_str()) == 0)
                    && entry.th32ProcessID != GetCurrentProcessId() && hasJvm(entry.th32ProcessID)) {
                bool gameWindow = false;
                std::wstring title = windowTitleForPid(entry.th32ProcessID, gameWindow);
                result.push_back({entry.th32ProcessID, entry.szExeFile, std::move(title), gameWindow});
            }
        } while (Process32NextW(snapshot, &entry));
    }
    CloseHandle(snapshot);
    return result;
}

// Finds a file next to the current directory or next to this exe.
std::string findSibling(const char* name) {
    char path[MAX_PATH];
    if (GetFullPathNameA(name, MAX_PATH, path, nullptr) != 0 &&
        GetFileAttributesA(path) != INVALID_FILE_ATTRIBUTES) {
        return path;
    }
    char exePath[MAX_PATH];
    DWORD length = GetModuleFileNameA(nullptr, exePath, MAX_PATH);
    std::string dir(exePath, length);
    size_t slash = dir.find_last_of("\\/");
    std::string candidate = dir.substr(0, slash + 1) + name;
    if (GetFileAttributesA(candidate.c_str()) != INVALID_FILE_ATTRIBUTES) {
        return candidate;
    }
    return "";
}

// Finds flowing.dll next to the current directory or next to this exe.
std::string findDll() {
    return findSibling("flowing.dll");
}

// Path of the java.exe belonging to the target process' JDK, so the attach
// helper runs on the exact same runtime as the game. Falls back to PATH.
std::string javaExeForPid(DWORD pid) {
    HANDLE process = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid);
    if (process != nullptr) {
        char path[MAX_PATH];
        DWORD size = MAX_PATH;
        bool ok = QueryFullProcessImageNameA(process, 0, path, &size) != 0;
        CloseHandle(process);
        if (ok) {
            std::string full(path, size);
            size_t slash = full.find_last_of("\\/");
            std::string candidate = full.substr(0, slash + 1) + "java.exe";
            if (GetFileAttributesA(candidate.c_str()) != INVALID_FILE_ATTRIBUTES) {
                return candidate;
            }
        }
    }
    char found[MAX_PATH];
    if (SearchPathA(nullptr, "java.exe", nullptr, MAX_PATH, found, nullptr) != 0) {
        return found;
    }
    return "";
}

// Official HotSpot attach: spawns
//   java -cp AttachAgent.jar AttachAgent <pid> flowing-agent.jar
// which makes the TARGET JVM's own Attach Listener thread load the agent.
// No code of ours is injected into the game process at all — the safest mode
// against the NetEase watchdog (it kills foreign threads that attach to the
// JVM, but the official attach is exactly what it tolerates).
int attachJava(DWORD pid) {
    std::string attachJar = findSibling("AttachAgent.jar");
    std::string agentJar = findSibling("flowing-agent.jar");
    if (attachJar.empty() || agentJar.empty()) {
        std::fprintf(stderr, "AttachAgent.jar / flowing-agent.jar not found next to the injector\n");
        return 1;
    }
    std::string java = javaExeForPid(pid);
    if (java.empty()) {
        std::fprintf(stderr, "java.exe not found (neither the target JDK nor PATH)\n");
        return 1;
    }

    std::string cmd = "\"" + java + "\" -cp \"" + attachJar + "\" AttachAgent " +
                      std::to_string(pid) + " \"" + agentJar + "\"";
    std::printf("java: %s\nagent: %s\n", java.c_str(), agentJar.c_str());

    STARTUPINFOA si{};
    si.cb = sizeof(si);
    PROCESS_INFORMATION pi{};
    // Inherit our console so the helper's output ("java agent loaded") shows here.
    if (!CreateProcessA(nullptr, cmd.data(), nullptr, nullptr, TRUE, 0, nullptr, nullptr, &si, &pi)) {
        std::fprintf(stderr, "CreateProcess failed: error %lu\n", GetLastError());
        return 1;
    }
    DWORD wait = WaitForSingleObject(pi.hProcess, 45000);
    if (wait != WAIT_OBJECT_0) {
        std::fprintf(stderr, "attach helper %s; the agent may still complete in the target\n",
                     wait == WAIT_TIMEOUT ? "timed out" : "wait failed");
        CloseHandle(pi.hProcess);
        CloseHandle(pi.hThread);
        return 1;
    }
    DWORD exitCode = 1;
    bool gotExit = GetExitCodeProcess(pi.hProcess, &exitCode) != FALSE;
    CloseHandle(pi.hProcess);
    CloseHandle(pi.hThread);
    if (!gotExit || exitCode != 0) {
        std::fprintf(stderr, "attach helper exited with code %lu\n", exitCode);
        return 1;
    }
    std::printf("Agent attached to pid %lu\n", pid);
    return 0;
}

DWORD pickPidInteractively(const char* processName = nullptr);

DWORD findMinecraftProcess() {
    return pickPidInteractively();
}

int manualMap(HANDLE process, DWORD pid, const std::string& dllPath, const std::string& mode);

DWORD remainingWait(ULONGLONG deadline) {
    ULONGLONG now = GetTickCount64();
    return now >= deadline ? 0 : static_cast<DWORD>(deadline - now);
}

struct PipeOperation {
    OVERLAPPED overlapped{};
    char bytes[1024] = {};
};

bool finishPipeOperation(HANDLE pipe, HANDLE process, PipeOperation& operation,
                         ULONGLONG deadline, DWORD& transferred) {
    HANDLE events[] = {operation.overlapped.hEvent, process};
    DWORD wait = WaitForMultipleObjects(2, events, FALSE, remainingWait(deadline));
    if (wait != WAIT_OBJECT_0) {
        DWORD error = wait == WAIT_TIMEOUT ? ERROR_TIMEOUT
                : wait == WAIT_OBJECT_0 + 1 ? ERROR_PROCESS_ABORTED : GetLastError();
        if (wait == WAIT_TIMEOUT) std::fprintf(stderr, "attach response timed out\n");
        else if (wait == WAIT_OBJECT_0 + 1) std::fprintf(stderr, "target exited while attaching\n");
        else std::fprintf(stderr, "attach wait failed: error %lu\n", error);
        SetLastError(error);
        return false;
    }
    return GetOverlappedResult(pipe, &operation.overlapped, &transferred, FALSE) != FALSE;
}

// HotSpot dynamic attach: enqueues "load agentpath" via JVM_EnqueueOperation
// on a remote thread, so the JVM's own Attach Listener loads the agent and
// calls Agent_OnAttach on a JVM-owned thread (no foreign thread ever
// attaches to the JVM).
int attachAgent(DWORD pid, const std::string& dllPath) {
    // locate jvm.dll inside the target
    HANDLE snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPMODULE | TH32CS_SNAPMODULE32, pid);
    if (snapshot == INVALID_HANDLE_VALUE) {
        std::fprintf(stderr, "module snapshot failed: error %lu\n", GetLastError());
        return 1;
    }
    MODULEENTRY32 mod{};
    mod.dwSize = sizeof(mod);
    std::string jvmPath;
    uintptr_t remoteJvmBase = 0;
    if (Module32First(snapshot, &mod)) {
        do {
            if (_stricmp(mod.szModule, "jvm.dll") == 0) {
                jvmPath = mod.szExePath;
                remoteJvmBase = reinterpret_cast<uintptr_t>(mod.modBaseAddr);
                break;
            }
        } while (Module32Next(snapshot, &mod));
    }
    CloseHandle(snapshot);
    if (jvmPath.empty()) {
        std::fprintf(stderr, "jvm.dll not found in pid %lu (not a JVM?)\n", pid);
        return 1;
    }

    // resolve JVM_EnqueueOperation in the target's jvm.dll (same file locally)
    HMODULE localJvm = LoadLibraryExA(jvmPath.c_str(), nullptr, DONT_RESOLVE_DLL_REFERENCES);
    if (localJvm == nullptr) {
        std::fprintf(stderr, "cannot load %s locally: error %lu\n", jvmPath.c_str(), GetLastError());
        return 1;
    }
    FARPROC localFunc = GetProcAddress(localJvm, "JVM_EnqueueOperation");
    if (localFunc == nullptr) {
        std::fprintf(stderr, "JVM_EnqueueOperation not exported by jvm.dll\n");
        FreeLibrary(localJvm);
        return 1;
    }
    uintptr_t remoteFunc = remoteJvmBase + (reinterpret_cast<uintptr_t>(localFunc) - reinterpret_cast<uintptr_t>(localJvm));
    FreeLibrary(localJvm);

    HANDLE process = OpenProcess(SYNCHRONIZE | PROCESS_CREATE_THREAD | PROCESS_QUERY_INFORMATION |
                                 PROCESS_VM_OPERATION | PROCESS_VM_WRITE | PROCESS_VM_READ,
                                 FALSE, pid);
    if (process == nullptr) {
        std::fprintf(stderr, "OpenProcess(%lu) failed: error %lu (access denied? run as administrator)\n",
                     pid, GetLastError());
        return 1;
    }

    // result pipe: the attach listener connects back and writes the status
    std::string pipeName = "flowingattach" + std::to_string(GetCurrentProcessId());
    std::string pipeFull = "\\\\.\\pipe\\" + pipeName;
    HANDLE pipe = CreateNamedPipeA(pipeFull.c_str(), PIPE_ACCESS_INBOUND | FILE_FLAG_OVERLAPPED,
                                   PIPE_TYPE_BYTE | PIPE_WAIT,
                                   1, 4096, 4096, 0, nullptr);
    if (pipe == INVALID_HANDLE_VALUE) {
        std::fprintf(stderr, "CreateNamedPipe failed: error %lu\n", GetLastError());
        CloseHandle(process);
        return 1;
    }

    auto* operation = new PipeOperation();
    operation->overlapped.hEvent = CreateEventA(nullptr, TRUE, FALSE, nullptr);
    if (operation->overlapped.hEvent == nullptr) {
        std::fprintf(stderr, "CreateEvent failed: error %lu\n", GetLastError());
        delete operation;
        CloseHandle(pipe);
        CloseHandle(process);
        return 1;
    }
    LPVOID remoteBuf = nullptr;
    LPVOID remoteStub = nullptr;
    HANDLE thread = nullptr;
    auto cleanup = [&]() {
        CancelIoEx(pipe, &operation->overlapped);
        DWORD ignored = 0;
        bool ioFinished = GetOverlappedResult(pipe, &operation->overlapped, &ignored, FALSE) != FALSE
                || GetLastError() != ERROR_IO_INCOMPLETE;
        CloseHandle(pipe);
        if (!ioFinished) {
            WaitForSingleObject(operation->overlapped.hEvent, 1000);
            ioFinished = WaitForSingleObject(operation->overlapped.hEvent, 0) == WAIT_OBJECT_0;
        }
        if (ioFinished) {
            CloseHandle(operation->overlapped.hEvent);
            delete operation;
        }
        // Never free code/arguments underneath a remote thread that timed out.
        // The injector exits with failure; the target may still finish the operation.
        if (thread == nullptr || WaitForSingleObject(thread, 0) == WAIT_OBJECT_0) {
            if (remoteBuf != nullptr) VirtualFreeEx(process, remoteBuf, 0, MEM_RELEASE);
            if (remoteStub != nullptr) VirtualFreeEx(process, remoteStub, 0, MEM_RELEASE);
        } else {
            std::fprintf(stderr, "enqueue is still running; remote arguments retained safely\n");
        }
        if (thread != nullptr) CloseHandle(thread);
        CloseHandle(process);
    };

    // HotSpot expects five arguments, including the FULL named-pipe path.
    // The attach listener copies the strings before the enqueue thread returns.
    std::string cmd = "load";
    std::string arg1 = "true";
    std::string empty;
    const char* parts[] = {cmd.c_str(), dllPath.c_str(), arg1.c_str(), empty.c_str(), pipeFull.c_str()};
    SIZE_T bufSize = 5 * sizeof(uintptr_t);
    for (const char* part : parts) {
        bufSize += std::strlen(part) + 1;
    }
    remoteBuf = VirtualAllocEx(process, nullptr, bufSize, MEM_COMMIT | MEM_RESERVE, PAGE_READWRITE);
    if (remoteBuf == nullptr) {
        std::fprintf(stderr, "VirtualAllocEx failed: error %lu\n", GetLastError());
        cleanup();
        return 1;
    }
    std::vector<unsigned char> buf(bufSize, 0);
    uintptr_t strAddr = reinterpret_cast<uintptr_t>(remoteBuf) + 5 * sizeof(uintptr_t);
    SIZE_T off = 5 * sizeof(uintptr_t);
    for (int i = 0; i < 5; i++) {
        *reinterpret_cast<uintptr_t*>(buf.data() + i * sizeof(uintptr_t)) = strAddr;
        size_t len = std::strlen(parts[i]) + 1;
        std::memcpy(buf.data() + off, parts[i], len);
        strAddr += len;
        off += len;
    }
    if (!WriteProcessMemory(process, remoteBuf, buf.data(), bufSize, nullptr)) {
        std::fprintf(stderr, "WriteProcessMemory failed: error %lu\n", GetLastError());
        cleanup();
        return 1;
    }
    uintptr_t* table = reinterpret_cast<uintptr_t*>(buf.data());
    uintptr_t cmdAddr = table[0];
    uintptr_t arg0Addr = table[1];
    uintptr_t arg1Addr = table[2];
    uintptr_t arg2Addr = table[3];
    uintptr_t pipeAddr = table[4];

    // Win64 ABI: four register arguments, then pipename at [rsp+0x20].
    // JVM_EnqueueOperation(cmd, arg0, arg1, arg2, pipename)
    unsigned char sc[] = {
            0x48, 0x83, 0xEC, 0x28,                         // sub rsp, 0x28
            0x48, 0xB9, 0, 0, 0, 0, 0, 0, 0, 0,             // mov rcx, <cmd>      @6
            0x48, 0xBA, 0, 0, 0, 0, 0, 0, 0, 0,             // mov rdx, <arg0>     @16
            0x49, 0xB8, 0, 0, 0, 0, 0, 0, 0, 0,             // mov r8, <arg1>      @26
            0x49, 0xB9, 0, 0, 0, 0, 0, 0, 0, 0,             // mov r9, <arg2>      @36
            0x48, 0xB8, 0, 0, 0, 0, 0, 0, 0, 0,             // mov rax, <pipe>     @46
            0x48, 0x89, 0x44, 0x24, 0x20,                   // mov [rsp+0x20], rax
            0x48, 0xB8, 0, 0, 0, 0, 0, 0, 0, 0,             // mov rax, <func>     @61
            0xFF, 0xD0,                                     // call rax
            0x48, 0x83, 0xC4, 0x28,                         // add rsp, 0x28
            0xC3,                                           // ret
    };
    *reinterpret_cast<uintptr_t*>(sc + 6) = cmdAddr;
    *reinterpret_cast<uintptr_t*>(sc + 16) = arg0Addr;
    *reinterpret_cast<uintptr_t*>(sc + 26) = arg1Addr;
    *reinterpret_cast<uintptr_t*>(sc + 36) = arg2Addr;
    *reinterpret_cast<uintptr_t*>(sc + 46) = pipeAddr;
    *reinterpret_cast<uintptr_t*>(sc + 61) = remoteFunc;

    remoteStub = VirtualAllocEx(process, nullptr, sizeof(sc), MEM_COMMIT | MEM_RESERVE,
                               PAGE_EXECUTE_READWRITE);
    if (remoteStub == nullptr ||
        !WriteProcessMemory(process, remoteStub, sc, sizeof(sc), nullptr) ||
        !FlushInstructionCache(process, remoteStub, sizeof(sc))) {
        std::fprintf(stderr, "write shellcode failed: error %lu\n", GetLastError());
        cleanup();
        return 1;
    }

    constexpr ULONGLONG kAttachTimeoutMillis = 30000;
    ULONGLONG deadline = GetTickCount64() + kAttachTimeoutMillis;
    // Arm the pipe before HotSpot can connect to it.
    BOOL connected = ConnectNamedPipe(pipe, &operation->overlapped);
    DWORD connectError = connected ? ERROR_SUCCESS : GetLastError();
    if (!connected && connectError != ERROR_PIPE_CONNECTED && connectError != ERROR_IO_PENDING) {
        std::fprintf(stderr, "ConnectNamedPipe failed: error %lu\n", connectError);
        cleanup();
        return 1;
    }
    thread = CreateRemoteThread(process, nullptr, 0,
                                reinterpret_cast<LPTHREAD_START_ROUTINE>(remoteStub), nullptr, 0, nullptr);
    if (thread == nullptr) {
        std::fprintf(stderr, "CreateRemoteThread failed: error %lu\n", GetLastError());
        cleanup();
        return 1;
    }
    DWORD wait = WaitForSingleObject(thread, remainingWait(deadline));
    if (wait != WAIT_OBJECT_0) {
        std::fprintf(stderr, "enqueue %s; agent may still complete in the target\n",
                     wait == WAIT_TIMEOUT ? "timed out" : "wait failed");
        cleanup();
        return 1;
    }
    DWORD threadExit = 0;
    if (!GetExitCodeThread(thread, &threadExit)) {
        std::fprintf(stderr, "GetExitCodeThread failed: error %lu\n", GetLastError());
        cleanup();
        return 1;
    }
    std::printf("enqueue thread exit: %lu (0x%lx)\n", threadExit, threadExit);
    if (threadExit != 0) {
        std::fprintf(stderr, "JVM rejected the enqueue request (%ld)\n", static_cast<LONG>(threadExit));
        cleanup();
        return 1;
    }

    DWORD transferred = 0;
    if (connectError == ERROR_IO_PENDING &&
            !finishPipeOperation(pipe, process, *operation, deadline, transferred)) {
        cleanup();
        return 1;
    }
    std::string response;
    constexpr size_t kMaxResponse = 64 * 1024;
    for (;;) {
        if (remainingWait(deadline) == 0) {
            std::fprintf(stderr, "attach response timed out\n");
            cleanup();
            return 1;
        }
        ResetEvent(operation->overlapped.hEvent);
        transferred = 0;
        BOOL read = ReadFile(pipe, operation->bytes, sizeof(operation->bytes), &transferred,
                             &operation->overlapped);
        DWORD error = read ? ERROR_SUCCESS : GetLastError();
        if (!read && error == ERROR_IO_PENDING) {
            read = finishPipeOperation(pipe, process, *operation, deadline, transferred);
            error = read ? ERROR_SUCCESS : GetLastError();
        }
        if (!read) {
            if (error == ERROR_BROKEN_PIPE) break;
            std::fprintf(stderr, "read attach response failed: error %lu\n", error);
            cleanup();
            return 1;
        }
        if (transferred == 0) break;
        response.append(operation->bytes, transferred);
        if (response.size() >= kMaxResponse) {
            std::fprintf(stderr, "attach response exceeds 64 KiB\n");
            cleanup();
            return 1;
        }
    }
    size_t newline = response.find('\n');
    if (newline == std::string::npos) {
        std::fprintf(stderr, "missing JVM attach status\n");
        cleanup();
        return 1;
    }
    std::string status = response.substr(0, newline);
    if (!status.empty() && status.back() == '\r') status.pop_back();
    char* end = nullptr;
    errno = 0;
    long result = std::strtol(status.c_str(), &end, 10);
    if (status.empty() || end != status.c_str() + status.size() || errno == ERANGE) {
        std::fprintf(stderr, "invalid JVM attach status\n");
        cleanup();
        return 1;
    }
    std::printf("attach response: %s", response.c_str());
    cleanup();
    if (result != 0) {
        std::fprintf(stderr, "JVM agent load failed (%ld)\n", result);
        return 1;
    }
    // A successful "load" command still reports Agent_OnAttach's result in
    // the body. The completion status alone is also zero for a missing library
    // or a failed agent bootstrap (the official Attach API checks both).
    std::string agentResult = response.substr(newline + 1);
    size_t last = agentResult.find_last_not_of("\r\n");
    if (last != std::string::npos) agentResult.resize(last + 1);
    else agentResult.clear();
    constexpr const char* kReturnCodePrefix = "return code: ";
    if (agentResult.compare(0, std::strlen(kReturnCodePrefix), kReturnCodePrefix) != 0) {
        std::fprintf(stderr, "JVM did not load the agent: %s\n",
                     agentResult.empty() ? "missing agent result" : agentResult.c_str());
        return 1;
    }
    std::string returnCode = agentResult.substr(std::strlen(kReturnCodePrefix));
    errno = 0;
    long agentCode = std::strtol(returnCode.c_str(), &end, 10);
    if (returnCode.empty() || end != returnCode.c_str() + returnCode.size() || errno == ERANGE) {
        std::fprintf(stderr, "invalid Agent_OnAttach return code\n");
        return 1;
    }
    if (agentCode != 0) {
        std::fprintf(stderr, "Agent_OnAttach failed (%ld)\n", agentCode);
        return 1;
    }
    std::printf("Agent loaded into pid %lu\n", pid);
    return 0;
}

int inject(DWORD pid, const std::string& dllPath, const std::string& mode = "") {
    HANDLE process = OpenProcess(PROCESS_CREATE_THREAD | PROCESS_QUERY_INFORMATION |
                                 PROCESS_VM_OPERATION | PROCESS_VM_WRITE | PROCESS_VM_READ,
                                 FALSE, pid);
    if (process == nullptr) {
        std::fprintf(stderr, "OpenProcess(%lu) failed: error %lu (access denied? run as administrator, or check the pid)\n",
                     pid, GetLastError());
        return 1;
    }
    int result = manualMap(process, pid, dllPath, mode);
    CloseHandle(process);
    return result;
}

// Classic CreateRemoteThread + LoadLibrary injection. The dll appears in the
// module list and its DllMain runs with reserved == NULL — that's how the dll
// tells this apart from manual mapping and picks the no-JNI bootstrap (it
// spawns the official attach itself instead of touching the JVM directly).
int injectLoadLibrary(DWORD pid, const std::string& dllPath) {
    HANDLE process = OpenProcess(PROCESS_CREATE_THREAD | PROCESS_QUERY_INFORMATION |
                                 PROCESS_VM_OPERATION | PROCESS_VM_WRITE | PROCESS_VM_READ,
                                 FALSE, pid);
    if (process == nullptr) {
        std::fprintf(stderr, "OpenProcess(%lu) failed: error %lu (access denied? run as administrator, or check the pid)\n",
                     pid, GetLastError());
        return 1;
    }
    LPVOID remotePath = VirtualAllocEx(process, nullptr, dllPath.size() + 1,
                                       MEM_COMMIT | MEM_RESERVE, PAGE_READWRITE);
    if (remotePath == nullptr ||
        !WriteProcessMemory(process, remotePath, dllPath.c_str(), dllPath.size() + 1, nullptr)) {
        std::fprintf(stderr, "write dll path failed: error %lu\n", GetLastError());
        if (remotePath != nullptr) VirtualFreeEx(process, remotePath, 0, MEM_RELEASE);
        CloseHandle(process);
        return 1;
    }
    auto loadLibrary = GetProcAddress(GetModuleHandleA("kernel32.dll"), "LoadLibraryA");
    // Thread exit codes are DWORD, while HMODULE is 64-bit. Return a boolean
    // from the stub so a valid module with a zero low DWORD is still success.
    unsigned char shellcode[] = {
            0x48, 0x83, 0xEC, 0x28,
            0x48, 0xB9, 0, 0, 0, 0, 0, 0, 0, 0, // rcx = path (@6)
            0x48, 0xB8, 0, 0, 0, 0, 0, 0, 0, 0, // rax = LoadLibraryA (@16)
            0xFF, 0xD0,
            0x48, 0x85, 0xC0,                    // test rax, rax
            0x0F, 0x95, 0xC0,                    // setne al
            0x0F, 0xB6, 0xC0,                    // movzx eax, al
            0x48, 0x83, 0xC4, 0x28, 0xC3,
    };
    uintptr_t pathAddress = reinterpret_cast<uintptr_t>(remotePath);
    uintptr_t functionAddress = reinterpret_cast<uintptr_t>(loadLibrary);
    std::memcpy(shellcode + 6, &pathAddress, sizeof(pathAddress));
    std::memcpy(shellcode + 16, &functionAddress, sizeof(functionAddress));
    LPVOID remoteStub = VirtualAllocEx(process, nullptr, sizeof(shellcode), MEM_COMMIT | MEM_RESERVE, PAGE_EXECUTE_READWRITE);
    if (loadLibrary == nullptr || remoteStub == nullptr
            || !WriteProcessMemory(process, remoteStub, shellcode, sizeof(shellcode), nullptr)
            || !FlushInstructionCache(process, remoteStub, sizeof(shellcode))) {
        std::fprintf(stderr, "write LoadLibrary stub failed: error %lu\n", GetLastError());
        if (remoteStub != nullptr) VirtualFreeEx(process, remoteStub, 0, MEM_RELEASE);
        VirtualFreeEx(process, remotePath, 0, MEM_RELEASE);
        CloseHandle(process);
        return 1;
    }
    HANDLE thread = CreateRemoteThread(process, nullptr, 0,
            reinterpret_cast<LPTHREAD_START_ROUTINE>(remoteStub), nullptr, 0, nullptr);
    if (thread == nullptr) {
        std::fprintf(stderr, "CreateRemoteThread(LoadLibraryA) failed: error %lu\n", GetLastError());
        VirtualFreeEx(process, remoteStub, 0, MEM_RELEASE);
        VirtualFreeEx(process, remotePath, 0, MEM_RELEASE);
        CloseHandle(process);
        return 1;
    }
    DWORD wait = WaitForSingleObject(thread, 30000);
    if (wait != WAIT_OBJECT_0) {
        std::fprintf(stderr, "LoadLibrary %s; remote arguments retained safely\n",
                     wait == WAIT_TIMEOUT ? "timed out" : "wait failed");
        CloseHandle(thread);
        CloseHandle(process);
        return 1;
    }
    DWORD loaded = 0;
    bool gotExit = GetExitCodeThread(thread, &loaded) != FALSE;
    CloseHandle(thread);
    VirtualFreeEx(process, remoteStub, 0, MEM_RELEASE);
    VirtualFreeEx(process, remotePath, 0, MEM_RELEASE);
    CloseHandle(process);
    if (!gotExit || loaded != TRUE) {
        std::fprintf(stderr, "LoadLibraryA failed in the target process (%lu)\n", loaded);
        return 1;
    }
    std::printf("LoadLibrary-injected %s into pid %lu\n", dllPath.c_str(), pid);
    return 0;
}

// Manual mapping: loads the dll into the target process WITHOUT LoadLibrary,
// so it never appears in the module list and never trips LoadLibrary hooks
// (the NetEase instance has hook-based anti-injection).
// `mode` (may be empty) is handed to the dll as "dllpath|mode" via DllMain's
// reserved argument — "borrow" selects the no-JNI thread-borrowing bootstrap.
int manualMap(HANDLE process, DWORD pid, const std::string& dllPath, const std::string& mode) {
    // read the dll file
    HANDLE file = CreateFileA(dllPath.c_str(), GENERIC_READ, FILE_SHARE_READ, nullptr, OPEN_EXISTING, 0, nullptr);
    if (file == INVALID_HANDLE_VALUE) {
        std::fprintf(stderr, "Cannot open %s: error %lu\n", dllPath.c_str(), GetLastError());
        return 1;
    }
    LARGE_INTEGER fileLength{};
    if (!GetFileSizeEx(file, &fileLength) || fileLength.QuadPart < sizeof(IMAGE_DOS_HEADER)
            || fileLength.QuadPart > 256 * 1024 * 1024) {
        std::fprintf(stderr, "Invalid or unreadable DLL size: %s\n", dllPath.c_str());
        CloseHandle(file);
        return 1;
    }
    DWORD fileSize = static_cast<DWORD>(fileLength.QuadPart);
    std::vector<unsigned char> image(fileSize);
    DWORD read = 0;
    bool readComplete = ReadFile(file, image.data(), fileSize, &read, nullptr) != FALSE && read == fileSize;
    CloseHandle(file);
    if (!readComplete) {
        std::fprintf(stderr, "Cannot read the complete DLL: %s\n", dllPath.c_str());
        return 1;
    }

    auto* dos = reinterpret_cast<IMAGE_DOS_HEADER*>(image.data());
    if (fileSize < sizeof(IMAGE_DOS_HEADER) || dos->e_magic != IMAGE_DOS_SIGNATURE) {
        std::fprintf(stderr, "Not a PE file: %s\n", dllPath.c_str());
        return 1;
    }
    if (image.size() < sizeof(IMAGE_NT_HEADERS64) || dos->e_lfanew < 0
            || static_cast<size_t>(dos->e_lfanew) > image.size() - sizeof(IMAGE_NT_HEADERS64)) {
        std::fprintf(stderr, "Truncated PE headers: %s\n", dllPath.c_str());
        return 1;
    }
    auto* nt = reinterpret_cast<IMAGE_NT_HEADERS64*>(image.data() + dos->e_lfanew);
    if (nt->Signature != IMAGE_NT_SIGNATURE || nt->OptionalHeader.Magic != IMAGE_NT_OPTIONAL_HDR64_MAGIC
            || nt->FileHeader.Machine != IMAGE_FILE_MACHINE_AMD64
            || nt->FileHeader.SizeOfOptionalHeader != sizeof(IMAGE_OPTIONAL_HEADER64)
            || nt->OptionalHeader.NumberOfRvaAndSizes < IMAGE_NUMBEROF_DIRECTORY_ENTRIES) {
        std::fprintf(stderr, "Not a 64-bit PE file: %s\n", dllPath.c_str());
        return 1;
    }
    SIZE_T imageSize = nt->OptionalHeader.SizeOfImage;
    size_t sectionsOffset = static_cast<size_t>(dos->e_lfanew) + sizeof(IMAGE_NT_HEADERS64);
    size_t sectionsSize = static_cast<size_t>(nt->FileHeader.NumberOfSections) * sizeof(IMAGE_SECTION_HEADER);
    if (imageSize == 0 || imageSize > 256 * 1024 * 1024
            || nt->OptionalHeader.SizeOfHeaders > image.size() || nt->OptionalHeader.SizeOfHeaders > imageSize
            || sectionsOffset > image.size() || sectionsSize > image.size() - sectionsOffset
            || nt->OptionalHeader.AddressOfEntryPoint == 0 || nt->OptionalHeader.AddressOfEntryPoint >= imageSize) {
        std::fprintf(stderr, "Invalid PE image layout: %s\n", dllPath.c_str());
        return 1;
    }
    auto* sections = IMAGE_FIRST_SECTION(nt);
    for (WORD i = 0; i < nt->FileHeader.NumberOfSections; ++i) {
        const auto& section = sections[i];
        if (section.PointerToRawData > image.size() || section.SizeOfRawData > image.size() - section.PointerToRawData
                || section.VirtualAddress > imageSize || section.SizeOfRawData > imageSize - section.VirtualAddress
                || section.Misc.VirtualSize > imageSize - section.VirtualAddress) {
            std::fprintf(stderr, "Truncated or invalid PE section: %s\n", dllPath.c_str());
            return 1;
        }
    }
    IMAGE_DATA_DIRECTORY exceptionDir = nt->OptionalHeader.DataDirectory[IMAGE_DIRECTORY_ENTRY_EXCEPTION];
    if (exceptionDir.Size != 0 && (exceptionDir.VirtualAddress == 0 || exceptionDir.VirtualAddress > imageSize
            || exceptionDir.Size > imageSize - exceptionDir.VirtualAddress
            || exceptionDir.Size % sizeof(RUNTIME_FUNCTION) != 0)) {
        std::fprintf(stderr, "Invalid x64 exception directory: %s\n", dllPath.c_str());
        return 1;
    }

    // allocate the image in the target
    auto* base = static_cast<unsigned char*>(
            VirtualAllocEx(process, nullptr, imageSize, MEM_COMMIT | MEM_RESERVE, PAGE_EXECUTE_READWRITE));
    if (base == nullptr) {
        std::fprintf(stderr, "VirtualAllocEx(%zu) failed: error %lu\n", imageSize, GetLastError());
        return 1;
    }
    auto fail = [&](const char* what) {
        std::fprintf(stderr, "manualMap: %s failed: error %lu\n", what, GetLastError());
        VirtualFreeEx(process, base, 0, MEM_RELEASE);
        return 1;
    };

    // relocations (patch the local buffer); directory RVAs must be converted
    // to file offsets via the section table (raw != va here)
    auto va2raw = [&](unsigned va, size_t size = 1) -> unsigned {
        if (va < nt->OptionalHeader.SizeOfHeaders && size <= nt->OptionalHeader.SizeOfHeaders - va) return va;
        auto* s = IMAGE_FIRST_SECTION(nt);
        for (WORD i = 0; i < nt->FileHeader.NumberOfSections; i++, s++) {
            if (va >= s->VirtualAddress && va - s->VirtualAddress < s->SizeOfRawData
                    && size <= s->SizeOfRawData - (va - s->VirtualAddress)) {
                return s->PointerToRawData + (va - s->VirtualAddress);
            }
        }
        throw std::runtime_error("PE directory points outside file data");
    };
    auto stringAt = [&](unsigned va, size_t skip = 0) -> const char* {
        unsigned raw = va2raw(va, skip + 1);
        const char* value = reinterpret_cast<const char*>(image.data() + raw + skip);
        if (std::memchr(value, '\0', image.size() - raw - skip) == nullptr) {
            throw std::runtime_error("Unterminated PE import name");
        }
        return value;
    };
    try {
        if (exceptionDir.Size != 0) {
            auto* entries = reinterpret_cast<const RUNTIME_FUNCTION*>(
                    image.data() + va2raw(exceptionDir.VirtualAddress, exceptionDir.Size));
            DWORD previousEnd = 0;
            for (DWORD i = 0; i < exceptionDir.Size / sizeof(RUNTIME_FUNCTION); ++i) {
                const auto& entry = entries[i];
                if (entry.BeginAddress < previousEnd || entry.BeginAddress >= entry.EndAddress
                        || entry.EndAddress > imageSize || entry.UnwindData == 0 || entry.UnwindData >= imageSize) {
                    throw std::runtime_error("Invalid x64 unwind table entry");
                }
                va2raw(entry.UnwindData, sizeof(DWORD));
                previousEnd = entry.EndAddress;
            }
        }
        intptr_t delta = reinterpret_cast<intptr_t>(base) - static_cast<intptr_t>(nt->OptionalHeader.ImageBase);
        if (delta != 0) {
            IMAGE_DATA_DIRECTORY relocDir = nt->OptionalHeader.DataDirectory[IMAGE_DIRECTORY_ENTRY_BASERELOC];
            if (relocDir.VirtualAddress == 0 || relocDir.Size < sizeof(IMAGE_BASE_RELOCATION)) {
                throw std::runtime_error("PE image cannot be relocated");
            }
            auto* block = reinterpret_cast<IMAGE_BASE_RELOCATION*>(image.data() + va2raw(relocDir.VirtualAddress, relocDir.Size));
            auto* blockEnd = reinterpret_cast<unsigned char*>(block) + relocDir.Size;
            while (reinterpret_cast<unsigned char*>(block) < blockEnd) {
                size_t remaining = blockEnd - reinterpret_cast<unsigned char*>(block);
                if (remaining < sizeof(IMAGE_BASE_RELOCATION) || block->SizeOfBlock < sizeof(IMAGE_BASE_RELOCATION)
                        || block->SizeOfBlock > remaining || (block->SizeOfBlock - sizeof(IMAGE_BASE_RELOCATION)) % sizeof(WORD) != 0) {
                    throw std::runtime_error("Invalid PE relocation block");
                }
                size_t count = (block->SizeOfBlock - sizeof(IMAGE_BASE_RELOCATION)) / sizeof(WORD);
                auto* entries = reinterpret_cast<WORD*>(block + 1);
                for (size_t i = 0; i < count; i++) {
                    if ((entries[i] >> 12) == IMAGE_REL_BASED_DIR64) {
                        // patch targets are also RVAs - convert them too
                        if (block->VirtualAddress > imageSize || (entries[i] & 0x0FFF) > imageSize - block->VirtualAddress) {
                            throw std::runtime_error("Invalid PE relocation target");
                        }
                        auto* patch = reinterpret_cast<intptr_t*>(
                                image.data() + va2raw(block->VirtualAddress + (entries[i] & 0x0FFF), sizeof(intptr_t)));
                        *patch += delta;
                    } else if ((entries[i] >> 12) != IMAGE_REL_BASED_ABSOLUTE) {
                        throw std::runtime_error("Unsupported PE relocation type");
                    }
                }
                block = reinterpret_cast<IMAGE_BASE_RELOCATION*>(reinterpret_cast<unsigned char*>(block) + block->SizeOfBlock);
            }
        }

        // imports: resolve locally (system dlls share the same base across processes)
        IMAGE_DATA_DIRECTORY importDir = nt->OptionalHeader.DataDirectory[IMAGE_DIRECTORY_ENTRY_IMPORT];
        if (importDir.VirtualAddress != 0) {
            auto* desc = reinterpret_cast<IMAGE_IMPORT_DESCRIPTOR*>(image.data() + va2raw(importDir.VirtualAddress, importDir.Size));
            auto* importEnd = reinterpret_cast<unsigned char*>(desc) + importDir.Size;
            for (;; ++desc) {
                if (importEnd - reinterpret_cast<unsigned char*>(desc) < sizeof(IMAGE_IMPORT_DESCRIPTOR)) {
                    throw std::runtime_error("Unterminated PE import directory");
                }
                if (desc->Name == 0) break;
                const char* dllName = stringAt(desc->Name);
                HMODULE lib = LoadLibraryA(dllName);
                if (lib == nullptr) {
                    std::fprintf(stderr, "manualMap: cannot load import dll %s: error %lu\n", dllName, GetLastError());
                    VirtualFreeEx(process, base, 0, MEM_RELEASE);
                    return 1;
                }
                unsigned thunkVa = desc->OriginalFirstThunk != 0 ? desc->OriginalFirstThunk : desc->FirstThunk;
                unsigned functionVa = desc->FirstThunk;
                for (;; thunkVa += sizeof(IMAGE_THUNK_DATA64), functionVa += sizeof(IMAGE_THUNK_DATA64)) {
                    auto* thunkRef = reinterpret_cast<IMAGE_THUNK_DATA64*>(image.data() + va2raw(thunkVa, sizeof(IMAGE_THUNK_DATA64)));
                    auto* funcRef = reinterpret_cast<IMAGE_THUNK_DATA64*>(image.data() + va2raw(functionVa, sizeof(IMAGE_THUNK_DATA64)));
                    if (thunkRef->u1.AddressOfData == 0) break;
                    FARPROC proc;
                    if (thunkRef->u1.Ordinal & IMAGE_ORDINAL_FLAG64) {
                        proc = GetProcAddress(lib, reinterpret_cast<const char*>(thunkRef->u1.Ordinal & 0xFFFF));
                    } else {
                        if (thunkRef->u1.AddressOfData > imageSize) throw std::runtime_error("Invalid PE import RVA");
                        proc = GetProcAddress(lib, stringAt(static_cast<unsigned>(thunkRef->u1.AddressOfData), sizeof(WORD)));
                    }
                    if (proc == nullptr) {
                        std::fprintf(stderr, "manualMap: import not found in %s\n", dllName);
                        VirtualFreeEx(process, base, 0, MEM_RELEASE);
                        return 1;
                    }
                    funcRef->u1.Function = reinterpret_cast<ULONGLONG>(proc);
                }
            }
        }
    } catch (const std::exception& error) {
        std::fprintf(stderr, "manualMap: invalid PE directories: %s\n", error.what());
        VirtualFreeEx(process, base, 0, MEM_RELEASE);
        return 1;
    }

    // write headers + sections in one go (buffer is now fully patched)
    if (!WriteProcessMemory(process, base, image.data(), nt->OptionalHeader.SizeOfHeaders, nullptr)) {
        return fail("write headers");
    }
    auto* section = IMAGE_FIRST_SECTION(nt);
    for (WORD i = 0; i < nt->FileHeader.NumberOfSections; i++, section++) {
        if (section->SizeOfRawData == 0) {
            continue;
        }
        if (!WriteProcessMemory(process, base + section->VirtualAddress,
                                image.data() + section->PointerToRawData, section->SizeOfRawData, nullptr)) {
            return fail("write section");
        }
    }

    // Shellcode trampoline: CreateRemoteThread can only pass ONE argument,
    // but DllMain takes three (hinst, reason, reserved). Without this stub
    // the reason is garbage and DllMain does nothing. The dll's full path
    // (plus an optional "|mode" suffix) is handed over through `reserved` so
    // the agent can find its jar (manual mapping has no module record to query).
    std::string reservedArg = mode.empty() ? dllPath : dllPath + "|" + mode;
    std::vector<unsigned char> shellcode;
    auto emit = [&](std::initializer_list<unsigned char> bytes) {
        shellcode.insert(shellcode.end(), bytes);
    };
    auto emitAddress = [&](uintptr_t address) {
        const auto* bytes = reinterpret_cast<const unsigned char*>(&address);
        shellcode.insert(shellcode.end(), bytes, bytes + sizeof(address));
    };
    emit({0x48, 0x83, 0xEC, 0x28}); // align + shadow space
    size_t registrationFailureJump = 0;
    if (exceptionDir.Size != 0) {
        auto addTable = GetProcAddress(GetModuleHandleA("kernel32.dll"), "RtlAddFunctionTable");
        auto deleteTable = GetProcAddress(GetModuleHandleA("kernel32.dll"), "RtlDeleteFunctionTable");
        if (addTable == nullptr || deleteTable == nullptr) return fail("resolve x64 unwind functions");
        // Manual mapping bypasses the loader, so register the compiler's unwind
        // table before any DLL code can throw a C++ exception or walk the stack.
        emit({0x48, 0xB9}); emitAddress(reinterpret_cast<uintptr_t>(base + exceptionDir.VirtualAddress));
        emit({0xBA});
        DWORD entries = exceptionDir.Size / sizeof(RUNTIME_FUNCTION);
        const auto* bytes = reinterpret_cast<const unsigned char*>(&entries);
        shellcode.insert(shellcode.end(), bytes, bytes + sizeof(entries));
        emit({0x49, 0xB8}); emitAddress(reinterpret_cast<uintptr_t>(base));
        emit({0x48, 0xB8}); emitAddress(reinterpret_cast<uintptr_t>(addTable));
        emit({0xFF, 0xD0, 0x84, 0xC0, 0x74, 0}); // call; test al; jz failure
        registrationFailureJump = shellcode.size() - 1;
    }
    emit({0x48, 0xB9}); emitAddress(reinterpret_cast<uintptr_t>(base));
    emit({0xBA, 0x01, 0, 0, 0}); // DLL_PROCESS_ATTACH
    emit({0x49, 0xB8});
    size_t pathAddressOffset = shellcode.size();
    emitAddress(0);
    emit({0x48, 0xB8}); emitAddress(reinterpret_cast<uintptr_t>(base + nt->OptionalHeader.AddressOfEntryPoint));
    emit({0xFF, 0xD0});
    if (exceptionDir.Size != 0) {
        emit({0x85, 0xC0, 0x75, 0}); // DllMain TRUE -> return with table retained
        size_t entrySuccessJump = shellcode.size() - 1;
        emit({0x48, 0xB9}); emitAddress(reinterpret_cast<uintptr_t>(base + exceptionDir.VirtualAddress));
        emit({0x48, 0xB8}); emitAddress(reinterpret_cast<uintptr_t>(
                GetProcAddress(GetModuleHandleA("kernel32.dll"), "RtlDeleteFunctionTable")));
        emit({0xFF, 0xD0, 0x84, 0xC0, 0x75, 0}); // deleted -> safe failure
        size_t deleteSuccessJump = shellcode.size() - 1;
        emit({0xB8, 0x02, 0, 0, 0, 0xEB, 0}); // return 2: table remains, retain image
        size_t retainedImageJump = shellcode.size() - 1;
        size_t failureOffset = shellcode.size();
        emit({0x31, 0xC0}); // return 0: no registered table or DLL thread
        size_t returnOffset = shellcode.size();
        shellcode[registrationFailureJump] = static_cast<unsigned char>(failureOffset - registrationFailureJump - 1);
        shellcode[deleteSuccessJump] = static_cast<unsigned char>(failureOffset - deleteSuccessJump - 1);
        shellcode[entrySuccessJump] = static_cast<unsigned char>(returnOffset - entrySuccessJump - 1);
        shellcode[retainedImageJump] = static_cast<unsigned char>(returnOffset - retainedImageJump - 1);
    }
    emit({0x48, 0x83, 0xC4, 0x28, 0xC3});

    LPVOID remoteStub = VirtualAllocEx(process, nullptr, shellcode.size(), MEM_COMMIT | MEM_RESERVE,
                                       PAGE_EXECUTE_READWRITE);
    LPVOID remotePath = VirtualAllocEx(process, nullptr, reservedArg.size() + 1, MEM_COMMIT | MEM_RESERVE, PAGE_READWRITE);
    if (remoteStub == nullptr || remotePath == nullptr) {
        if (remoteStub != nullptr) VirtualFreeEx(process, remoteStub, 0, MEM_RELEASE);
        if (remotePath != nullptr) VirtualFreeEx(process, remotePath, 0, MEM_RELEASE);
        return fail("alloc shellcode/path");
    }
    uintptr_t pathAddress = reinterpret_cast<uintptr_t>(remotePath);
    std::memcpy(shellcode.data() + pathAddressOffset, &pathAddress, sizeof(pathAddress));
    if (!WriteProcessMemory(process, remoteStub, shellcode.data(), shellcode.size(), nullptr)
            || !WriteProcessMemory(process, remotePath, reservedArg.c_str(), reservedArg.size() + 1, nullptr)
            || !FlushInstructionCache(process, base, imageSize)
            || !FlushInstructionCache(process, remoteStub, shellcode.size())) {
        VirtualFreeEx(process, remotePath, 0, MEM_RELEASE);
        VirtualFreeEx(process, remoteStub, 0, MEM_RELEASE);
        return fail("write shellcode/path");
    }

    HANDLE thread = CreateRemoteThread(process, nullptr, 0,
                                       reinterpret_cast<LPTHREAD_START_ROUTINE>(remoteStub), nullptr, 0, nullptr);
    if (thread == nullptr) {
        std::fprintf(stderr, "CreateRemoteThread(entry) failed: error %lu\n", GetLastError());
        VirtualFreeEx(process, remotePath, 0, MEM_RELEASE);
        VirtualFreeEx(process, remoteStub, 0, MEM_RELEASE);
        VirtualFreeEx(process, base, 0, MEM_RELEASE);
        return 1;
    }
    DWORD wait = WaitForSingleObject(thread, 30000);
    if (wait != WAIT_OBJECT_0) {
        std::fprintf(stderr, "manualMap: entry %s; remote image and arguments retained safely\n",
                     wait == WAIT_TIMEOUT ? "timed out" : "wait failed");
        CloseHandle(thread);
        return 1;
    }
    DWORD exitCode = 0;
    bool gotExit = GetExitCodeThread(thread, &exitCode) != FALSE;
    CloseHandle(thread);
    VirtualFreeEx(process, remotePath, 0, MEM_RELEASE);
    VirtualFreeEx(process, remoteStub, 0, MEM_RELEASE);
    if (!gotExit || exitCode != TRUE) {
        if (gotExit && exitCode == FALSE) VirtualFreeEx(process, base, 0, MEM_RELEASE);
        std::fprintf(stderr, "manualMap: DLL entry failed (%lu); %s\n", exitCode,
                     gotExit && exitCode == FALSE ? "image released" : "image retained for unwind safety");
        return 1;
    }

    std::printf("Manual-mapped %s into pid %lu at %p (entry thread exit %lu)\n", dllPath.c_str(), pid, base, exitCode);
    return 0;
}

// Only a JVM with a game window can be selected automatically; unknown JVMs need confirmation.
DWORD pickPidInteractively(const char* processName) {
    std::vector<JvmProcess> processes = listJvmProcesses(processName);
    if (processes.empty()) {
        std::fprintf(stderr, "No accessible process with jvm.dll loaded was found%s%s\n",
                     processName != nullptr ? ": " : "", processName != nullptr ? processName : "");
        return 0;
    }
    bool hasGame = std::any_of(processes.begin(), processes.end(), [](const auto& p) { return p.gameWindow; });
    processes.erase(std::remove_if(processes.begin(), processes.end(), [&](const auto& p) {
        return hasGame && !p.gameWindow;
    }), processes.end());
    std::sort(processes.begin(), processes.end(), [](const auto& a, const auto& b) { return a.pid < b.pid; });
    if (hasGame && processes.size() == 1) {
        std::printf("Auto-selected game JVM: pid %lu\n", processes.front().pid);
        return processes.front().pid;
    }
    if (!hasGame) {
        std::printf("No GLFW/LWJGL game window found. Select the game's JVM below; launchers also host JVMs.\n");
    }

    HANDLE input = GetStdHandle(STD_INPUT_HANDLE);
    HANDLE output = GetStdHandle(STD_OUTPUT_HANDLE);
    DWORD inputMode = 0;
    CONSOLE_SCREEN_BUFFER_INFO screen{};
    if (!GetConsoleMode(input, &inputMode) || !GetConsoleScreenBufferInfo(output, &screen)) {
        std::fprintf(stderr, "JVM selection requires an interactive console, or pass a pid:\n");
        for (const auto& process : processes) std::fprintf(stderr, "  %lu\n", process.pid);
        return 0;
    }
    std::printf("\nSelect JVM: Up/Down, Enter to confirm, Esc to cancel\n");
    SHORT visibleRows = static_cast<SHORT>((std::min)(processes.size(), static_cast<size_t>(
            (std::max)(1, (std::min)(10, screen.srWindow.Bottom - screen.srWindow.Top - 3)))));
    for (SHORT i = 0; i < visibleRows; ++i) std::printf("\n");
    std::fflush(stdout);
    GetConsoleScreenBufferInfo(output, &screen);
    COORD origin{0, static_cast<SHORT>((std::max)(0, screen.dwCursorPosition.Y - visibleRows))};
    WORD attributes = screen.wAttributes;
    size_t selected = 0;
    auto finish = [&]() {
        SetConsoleTextAttribute(output, attributes);
        SetConsoleCursorPosition(output, {0, static_cast<SHORT>(origin.Y + visibleRows)});
    };
    auto draw = [&]() {
        size_t first = selected >= static_cast<size_t>(visibleRows) ? selected - visibleRows + 1 : 0;
        for (SHORT row = 0; row < visibleRows; ++row) {
            COORD position{0, static_cast<SHORT>(origin.Y + row)};
            DWORD written = 0;
            FillConsoleOutputCharacterW(output, L' ', screen.dwSize.X, position, &written);
            FillConsoleOutputAttribute(output, attributes, screen.dwSize.X, position, &written);
            SetConsoleCursorPosition(output, position);
            size_t index = first + row;
            const auto& process = processes[index];
            std::wstring title = process.executable + L"  "
                    + (process.title.empty() ? L"(no visible window)" : process.title);
            // Reserve two cells per title character so wide Chinese titles cannot wrap the menu.
            size_t limit = static_cast<size_t>((std::max)(0, (screen.dwSize.X - 20) / 2));
            if (title.size() > limit) {
                title.resize(limit);
                if (!title.empty() && title.back() >= 0xD800 && title.back() <= 0xDBFF) title.pop_back();
            }
            std::wstring line = (index == selected ? L" > " : L"   ") + std::to_wstring(process.pid) + L"  " + title;
            if (index == selected) SetConsoleTextAttribute(output,
                    BACKGROUND_BLUE | FOREGROUND_RED | FOREGROUND_GREEN | FOREGROUND_BLUE | FOREGROUND_INTENSITY);
            WriteConsoleW(output, line.c_str(), static_cast<DWORD>(line.size()), &written, nullptr);
            SetConsoleTextAttribute(output, attributes);
        }
    };
    draw();
    for (;;) {
        INPUT_RECORD event{};
        DWORD read = 0;
        if (!ReadConsoleInputW(input, &event, 1, &read) || read == 0) { finish(); return 0; }
        if (event.EventType != KEY_EVENT || !event.Event.KeyEvent.bKeyDown) continue;
        switch (event.Event.KeyEvent.wVirtualKeyCode) {
        case VK_UP: selected = selected == 0 ? processes.size() - 1 : selected - 1; break;
        case VK_DOWN: selected = (selected + 1) % processes.size(); break;
        case VK_HOME: selected = 0; break;
        case VK_END: selected = processes.size() - 1; break;
        case VK_RETURN:
            finish();
            std::printf("Selected pid %lu\n", processes[selected].pid);
            return processes[selected].pid;
        case VK_ESCAPE:
            finish();
            std::printf("Selection cancelled.\n");
            return 0;
        default: continue;
        }
        draw();
    }
}

// The initial idle prompt expires after five seconds. Typing opts into manual selection.
std::string pickMode() {
    std::printf("mode [borrow/manual/loadlib/attach] (default borrow in 5s; type to choose)> ");
    std::fflush(stdout);
    HANDLE input = GetStdHandle(STD_INPUT_HANDLE);
    DWORD inputMode = 0;
    if (!GetConsoleMode(input, &inputMode)) {
        std::printf("borrow\n");
        return "borrow";
    }
    ULONGLONG deadline = GetTickCount64() + 5000;
    bool editing = false;
    std::string mode;
    for (;;) {
        DWORD remaining = editing ? INFINITE : remainingWait(deadline);
        if (!editing && remaining == 0) {
            std::printf("borrow\n");
            return "borrow";
        }
        DWORD wait = WaitForSingleObject(input, remaining);
        if (wait == WAIT_TIMEOUT) {
            std::printf("borrow\n");
            return "borrow";
        }
        INPUT_RECORD event{};
        DWORD read = 0;
        if (wait != WAIT_OBJECT_0 || !ReadConsoleInputW(input, &event, 1, &read) || read == 0) {
            std::fprintf(stderr, "\nCould not read mode selection\n");
            return "";
        }
        if (event.EventType != KEY_EVENT || !event.Event.KeyEvent.bKeyDown) continue;
        const auto& key = event.Event.KeyEvent;
        if (key.wVirtualKeyCode == VK_ESCAPE) {
            std::printf("\nMode selection cancelled.\n");
            return "";
        }
        if (key.wVirtualKeyCode == VK_RETURN) {
            std::printf("\n");
            if (mode.empty()) return "borrow";
            if (_stricmp(mode.c_str(), "borrow") == 0 || _stricmp(mode.c_str(), "manual") == 0
                    || _stricmp(mode.c_str(), "loadlib") == 0 || _stricmp(mode.c_str(), "attach") == 0) return mode;
            std::printf("Unknown mode. Choose borrow/manual/loadlib/attach> ");
            std::fflush(stdout);
            mode.clear();
            editing = true;
            continue;
        }
        if (key.wVirtualKeyCode == VK_BACK) {
            editing = true;
            if (!mode.empty()) { mode.pop_back(); std::printf("\b \b"); }
        } else if (key.uChar.UnicodeChar >= L' ' && key.uChar.UnicodeChar <= L'~') {
            editing = true;
            for (WORD repeat = 0; repeat < key.wRepeatCount && mode.size() < 16; ++repeat) {
                char character = static_cast<char>(key.uChar.UnicodeChar);
                mode.push_back(character);
                std::putchar(character);
            }
        }
        std::fflush(stdout);
    }
}

int interactive() {
    DWORD pid = pickPidInteractively();
    if (pid == 0) {
        return 1;
    }
    std::string mode = pickMode();
    if (mode.empty()) return 1;
    if (_stricmp(mode.c_str(), "attach") == 0) {
        return attachJava(pid);
    }
    std::string dll = findDll();
    if (dll.empty()) {
        std::fprintf(stderr, "flowing.dll not found next to the injector\n");
        return 1;
    }
    std::printf("Dll: %s\n", dll.c_str());
    if (_stricmp(mode.c_str(), "loadlib") == 0) {
        return injectLoadLibrary(pid, dll);
    }
    if (_stricmp(mode.c_str(), "manual") == 0) {
        return inject(pid, dll);
    }
    return inject(pid, dll, "borrow");
}

} // namespace

int main(int argc, char** argv) {
    // flowing-injector.exe                                        interactive mode
    // flowing-injector.exe attach [pid|name]                      official JVM attach (no dll injected)
    // flowing-injector.exe <pid|name> <dll> [borrow|manual|loadlib|enqueue]
    //   borrow  (default): manual-map + hook jvm.dll time functions, first Java
    //            thread that calls one runs the bootstrap (no foreign-thread
    //            JNI attach)
    //   manual:  manual-map the dll, dll bootstraps over JNI
    //   loadlib: LoadLibrary the dll, dll spawns the official attach itself (no JNI)
    //   enqueue: JVM_EnqueueOperation shellcode, dll loads as a native agent
    if (argc >= 2 && _stricmp(argv[1], "attach") == 0) {
        DWORD pid = 0;
        if (argc >= 3) {
            pid = isDigits(argv[2]) ? std::strtoul(argv[2], nullptr, 10) : pickPidInteractively(argv[2]);
            if (pid == 0) {
                std::fprintf(stderr, "Process not found: %s\n", argv[2]);
                return 1;
            }
        } else {
            pid = pickPidInteractively();
            if (pid == 0) {
                return 1;
            }
        }
        return attachJava(pid);
    }

    if (argc < 2) {
        return interactive();
    }

    bool useEnqueue = argc >= 4 && _stricmp(argv[3], "enqueue") == 0;
    bool useLoadLibrary = argc >= 4 && _stricmp(argv[3], "loadlib") == 0;
    bool useManual = argc >= 4 && _stricmp(argv[3], "manual") == 0;
    const char* target = argc >= 3 ? argv[1] : nullptr;
    const char* dll = argc >= 3 ? argv[2] : argv[1];

    DWORD pid;
    if (target != nullptr) {
        pid = isDigits(target) ? std::strtoul(target, nullptr, 10) : pickPidInteractively(target);
        if (pid == 0) {
            std::fprintf(stderr, "Process not found: %s\n", target);
            return 1;
        }
    } else {
        pid = findMinecraftProcess();
        if (pid == 0) {
            std::fprintf(stderr, "No Minecraft process found; pass the pid explicitly\n");
            return 1;
        }
        std::printf("Found Minecraft process: pid %lu\n", pid);
    }

    char fullPath[MAX_PATH];
    if (GetFullPathNameA(dll, MAX_PATH, fullPath, nullptr) == 0 ||
        GetFileAttributesA(fullPath) == INVALID_FILE_ATTRIBUTES) {
        std::fprintf(stderr, "Dll not found: %s\n", dll);
        return 1;
    }

    if (useEnqueue) {
        return attachAgent(pid, fullPath);
    }
    if (useLoadLibrary) {
        return injectLoadLibrary(pid, fullPath);
    }
    return inject(pid, fullPath, useManual ? "" : "borrow");
}
