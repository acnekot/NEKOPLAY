#pragma once
// Borderless always-on-top desktop floating lyrics window compatible with Windows XP SP3+.
static HWND deskWin;
static int deskOn, deskLocked, deskX = -1, deskY = -1;
static wchar_t deskMain[256], deskSub[256];
static HFONT deskFontMain, deskFontSub;
static COLORREF deskAccent = RGB(154, 175, 209);

static void deskPaint(HWND w) {
    PAINTSTRUCT ps;
    HDC target = BeginPaint(w, &ps);
    RECT r;
    GetClientRect(w, &r);
    int cw = r.right - r.left, ch = r.bottom - r.top;
    HDC mem = CreateCompatibleDC(target);
    HBITMAP bmp = CreateCompatibleBitmap(target, cw, ch);
    HGDIOBJ old = SelectObject(mem, bmp);
    SetBkMode(mem, TRANSPARENT);
    SetDCBrushColor(mem, RGB(22, 26, 33));
    FillRect(mem, &r, (HBRUSH)GetStockObject(DC_BRUSH));
    RECT bar = {0, 0, 4, ch};
    SetDCBrushColor(mem, deskAccent);
    FillRect(mem, &bar, (HBRUSH)GetStockObject(DC_BRUSH));
    RECT topBorder = {0, 0, cw, 1};
    SetDCBrushColor(mem, RGB(58, 68, 84));
    FillRect(mem, &topBorder, (HBRUSH)GetStockObject(DC_BRUSH));
    RECT botBorder = {0, ch - 1, cw, ch};
    FillRect(mem, &botBorder, (HBRUSH)GetStockObject(DC_BRUSH));
    int hasSub = deskSub[0] != 0;
    RECT rm = {14, hasSub ? 8 : 0, cw - 14, hasSub ? 44 : ch};
    SelectObject(mem, deskFontMain);
    SetTextColor(mem, RGB(242, 246, 252));
    DrawTextW(mem, deskMain[0] ? deskMain : L"NEKOPLAY Lite", -1, &rm,
              DT_SINGLELINE | DT_CENTER | DT_VCENTER | DT_END_ELLIPSIS | DT_NOPREFIX);
    if (hasSub) {
        RECT rs = {14, 42, cw - 14, ch - 6};
        SelectObject(mem, deskFontSub);
        SetTextColor(mem, deskAccent);
        DrawTextW(mem, deskSub, -1, &rs, DT_SINGLELINE | DT_CENTER | DT_VCENTER | DT_END_ELLIPSIS | DT_NOPREFIX);
    }
    BitBlt(target, 0, 0, cw, ch, mem, 0, 0, SRCCOPY);
    SelectObject(mem, old);
    DeleteObject(bmp);
    DeleteDC(mem);
    EndPaint(w, &ps);
}

static LRESULT CALLBACK deskProc(HWND w, UINT msg, WPARAM a, LPARAM b) {
    switch (msg) {
    case WM_ERASEBKGND:
        return 1;
    case WM_PAINT:
        deskPaint(w);
        return 0;
    case WM_NCHITTEST:
        return deskLocked ? HTTRANSPARENT : HTCAPTION;
    case WM_NCRBUTTONUP:
    case WM_RBUTTONUP:
        deskOn = 0;
        ShowWindow(w, SW_HIDE);
        return 0;
    case WM_NCLBUTTONDBLCLK:
    case WM_LBUTTONDBLCLK: {
        HWND owner = GetWindow(w, GW_OWNER);
        if (owner) {
            if (IsIconic(owner)) ShowWindow(owner, SW_RESTORE);
            SetForegroundWindow(owner);
        }
        return 0;
    }
    case WM_EXITSIZEMOVE: {
        RECT r;
        GetWindowRect(w, &r);
        deskX = r.left;
        deskY = r.top;
        return 0;
    }
    }
    return DefWindowProcW(w, msg, a, b);
}

static void deskInit(HINSTANCE h, HWND owner) {
    WNDCLASSW wc = {0};
    wc.lpfnWndProc = deskProc;
    wc.hInstance = h;
    wc.hCursor = LoadCursorW(NULL, IDC_SIZEALL);
    wc.lpszClassName = L"NekoDeskLyric";
    RegisterClassW(&wc);
    deskFontMain = CreateFontW(-24, 0, 0, 0, 700, 0, 0, 0, DEFAULT_CHARSET, 0, 0, CLEARTYPE_QUALITY, 0,
                               L"Microsoft YaHei");
    deskFontSub = CreateFontW(-15, 0, 0, 0, 500, 0, 0, 0, DEFAULT_CHARSET, 0, 0, CLEARTYPE_QUALITY, 0,
                              L"Microsoft YaHei");
    int sw = GetSystemMetrics(SM_CXSCREEN), sh = GetSystemMetrics(SM_CYSCREEN);
    int w = min(680, sw - 40), hh = 74;
    int x = deskX >= 0 && deskX < sw - 80 ? deskX : (sw - w) / 2;
    int y = deskY >= 0 && deskY < sh - 40 ? deskY : sh - 134;
    DWORD ex = WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_LAYERED | (deskLocked ? WS_EX_TRANSPARENT : 0);
    deskWin = CreateWindowExW(ex, wc.lpszClassName, L"NEKOPLAY 桌面歌词", WS_POPUP, x, y, w, hh, owner, NULL, h, NULL);
    if (deskWin) {
        SetLayeredWindowAttributes(deskWin, 0, 224, LWA_ALPHA);
        if (deskOn) ShowWindow(deskWin, SW_SHOWNOACTIVATE);
    }
}

static void deskSetLock(int locked) {
    deskLocked = !!locked;
    if (!deskWin) return;
    LONG ex = GetWindowLongW(deskWin, GWL_EXSTYLE);
    if (deskLocked)
        ex |= WS_EX_TRANSPARENT;
    else
        ex &= ~WS_EX_TRANSPARENT;
    SetWindowLongW(deskWin, GWL_EXSTYLE, ex);
}

static void deskShow(int show) {
    deskOn = !!show;
    if (deskWin) ShowWindow(deskWin, deskOn ? SW_SHOWNOACTIVATE : SW_HIDE);
}

static void deskUpdate(const wchar_t *mainLine, const wchar_t *subLine, COLORREF accent) {
    if (!deskWin) return;
    const wchar_t *m = mainLine ? mainLine : L"";
    const wchar_t *s = subLine ? subLine : L"";
    if (!wcscmp(deskMain, m) && !wcscmp(deskSub, s) && deskAccent == accent) return;
    lstrcpynW(deskMain, m, 256);
    lstrcpynW(deskSub, s, 256);
    deskAccent = accent;
    if (deskOn) InvalidateRect(deskWin, NULL, FALSE);
}

static void deskClose(void) {
    if (deskWin) DestroyWindow(deskWin);
    deskWin = NULL;
    if (deskFontMain) DeleteObject(deskFontMain);
    if (deskFontSub) DeleteObject(deskFontSub);
}
