// flowing-injector.exe: gets the Flowing agent into a running game process.
//
// Modes:
//   flowing-injector.exe                              interactive: lists java processes
//                                                     with window titles, asks for a
//                                                     pid and a mode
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

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <iostream>
#include <string>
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

DWORD findProcessByName(const char* name) {
    HANDLE snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
    if (snapshot == INVALID_HANDLE_VALUE) {
        return 0;
    }
    PROCESSENTRY32 entry{};
    entry.dwSize = sizeof(entry);
    DWORD pid = 0;
    if (Process32First(snapshot, &entry)) {
        do {
            if (_stricmp(entry.szExeFile, name) == 0) {
                pid = entry.th32ProcessID;
                break;
            }
        } while (Process32Next(snapshot, &entry));
    }
    CloseHandle(snapshot);
    return pid;
}

// The title of the first visible top-level window owned by the process.
std::string windowTitleForPid(DWORD pid) {
    struct Context {
        DWORD pid;
        std::string title;
    } context{pid, ""};
    EnumWindows([](HWND hwnd, LPARAM lParam) -> BOOL {
        auto* ctx = reinterpret_cast<Context*>(lParam);
        DWORD windowPid = 0;
        GetWindowThreadProcessId(hwnd, &windowPid);
        if (windowPid == ctx->pid && IsWindowVisible(hwnd)) {
            char title[256];
            if (GetWindowTextA(hwnd, title, sizeof(title)) > 0) {
                ctx->title = title;
                return FALSE; // stop
            }
        }
        return TRUE;
    }, reinterpret_cast<LPARAM>(&context));
    return context.title;
}

struct JavaProcess {
    DWORD pid;
    std::string title;
};

std::vector<JavaProcess> listJavaProcesses() {
    std::vector<JavaProcess> result;
    HANDLE snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
    if (snapshot == INVALID_HANDLE_VALUE) {
        return result;
    }
    PROCESSENTRY32 entry{};
    entry.dwSize = sizeof(entry);
    if (Process32First(snapshot, &entry)) {
        do {
            if (_stricmp(entry.szExeFile, "javaw.exe") == 0 || _stricmp(entry.szExeFile, "java.exe") == 0) {
                result.push_back({entry.th32ProcessID, windowTitleForPid(entry.th32ProcessID)});
            }
        } while (Process32Next(snapshot, &entry));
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
    WaitForSingleObject(pi.hProcess, INFINITE);
    DWORD exitCode = 1;
    GetExitCodeProcess(pi.hProcess, &exitCode);
    CloseHandle(pi.hProcess);
    CloseHandle(pi.hThread);
    if (exitCode != 0) {
        std::fprintf(stderr, "attach helper exited with code %lu\n", exitCode);
        return 1;
    }
    std::printf("Agent attached to pid %lu\n", pid);
    return 0;
}

// Finds the Minecraft window by title ("Minecraft* 1.21.8" in dev,
// "Minecraft 1.21.8" in production) and returns its process id.
DWORD findMinecraftByWindow() {
    struct Search {
        DWORD pid = 0;
    } search;
    EnumWindows([](HWND hwnd, LPARAM lParam) -> BOOL {
        if (!IsWindowVisible(hwnd)) {
            return TRUE;
        }
        char title[256];
        if (GetWindowTextA(hwnd, title, sizeof(title)) > 0 && std::strncmp(title, "Minecraft", 9) == 0) {
            auto* search = reinterpret_cast<Search*>(lParam);
            GetWindowThreadProcessId(hwnd, &search->pid);
            return search->pid == 0 ? TRUE : FALSE; // stop once found
        }
        return TRUE;
    }, reinterpret_cast<LPARAM>(&search));
    return search.pid;
}

// Fallback: returns the pid if exactly one java process is running.
DWORD findSingleJavaProcess() {
    std::vector<JavaProcess> processes = listJavaProcesses();
    if (processes.size() > 1) {
        std::fprintf(stderr, "Multiple java processes running; pass the pid explicitly\n");
        return 0;
    }
    return processes.size() == 1 ? processes[0].pid : 0;
}

DWORD findMinecraftProcess() {
    DWORD pid = findMinecraftByWindow();
    if (pid != 0) {
        return pid;
    }
    return findSingleJavaProcess();
}

int manualMap(HANDLE process, DWORD pid, const std::string& dllPath, const std::string& mode);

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

    HANDLE process = OpenProcess(PROCESS_CREATE_THREAD | PROCESS_QUERY_INFORMATION |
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
    HANDLE pipe = CreateNamedPipeA(pipeFull.c_str(), PIPE_ACCESS_INBOUND, PIPE_TYPE_BYTE | PIPE_WAIT,
                                   1, 4096, 4096, 0, nullptr);
    if (pipe == INVALID_HANDLE_VALUE) {
        std::fprintf(stderr, "CreateNamedPipe failed: error %lu\n", GetLastError());
        CloseHandle(process);
        return 1;
    }

    // remote buffer: 6-qword pointer table + the argument strings
    std::string cmd = "load";
    std::string arg1 = "true";
    std::string empty;
    const char* parts[] = {cmd.c_str(), dllPath.c_str(), arg1.c_str(), empty.c_str(), empty.c_str(), pipeName.c_str()};
    SIZE_T bufSize = 6 * sizeof(uintptr_t);
    for (const char* part : parts) {
        bufSize += std::strlen(part) + 1;
    }
    LPVOID remoteBuf = VirtualAllocEx(process, nullptr, bufSize, MEM_COMMIT | MEM_RESERVE, PAGE_READWRITE);
    if (remoteBuf == nullptr) {
        std::fprintf(stderr, "VirtualAllocEx failed: error %lu\n", GetLastError());
        CloseHandle(pipe);
        CloseHandle(process);
        return 1;
    }
    std::vector<unsigned char> buf(bufSize, 0);
    uintptr_t strAddr = reinterpret_cast<uintptr_t>(remoteBuf) + 6 * sizeof(uintptr_t);
    SIZE_T off = 6 * sizeof(uintptr_t);
    for (int i = 0; i < 6; i++) {
        *reinterpret_cast<uintptr_t*>(buf.data() + i * sizeof(uintptr_t)) = strAddr;
        size_t len = std::strlen(parts[i]) + 1;
        std::memcpy(buf.data() + off, parts[i], len);
        strAddr += len;
        off += len;
    }
    if (!WriteProcessMemory(process, remoteBuf, buf.data(), bufSize, nullptr)) {
        std::fprintf(stderr, "WriteProcessMemory failed: error %lu\n", GetLastError());
        CloseHandle(pipe);
        CloseHandle(process);
        return 1;
    }
    uintptr_t* table = reinterpret_cast<uintptr_t*>(buf.data());
    uintptr_t cmdAddr = table[0];
    uintptr_t arg0Addr = table[1];
    uintptr_t arg1Addr = table[2];
    uintptr_t arg2Addr = table[3];
    uintptr_t arg3Addr = table[4];
    uintptr_t pipeAddr = table[5];

    // shellcode: JVM_EnqueueOperation(cmd, arg0, arg1, arg2, arg3, pipename)
    unsigned char sc[] = {
            0x48, 0x83, 0xEC, 0x38,                         // sub rsp, 0x38
            0x48, 0xB9, 0, 0, 0, 0, 0, 0, 0, 0,             // mov rcx, <cmd>      @6
            0x48, 0xBA, 0, 0, 0, 0, 0, 0, 0, 0,             // mov rdx, <arg0>     @16
            0x49, 0xB8, 0, 0, 0, 0, 0, 0, 0, 0,             // mov r8, <arg1>      @26
            0x49, 0xB9, 0, 0, 0, 0, 0, 0, 0, 0,             // mov r9, <arg2>      @36
            0x48, 0xB8, 0, 0, 0, 0, 0, 0, 0, 0,             // mov rax, <arg3>     @46
            0x48, 0x89, 0x44, 0x24, 0x20,                   // mov [rsp+0x20], rax
            0x48, 0xB8, 0, 0, 0, 0, 0, 0, 0, 0,             // mov rax, <pipe>     @61
            0x48, 0x89, 0x44, 0x24, 0x28,                   // mov [rsp+0x28], rax
            0x48, 0xB8, 0, 0, 0, 0, 0, 0, 0, 0,             // mov rax, <func>     @76
            0xFF, 0xD0,                                     // call rax
            0x48, 0x83, 0xC4, 0x38,                         // add rsp, 0x38
            0xC3,                                           // ret
    };
    *reinterpret_cast<uintptr_t*>(sc + 6) = cmdAddr;
    *reinterpret_cast<uintptr_t*>(sc + 16) = arg0Addr;
    *reinterpret_cast<uintptr_t*>(sc + 26) = arg1Addr;
    *reinterpret_cast<uintptr_t*>(sc + 36) = arg2Addr;
    *reinterpret_cast<uintptr_t*>(sc + 46) = arg3Addr;
    *reinterpret_cast<uintptr_t*>(sc + 61) = pipeAddr;
    *reinterpret_cast<uintptr_t*>(sc + 76) = remoteFunc;

    LPVOID remoteStub = VirtualAllocEx(process, nullptr, sizeof(sc), MEM_COMMIT | MEM_RESERVE,
                                       PAGE_EXECUTE_READWRITE);
    if (remoteStub == nullptr ||
        !WriteProcessMemory(process, remoteStub, sc, sizeof(sc), nullptr)) {
        std::fprintf(stderr, "write shellcode failed: error %lu\n", GetLastError());
        CloseHandle(pipe);
        CloseHandle(process);
        return 1;
    }

    HANDLE thread = CreateRemoteThread(process, nullptr, 0,
                                       reinterpret_cast<LPTHREAD_START_ROUTINE>(remoteStub), nullptr, 0, nullptr);
    if (thread == nullptr) {
        std::fprintf(stderr, "CreateRemoteThread failed: error %lu\n", GetLastError());
        CloseHandle(pipe);
        CloseHandle(process);
        return 1;
    }
    WaitForSingleObject(thread, INFINITE);
    DWORD threadExit = 0;
    GetExitCodeThread(thread, &threadExit);
    CloseHandle(thread);
    std::printf("enqueue thread exit: %lu (0x%lx)\n", threadExit, threadExit);

    // read the attach listener's status ("0\n" = success)
    if (ConnectNamedPipe(pipe, nullptr) || GetLastError() == ERROR_PIPE_CONNECTED) {
        char response[256] = {};
        DWORD read = 0;
        ReadFile(pipe, response, sizeof(response) - 1, &read, nullptr);
        std::printf("attach response: %s", response);
    }
    CloseHandle(pipe);
    VirtualFreeEx(process, remoteBuf, 0, MEM_RELEASE);
    VirtualFreeEx(process, remoteStub, 0, MEM_RELEASE);
    CloseHandle(process);
    std::printf("Agent load enqueued into pid %lu\n", pid);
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
        CloseHandle(process);
        return 1;
    }
    auto loadLibrary = reinterpret_cast<LPTHREAD_START_ROUTINE>(
            GetProcAddress(GetModuleHandleA("kernel32.dll"), "LoadLibraryA"));
    HANDLE thread = CreateRemoteThread(process, nullptr, 0, loadLibrary, remotePath, 0, nullptr);
    if (thread == nullptr) {
        std::fprintf(stderr, "CreateRemoteThread(LoadLibraryA) failed: error %lu\n", GetLastError());
        VirtualFreeEx(process, remotePath, 0, MEM_RELEASE);
        CloseHandle(process);
        return 1;
    }
    WaitForSingleObject(thread, INFINITE);
    DWORD moduleHandle = 0;
    GetExitCodeThread(thread, &moduleHandle);
    CloseHandle(thread);
    VirtualFreeEx(process, remotePath, 0, MEM_RELEASE);
    CloseHandle(process);
    if (moduleHandle == 0) {
        std::fprintf(stderr, "LoadLibraryA returned NULL in the target process\n");
        return 1;
    }
    std::printf("LoadLibrary-injected %s into pid %lu (module 0x%lx)\n", dllPath.c_str(), pid, moduleHandle);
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
    DWORD fileSize = GetFileSize(file, nullptr);
    std::vector<unsigned char> image(fileSize);
    DWORD read = 0;
    ReadFile(file, image.data(), fileSize, &read, nullptr);
    CloseHandle(file);

    auto* dos = reinterpret_cast<IMAGE_DOS_HEADER*>(image.data());
    if (fileSize < sizeof(IMAGE_DOS_HEADER) || dos->e_magic != IMAGE_DOS_SIGNATURE) {
        std::fprintf(stderr, "Not a PE file: %s\n", dllPath.c_str());
        return 1;
    }
    auto* nt = reinterpret_cast<IMAGE_NT_HEADERS64*>(image.data() + dos->e_lfanew);
    if (nt->Signature != IMAGE_NT_SIGNATURE || nt->OptionalHeader.Magic != IMAGE_NT_OPTIONAL_HDR64_MAGIC) {
        std::fprintf(stderr, "Not a 64-bit PE file: %s\n", dllPath.c_str());
        return 1;
    }

    // allocate the image in the target
    SIZE_T imageSize = nt->OptionalHeader.SizeOfImage;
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
    auto va2raw = [&](unsigned va) -> unsigned {
        auto* s = IMAGE_FIRST_SECTION(nt);
        for (WORD i = 0; i < nt->FileHeader.NumberOfSections; i++, s++) {
            if (va >= s->VirtualAddress && va < s->VirtualAddress + s->SizeOfRawData) {
                return s->PointerToRawData + (va - s->VirtualAddress);
            }
        }
        return va;
    };
    intptr_t delta = reinterpret_cast<intptr_t>(base) - static_cast<intptr_t>(nt->OptionalHeader.ImageBase);
    if (delta != 0) {
        IMAGE_DATA_DIRECTORY relocDir = nt->OptionalHeader.DataDirectory[IMAGE_DIRECTORY_ENTRY_BASERELOC];
        auto* block = reinterpret_cast<IMAGE_BASE_RELOCATION*>(image.data() + va2raw(relocDir.VirtualAddress));
        auto* blockEnd = reinterpret_cast<unsigned char*>(block) + relocDir.Size;
        while (relocDir.VirtualAddress != 0 && reinterpret_cast<unsigned char*>(block) < blockEnd && block->SizeOfBlock) {
            size_t count = (block->SizeOfBlock - sizeof(IMAGE_BASE_RELOCATION)) / sizeof(WORD);
            auto* entries = reinterpret_cast<WORD*>(block + 1);
            for (size_t i = 0; i < count; i++) {
                if ((entries[i] >> 12) == IMAGE_REL_BASED_DIR64) {
                    // patch targets are also RVAs - convert them too
                    auto* patch = reinterpret_cast<intptr_t*>(
                            image.data() + va2raw(block->VirtualAddress + (entries[i] & 0x0FFF)));
                    *patch += delta;
                }
            }
            block = reinterpret_cast<IMAGE_BASE_RELOCATION*>(reinterpret_cast<unsigned char*>(block) + block->SizeOfBlock);
        }
    }

    // imports: resolve locally (system dlls share the same base across processes)
    IMAGE_DATA_DIRECTORY importDir = nt->OptionalHeader.DataDirectory[IMAGE_DIRECTORY_ENTRY_IMPORT];
    if (importDir.VirtualAddress != 0) {
        auto* desc = reinterpret_cast<IMAGE_IMPORT_DESCRIPTOR*>(image.data() + va2raw(importDir.VirtualAddress));
        for (; desc->Name != 0; desc++) {
            const char* dllName = reinterpret_cast<const char*>(image.data() + va2raw(desc->Name));
            HMODULE lib = LoadLibraryA(dllName);
            if (lib == nullptr) {
                std::fprintf(stderr, "manualMap: cannot load import dll %s: error %lu\n", dllName, GetLastError());
                VirtualFreeEx(process, base, 0, MEM_RELEASE);
                return 1;
            }
            unsigned thunkVa = desc->OriginalFirstThunk != 0 ? desc->OriginalFirstThunk : desc->FirstThunk;
            auto* thunkRef = reinterpret_cast<IMAGE_THUNK_DATA64*>(image.data() + va2raw(thunkVa));
            auto* funcRef = reinterpret_cast<IMAGE_THUNK_DATA64*>(image.data() + va2raw(desc->FirstThunk));
            for (; thunkRef->u1.AddressOfData != 0; thunkRef++, funcRef++) {
                FARPROC proc;
                if (thunkRef->u1.Ordinal & IMAGE_ORDINAL_FLAG64) {
                    proc = GetProcAddress(lib, reinterpret_cast<const char*>(thunkRef->u1.Ordinal & 0xFFFF));
                } else {
                    auto* hint = reinterpret_cast<IMAGE_IMPORT_BY_NAME*>(image.data() + va2raw(thunkRef->u1.AddressOfData));
                    proc = GetProcAddress(lib, hint->Name);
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
    unsigned char shellcode[] = {
            0x48, 0x83, 0xEC, 0x28,                   // sub rsp, 0x28 (align + shadow space)
            0x48, 0xB9, 0, 0, 0, 0, 0, 0, 0, 0,       // mov rcx, <base>            (patch @6)
            0xBA, 0x01, 0x00, 0x00, 0x00,             // mov edx, DLL_PROCESS_ATTACH (1)
            0x49, 0xB8, 0, 0, 0, 0, 0, 0, 0, 0,       // mov r8, <path addr>        (patch @21)
            0x48, 0xB8, 0, 0, 0, 0, 0, 0, 0, 0,       // mov rax, <base+entry>      (patch @31)
            0xFF, 0xD0,                               // call rax
            0x48, 0x83, 0xC4, 0x28,                   // add rsp, 0x28
            0xC3,                                     // ret
    };
    *reinterpret_cast<uintptr_t*>(shellcode + 6) = reinterpret_cast<uintptr_t>(base);
    *reinterpret_cast<uintptr_t*>(shellcode + 31) =
            reinterpret_cast<uintptr_t>(base + nt->OptionalHeader.AddressOfEntryPoint);

    LPVOID remoteStub = VirtualAllocEx(process, nullptr, sizeof(shellcode), MEM_COMMIT | MEM_RESERVE,
                                       PAGE_EXECUTE_READWRITE);
    LPVOID remotePath = VirtualAllocEx(process, nullptr, reservedArg.size() + 1, MEM_COMMIT | MEM_RESERVE, PAGE_READWRITE);
    if (remoteStub == nullptr || remotePath == nullptr) {
        return fail("alloc shellcode/path");
    }
    *reinterpret_cast<uintptr_t*>(shellcode + 21) = reinterpret_cast<uintptr_t>(remotePath);
    if (!WriteProcessMemory(process, remoteStub, shellcode, sizeof(shellcode), nullptr) ||
        !WriteProcessMemory(process, remotePath, reservedArg.c_str(), reservedArg.size() + 1, nullptr)) {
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
    WaitForSingleObject(thread, INFINITE);
    DWORD exitCode = 0;
    GetExitCodeThread(thread, &exitCode);
    CloseHandle(thread);
    VirtualFreeEx(process, remotePath, 0, MEM_RELEASE);
    VirtualFreeEx(process, remoteStub, 0, MEM_RELEASE);

    std::printf("Manual-mapped %s into pid %lu at %p (entry thread exit %lu)\n", dllPath.c_str(), pid, base, exitCode);
    return 0;
}

// Lists all java processes with window titles and asks for a pid.
DWORD pickPidInteractively() {
    std::vector<JavaProcess> processes = listJavaProcesses();
    if (processes.empty()) {
        std::fprintf(stderr, "No javaw.exe / java.exe process found\n");
        return 0;
    }
    std::printf("\n");
    for (const JavaProcess& process : processes) {
        std::printf("  %-8lu %s\n", process.pid, process.title.empty() ? "(no title)" : process.title.c_str());
    }
    std::printf("\npid> ");
    std::string input;
    if (!std::getline(std::cin, input) || !isDigits(input.c_str())) {
        std::fprintf(stderr, "Invalid pid: %s\n", input.c_str());
        return 0;
    }
    return std::strtoul(input.c_str(), nullptr, 10);
}

int interactive() {
    DWORD pid = pickPidInteractively();
    if (pid == 0) {
        return 1;
    }
    std::printf("mode [borrow/manual/loadlib/attach] (borrow)> ");
    std::string mode;
    std::getline(std::cin, mode);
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
            pid = isDigits(argv[2]) ? std::strtoul(argv[2], nullptr, 10) : findProcessByName(argv[2]);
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
        pid = isDigits(target) ? std::strtoul(target, nullptr, 10) : findProcessByName(target);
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
