package kvm;

import com.fazecast.jSerialComm.SerialPort;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SerialLink {
    public interface Listener {
        void onSerialOpened(PortInfo port);

        void onStatus(Protocol.Status status);

        void onButton(int buttonId);

        void onSerialError(String message);
    }

    public static final class PortInfo {
        public final String systemName;
        public final String description;

        public PortInfo(String systemName, String description) {
            this.systemName = systemName;
            this.description = description == null ? "" : description;
        }

        @Override
        public String toString() {
            return description.isEmpty()
                    ? systemName
                    : systemName + " — " + description;
        }
    }

    private final Protocol.Parser parser = new Protocol.Parser();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Object writeLock = new Object();

    private volatile SerialPort port;
    private volatile Thread reader;
    private volatile Listener listener;
    private volatile long lastStatusMs = 0;
    private volatile boolean opened = false;

    public static List<PortInfo> listPorts() {
        List<PortInfo> out = new ArrayList<>();
        for (SerialPort p : SerialPort.getCommPorts()) {
            out.add(new PortInfo(p.getSystemPortName(), p.getDescriptivePortName()));
        }
        return out;
    }

    public static PortInfo autoDetectPort() {
        List<PortInfo> ports = listPorts();
        for (PortInfo p : ports) {
            String d = p.description.toLowerCase();
            if (d.contains("cp210") || d.contains("silicon labs")
                    || d.contains("usb to uart") || d.contains("ch340")) {
                return p;
            }
        }
        return ports.size() == 1 ? ports.get(0) : null;
    }

    public synchronized boolean open(PortInfo info, Listener listener) {
        close();
        this.listener = listener;
        this.opened = false;
        this.lastStatusMs = 0;
        this.parser.reset();

        SerialPort p = SerialPort.getCommPort(info.systemName);
        p.setComPortParameters(115200, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY);
        p.setFlowControl(SerialPort.FLOW_CONTROL_DISABLED);
        p.setComPortTimeouts(SerialPort.TIMEOUT_NONBLOCKING, 0, 0);

        if (!p.openPort()) {
            listener.onSerialError("Не удалось открыть " + info.systemName
                    + ": " + p.getLastErrorCode() + " / " + p.getLastErrorLocation());
            return false;
        }

        port = p;

        try {
            Thread.sleep(1800);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        p.flushIOBuffers();

        running.set(true);
        Thread t = new Thread(this::readLoop, "serial-reader");
        t.setDaemon(true);
        reader = t;
        t.start();

        opened = true;

        write(Protocol.encodeMode(0));
        write(Protocol.encodeHeartbeat());

        listener.onSerialOpened(info);
        return true;
    }

    private void readLoop() {
        byte[] buf = new byte[512];
        SerialPort p = port;
        if (p == null) {
            return;
        }

        while (running.get() && p.isOpen()) {
            try {
                int avail = p.bytesAvailable();
                if (avail > 0) {
                    int n = p.readBytes(buf, Math.min(buf.length, avail));
                    if (n > 0) {
                        for (Protocol.Frame f : parser.feed(buf, n)) {
                            dispatch(f);
                        }
                    }
                } else {
                    Thread.sleep(2);
                }
            } catch (Exception e) {
                if (running.get()) {
                    Listener l = listener;
                    if (l != null) {
                        l.onSerialError("Ошибка чтения COM: " + e.getMessage());
                    }
                }
                break;
            }
        }
        running.set(false);
    }

    private void dispatch(Protocol.Frame f) {
        Listener l = listener;
        if (l == null) {
            return;
        }
        if (f.type == Protocol.TYPE_STATUS && f.payload.length == 4) {
            lastStatusMs = System.currentTimeMillis();
            Protocol.Status s = new Protocol.Status(
                    f.payload[0] != 0,
                    f.payload[1] & 0xFF,
                    f.payload[2] & 0xFF,
                    f.payload[3] & 0xFF);
            l.onStatus(s);
        } else if (f.type == Protocol.TYPE_BUTTON && f.payload.length == 1) {
            l.onButton(f.payload[0] & 0xFF);
        }
    }

    public boolean isOpen() {
        SerialPort p = port;
        return opened && p != null && p.isOpen();
    }

    public String getPortName() {
        SerialPort p = port;
        return p == null ? "" : p.getSystemPortName();
    }

    public long lastStatusAgeMs() {
        long t = lastStatusMs;
        return t == 0 ? Long.MAX_VALUE : System.currentTimeMillis() - t;
    }

    public boolean hasStatus() {
        return lastStatusMs != 0;
    }

    public void sendMouseAbs(int buttons, int x, int y, int wheel) {
        write(Protocol.encodeMouseAbs(buttons, x, y, wheel));
    }

    public void sendMode(int mode) {
        write(Protocol.encodeMode(mode));
    }

    public void sendHeartbeat() {
        write(Protocol.encodeHeartbeat());
    }

    public void sendKey(int modifiers, int keycode, boolean down) {
        write(Protocol.encodeKey(modifiers, keycode, down));
    }

    private boolean write(byte[] data) {
        synchronized (writeLock) {
            SerialPort p = port;
            if (p == null || !p.isOpen()) {
                return false;
            }
            try {
                int n = p.writeBytes(data, data.length);
                return n == data.length;
            } catch (Exception e) {

                return false;
            }
        }
    }

    public synchronized void close() {
        running.set(false);

        Thread t = reader;
        reader = null;
        if (t != null && t != Thread.currentThread()) {
            try {
                t.join(600);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        SerialPort p = port;
        port = null;
        opened = false;
        if (p != null && p.isOpen()) {
            try {
                p.closePort();
            } catch (Exception ignored) {

            }
        }
    }
}
