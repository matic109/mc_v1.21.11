#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include "engine.hpp"
#include "payload.generated.hpp"
#include <shlobj.h>
#include <objbase.h>
#include <algorithm>
#include <array>
#include <chrono>
#include <cstring>
#include <cwctype>
#include <fstream>
#include <map>
#include <memory>
#include <sstream>

namespace fs = std::filesystem;
namespace matictf {
namespace {
struct HandleCloser {
    void operator()(void* value) const { if (value && value != INVALID_HANDLE_VALUE) CloseHandle(value); }
};
using Handle = std::unique_ptr<void, HandleCloser>;

struct RequestPermit {
    fs::path path;
    ~RequestPermit() { DeleteFileW(path.c_str()); }
};

std::wstring ErrorText(DWORD code = GetLastError()) {
    wchar_t* buffer = nullptr;
    FormatMessageW(FORMAT_MESSAGE_ALLOCATE_BUFFER | FORMAT_MESSAGE_FROM_SYSTEM | FORMAT_MESSAGE_IGNORE_INSERTS,
                   nullptr, code, 0, reinterpret_cast<wchar_t*>(&buffer), 0, nullptr);
    std::wstring result = buffer ? buffer : L"Windows error " + std::to_wstring(code);
    if (buffer) LocalFree(buffer);
    while (!result.empty() && iswspace(result.back())) result.pop_back();
    return result;
}

std::wstring Environment(const wchar_t* name) {
    DWORD size = GetEnvironmentVariableW(name, nullptr, 0);
    if (!size) return {};
    std::wstring value(size, L'\0');
    DWORD written = GetEnvironmentVariableW(name, value.data(), size);
    if (!written || written >= size) return {};
    value.resize(written);
    return value;
}

std::string Nonce() {
    GUID guid{};
    if (FAILED(CoCreateGuid(&guid))) return {};
    constexpr char hex[] = "0123456789abcdef";
    std::string value;
    const auto* bytes = reinterpret_cast<const unsigned char*>(&guid);
    for (size_t index = 0; index < sizeof(guid); ++index) {
        value += hex[bytes[index] >> 4];
        value += hex[bytes[index] & 15];
    }
    return value;
}

bool SameFile(const fs::path& path, const unsigned char* bytes, DWORD size) {
    std::error_code error;
    if (fs::file_size(path, error) != size || error) return false;
    std::ifstream input(path, std::ios::binary);
    std::array<char, 65536> buffer{};
    DWORD offset = 0;
    while (input && offset < size) {
        auto chunk = std::min<DWORD>(size - offset, static_cast<DWORD>(buffer.size()));
        input.read(buffer.data(), chunk);
        if (input.gcount() != chunk || std::memcmp(buffer.data(), bytes + offset, chunk) != 0) return false;
        offset += chunk;
    }
    return offset == size;
}

bool WriteResource(int id, const fs::path& path, std::wstring& failure) {
    HMODULE module = GetModuleHandleW(nullptr);
    HRSRC resource = FindResourceW(module, MAKEINTRESOURCEW(id), MAKEINTRESOURCEW(10));
    if (!resource) { failure = L"The executable is missing an embedded payload. Rebuild it."; return false; }
    DWORD size = SizeofResource(module, resource);
    const auto* data = static_cast<const unsigned char*>(LockResource(LoadResource(module, resource)));
    if (!data || !size) { failure = L"The executable contains an empty payload."; return false; }
    if (SameFile(path, data, size)) return true;
    std::error_code error;
    fs::create_directories(path.parent_path(), error);
    if (error) { failure = Widen(error.message()); return false; }
    std::string nonce = Nonce();
    if (nonce.empty()) { failure = L"Could not generate a temporary filename."; return false; }
    fs::path temporary = path.wstring() + L"." + Widen(nonce) + L".tmp";
    Handle file(CreateFileW(temporary.c_str(), GENERIC_WRITE, 0, nullptr, CREATE_NEW,
                            FILE_ATTRIBUTE_NORMAL, nullptr));
    if (file.get() == INVALID_HANDLE_VALUE) { failure = ErrorText(); return false; }
    DWORD written = 0;
    bool success = WriteFile(file.get(), data, size, &written, nullptr) && written == size
        && FlushFileBuffers(file.get());
    DWORD writeError = success ? ERROR_SUCCESS : GetLastError();
    file.reset();
    if (!success) {
        DeleteFileW(temporary.c_str());
        failure = ErrorText(writeError);
        return false;
    }
    success = MoveFileExW(temporary.c_str(), path.c_str(), MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH) != FALSE;
    if (!success) {
        failure = ErrorText();
        DeleteFileW(temporary.c_str());
    }
    return success;
}

fs::path FindJdk() {
    std::vector<fs::path> candidates;
    auto configured = Environment(L"JAVA_HOME");
    if (!configured.empty()) candidates.emplace_back(configured);
    std::array<wchar_t, 32768> path{};
    for (const wchar_t* executable : {L"javac.exe", L"java.exe"}) {
        DWORD count = SearchPathW(nullptr, executable, nullptr, static_cast<DWORD>(path.size()), path.data(), nullptr);
        if (count && count < path.size()) candidates.push_back(fs::path(path.data()).parent_path().parent_path());
    }
    const auto programFiles = Environment(L"ProgramFiles");
    for (const auto& folder : {L"Eclipse Adoptium", L"Java", L"Microsoft"}) {
        std::error_code error;
        for (fs::directory_iterator it(fs::path(programFiles) / folder, error), end;
             !error && it != end; it.increment(error)) {
            candidates.push_back(it->path());
        }
    }
    for (const auto& candidate : candidates) {
        std::error_code error;
        if (!fs::is_regular_file(candidate / L"bin/java.exe", error)
                || !fs::is_regular_file(candidate / L"jmods/jdk.attach.jmod", error)) continue;
        std::ifstream release(candidate / L"release");
        std::string line;
        bool java21 = false;
        bool x64 = false;
        while (std::getline(release, line)) {
            if (!line.empty() && line.back() == '\r') line.pop_back();
            if (line.starts_with("JAVA_VERSION=\"21.") || line == "JAVA_VERSION=\"21\"") java21 = true;
            if (line == "OS_ARCH=\"amd64\"" || line == "OS_ARCH=\"x86_64\"") x64 = true;
        }
        if (java21 && x64) return candidate;
    }
    return {};
}

std::wstring Quote(const std::wstring& argument) {
    std::wstring quoted = L"\"";
    size_t slashes = 0;
    for (wchar_t character : argument) {
        if (character == L'\\') { ++slashes; continue; }
        if (character == L'\"') quoted.append(slashes * 2 + 1, L'\\');
        else quoted.append(slashes, L'\\');
        slashes = 0;
        quoted += character;
    }
    quoted.append(slashes * 2, L'\\');
    return quoted + L"\"";
}

}

std::wstring Widen(const std::string& text) {
    if (text.empty()) return {};
    int size = MultiByteToWideChar(CP_UTF8, 0, text.data(), static_cast<int>(text.size()), nullptr, 0);
    std::wstring value(size, L'\0');
    MultiByteToWideChar(CP_UTF8, 0, text.data(), static_cast<int>(text.size()), value.data(), size);
    return value;
}

std::string Utf8(const std::wstring& text) {
    if (text.empty()) return {};
    int size = WideCharToMultiByte(CP_UTF8, 0, text.data(), static_cast<int>(text.size()), nullptr, 0, nullptr, nullptr);
    std::string value(size, '\0');
    WideCharToMultiByte(CP_UTF8, 0, text.data(), static_cast<int>(text.size()), value.data(), size, nullptr, nullptr);
    return value;
}

fs::path DataDirectory() {
    auto local = Environment(L"LOCALAPPDATA");
    if (local.empty()) return {};
    return fs::path(local) / L"MatictfLauncher";
}

std::string PayloadBuild() { return kPayloadBuild; }

std::vector<Target> FindGames() {
    std::map<DWORD, std::wstring> windows;
    EnumWindows([](HWND window, LPARAM context) -> BOOL {
        if (!IsWindowVisible(window)) return TRUE;
        wchar_t title[512]{};
        GetWindowTextW(window, title, 512);
        std::wstring lowered(title);
        std::transform(lowered.begin(), lowered.end(), lowered.begin(), towlower);
        if (lowered.find(L"minecraft") == std::wstring::npos) return TRUE;
        DWORD pid = 0;
        GetWindowThreadProcessId(window, &pid);
        Handle process(OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid));
        if (!process) return TRUE;
        wchar_t path[32768]{};
        DWORD length = 32768;
        if (!QueryFullProcessImageNameW(process.get(), 0, path, &length)) return TRUE;
        std::wstring executable = fs::path(path).filename().wstring();
        std::transform(executable.begin(), executable.end(), executable.begin(), towlower);
        if (executable == L"java.exe" || executable == L"javaw.exe") {
            (*reinterpret_cast<std::map<DWORD, std::wstring>*>(context))[pid] = title;
        }
        return TRUE;
    }, reinterpret_cast<LPARAM>(&windows));
    std::vector<Target> targets;
    for (const auto& [pid, title] : windows) targets.push_back({pid, title});
    return targets;
}

Result Inject(DWORD pid, const Progress& progress, const std::string& requestedBuild, std::stop_token cancellation) {
    const auto cancelled = [] { return Result{false, L"Client loading was cancelled.", {}}; };
    if (cancellation.stop_requested()) return cancelled();
    progress(5, L"Checking the selected process");
    Handle target(OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION | SYNCHRONIZE, FALSE, pid));
    if (!target || WaitForSingleObject(target.get(), 0) != WAIT_TIMEOUT) {
        return {false, L"The selected game has exited or is not accessible. Refresh the process list.", {}};
    }
    wchar_t imagePath[32768]{};
    DWORD imageLength = static_cast<DWORD>(std::size(imagePath));
    if (!QueryFullProcessImageNameW(target.get(), 0, imagePath, &imageLength)) {
        return {false, L"The selected process path could not be read.", {}};
    }
    std::wstring imageName = fs::path(imagePath).filename().wstring();
    std::transform(imageName.begin(), imageName.end(), imageName.begin(), towlower);
    if (imageName != L"java.exe" && imageName != L"javaw.exe") {
        return {false, L"Select the Minecraft Java process, not the launcher window or another process.", {}};
    }
    BOOL wow64 = FALSE;
    if (!IsWow64Process(target.get(), &wow64) || wow64) return {false, L"Requires a 64-bit Minecraft JVM.", {}};
    progress(15, L"Locating a Java JDK with the Attach API");
    fs::path jdk = FindJdk();
    if (cancellation.stop_requested()) return cancelled();
    if (jdk.empty()) return {false, L"Install a 64-bit Java 21 JDK and set JAVA_HOME, or add its bin folder to PATH.", {}};
    fs::path data = DataDirectory();
    if (data.empty()) return {false, L"LOCALAPPDATA is unavailable; the launcher cannot create its working directory.", {}};
    std::string nonce = Nonce();
    if (nonce.empty()) return {false, L"Could not create an attachment request identifier.", {}};
    fs::path agent = data / L"payload" / Widen(kPayloadBuild) / L"matictf_attach_agent.jar";
    std::wstring failure;
    if (!WriteResource(102, agent, failure)) return {false, L"Could not extract the Java agent: " + failure, {}};
    if (cancellation.stop_requested()) return cancelled();
    progress(22, L"Unpacking the embedded client");
    if (!WriteResource(101, agent.parent_path() / L"matictf_runtime.jar", failure))
        return {false, L"Could not extract the client: " + failure, {}};
    if (cancellation.stop_requested()) return cancelled();
    std::error_code error;
    fs::create_directories(data / L"logs", error);
    if (error) return {false, L"Could not create the launcher log directory: " + Widen(error.message()), {}};
    fs::path logPath = data / L"logs" / (L"attach-" + std::to_wstring(pid) + L"-" + Widen(nonce) + L".log");
    std::ofstream log(logPath, std::ios::binary);
    if (!log) return {false, L"Could not open the attachment log for writing.", logPath};
    // The game checks this permit before activation, even if its helper has exited.
    RequestPermit permit{logPath.wstring() + L".pending"};
    Handle permitFile(CreateFileW(permit.path.c_str(), GENERIC_WRITE, FILE_SHARE_READ | FILE_SHARE_DELETE,
        nullptr, CREATE_NEW, FILE_ATTRIBUTE_NORMAL, nullptr));
    if (permitFile.get() == INVALID_HANDLE_VALUE) return {false, L"Could not create the cancellation permit: " + ErrorText(), logPath};
    permitFile.reset();
    std::stop_callback revokePermit(cancellation, [&permit] { DeleteFileW(permit.path.c_str()); });
    if (cancellation.stop_requested()) return cancelled();
    progress(30, L"Starting the Java attachment bridge");
    const fs::path java = jdk / L"bin/java.exe";
    if (!fs::is_regular_file(java, error)) return {false, L"The selected Java 21 JDK has no bin/java.exe.", logPath};

    SECURITY_ATTRIBUTES security{sizeof(SECURITY_ATTRIBUTES), nullptr, TRUE};
    HANDLE rawRead = nullptr;
    HANDLE rawWrite = nullptr;
    if (!CreatePipe(&rawRead, &rawWrite, &security, 0)) return {false, ErrorText(), logPath};
    Handle readPipe(rawRead);
    Handle writePipe(rawWrite);
    if (!SetHandleInformation(readPipe.get(), HANDLE_FLAG_INHERIT, 0)) return {false, ErrorText(), logPath};
    Handle nullInput(CreateFileW(L"NUL", GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE,
                                 &security, OPEN_EXISTING, 0, nullptr));
    if (nullInput.get() == INVALID_HANDLE_VALUE) return {false, ErrorText(), logPath};
    std::wstring command = Quote(java.wstring()) + L" --add-modules=jdk.attach -Dfile.encoding=UTF-8 -cp "
        + Quote(agent.wstring()) + L" dev.mccheat.attach.AttachmentWorker " + std::to_wstring(pid) + L" "
        + Quote(agent.wstring()) + L" " + Quote(Widen(nonce)) + L" "
        + Quote(Widen(requestedBuild.empty() ? kPayloadBuild : requestedBuild)) + L" " + Quote(permit.path.wstring());
    STARTUPINFOW startup{};
    startup.cb = sizeof(startup);
    startup.dwFlags = STARTF_USESTDHANDLES;
    startup.hStdOutput = writePipe.get();
    startup.hStdError = writePipe.get();
    startup.hStdInput = nullInput.get();
    PROCESS_INFORMATION process{};
    if (!CreateProcessW(java.c_str(), command.data(), nullptr, nullptr, TRUE, CREATE_NO_WINDOW,
                         nullptr, nullptr, &startup, &process)) return {false, ErrorText(), logPath};
    Handle worker(process.hProcess);
    Handle workerThread(process.hThread);
    writePipe.reset();
    bool acknowledged = false;
    std::wstring message;
    std::string pending;
    size_t totalBytes = 0;
    auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(45);
    bool expired = false;
    bool stopping = false;
    const std::string expectedBuild = requestedBuild.empty() ? kPayloadBuild : requestedBuild;
    auto consume = [&](std::string line) {
        if (!line.empty() && line.back() == '\r') line.pop_back();
        const size_t split = line.find('\t', 2);
        if (line.size() <= 4 || line[1] != '\t' || split == std::string::npos) return;
        const std::string detail = line.substr(split + 1);
        if (line[0] == 'P') {
            progress(line.substr(2, split - 2) == "50" ? 50 : 70, Widen(detail));
        } else if (line[0] == 'E') {
            acknowledged = false;
            message = Widen(detail);
        } else if (line[0] == 'S') {
            std::istringstream fields(detail);
            std::array<std::string, 5> values;
            for (auto& value : values) std::getline(fields, value, '|');
            const bool countValid = !values[2].empty() && values[2].size() < 6
                && std::all_of(values[2].begin(), values[2].end(), [](char ch) { return ch >= '0' && ch <= '9'; })
                && values[2] != "0";
            acknowledged = values[0] == "OK" && (values[1] == "ACTIVE" || values[1] == "ALREADY_ACTIVE")
                && countValid && values[3] == "1" && values[4] == expectedBuild && fields.eof();
            message = !acknowledged ? L"The game returned an invalid activation acknowledgement. See the log."
                : values[1] == "ALREADY_ACTIVE" ? L"The client is already active. No duplicate callbacks were registered."
                : L"Injection acknowledged by Minecraft. Press Right Shift to open the client.";
        }
    };
    for (;;) {
        if (cancellation.stop_requested() && !stopping) {
            stopping = true;
            deadline = std::min(deadline, std::chrono::steady_clock::now() + std::chrono::seconds(2));
        }
        DWORD available = 0;
        if (PeekNamedPipe(readPipe.get(), nullptr, 0, nullptr, &available, nullptr) && available) {
            std::array<char, 4096> buffer{};
            DWORD count = 0;
            if (ReadFile(readPipe.get(), buffer.data(), std::min<DWORD>(available, static_cast<DWORD>(buffer.size())), &count, nullptr)) {
                log.write(buffer.data(), count);
                totalBytes += count;
                if (totalBytes > 1024 * 1024) {
                    expired = true;
                    message = L"Attachment output exceeded its diagnostic size limit.";
                    break;
                }
                pending.append(buffer.data(), count);
                size_t newline = 0;
                while ((newline = pending.find('\n')) != std::string::npos) {
                    consume(pending.substr(0, newline));
                    pending.erase(0, newline + 1);
                }
            }
        }
        if (WaitForSingleObject(target.get(), 0) != WAIT_TIMEOUT) {
            acknowledged = false;
            message = L"The game exited before acknowledging activation.";
            break;
        }
        if (std::chrono::steady_clock::now() > deadline || totalBytes > 1024 * 1024) {
            expired = true;
            message = stopping ? L"Client loading was cancelled." : L"Attachment timed out. Check the game and the log before retrying.";
            break;
        }
        if (WaitForSingleObject(worker.get(), available ? 0 : 25) == WAIT_OBJECT_0) {
            // A signalled process may still have its last response buffered in the pipe.
            DWORD remaining = 0;
            if (PeekNamedPipe(readPipe.get(), nullptr, 0, nullptr, &remaining, nullptr) && remaining) continue;
            if (!pending.empty()) consume(pending);
            break;
        }
    }
    DWORD exitCode = 1;
    GetExitCodeProcess(worker.get(), &exitCode);
    if (exitCode == STILL_ACTIVE) {
        // Only our isolated helper is terminated; the game process is never terminated.
        TerminateProcess(worker.get(), 2);
        WaitForSingleObject(worker.get(), 2000);
    }
    bool ok = acknowledged && !expired && !stopping && exitCode == 0;
    if (acknowledged && !ok && !expired) message = L"The attachment bridge exited unexpectedly. See the log.";
    if (message.empty()) message = L"Attachment failed. Java may have disabled the Attach API; see the log.";
    if (stopping) {
        ok = false;
        message = L"Client loading was cancelled.";
    }
    if (ok) progress(100, message);
    return {ok, message, logPath};
}
}
