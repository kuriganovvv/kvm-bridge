package kvm;

public final class KeyMap {

    public static final int MOD_LCTRL = 0x01;
    public static final int MOD_LSHIFT = 0x02;
    public static final int MOD_LALT = 0x04;
    public static final int MOD_LGUI = 0x08;
    public static final int MOD_RCTRL = 0x10;
    public static final int MOD_RSHIFT = 0x20;
    public static final int MOD_RALT = 0x40;
    public static final int MOD_RGUI = 0x80;

    private KeyMap() {}

    public static int modifierBit(int vk) {
        switch (vk) {
            case 0xA2: return MOD_LCTRL;
            case 0xA3: return MOD_RCTRL;
            case 0xA0: return MOD_LSHIFT;
            case 0xA1: return MOD_RSHIFT;
            case 0xA4: return MOD_LALT;
            case 0xA5: return MOD_RALT;
            case 0x5B: return MOD_LGUI;
            case 0x5C: return MOD_RGUI;
            default:   return 0;
        }
    }

    public static boolean isModifier(int vk) {
        return modifierBit(vk) != 0;
    }

    public static int usage(int vk) {

        if (vk >= 0x41 && vk <= 0x5A) {
            return 0x04 + (vk - 0x41);
        }

        if (vk >= 0x31 && vk <= 0x39) {
            return 0x1E + (vk - 0x31);
        }
        if (vk == 0x30) {
            return 0x27;
        }

        if (vk >= 0x70 && vk <= 0x7B) {
            return 0x3A + (vk - 0x70);
        }

        if (vk >= 0x61 && vk <= 0x69) {
            return 0x59 + (vk - 0x61);
        }

        switch (vk) {
            case 0x0D: return 0x28;
            case 0x1B: return 0x29;
            case 0x08: return 0x2A;
            case 0x09: return 0x2B;
            case 0x20: return 0x2C;
            case 0xBD: return 0x2D;
            case 0xBB: return 0x2E;
            case 0xDB: return 0x2F;
            case 0xDD: return 0x30;
            case 0xDC: return 0x31;
            case 0xBA: return 0x33;
            case 0xDE: return 0x34;
            case 0xC0: return 0x35;
            case 0xBC: return 0x36;
            case 0xBE: return 0x37;
            case 0xBF: return 0x38;
            case 0x14: return 0x39;
            case 0x2C: return 0x46;
            case 0x13: return 0x48;
            case 0x2D: return 0x49;
            case 0x24: return 0x4A;
            case 0x21: return 0x4B;
            case 0x2E: return 0x4C;
            case 0x23: return 0x4D;
            case 0x22: return 0x4E;
            case 0x27: return 0x4F;
            case 0x25: return 0x50;
            case 0x28: return 0x51;
            case 0x26: return 0x52;
            case 0x90: return 0x53;
            case 0x6F: return 0x54;
            case 0x6A: return 0x55;
            case 0x6D: return 0x56;
            case 0x6B: return 0x57;
            case 0x6C: return 0x58;
            case 0x60: return 0x62;
            case 0x6E: return 0x63;
            default:   return 0;
        }
    }
}
