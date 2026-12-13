#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <shellapi.h>
#include <objbase.h>
#include <gdiplus.h>
#include "engine.hpp"
#include <algorithm>
#include <cerrno>
#include <cmath>
#include <limits>
#include <memory>
#include <string>
#include <thread>
#include <vector>

namespace {
constexpr UINT kProgressMessage = WM_APP + 1;
constexpr UINT kDoneMessage = WM_APP + 2;
constexpr UINT_PTR kAnimationTimer = 1;
constexpr UINT_PTR kDiscoveryTimer = 2;
constexpr int kRefreshId = 2006;
constexpr int kInjectId = 2007;
constexpr int kLogId = 2008;
constexpr int kStatusId = 2010;
constexpr int kGameListId = 2106;
constexpr int kMinimizeId = 2107;
constexpr int kCloseId = 2108;
constexpr int kDesignWidth = 758;
constexpr int kDesignHeight = 437;
constexpr COLORREF kBackground = RGB(24, 26, 25);
constexpr COLORREF kPanel = RGB(29, 33, 30);
constexpr COLORREF kText = RGB(239, 240, 239);
constexpr COLORREF kMuted = RGB(146, 154, 149);
constexpr COLORREF kAccent = RGB(14, 129, 105);
constexpr COLORREF kError = RGB(255, 125, 133);

HWND g_window{}, g_games{}, g_refresh{}, g_inject{}, g_log{}, g_statusLabel{};
HWND g_minimize{}, g_close{};
DWORD g_requestedPid{};
HFONT g_titleFont{}, g_bodyFont{}, g_smallFont{};
HBRUSH g_panelBrush{};
HBITMAP g_background{};
std::jthread g_worker;
std::vector<matictf::Target> g_targets;
bool g_busy{}, g_success{}, g_closing{};
int g_progress{};
double g_displayProgress{};
double g_scale = 1.0;
ULONGLONG g_completedAt{};
int g_backgroundWidth{}, g_backgroundHeight{};
std::wstring g_status = L"Waiting for Minecraft 1.21.11...";
std::wstring g_error;
std::filesystem::path g_logPath;

void RefreshGames();

int Scale(double value) { return static_cast<int>(std::lround(value * g_scale)); }

void UpdateStatus() {
    SetWindowTextW(g_statusLabel, g_status.c_str());
    EnableWindow(g_log, !g_logPath.empty() && !g_busy);
    InvalidateRect(g_window, nullptr, FALSE);
    InvalidateRect(g_statusLabel, nullptr, TRUE);
}

void Text(HDC dc, const std::wstring& text, RECT area, HFONT font, COLORREF color,
          UINT format = DT_CENTER | DT_VCENTER | DT_SINGLELINE | DT_NOPREFIX) {
    HGDIOBJ previous = SelectObject(dc, font);
    SetTextColor(dc, color);
    SetBkMode(dc, TRANSPARENT);
    DrawTextW(dc, text.c_str(), -1, &area, format);
    SelectObject(dc, previous);
}

void RoundedPath(Gdiplus::GraphicsPath& path, Gdiplus::RectF rect, float radius) {
    const float diameter = std::min({radius * 2, rect.Width, rect.Height});
    path.AddArc(rect.X, rect.Y, diameter, diameter, 180, 90);
    path.AddArc(rect.GetRight() - diameter, rect.Y, diameter, diameter, 270, 90);
    path.AddArc(rect.GetRight() - diameter, rect.GetBottom() - diameter, diameter, diameter, 0, 90);
    path.AddArc(rect.X, rect.GetBottom() - diameter, diameter, diameter, 90, 90);
    path.CloseFigure();
}

void CreateBackground(int width, int height) {
    if (g_background && width == g_backgroundWidth && height == g_backgroundHeight) return;
    if (g_background) DeleteObject(g_background);
    g_background = nullptr;
    g_backgroundWidth = width;
    g_backgroundHeight = height;
    BITMAPINFO info{};
    info.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
    info.bmiHeader.biWidth = width;
    info.bmiHeader.biHeight = -height;
    info.bmiHeader.biPlanes = 1;
    info.bmiHeader.biBitCount = 32;
    info.bmiHeader.biCompression = BI_RGB;
    void* storage = nullptr;
    g_background = CreateDIBSection(nullptr, &info, DIB_RGB_COLORS, &storage, nullptr, 0);
    if (!g_background) return;
    auto* pixels = static_cast<DWORD*>(storage);
    for (int y = 0; y < height; ++y) {
        const double vertical = std::pow(static_cast<double>(y) / std::max(1, height - 1), 1.4);
        for (int x = 0; x < width; ++x) {
            const double shade = std::pow(static_cast<double>(x) / std::max(1, width - 1), 2.5) * vertical;
            const DWORD red = static_cast<DWORD>(24 - 8 * shade);
            const DWORD green = static_cast<DWORD>(26 + 7 * shade);
            const DWORD blue = static_cast<DWORD>(25 + 2 * shade);
            pixels[y * width + x] = (red << 16) | (green << 8) | blue;
        }
    }
}

void Layout() {
    RECT area{};
    GetClientRect(g_window, &area);
    if (area.right <= 0 || area.bottom <= 0) return;
    g_scale = static_cast<double>(area.right) / kDesignWidth;
    if (area.right != g_backgroundWidth || area.bottom != g_backgroundHeight) {
        for (HFONT font : {g_titleFont, g_bodyFont, g_smallFont}) if (font) DeleteObject(font);
        auto font = [](int size) {
            return CreateFontW(-Scale(size), 0, 0, 0, FW_NORMAL, FALSE, FALSE, FALSE, DEFAULT_CHARSET,
                OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS, ANTIALIASED_QUALITY, DEFAULT_PITCH, L"Segoe UI");
        };
        g_titleFont = font(28);
        g_bodyFont = font(14);
        g_smallFont = font(12);
        for (HWND control : {g_refresh, g_inject, g_log, g_games, g_statusLabel, g_minimize, g_close})
            SendMessageW(control, WM_SETFONT, reinterpret_cast<WPARAM>(g_bodyFont), TRUE);
        CreateBackground(area.right, area.bottom);
        HRGN region = CreateRoundRectRgn(0, 0, area.right + 1, area.bottom + 1, Scale(20), Scale(20));
        if (region && !SetWindowRgn(g_window, region, TRUE)) DeleteObject(region);
    }
    const bool controls = !g_busy && !g_success;
    ShowWindow(g_games, controls && g_targets.size() > 1 ? SW_SHOW : SW_HIDE);
    ShowWindow(g_statusLabel, controls ? SW_SHOW : SW_HIDE);
    ShowWindow(g_refresh, controls && !g_error.empty() ? SW_SHOW : SW_HIDE);
    ShowWindow(g_inject, controls && !g_targets.empty() && (!g_error.empty() || g_targets.size() > 1) ? SW_SHOW : SW_HIDE);
    ShowWindow(g_log, !g_busy && !g_logPath.empty() ? SW_SHOW : SW_HIDE);
    auto position = [](HWND control, int x, int y, int width, int height) {
        SetWindowPos(control, nullptr, Scale(x), Scale(y), Scale(width), Scale(height), SWP_NOZORDER | SWP_NOACTIVATE);
    };
    position(g_games, 154, 310, 450, 56);
    position(g_statusLabel, 100, 272, 558, 38);
    position(g_refresh, 154, 380, 112, 32);
    position(g_inject, 448, 380, 156, 32);
    position(g_log, 279, 380, 144, 32);
    position(g_minimize, 688, 12, 24, 22);
    position(g_close, 715, 12, 24, 22);
}

void BeginInjection(DWORD pid) {
    if (g_busy || g_closing) return;
    if (g_worker.joinable()) g_worker.join();
    g_busy = true;
    g_success = false;
    g_error.clear();
    g_logPath.clear();
    g_progress = 0;
    g_displayProgress = 0;
    g_completedAt = 0;
    g_status = L"Connecting to Minecraft...";
    Layout();
    UpdateStatus();
    g_worker = std::jthread([pid, window = g_window](std::stop_token cancellation) {
        auto progress = [window](int amount, const std::wstring& status) {
            auto* text = new std::wstring(status);
            if (!PostMessageW(window, kProgressMessage, amount, reinterpret_cast<LPARAM>(text))) delete text;
        };
        matictf::Result result;
        try { result = matictf::Inject(pid, progress, {}, cancellation); }
        catch (const std::exception& failure) { result = {false, matictf::Widen(failure.what()), {}}; }
        catch (...) { result = {false, L"Loading failed unexpectedly. Restart the launcher and retry.", {}}; }
        auto* reply = new matictf::Result(std::move(result));
        if (!PostMessageW(window, kDoneMessage, 0, reinterpret_cast<LPARAM>(reply))) delete reply;
    });
}

void RefreshGames() {
    if (g_busy || g_success) return;
    LRESULT selected = SendMessageW(g_games, LB_GETCURSEL, 0, 0);
    DWORD selectedPid = selected >= 0 && static_cast<size_t>(selected) < g_targets.size()
        ? g_targets[static_cast<size_t>(selected)].pid : 0;
    g_targets = matictf::FindGames();
    if (g_requestedPid) std::erase_if(g_targets, [](const auto& target) { return target.pid != g_requestedPid; });
    SendMessageW(g_games, LB_RESETCONTENT, 0, 0);
    int selection = 0;
    for (size_t index = 0; index < g_targets.size(); ++index) {
        const auto& target = g_targets[index];
        std::wstring label = target.title + L"    PID " + std::to_wstring(target.pid);
        LRESULT item = SendMessageW(g_games, LB_ADDSTRING, 0, reinterpret_cast<LPARAM>(label.c_str()));
        if (item != LB_ERR && item != LB_ERRSPACE) SendMessageW(g_games, LB_SETITEMDATA, item, target.pid);
        if (target.pid == selectedPid) selection = static_cast<int>(index);
    }
    if (!g_targets.empty()) SendMessageW(g_games, LB_SETCURSEL, selection, 0);
    if (g_error.empty()) {
        g_status = g_targets.empty() ? L"Open Minecraft Java 1.21.11. Loading starts when its window appears."
            : g_targets.size() > 1 ? L"Choose the game window to load the client into." : L"Minecraft is ready.";
    }
    Layout();
    UpdateStatus();
}

void Paint(HDC dc) {
    RECT area{};
    GetClientRect(g_window, &area);
    if (g_background) {
        HDC background = CreateCompatibleDC(dc);
        HGDIOBJ previous = SelectObject(background, g_background);
        BitBlt(dc, 0, 0, area.right, area.bottom, background, 0, 0, SRCCOPY);
        SelectObject(background, previous);
        DeleteDC(background);
    } else FillRect(dc, &area, g_panelBrush);
    {
        Gdiplus::Graphics graphics(dc);
        graphics.SetSmoothingMode(Gdiplus::SmoothingModeAntiAlias);
        graphics.ScaleTransform(static_cast<float>(g_scale), static_cast<float>(g_scale));
        Gdiplus::GraphicsPath top;
        top.AddLine(0.0f, 0.0f, 144.0f, 0.0f);
        top.AddBezier(144.0f, 0.0f, 112.0f, 57.0f, 82.0f, 172.0f, 0.0f, 172.0f);
        top.CloseFigure();
        Gdiplus::SolidBrush dark(Gdiplus::Color(255, 16, 18, 17));
        graphics.FillPath(&dark, &top);
        Gdiplus::GraphicsPath bottom;
        bottom.AddBezier(653.0f, 437.0f, 686.0f, 389.0f, 718.0f, 322.0f, 758.0f, 287.0f);
        bottom.AddLine(758.0f, 287.0f, 758.0f, 437.0f);
        bottom.CloseFigure();
        Gdiplus::SolidBrush green(Gdiplus::Color(145, 10, 31, 23));
        graphics.FillPath(&green, &bottom);
        Gdiplus::GraphicsPath outline;
        RoundedPath(outline, {0.5f, 0.5f, 757.0f, 436.0f}, 9.5f);
        Gdiplus::Pen border(Gdiplus::Color(255, 46, 54, 49), 1.0f);
        graphics.DrawPath(&border, &outline);
        Gdiplus::GraphicsPath track;
        RoundedPath(track, {265.0f, 239.0f, 228.0f, 6.0f}, 3.0f);
        Gdiplus::SolidBrush rail(Gdiplus::Color(255, 14, 19, 16));
        graphics.FillPath(&rail, &track);
        const float progress = static_cast<float>(228.0 * g_displayProgress / 100.0);
        if (progress > 0.05f) {
            Gdiplus::GraphicsPath fill;
            RoundedPath(fill, {265.0f, 239.0f, progress, 6.0f}, 3.0f);
            Gdiplus::SolidBrush accent(Gdiplus::Color(255, 14, 129, 105));
            graphics.FillPath(&accent, &fill);
        }
    }
    Text(dc, L"Matictf", {0, Scale(150), area.right, Scale(190)}, g_titleFont, kText);
}

void DrawButton(const DRAWITEMSTRUCT* item) {
    if (item->CtlID == kCloseId || item->CtlID == kMinimizeId) {
        HDC background = CreateCompatibleDC(item->hDC);
        if (g_background) {
            HGDIOBJ previous = SelectObject(background, g_background);
            BitBlt(item->hDC, 0, 0, item->rcItem.right, item->rcItem.bottom, background,
                Scale(item->CtlID == kCloseId ? 715 : 688), Scale(12), SRCCOPY);
            SelectObject(background, previous);
        } else FillRect(item->hDC, &item->rcItem, g_panelBrush);
        DeleteDC(background);
        Gdiplus::Graphics graphics(item->hDC);
        graphics.SetSmoothingMode(Gdiplus::SmoothingModeAntiAlias);
        graphics.ScaleTransform(static_cast<float>(g_scale), static_cast<float>(g_scale));
        Gdiplus::GraphicsPath box;
        RoundedPath(box, {0.0f, 0.0f, 24.0f, 22.0f}, 4.0f);
        const bool pressed = (item->itemState & ODS_SELECTED) != 0;
        Gdiplus::SolidBrush panel(Gdiplus::Color(pressed ? 255 : 150, 28, 33, 29));
        graphics.FillPath(&panel, &box);
        Gdiplus::Pen icon(Gdiplus::Color(255, 148, 155, 150), 1.35f);
        if (item->CtlID == kCloseId) {
            graphics.DrawLine(&icon, 9.0f, 8.0f, 15.0f, 14.0f);
            graphics.DrawLine(&icon, 15.0f, 8.0f, 9.0f, 14.0f);
        } else graphics.DrawLine(&icon, 8.0f, 11.0f, 16.0f, 11.0f);
        if ((item->itemState & ODS_FOCUS) != 0) {
            RECT focus = item->rcItem;
            InflateRect(&focus, -Scale(2), -Scale(2));
            DrawFocusRect(item->hDC, &focus);
        }
        return;
    }
    bool primary = item->CtlID == kInjectId;
    bool pressed = (item->itemState & ODS_SELECTED) != 0;
    HBRUSH brush = CreateSolidBrush(primary ? pressed ? RGB(69, 185, 137) : kAccent : kPanel);
    FillRect(item->hDC, &item->rcItem, brush);
    DeleteObject(brush);
    Text(item->hDC, item->CtlID == kInjectId ? L"Load into game" : item->CtlID == kRefreshId ? L"Refresh" : L"Open log",
         item->rcItem, g_bodyFont, primary ? kBackground : kText);
    if ((item->itemState & ODS_FOCUS) != 0) {
        RECT focus = item->rcItem;
        InflateRect(&focus, -4, -4);
        DrawFocusRect(item->hDC, &focus);
    }
}

LRESULT CALLBACK WindowProc(HWND window, UINT message, WPARAM wParam, LPARAM lParam) {
    switch (message) {
    case WM_CREATE: {
        g_window = window;
        g_panelBrush = CreateSolidBrush(kBackground);
        auto button = [window](const wchar_t* text, int id) {
            return CreateWindowW(L"BUTTON", text, WS_CHILD | WS_TABSTOP | BS_OWNERDRAW, 0, 0, 0, 0,
                window, reinterpret_cast<HMENU>(static_cast<INT_PTR>(id)), nullptr, nullptr);
        };
        g_refresh = button(L"Refresh", kRefreshId);
        g_inject = button(L"Load into game", kInjectId);
        g_log = button(L"Open log", kLogId);
        g_minimize = button(L"Minimize", kMinimizeId);
        g_close = button(L"Cancel and close", kCloseId);
        ShowWindow(g_minimize, SW_SHOW);
        ShowWindow(g_close, SW_SHOW);
        g_games = CreateWindowExW(0, L"LISTBOX", nullptr, WS_CHILD | WS_TABSTOP | LBS_NOTIFY | LBS_HASSTRINGS | WS_VSCROLL,
            0, 0, 0, 0, window, reinterpret_cast<HMENU>(static_cast<INT_PTR>(kGameListId)), nullptr, nullptr);
        g_statusLabel = CreateWindowW(L"STATIC", g_status.c_str(), WS_CHILD | SS_CENTER,
            0, 0, 0, 0, window, reinterpret_cast<HMENU>(static_cast<INT_PTR>(kStatusId)), nullptr, nullptr);
        RefreshGames();
        SetTimer(window, kAnimationTimer, 16, nullptr);
        SetTimer(window, kDiscoveryTimer, 1200, nullptr);
        return 0;
    }
    case WM_SIZE: if (wParam != SIZE_MINIMIZED) Layout(); return 0;
    case WM_DPICHANGED: {
        const RECT* suggested = reinterpret_cast<const RECT*>(lParam);
        SetWindowPos(window, nullptr, suggested->left, suggested->top,
            suggested->right - suggested->left, suggested->bottom - suggested->top, SWP_NOZORDER | SWP_NOACTIVATE);
        return 0;
    }
    case WM_NCHITTEST: {
        POINT point{static_cast<short>(LOWORD(lParam)), static_cast<short>(HIWORD(lParam))};
        ScreenToClient(window, &point);
        if (point.y < Scale(100) && point.x < Scale(680)) return HTCAPTION;
        return HTCLIENT;
    }
    case WM_KEYDOWN:
        if (wParam == VK_ESCAPE) { SendMessageW(window, WM_CLOSE, 0, 0); return 0; }
        break;
    case WM_TIMER:
        if (wParam == kAnimationTimer && (g_busy || g_success) && !g_closing) {
            g_displayProgress += (g_progress - g_displayProgress) * 0.14;
            if (g_success && 100 - g_displayProgress < 0.2) {
                g_displayProgress = 100;
                if (!g_completedAt) g_completedAt = GetTickCount64();
                if (GetTickCount64() - g_completedAt >= 350) { DestroyWindow(window); return 0; }
            }
            InvalidateRect(window, nullptr, FALSE);
        } else if (wParam == kDiscoveryTimer && !g_closing && !g_busy && !g_success && g_error.empty()) {
            RefreshGames();
            if (g_targets.size() == 1) BeginInjection(g_targets.front().pid);
        }
        return 0;
    case WM_COMMAND:
        if (LOWORD(wParam) == kCloseId || LOWORD(wParam) == IDCANCEL) { SendMessageW(window, WM_CLOSE, 0, 0); return 0; }
        if (LOWORD(wParam) == kMinimizeId) { ShowWindow(window, SW_MINIMIZE); return 0; }
        if (g_busy) return 0;
        switch (LOWORD(wParam)) {
        case kRefreshId: g_error.clear(); RefreshGames(); return 0;
        case kInjectId: {
            LRESULT selected = SendMessageW(g_games, LB_GETCURSEL, 0, 0);
            if (selected != LB_ERR && static_cast<size_t>(selected) < g_targets.size()) BeginInjection(g_targets[static_cast<size_t>(selected)].pid);
            return 0;
        }
        case kLogId:
            if (!g_logPath.empty()) ShellExecuteW(window, L"open", g_logPath.c_str(), nullptr, nullptr, SW_SHOWNORMAL);
            return 0;
        }
        return 0;
    case WM_DRAWITEM: DrawButton(reinterpret_cast<DRAWITEMSTRUCT*>(lParam)); return TRUE;
    case WM_CTLCOLORSTATIC:
    case WM_CTLCOLORLISTBOX: {
        HDC dc = reinterpret_cast<HDC>(wParam);
        SetTextColor(dc, g_error.empty() ? g_success ? kAccent : kMuted : kError);
        SetBkColor(dc, kBackground);
        return reinterpret_cast<LRESULT>(g_panelBrush);
    }
    case WM_ERASEBKGND: return 1;
    case WM_PRINTCLIENT: Paint(reinterpret_cast<HDC>(wParam)); return 0;
    case WM_PAINT: {
        PAINTSTRUCT paint{};
        HDC dc = BeginPaint(window, &paint);
        RECT area{};
        GetClientRect(window, &area);
        if (area.right <= 0 || area.bottom <= 0) { EndPaint(window, &paint); return 0; }
        HDC buffer = CreateCompatibleDC(dc);
        HBITMAP bitmap = CreateCompatibleBitmap(dc, area.right, area.bottom);
        HGDIOBJ old = SelectObject(buffer, bitmap);
        Paint(buffer);
        BitBlt(dc, 0, 0, area.right, area.bottom, buffer, 0, 0, SRCCOPY);
        SelectObject(buffer, old);
        DeleteObject(bitmap);
        DeleteDC(buffer);
        EndPaint(window, &paint);
        return 0;
    }
    case kProgressMessage: {
        std::unique_ptr<std::wstring> status(reinterpret_cast<std::wstring*>(lParam));
        g_progress = std::clamp(static_cast<int>(wParam), g_progress, 100);
        g_status = std::move(*status);
        UpdateStatus();
        return 0;
    }
    case kDoneMessage: {
        std::unique_ptr<matictf::Result> result(reinterpret_cast<matictf::Result*>(lParam));
        if (g_worker.joinable()) g_worker.join();
        g_busy = false;
        if (g_closing) { DestroyWindow(window); return 0; }
        g_success = result->ok;
        g_status = result->ok ? L"Client loaded. Press Right Shift in Minecraft." : result->message;
        g_error = result->ok ? L"" : result->message;
        g_logPath = result->log;
        if (result->ok) g_progress = 100;
        Layout();
        UpdateStatus();
        return 0;
    }
    case WM_CLOSE:
        if (g_busy) {
            g_closing = true;
            g_worker.request_stop();
            KillTimer(window, kDiscoveryTimer);
            ShowWindow(window, SW_HIDE);
            return 0;
        }
        DestroyWindow(window);
        return 0;
    case WM_DESTROY:
        KillTimer(window, kAnimationTimer);
        KillTimer(window, kDiscoveryTimer);
        for (HFONT font : {g_titleFont, g_bodyFont, g_smallFont}) DeleteObject(font);
        DeleteObject(g_panelBrush);
        if (g_background) DeleteObject(g_background);
        PostQuitMessage(0);
        return 0;
    }
    return DefWindowProcW(window, message, wParam, lParam);
}

int RunCommandLine(int count, wchar_t** arguments) {
    if (!GetStdHandle(STD_OUTPUT_HANDLE) || GetStdHandle(STD_OUTPUT_HANDLE) == INVALID_HANDLE_VALUE) AttachConsole(ATTACH_PARENT_PROCESS);
    HRESULT com = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
    auto progress = [](int percent, const std::wstring& message) {
        HANDLE output = GetStdHandle(STD_OUTPUT_HANDLE);
        if (!output || output == INVALID_HANDLE_VALUE) return;
        std::string line = "[" + std::to_string(percent) + "%] " + matictf::Utf8(message) + "\r\n";
        DWORD written = 0;
        WriteFile(output, line.data(), static_cast<DWORD>(line.size()), &written, nullptr);
    };
    int code = 0;
    try {
        const std::wstring operation = arguments[1];
        if (count == 2 && operation == L"--build-id") progress(100, matictf::Widen(matictf::PayloadBuild()));
        else if (count == 2 && operation == L"--list") {
            for (const auto& game : matictf::FindGames()) progress(0, std::to_wstring(game.pid) + L"\t" + game.title);
        } else if (count == 3 && operation == L"--inject") {
            const std::wstring text = arguments[2];
            wchar_t* end = nullptr;
            errno = 0;
            unsigned long value = wcstoul(text.c_str(), &end, 10);
            if (text.empty() || !std::all_of(text.begin(), text.end(), [](wchar_t ch) { return ch >= L'0' && ch <= L'9'; })
                    || errno || !end || *end || !value || value > std::numeric_limits<DWORD>::max()) {
                progress(0, L"PID must be a positive Windows process identifier.");
                code = 2;
            } else {
                matictf::Result result = matictf::Inject(static_cast<DWORD>(value), progress);
                if (!result.log.empty()) progress(result.ok ? 100 : 0, L"Log: " + result.log.wstring());
                if (!result.ok) progress(0, result.message);
                code = result.ok ? 0 : 1;
            }
        } else { progress(0, L"Usage: --inject <PID> | --list | --build-id"); code = 2; }
    } catch (const std::exception& failure) { progress(0, matictf::Widen(failure.what())); code = 1; }
    if (SUCCEEDED(com)) CoUninitialize();
    return code;
}
}

int WINAPI wWinMain(HINSTANCE instance, HINSTANCE, PWSTR, int) {
    int count = 0;
    wchar_t** arguments = CommandLineToArgvW(GetCommandLineW(), &count);
    if (arguments && count == 3 && std::wstring(arguments[1]) == L"--target") {
        wchar_t* end = nullptr;
        errno = 0;
        const std::wstring text = arguments[2];
        unsigned long value = wcstoul(text.c_str(), &end, 10);
        if (text.empty() || !std::all_of(text.begin(), text.end(), [](wchar_t ch) { return ch >= L'0' && ch <= L'9'; })
                || errno || !end || *end || !value || value > std::numeric_limits<DWORD>::max()) {
            LocalFree(arguments);
            return 2;
        }
        g_requestedPid = static_cast<DWORD>(value);
    } else if (arguments && count > 1) {
        int result = RunCommandLine(count, arguments);
        LocalFree(arguments);
        return result;
    }
    if (arguments) LocalFree(arguments);
    HRESULT com = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
    Gdiplus::GdiplusStartupInput graphicsInput;
    ULONG_PTR graphicsToken = 0;
    if (Gdiplus::GdiplusStartup(&graphicsToken, &graphicsInput, nullptr) != Gdiplus::Ok) {
        if (SUCCEEDED(com)) CoUninitialize();
        return 1;
    }
    WNDCLASSEXW type{};
    type.cbSize = sizeof(type);
    type.lpfnWndProc = WindowProc;
    type.hInstance = instance;
    type.hCursor = LoadCursorW(nullptr, MAKEINTRESOURCEW(32512));
    type.lpszClassName = L"MatictfLauncherWindow";
    if (!RegisterClassExW(&type)) { Gdiplus::GdiplusShutdown(graphicsToken); if (SUCCEEDED(com)) CoUninitialize(); return 1; }
    POINT cursor{};
    GetCursorPos(&cursor);
    MONITORINFO monitor{sizeof(MONITORINFO), {}, {}, 0};
    GetMonitorInfoW(MonitorFromPoint(cursor, MONITOR_DEFAULTTOPRIMARY), &monitor);
    const int availableWidth = monitor.rcWork.right - monitor.rcWork.left;
    const int availableHeight = monitor.rcWork.bottom - monitor.rcWork.top;
    const double scale = std::min({GetDpiForSystem() / 96.0, availableWidth * 0.85 / kDesignWidth,
        availableHeight * 0.85 / kDesignHeight});
    const int width = static_cast<int>(std::lround(kDesignWidth * scale));
    const int height = static_cast<int>(std::lround(kDesignHeight * scale));
    constexpr DWORD style = WS_POPUP | WS_SYSMENU | WS_MINIMIZEBOX | WS_CLIPCHILDREN;
    HWND window = CreateWindowExW(0, type.lpszClassName, L"Matictf Client Loader", style,
        monitor.rcWork.left + (availableWidth - width) / 2, monitor.rcWork.top + (availableHeight - height) / 2,
        width, height, nullptr, nullptr, instance, nullptr);
    if (!window) { Gdiplus::GdiplusShutdown(graphicsToken); if (SUCCEEDED(com)) CoUninitialize(); return 1; }
    ShowWindow(window, SW_SHOW);
    UpdateWindow(window);
    MSG message{};
    while (GetMessageW(&message, nullptr, 0, 0) > 0) {
        if (IsDialogMessageW(window, &message)) continue;
        TranslateMessage(&message);
        DispatchMessageW(&message);
    }
    Gdiplus::GdiplusShutdown(graphicsToken);
    if (SUCCEEDED(com)) CoUninitialize();
    return static_cast<int>(message.wParam);
}
