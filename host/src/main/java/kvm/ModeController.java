package kvm;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ModeController {

    public enum EdgeSide {
        RIGHT("справа от A"),
        LEFT("слева от A"),
        TOP("сверху от A"),
        BOTTOM("снизу от A");

        private final String label;

        EdgeSide(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    public interface Listener {
        void onModeChanged(boolean modeB, String reason);

        void onStatus(Protocol.Status status);

        void onLinkChanged(boolean connected, String portDescription);

        void onSettingsChanged(boolean edgeEnabled, EdgeSide side, int bWidth, int bHeight);
    }

    private static final int STATUS_TIMEOUT_MS = 1200;
    private static final int EDGE_COOLDOWN_MS = 400;
    private static final int EDGE_GRACE = 24;
    private static final int ENTRY_QUIET_MS = 300;

    private final SerialLink link = new SerialLink();
    private final MouseRouter router = new MouseRouter(link);
    private final WindowsInput input;
    private final ScheduledExecutorService ticker =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "kvm-ticker");
                t.setDaemon(true);
                return t;
            });
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean connecting = new AtomicBoolean(false);

    private volatile Listener listener;
    private volatile boolean modeB = false;
    private volatile Protocol.Status status;
    private volatile SerialLink.PortInfo currentPort;
    private volatile boolean edgeEnabled = true;
    private volatile EdgeSide edgeSide = EdgeSide.RIGHT;
    private volatile int bWidth = 1920;
    private volatile int bHeight = 1080;

    private volatile double estX = 0;
    private volatile double estY = 0;
    private volatile boolean bAway = false;
    private volatile double sensitivity = 1.0;
    private volatile boolean keyboardCaptureState = false;

    private volatile long lastReturnToAMs = 0;
    private volatile long lastEnterMs = 0;
    private volatile long lastClipMs = 0;
    private volatile long lastHeartbeatMs = 0;

    private long echoMismatchSince = 0;
    private long lastModeResendMs = 0;

    private final java.util.Set<Integer> pressedModifiers =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    public ModeController() {
        this.input = new WindowsInput(new WindowsInput.Events() {
            @Override
            public void onRawMove(int dx, int dy) {
                handleRawMove(dx, dy);
            }

            @Override
            public void onButton(int bit, boolean down) {
                router.button(bit, down);
            }

            @Override
            public void onWheelDelta(int delta) {
                router.wheelDelta(delta);
            }

            @Override
            public void onHotkeyToggle() {
                toggleMode(input.getToggleHotkeyName() == null ? "горячая клавиша"
                        : input.getToggleHotkeyName());
            }

            @Override
            public void onHotkeyPanic() {
                forceToA("Ctrl+Alt+Q");
            }

            @Override
            public void onKey(int vk, boolean down) {
                handleKey(vk, down);
            }
        });
        estX = 959;
        estY = 539;
        router.setScreenSize(bWidth, bHeight);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void start() {
        input.start();
        input.awaitStarted(3000);
        router.start();
        ticker.scheduleAtFixedRate(this::tick, 100, 100, TimeUnit.MILLISECONDS);
    }

    public boolean isModeB() {
        return modeB;
    }

    public boolean isLinkOpen() {
        return link.isOpen();
    }

    public boolean isEdgeEnabled() {
        return edgeEnabled;
    }

    public EdgeSide getEdgeSide() {
        return edgeSide;
    }

    public int getBWidth() {
        return bWidth;
    }

    public int getBHeight() {
        return bHeight;
    }

    public int[] getEstimatedBCursor() {
        if (!modeB) {
            return null;
        }
        return new int[]{(int) Math.round(estX), (int) Math.round(estY)};
    }

    public String getToggleHotkeyName() {
        return input.getToggleHotkeyName();
    }

    public double getSensitivity() {
        return sensitivity;
    }

    public synchronized void toggleMode(String reason) {
        if (modeB) {
            switchToA(reason);
        } else {
            switchToB(reason);
        }
    }

    public synchronized boolean switchToB(String reason) {
        return enterB(reason, false);
    }

    private synchronized boolean enterB(String reason, boolean fromEdge) {
        if (modeB) {
            return true;
        }
        if (!canEnterB()) {
            return false;
        }

        modeB = true;
        pressedModifiers.clear();
        if (fromEdge) {
            initEntryFromEdge();
        }
        bAway = false;
        lastEnterMs = System.currentTimeMillis();
        router.setScreenSize(bWidth, bHeight);
        router.reset();
        router.setTarget(estX, estY);
        router.setActive(true);
        input.setModeB(true);
        boolean clipped = input.freezeCursor();
        link.sendMode(1);
        link.sendMouseAbs(0, MouseRouter.toLogical(estX, bWidth),
                MouseRouter.toLogical(estY, bHeight), 0);
        if (!clipped) {
        }
        notifyMode(reason);
        echoMismatchSince = 0;
        return true;
    }

    private void initEntryFromEdge() {
        int bw = Math.max(2, bWidth);
        int bh = Math.max(2, bHeight);
        int insetX = Math.max(80, (int) (bw * 0.10));
        int insetY = Math.max(80, (int) (bh * 0.10));
        double fx = 0.5;
        double fy = 0.5;
        int[] vs = input.getVirtualScreen();
        int[] pos = input.getCursorPos();
        if (vs != null && vs[2] > 1 && vs[3] > 1 && pos != null) {
            fx = (pos[0] - vs[0]) / (double) (vs[2] - 1);
            fy = (pos[1] - vs[1]) / (double) (vs[3] - 1);
            fx = fx < 0 ? 0 : (fx > 1 ? 1 : fx);
            fy = fy < 0 ? 0 : (fy > 1 ? 1 : fy);
        }
        switch (edgeSide) {
            case LEFT:
                estX = bw - 1 - insetX;
                estY = fy * (bh - 1);
                break;
            case TOP:
                estX = fx * (bw - 1);
                estY = bh - 1 - insetY;
                break;
            case BOTTOM:
                estX = fx * (bw - 1);
                estY = insetY;
                break;
            case RIGHT:
            default:
                estX = insetX;
                estY = fy * (bh - 1);
                break;
        }
        lastEnterMs = System.currentTimeMillis();
    }

    public synchronized void resetBCursor(String source) {
        estX = (Math.max(2, bWidth) - 1) / 2.0;
        estY = (Math.max(2, bHeight) - 1) / 2.0;
        if (modeB) {
            router.setTarget(estX, estY);
        }
    }

    private static double clampD(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    public synchronized void switchToA(String reason) {
        boolean wasB = modeB;
        modeB = false;
        lastReturnToAMs = System.currentTimeMillis();
        router.setActive(false);
        router.reset();
        input.setModeB(false);
        input.releaseCursor();
        if (link.isOpen()) {
            link.sendMode(0);
            link.sendMouseAbs(0, MouseRouter.toLogical(estX, bWidth),
                    MouseRouter.toLogical(estY, bHeight), 0);
        }
        if (wasB) {
            releaseAllKeys();
            notifyMode(reason);
        }
        echoMismatchSince = 0;
    }

    public synchronized void forceToA(String reason) {
        if (modeB) {
            switchToA(reason);
            return;
        }
        input.releaseCursor();
        router.setActive(false);
        if (link.isOpen()) {
            link.sendMode(0);
            link.sendMouseAbs(0, MouseRouter.toLogical(estX, bWidth),
                    MouseRouter.toLogical(estY, bHeight), 0);
        }
    }

    private boolean canEnterB() {
        Protocol.Status s = status;
        if (!link.isOpen() || s == null || link.lastStatusAgeMs() > STATUS_TIMEOUT_MS) {
            return false;
        }
        return s.bleConnected;
    }

    private String whyNotReady() {
        if (!link.isOpen()) {
            return "COM-порт не открыт";
        }
        Protocol.Status s = status;
        if (s == null) {
            return "нет данных от ESP32";
        }
        if (link.lastStatusAgeMs() > STATUS_TIMEOUT_MS) {
            return "ESP32 не отвечает";
        }
        if (!s.bleConnected) {
            return "ESP32 не подключён к ноутбуку B по BLE";
        }
        return "не готово";
    }

    private void handleKey(int vk, boolean down) {
        if (!modeB) {
            return;
        }
        if (KeyMap.isModifier(vk)) {
            if (down) {
                pressedModifiers.add(vk);
            } else {
                pressedModifiers.remove(vk);
            }
            sendKey(computeModifiers(), 0, down);
            return;
        }
        int usage = KeyMap.usage(vk);
        if (usage == 0) {
            return;
        }
        sendKey(computeModifiers(), usage, down);
    }

    private int computeModifiers() {
        int m = 0;
        for (int vk : pressedModifiers) {
            m |= KeyMap.modifierBit(vk);
        }
        return m;
    }

    private void sendKey(int modifiers, int code, boolean down) {
        if (link.isOpen()) {
            link.sendKey(modifiers, code, down);
        }
    }

    private void releaseAllKeys() {
        pressedModifiers.clear();
        if (link.isOpen()) {
            link.sendKey(0, 0, false);
        }
    }

    private void handleRawMove(int dx, int dy) {
        if (modeB) {
            int bw = Math.max(2, bWidth);
            int bh = Math.max(2, bHeight);
            double sens = sensitivity;
            double sdx = dx * sens;
            double sdy = dy * sens;

            double nx = clampD(estX + sdx, 0, bw - 1);
            double ny = clampD(estY + sdy, 0, bh - 1);

            switch (edgeSide) {
                case LEFT:
                    if (nx <= bw - 1 - EDGE_GRACE) {
                        bAway = true;
                    }
                    break;
                case TOP:
                    if (ny <= bh - 1 - EDGE_GRACE) {
                        bAway = true;
                    }
                    break;
                case BOTTOM:
                    if (ny >= EDGE_GRACE) {
                        bAway = true;
                    }
                    break;
                case RIGHT:
                default:
                    if (nx >= EDGE_GRACE) {
                        bAway = true;
                    }
                    break;
            }

            boolean atReturnEdge;
            switch (edgeSide) {
                case LEFT:
                    atReturnEdge = nx >= bw - 1 && sdx > 0;
                    break;
                case TOP:
                    atReturnEdge = ny >= bh - 1 && sdy > 0;
                    break;
                case BOTTOM:
                    atReturnEdge = ny <= 0 && sdy < 0;
                    break;
                case RIGHT:
                default:
                    atReturnEdge = nx <= 0 && sdx < 0;
                    break;
            }

            estX = nx;
            estY = ny;
            router.setTarget(nx, ny);

            if (atReturnEdge && bAway && edgeEnabled
                    && System.currentTimeMillis() - lastEnterMs > ENTRY_QUIET_MS) {
                switchToA("Край экрана B (" + edgeSide.label() + ")");
            }
            return;
        }

        if (!edgeEnabled || !canEnterB()) {
            return;
        }
        if (System.currentTimeMillis() - lastReturnToAMs < EDGE_COOLDOWN_MS) {
            return;
        }
        int[] pos = input.getCursorPos();
        int[] vs = input.getVirtualScreen();
        if (pos == null || vs[2] <= 0 || vs[3] <= 0) {
            return;
        }
        int left = vs[0];
        int top = vs[1];
        int right = vs[0] + vs[2] - 1;
        int bottom = vs[1] + vs[3] - 1;

        boolean atExitEdge;
        switch (edgeSide) {
            case LEFT:
                atExitEdge = dx < 0 && pos[0] <= left + 1;
                break;
            case TOP:
                atExitEdge = dy < 0 && pos[1] <= top + 1;
                break;
            case BOTTOM:
                atExitEdge = dy > 0 && pos[1] >= bottom - 1;
                break;
            case RIGHT:
            default:
                atExitEdge = dx > 0 && pos[0] >= right - 1;
                break;
        }
        if (atExitEdge) {
            enterB("Край экрана A (" + edgeSide.label() + ")", true);
        }
    }

    private final SerialLink.Listener serialListener = new SerialLink.Listener() {
        @Override
        public void onSerialOpened(SerialLink.PortInfo port) {
            currentPort = port;
            status = null;
            modeB = false;
            input.setModeB(false);
            router.setActive(false);
            router.reset();
            input.releaseCursor();
            echoMismatchSince = 0;
            lastModeResendMs = 0;
            notifyLinkChanged(true, port.toString());
            notifyMode("COM открыт");
        }

        @Override
        public void onStatus(Protocol.Status s) {
            status = s;
            sensitivity = 0.25 + 1.75 * ((s.pot & 0xFF) / 255.0);
            boolean kb = s.keyboardSupported();
            if (kb != keyboardCaptureState) {
                keyboardCaptureState = kb;
                input.setKeyboardCapture(kb);
            }
            if (modeB && !s.bleConnected) {
                switchToA("BLE потерян");
            }
            notifyStatus(s);
        }

        @Override
        public void onButton(int buttonId) {
            handleEspButton(buttonId);
        }

        @Override
        public void onSerialError(String message) {
            Thread t = new Thread(() -> {
                link.close();
                notifyLinkChanged(false, null);
            }, "serial-error-close");
            t.setDaemon(true);
            t.start();
            forceToA("Ошибка COM");
        }
    };

    private void handleEspButton(int id) {
        switch (id) {
            case 1:
                toggleMode("Кнопка 1 (ESP32)");
                break;
            case 2:
                forceToA("Кнопка 2 (ESP32)");
                break;
            case 3:
                break;
            case 4:
                setEdgeEnabled(!edgeEnabled, "Кнопка 4 (ESP32)");
                break;
            default:
                break;
        }
    }

    public void setEdgeEnabled(boolean enabled, String source) {
        if (edgeEnabled == enabled) {
            return;
        }
        edgeEnabled = enabled;
        notifySettings();
    }

    public void setEdgeSide(EdgeSide side, String source) {
        if (side == null || edgeSide == side) {
            return;
        }
        edgeSide = side;
        notifySettings();
    }

    public void setBScreenSize(int width, int height, String source) {
        int w = Math.max(320, Math.min(7680, width));
        int h = Math.max(240, Math.min(4320, height));
        if (w == bWidth && h == bHeight) {
            return;
        }
        bWidth = w;
        bHeight = h;
        estX = clampD(estX, 0, w - 1);
        estY = clampD(estY, 0, h - 1);
        router.setScreenSize(w, h);
        if (modeB) {
            router.setTarget(estX, estY);
        }
        notifySettings();
    }

    public void connect(SerialLink.PortInfo port) {
        if (port == null) {
            return;
        }
        if (link.isOpen()) {
            return;
        }
        if (!connecting.compareAndSet(false, true)) {
            return;
        }
        Thread t = new Thread(() -> {
            try {
                if (!link.open(port, serialListener)) {
                    notifyLinkChanged(false, null);
                }
            } catch (Throwable e) {
                notifyLinkChanged(false, null);
            } finally {
                connecting.set(false);
            }
        }, "serial-connect");
        t.setDaemon(true);
        t.start();
    }

    public void disconnect() {
        switchToA("Отключение");
        link.close();
        currentPort = null;
        status = null;
        notifyLinkChanged(false, null);
    }

    private void tick() {
        if (closed.get()) {
            return;
        }
        try {
            long now = System.currentTimeMillis();

            if (link.isOpen() && now - lastHeartbeatMs >= 200) {
                lastHeartbeatMs = now;
                link.sendHeartbeat();
            }

            Protocol.Status s = status;

            if (modeB) {
                if (!link.isOpen()) {
                    switchToA("COM закрыт");
                    return;
                }
                if (!link.hasStatus() || link.lastStatusAgeMs() > STATUS_TIMEOUT_MS) {
                    switchToA("ESP32 не отвечает");
                    return;
                }
                if (s != null && !s.bleConnected) {
                    switchToA("BLE потерян");
                    return;
                }
                if (now - lastClipMs >= 300) {
                    lastClipMs = now;
                    input.reapplyClip();
                }
            }

            if (s != null && link.isOpen() && link.lastStatusAgeMs() < STATUS_TIMEOUT_MS) {
                boolean echoB = s.modeB();
                if (echoB != modeB) {
                    if (echoMismatchSince == 0) {
                        echoMismatchSince = now;
                    } else if (now - echoMismatchSince > 500 && now - lastModeResendMs > 500) {
                        lastModeResendMs = now;
                        link.sendMode(modeB ? 1 : 0);
                    }
                } else {
                    echoMismatchSince = 0;
                }
            }

            if (!link.isOpen() && currentPort != null) {
                currentPort = null;
                status = null;
                notifyLinkChanged(false, null);
            }
        } catch (Throwable t) {
        }
    }

    public void shutdown() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        ticker.shutdownNow();
        try {
            switchToA("Выход из приложения");
        } catch (Throwable ignored) {
        }
        router.stop();
        input.shutdown();
        link.close();
    }

    public boolean isClosed() {
        return closed.get();
    }

    private void notifyMode(String reason) {
        Listener l = listener;
        if (l != null) {
            try {
                l.onModeChanged(modeB, reason);
            } catch (Throwable ignored) {
            }
        }
    }

    private void notifyStatus(Protocol.Status s) {
        Listener l = listener;
        if (l != null) {
            try {
                l.onStatus(s);
            } catch (Throwable ignored) {
            }
        }
    }

    private void notifyLinkChanged(boolean connected, String port) {
        Listener l = listener;
        if (l != null) {
            try {
                l.onLinkChanged(connected, port);
            } catch (Throwable ignored) {
            }
        }
    }

    private void notifySettings() {
        Listener l = listener;
        if (l != null) {
            try {
                l.onSettingsChanged(edgeEnabled, edgeSide, bWidth, bHeight);
            } catch (Throwable ignored) {
            }
        }
    }

        }
