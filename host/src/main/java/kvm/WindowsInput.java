package kvm;

import com.sun.jna.Callback;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinDef.ATOM;
import com.sun.jna.platform.win32.WinDef.HINSTANCE;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.LPARAM;
import com.sun.jna.platform.win32.WinDef.LRESULT;
import com.sun.jna.platform.win32.WinDef.POINT;
import com.sun.jna.platform.win32.WinDef.RECT;
import com.sun.jna.platform.win32.WinDef.WPARAM;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.platform.win32.WinUser.HHOOK;
import com.sun.jna.platform.win32.WinUser.HOOKPROC;
import com.sun.jna.platform.win32.WinUser.MSG;
import com.sun.jna.platform.win32.WinUser.WNDCLASSEX;
import com.sun.jna.win32.W32APIOptions;
import com.sun.jna.ptr.IntByReference;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class WindowsInput {

    public interface Events {
        void onRawMove(int dx, int dy);

        void onButton(int bit, boolean down);

        void onWheelDelta(int delta);

        void onHotkeyToggle();

        void onHotkeyPanic();

        void onKey(int vk, boolean down);
    }

    public interface User32Ext extends User32 {
        boolean ClipCursor(RECT lpRect);

        boolean RegisterRawInputDevices(RAWINPUTDEVICE[] pRawInputDevices, int uiNumDevices, int cbSize);

        int GetRawInputData(HANDLE hRawInput, int uiCommand, Pointer pData,
                            IntByReference pcbSize, int cbSizeHeader);
    }

    public static final User32Ext USER32 = Native.load("user32", User32Ext.class, W32APIOptions.DEFAULT_OPTIONS);

    @Structure.FieldOrder({"usUsagePage", "usUsage", "dwFlags", "hwndTarget"})
    public static class RAWINPUTDEVICE extends Structure {
        public short usUsagePage;
        public short usUsage;
        public int dwFlags;
        public HWND hwndTarget;
    }

    private static final int WM_DESTROY = 0x0002;
    private static final int WM_CLOSE = 0x0010;
    private static final int WM_INPUT = 0x00FF;
    private static final int WM_MOUSEMOVE = 0x0200;
    private static final int WM_LBUTTONDOWN = 0x0201;
    private static final int WM_LBUTTONUP = 0x0202;
    private static final int WM_RBUTTONDOWN = 0x0204;
    private static final int WM_RBUTTONUP = 0x0205;
    private static final int WM_MBUTTONDOWN = 0x0207;
    private static final int WM_MBUTTONUP = 0x0208;
    private static final int WM_MOUSEWHEEL = 0x020A;
    private static final int WM_XBUTTONDOWN = 0x020B;
    private static final int WM_XBUTTONUP = 0x020C;
    private static final int WM_MOUSEHWHEEL = 0x020E;
    private static final int WM_HOTKEY = 0x0312;

    private static final int RIDEV_INPUTSINK = 0x00000100;
    private static final int RID_INPUT = 0x10000003;
    private static final int RIM_TYPEMOUSE = 0;
    private static final int MOUSE_MOVE_ABSOLUTE = 0x01;
    private static final int HID_USAGE_PAGE_GENERIC = 0x01;
    private static final int HID_USAGE_GENERIC_MOUSE = 0x02;

    private static final int WH_MOUSE_LL = 14;
    private static final int WH_KEYBOARD_LL = 13;

    private static final int WM_KEYDOWN = 0x0100;
    private static final int WM_KEYUP = 0x0101;
    private static final int WM_SYSKEYDOWN = 0x0104;
    private static final int WM_SYSKEYUP = 0x0105;
    private static final int VK_CONTROL_KEY = 0x11;
    private static final int VK_MENU_KEY = 0x12;

    public static final int HOTKEY_TOGGLE = 1;
    public static final int HOTKEY_PANIC = 2;
    public static final int HOTKEY_TOGGLE_FALLBACK = 3;
    private static final int MOD_ALT = 0x0001;
    private static final int MOD_CONTROL = 0x0002;
    private static final int MOD_NOREPEAT = 0x4000;
    private static final int VK_SCROLL = 0x91;
    private static final int VK_Q = 0x51;
    private static final int VK_S = 0x53;

    private static final int SM_XVIRTUALSCREEN = 76;
    private static final int SM_YVIRTUALSCREEN = 77;
    private static final int SM_CXVIRTUALSCREEN = 78;
    private static final int SM_CYVIRTUALSCREEN = 79;

    private static final String CLASS_NAME = "Esp32KvmInputWindow";
    private static final int RAWINPUT_HEADER_SIZE = Native.POINTER_SIZE == 8 ? 24 : 16;

    private volatile Events events;
    private volatile boolean modeB = false;
    private volatile boolean keyboardCapture = false;

    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean stopped = new AtomicBoolean(false);
    private final CountDownLatch startLatch = new CountDownLatch(1);

    private Thread thread;
    private volatile HWND hwnd;
    private HHOOK hook;
    private HHOOK keyboardHook;
    private HINSTANCE hInstance;
    private WNDCLASSEX wndClass;
    private WindowProc windowProc;
    private MouseHookProc hookProc;
    private KeyboardHookProc keyboardHookProc;
    private HOOKPROC hookProcRef;
    private HOOKPROC keyboardHookProcRef;
    private Callback windowProcRef;

    private volatile boolean hookOk = false;
    private volatile boolean keyboardHookOk = false;
    private volatile boolean rawInputOk = false;
    private volatile boolean hotkeyToggleOk = false;
    private volatile boolean hotkeyToggleFallbackUsed = false;
    private volatile boolean hotkeyPanicOk = false;
    private volatile String startupError = "";

    private volatile int clipX = -1;
    private volatile int clipY = -1;

    public WindowsInput(Events events) {
        this.events = events;
    }

    public void setModeB(boolean b) {
        this.modeB = b;
    }

    public void setKeyboardCapture(boolean on) {
        this.keyboardCapture = on;
    }

    public boolean isModeB() {
        return modeB;
    }

    public String getToggleHotkeyName() {
        if (!hotkeyToggleOk) {
            return null;
        }
        return hotkeyToggleFallbackUsed ? "Ctrl+Alt+S" : "Scroll Lock";
    }

    public void start() {
        if (!started.compareAndSet(false, true)) {
            return;
        }
        thread = new Thread(this::runWindowThread, "win-input");
        thread.setDaemon(true);
        thread.start();
    }

    public boolean awaitStarted(long timeoutMs) {
        try {
            return startLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void runWindowThread() {
        try {
            hInstance = Kernel32.INSTANCE.GetModuleHandle(null);
            windowProc = new WindowProc();
            windowProcRef = windowProc;

            wndClass = new WNDCLASSEX();
            wndClass.cbSize = wndClass.size();
            wndClass.style = 0;
            wndClass.lpfnWndProc = windowProc;
            wndClass.cbClsExtra = 0;
            wndClass.cbWndExtra = 0;
            wndClass.hInstance = hInstance;
            wndClass.hIcon = null;
            wndClass.hCursor = null;
            wndClass.hbrBackground = null;
            wndClass.lpszMenuName = null;
            wndClass.lpszClassName = CLASS_NAME;
            wndClass.hIconSm = null;
            wndClass.write();

            ATOM atom = USER32.RegisterClassEx(wndClass);
            if (atom == null || atom.intValue() == 0) {
                startupError = "RegisterClassEx failed, error=" + Native.getLastError();
                return;
            }

            HWND h = USER32.CreateWindowEx(0, CLASS_NAME, "ESP32 KVM Input", 0,
                    0, 0, 0, 0, null, null, hInstance, null);
            if (h == null || Pointer.nativeValue(h.getPointer()) == 0) {
                startupError = "CreateWindowEx failed, error=" + Native.getLastError();
                return;
            }
            hwnd = h;

            RAWINPUTDEVICE[] rid = (RAWINPUTDEVICE[]) new RAWINPUTDEVICE().toArray(1);
            rid[0].usUsagePage = (short) HID_USAGE_PAGE_GENERIC;
            rid[0].usUsage = (short) HID_USAGE_GENERIC_MOUSE;
            rid[0].dwFlags = RIDEV_INPUTSINK;
            rid[0].hwndTarget = h;
            rawInputOk = USER32.RegisterRawInputDevices(rid, 1, rid[0].size());

            hookProc = new MouseHookProc();
            hookProcRef = hookProc;
            hook = USER32.SetWindowsHookEx(WH_MOUSE_LL, hookProc, hInstance, 0);
            hookOk = hook != null && Pointer.nativeValue(hook.getPointer()) != 0;

            keyboardHookProc = new KeyboardHookProc();
            keyboardHookProcRef = keyboardHookProc;
            keyboardHook = USER32.SetWindowsHookEx(WH_KEYBOARD_LL, keyboardHookProc, hInstance, 0);
            keyboardHookOk = keyboardHook != null
                    && Pointer.nativeValue(keyboardHook.getPointer()) != 0;

            hotkeyToggleOk = USER32.RegisterHotKey(h, HOTKEY_TOGGLE, MOD_NOREPEAT, VK_SCROLL);
            hotkeyToggleFallbackUsed = false;
            if (!hotkeyToggleOk) {

                hotkeyToggleOk = USER32.RegisterHotKey(h, HOTKEY_TOGGLE_FALLBACK,
                        MOD_CONTROL | MOD_ALT | MOD_NOREPEAT, VK_S);
                hotkeyToggleFallbackUsed = hotkeyToggleOk;
            }
            hotkeyPanicOk = USER32.RegisterHotKey(h, HOTKEY_PANIC,
                    MOD_CONTROL | MOD_ALT | MOD_NOREPEAT, VK_Q);

            startLatch.countDown();

            MSG msg = new MSG();
            int r;
            while ((r = USER32.GetMessage(msg, null, 0, 0)) > 0) {
                USER32.TranslateMessage(msg);
                USER32.DispatchMessage(msg);
            }
        } catch (Throwable t) {
            startupError = "window thread: " + t;
        } finally {
            cleanupNative();
            startLatch.countDown();
        }
    }

    private void cleanupNative() {
        try {
            if (hook != null && hookOk) {
                USER32.UnhookWindowsHookEx(hook);
            }
            if (keyboardHook != null && keyboardHookOk) {
                USER32.UnhookWindowsHookEx(keyboardHook);
            }
        } catch (Throwable ignored) {
        }
        hookOk = false;
        keyboardHookOk = false;
        try {
            HWND h = hwnd;
            if (h != null) {
                USER32.UnregisterHotKey(h.getPointer(), HOTKEY_TOGGLE);
                USER32.UnregisterHotKey(h.getPointer(), HOTKEY_TOGGLE_FALLBACK);
                USER32.UnregisterHotKey(h.getPointer(), HOTKEY_PANIC);
            }
        } catch (Throwable ignored) {
        }
        hotkeyToggleOk = false;
        hotkeyToggleFallbackUsed = false;
        hotkeyPanicOk = false;
        try {
            releaseCursor();
        } catch (Throwable ignored) {
        }
    }

    public void shutdown() {
        if (!stopped.compareAndSet(false, true)) {
            return;
        }
        try {
            startLatch.await(2, TimeUnit.SECONDS);
            HWND h = hwnd;
            if (h != null && thread != null && thread.isAlive()) {
                USER32.PostMessage(h, WM_CLOSE, new WPARAM(0), new LPARAM(0));
                thread.join(1500);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        releaseCursor();
    }

    public boolean freezeCursor() {
        POINT p = new POINT();
        if (!USER32.GetCursorPos(p)) {
            return false;
        }
        clipX = p.x;
        clipY = p.y;
        return applyClip();
    }

    public boolean reapplyClip() {
        if (clipX < 0) {
            return false;
        }
        return applyClip();
    }

    private boolean applyClip() {
        RECT r = new RECT();
        r.left = clipX;
        r.top = clipY;
        r.right = clipX + 1;
        r.bottom = clipY + 1;
        return USER32.ClipCursor(r);
    }

    public void releaseCursor() {
        clipX = -1;
        clipY = -1;
        try {
            USER32.ClipCursor(null);
        } catch (Throwable ignored) {
        }
    }

    public int[] getCursorPos() {
        POINT p = new POINT();
        if (!USER32.GetCursorPos(p)) {
            return null;
        }
        return new int[]{p.x, p.y};
    }

    public int[] getVirtualScreen() {
        return new int[]{
                USER32.GetSystemMetrics(SM_XVIRTUALSCREEN),
                USER32.GetSystemMetrics(SM_YVIRTUALSCREEN),
                USER32.GetSystemMetrics(SM_CXVIRTUALSCREEN),
                USER32.GetSystemMetrics(SM_CYVIRTUALSCREEN),
        };
    }

    private void handleRawInput(LPARAM lParam) {
        Events e = events;
        if (e == null) {
            return;
        }
        HANDLE hRaw = new HANDLE(new Pointer(lParam.longValue()));
        IntByReference size = new IntByReference(0);
        int r = USER32.GetRawInputData(hRaw, RID_INPUT, null, size, RAWINPUT_HEADER_SIZE);
        int sz = size.getValue();
        if (r == -1 || sz < RAWINPUT_HEADER_SIZE + 20) {
            return;
        }
        Memory buf = new Memory(sz);
        int got = USER32.GetRawInputData(hRaw, RID_INPUT, buf, size, RAWINPUT_HEADER_SIZE);
        if (got == -1 || got < RAWINPUT_HEADER_SIZE + 20) {
            return;
        }
        int type = buf.getInt(0);
        if (type != RIM_TYPEMOUSE) {
            return;
        }

        int flags = buf.getShort(RAWINPUT_HEADER_SIZE) & 0xFFFF;
        if ((flags & MOUSE_MOVE_ABSOLUTE) != 0) {
            return;
        }
        int dx = buf.getInt(RAWINPUT_HEADER_SIZE + 12);
        int dy = buf.getInt(RAWINPUT_HEADER_SIZE + 16);
        if (dx != 0 || dy != 0) {
            e.onRawMove(dx, dy);
        }
    }

    private final class WindowProc implements Callback {
        public LRESULT callback(HWND hWnd, int msg, WPARAM wParam, LPARAM lParam) {
            try {
                if (msg == WM_INPUT) {
                    handleRawInput(lParam);

                    return USER32.DefWindowProc(hWnd, msg, wParam, lParam);
                }
                if (msg == WM_HOTKEY) {
                    int id = wParam.intValue();
                    Events e = events;
                    if (e != null) {
                        if (id == HOTKEY_TOGGLE || id == HOTKEY_TOGGLE_FALLBACK) {
                            e.onHotkeyToggle();
                        } else if (id == HOTKEY_PANIC) {
                            e.onHotkeyPanic();
                        }
                    }
                    return new LRESULT(0);
                }
                if (msg == WM_CLOSE) {
                    USER32.DestroyWindow(hWnd);
                    return new LRESULT(0);
                }
                if (msg == WM_DESTROY) {
                    USER32.PostQuitMessage(0);
                    return new LRESULT(0);
                }
            } catch (Throwable ignored) {

            }
            return USER32.DefWindowProc(hWnd, msg, wParam, lParam);
        }
    }

    private final class MouseHookProc implements HOOKPROC {
        public LRESULT callback(int nCode, WPARAM wParam, LPARAM lParam) {
            try {
                if (nCode >= 0 && modeB) {
                    Events e = events;
                    if (e != null) {
                        int msg = wParam.intValue();
                        switch (msg) {
                            case WM_MOUSEMOVE:

                                break;
                            case WM_LBUTTONDOWN:
                                e.onButton(0x01, true);
                                return new LRESULT(1);
                            case WM_LBUTTONUP:
                                e.onButton(0x01, false);
                                return new LRESULT(1);
                            case WM_RBUTTONDOWN:
                                e.onButton(0x02, true);
                                return new LRESULT(1);
                            case WM_RBUTTONUP:
                                e.onButton(0x02, false);
                                return new LRESULT(1);
                            case WM_MBUTTONDOWN:
                                e.onButton(0x04, true);
                                return new LRESULT(1);
                            case WM_MBUTTONUP:
                                e.onButton(0x04, false);
                                return new LRESULT(1);
                            case WM_XBUTTONDOWN:
                            case WM_XBUTTONUP: {

                                int mouseData = new Pointer(lParam.longValue()).getInt(8);
                                int which = (mouseData >> 16) & 0xFFFF;
                                int bit = which == 1 ? 0x08 : 0x10;
                                e.onButton(bit, msg == WM_XBUTTONDOWN);
                                return new LRESULT(1);
                            }
                            case WM_MOUSEWHEEL: {

                                int mouseData = new Pointer(lParam.longValue()).getInt(8);
                                int delta = (short) (mouseData >> 16);
                                e.onWheelDelta(delta);
                                return new LRESULT(1);
                            }
                            case WM_MOUSEHWHEEL:
                                return new LRESULT(1);
                            default:
                                break;
                        }
                    }
                }
            } catch (Throwable ignored) {

            }
            return USER32.CallNextHookEx(null, nCode, wParam, lParam);
        }
    }

    private final class KeyboardHookProc implements HOOKPROC {
        public LRESULT callback(int nCode, WPARAM wParam, LPARAM lParam) {
            try {
                if (nCode >= 0 && modeB && keyboardCapture) {
                    int msg = wParam.intValue();
                    if (msg == WM_KEYDOWN || msg == WM_SYSKEYDOWN
                            || msg == WM_KEYUP || msg == WM_SYSKEYUP) {
                        int vk = new Pointer(lParam.longValue()).getInt(0);
                        boolean down = (msg == WM_KEYDOWN || msg == WM_SYSKEYDOWN);

                        if (vk == VK_SCROLL) {
                            return USER32.CallNextHookEx(null, nCode, wParam, lParam);
                        }

                        boolean ctrlAlt = isDown(VK_CONTROL_KEY) && isDown(VK_MENU_KEY);
                        if (ctrlAlt && (vk == VK_Q || vk == VK_S)) {
                            Events e = events;
                            if (e != null && down) {
                                if (vk == VK_Q) {
                                    e.onHotkeyPanic();
                                } else {
                                    e.onHotkeyToggle();
                                }
                            }
                            return new LRESULT(1);
                        }

                        Events e = events;
                        if (e != null) {
                            e.onKey(vk, down);
                        }
                        return new LRESULT(1);
                    }
                }
            } catch (Throwable ignored) {
            }
            return USER32.CallNextHookEx(null, nCode, wParam, lParam);
        }
    }

    private boolean isDown(int vk) {
        return (USER32.GetAsyncKeyState(vk) & 0x8000) != 0;
    }
}
