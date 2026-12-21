package kvm;

import java.util.ArrayList;
import java.util.List;

public final class Protocol {
    public static final int SYNC1 = 0xAA;
    public static final int SYNC2 = 0x55;

    public static final int TYPE_MOUSE = 1;
    public static final int TYPE_MODE = 2;
    public static final int TYPE_STATUS = 3;
    public static final int TYPE_BUTTON = 4;
    public static final int TYPE_HEARTBEAT = 5;
    public static final int TYPE_KEY = 6;

    public static final int MAX_PAYLOAD = 8;
    private static final int BUF_SIZE = 512;

    private Protocol() {}

    public static final class Frame {
        public final int type;
        public final byte[] payload;

        public Frame(int type, byte[] payload) {
            this.type = type;
            this.payload = payload;
        }

        @Override
        public String toString() {
            return "Frame{type=" + type + ", len=" + payload.length + "}";
        }
    }

    public static final class Status {
        public final boolean bleConnected;
        public final int pot;
        public final int ldr;
        public final int flags;

        public Status(boolean bleConnected, int pot, int ldr, int flags) {
            this.bleConnected = bleConnected;
            this.pot = pot & 0xFF;
            this.ldr = ldr & 0xFF;
            this.flags = flags & 0xFF;
        }

        public boolean advertising() {
            return (flags & 0x01) != 0;
        }

        public boolean modeB() {
            return (flags & 0x02) != 0;
        }

        public boolean hostAlive() {
            return (flags & 0x04) != 0;
        }

        public boolean keyboardSupported() {
            return (flags & 0x08) != 0;
        }

        @Override
        public String toString() {
            return "Status{ble=" + bleConnected + ", pot=" + pot + ", ldr=" + ldr
                    + ", flags=0x" + Integer.toHexString(flags) + "}";
        }
    }

    public static int crc8(byte[] data, int off, int len) {
        int crc = 0;
        for (int i = 0; i < len; i++) {
            crc ^= data[off + i] & 0xFF;
            for (int b = 0; b < 8; b++) {
                crc = ((crc & 0x80) != 0) ? ((crc << 1) ^ 0x07) : (crc << 1);
                crc &= 0xFF;
            }
        }
        return crc & 0xFF;
    }

    public static byte[] encode(int type, byte[] payload) {
        int plen = payload == null ? 0 : payload.length;
        if (plen > MAX_PAYLOAD) {
            throw new IllegalArgumentException("payload too long: " + plen);
        }
        byte[] out = new byte[2 + 1 + plen + 1];
        out[0] = (byte) SYNC1;
        out[1] = (byte) SYNC2;
        out[2] = (byte) type;
        if (plen > 0) {
            System.arraycopy(payload, 0, out, 3, plen);
        }
        out[3 + plen] = (byte) crc8(out, 2, 1 + plen);
        return out;
    }

    public static byte[] encodeMouseAbs(int buttons, int x, int y, int wheel) {
        byte[] p = new byte[6];
        p[0] = (byte) (buttons & 0x1F);
        p[1] = (byte) (x & 0xFF);
        p[2] = (byte) ((x >> 8) & 0xFF);
        p[3] = (byte) (y & 0xFF);
        p[4] = (byte) ((y >> 8) & 0xFF);
        p[5] = (byte) (wheel & 0xFF);
        return encode(TYPE_MOUSE, p);
    }

    public static byte[] encodeMode(int mode) {
        return encode(TYPE_MODE, new byte[]{(byte) (mode == 0 ? 0 : 1)});
    }

    public static byte[] encodeHeartbeat() {
        return encode(TYPE_HEARTBEAT, new byte[0]);
    }

    public static byte[] encodeKey(int modifiers, int keycode, boolean down) {
        byte[] p = new byte[]{
                (byte) (modifiers & 0xFF),
                (byte) (keycode & 0xFF),
                (byte) (down ? 1 : 0),
        };
        return encode(TYPE_KEY, p);
    }

    public static int rxPayloadLen(int type) {
        switch (type) {
            case TYPE_MOUSE:
                return 6;
            case TYPE_MODE:
                return 1;
            case TYPE_STATUS:
                return 4;
            case TYPE_BUTTON:
                return 1;
            case TYPE_HEARTBEAT:
                return 0;
            default:
                return -1;
        }
    }

    public static final class Parser {
        private final byte[] buf = new byte[BUF_SIZE];
        private int len = 0;

        public List<Frame> feed(byte[] data, int n) {
            List<Frame> out = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                push(data[i]);
                Frame f;
                while ((f = next()) != null) {
                    out.add(f);
                }
            }
            return out;
        }

        private void push(byte b) {
            if (len >= buf.length) {
                shift();
            }
            buf[len++] = b;
        }

        private Frame next() {
            while (len >= 2) {
                if ((buf[0] & 0xFF) != SYNC1) {
                    shift();
                    continue;
                }
                if ((buf[1] & 0xFF) != SYNC2) {
                    shift();
                    continue;
                }
                if (len < 3) {
                    return null;
                }

                int type = buf[2] & 0xFF;
                int plen = rxPayloadLen(type);
                if (plen < 0) {
                    shift();
                    continue;
                }

                int total = 2 + 1 + plen + 1;
                if (len < total) {
                    return null;
                }

                int expected = crc8(buf, 2, 1 + plen);
                int actual = buf[2 + 1 + plen] & 0xFF;
                if (expected == actual) {
                    byte[] payload = new byte[plen];
                    System.arraycopy(buf, 3, payload, 0, plen);
                    removePrefix(total);
                    return new Frame(type, payload);
                }

                shift();
            }
            return null;
        }

        private void shift() {
            if (len == 0) {
                return;
            }
            System.arraycopy(buf, 1, buf, 0, len - 1);
            len--;
        }

        private void removePrefix(int n) {
            if (n >= len) {
                len = 0;
                return;
            }
            System.arraycopy(buf, n, buf, 0, len - n);
            len -= n;
        }

        public void reset() {
            len = 0;
        }
    }
}
