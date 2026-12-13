#pragma once
#include <windows.h>
#include <filesystem>
#include <functional>
#include <string>
#include <stop_token>
#include <vector>

namespace matictf {
struct Target {
    DWORD pid{};
    std::wstring title;
};
struct Result {
    bool ok{};
    std::wstring message;
    std::filesystem::path log;
};
using Progress = std::function<void(int, const std::wstring&)>;

std::wstring Widen(const std::string& text);
std::string Utf8(const std::wstring& text);
std::vector<Target> FindGames();
std::filesystem::path DataDirectory();
std::string PayloadBuild();
Result Inject(DWORD pid, const Progress& progress, const std::string& expectedBuild = {},
              std::stop_token cancellation = {});
}
