package kvm;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

public final class MouseRouter {
    private static final int LOGICAL_MAX = 32767;
    private static final int WHEEL_DELTA = 120;

    private final SerialLink link;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private Thread sender;
    private volatile boolean active = false;
    private volatile int width = 1920;
    private volatile int height = 1080;

    private double targetX = 959;
    private double targetY = 539;
    private double wheelAccum = 0;
    private int buttons = 0;
    private int lastSentX = -1;
    private int lastSentY = -1;
    private int lastSentButtons = -1;

    public MouseRouter(SerialLink link) {
        this.link = link;
    }

    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        sender = new Thread(this::sendLoop, "mouse-router");
        sender.setDaemon(true);
        sender.start();
    }

    public void stop() {
        running.set(false);
        Thread t = sender;
        if (t != null) {
            t.interrupt();
        }
    }

    public void setActive(boolean on) {
        this.active = on;
        if (!on) {
            reset();
        }
    }

    public boolean isActive() {
        return active;
    }

    public void setScreenSize(int w, int h) {
        if (w > 1) {
            width = w;
        }
        if (h > 1) {
            height = h;
        }
    }

    public synchronized void setTarget(double px, double py) {
        targetX = px;
        targetY = py;
    }

    public synchronized void button(int bit, boolean down) {
        if (!active) {
            return;
        }
        if (down) {
            buttons |= bit;
        } else {
            buttons &= ~bit;
        }
    }

    public synchronized void wheelDelta(int delta) {
        if (!active) {
            return;
        }
        wheelAccum += delta;
    }

    public synchronized void reset() {
        buttons = 0;
        wheelAccum = 0;
        lastSentX = -1;
        lastSentY = -1;
        lastSentButtons = -1;
    }

    private void sendLoop() {
        while (running.get()) {
            boolean sent;
            try {
                sent = flush();
            } catch (Throwable t) {
                sent = false;
            }
            LockSupport.parkNanos(sent ? 2_000_000L : 1_000_000L);
        }
    }

    private boolean flush() {
        int x;
        int y;
        int wheel;
        int b;
        synchronized (this) {
            if (!active || !link.isOpen()) {
                return false;
            }
            x = toLogical(targetX, width);
            y = toLogical(targetY, height);
            int notches = (int) (wheelAccum / WHEEL_DELTA);
            int sw = Math.max(-120, Math.min(120, notches));
            b = buttons;

            if (x == lastSentX && y == lastSentY && b == lastSentButtons && sw == 0) {
                return false;
            }

            lastSentX = x;
            lastSentY = y;
            lastSentButtons = b;
            wheelAccum -= (double) sw * WHEEL_DELTA;
            wheel = sw;
        }
        link.sendMouseAbs(b, x, y, wheel);
        return true;
    }

    public static int toLogical(double px, int size) {
        if (size <= 1) {
            return 0;
        }
        double v = px / (size - 1.0) * LOGICAL_MAX;
        if (v < 0) {
            v = 0;
        } else if (v > LOGICAL_MAX) {
            v = LOGICAL_MAX;
        }
        return (int) Math.round(v);
    }
}
