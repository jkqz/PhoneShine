package phoneshine.core;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** A USB-style game controller for Linux's /dev/uhid, laid out like an Xbox 360 pad so games know it. */
public final class HidPad {
    static final int[] DESCRIPTOR = {
        0x05, 0x01, 0x09, 0x05, 0xA1, 0x01, 0xA1, 0x00,             // Generic Desktop, Gamepad
        0x09, 0x30, 0x09, 0x31, 0x09, 0x33, 0x09, 0x34,             // X, Y, Rx, Ry
        0x15, 0x00, 0x27, 0xFF, 0xFF, 0x00, 0x00, 0x75, 0x10, 0x95, 0x04, 0x81, 0x02,
        0x09, 0x32, 0x09, 0x35,                                     // Z, Rz: triggers
        0x15, 0x00, 0x26, 0xFF, 0x7F, 0x75, 0x10, 0x95, 0x02, 0x81, 0x02,
        0x05, 0x09, 0x19, 0x01, 0x29, 0x10, 0x15, 0x00, 0x25, 0x01, 0x95, 0x10, 0x75, 0x01, 0x81, 0x02, // 16 buttons
        0x05, 0x01, 0x09, 0x39, 0x15, 0x01, 0x25, 0x08, 0x75, 0x04, 0x95, 0x01, 0x81, 0x42,             // hat
        0x75, 0x04, 0x95, 0x01, 0x81, 0x03,                         // padding
        0xC0, 0xC0 };
    // Vita bit to HID button number, in the order Linux gives gamepads: A B C X Y Z L1 R1 L2 R2 Select Start Mode L3 R3
    private static final int[][] MAP = { { Pad.CROSS, 0 }, { Pad.CIRCLE, 1 }, { Pad.SQUARE, 3 }, { Pad.TRIANGLE, 4 },
        { Pad.L1, 6 }, { Pad.R1, 7 }, { Pad.SELECT, 10 }, { Pad.START, 11 }, { Pad.L3, 13 }, { Pad.R3, 14 } };

    public static byte[] createEvent() {
        ByteBuffer b = ByteBuffer.allocate(280 + DESCRIPTOR.length).order(ByteOrder.nativeOrder());
        b.putInt(11); // UHID_CREATE2
        b.put("PhoneShine Controller".getBytes());
        b.position(260);
        b.putShort((short) DESCRIPTOR.length).putShort((short) 6); // BUS_VIRTUAL
        b.putInt(0x045e).putInt(0x028e).putInt(0).putInt(0);
        for (int d : DESCRIPTOR) b.put((byte) d);
        return b.array();
    }

    public static byte[] report(int buttons, int lx, int ly, int rx, int ry) {
        ByteBuffer b = ByteBuffer.allocate(15).order(ByteOrder.LITTLE_ENDIAN);
        for (int v : new int[] { lx, ly, rx, ry }) b.putShort((short) Math.round((Pad.axis(v) + 1) * 32767.5f));
        b.putShort((short) ((buttons & Pad.L2) != 0 ? 32767 : 0));
        b.putShort((short) ((buttons & Pad.R2) != 0 ? 32767 : 0));
        int out = 0;
        for (int[] m : MAP) if ((buttons & m[0]) != 0) out |= 1 << m[1];
        b.putShort((short) out);
        int x = ((buttons & Pad.RIGHT) != 0 ? 1 : 0) - ((buttons & Pad.LEFT) != 0 ? 1 : 0);
        int y = ((buttons & Pad.DOWN) != 0 ? 1 : 0) - ((buttons & Pad.UP) != 0 ? 1 : 0);
        b.put((byte) new int[] { 8, 1, 2, 7, 0, 3, 6, 5, 4 }[(y + 1) * 3 + x + 1]);
        return b.array();
    }

    public static byte[] inputEvent(byte[] report) {
        ByteBuffer b = ByteBuffer.allocate(6 + report.length).order(ByteOrder.nativeOrder());
        return b.putInt(12).putShort((short) report.length).put(report).array(); // UHID_INPUT2
    }
}
