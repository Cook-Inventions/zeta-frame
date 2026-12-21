package com.cookinventions.zetaframe;

import java.util.ArrayList;
import java.util.List;

/**
* Wire protocol for the 480x800 four-ink (black/white/red/yellow) e-paper frame.
 *
 * Worked out by observing the Bluetooth traffic of a frame during a normal picture transfer. The complete exchange is:
 *
 *   1. Enable notifications on the Nordic UART TX characteristic (6E400003).
 *   2. One data message to RX (6E400002):  FF 01 <len:4 BE> 06 <96000 image bytes> <checksum>
 *        - len = total message length = 7 + 96000 + 1 = 96008 = 0x00017708
 *        - checksum = ((-sum(all preceding bytes)) & 0xFF) ^ 0x3C   (same rule as the commit)
 *   3. That message is streamed in 180-byte writes (write WITHOUT response, ~16 ms apart).
 *   4. Write the 7-byte commit:  FF 02 00 00 00 07 C4
 *        - checksum C4 = ((-sum(bytes[0..5])) & 0xFF) ^ 0x3C
 *
 * The frame replies with ONE notification after the commit:
 *   FF 02 00 00 00 08 <status> CB
 *     status 0x01 = image accepted (will refresh)
 *     status 0x00 = nothing valid received (rejected)
 *
 * No per-chunk framing and no compression: the image bytes are sent verbatim.
 */
public final class FrameProtocol {

    public static final int CHUNK = 180;           // bytes per BLE write, matches stock app
    public static final int IMAGE_BYTES = ImagePipeline.W * ImagePipeline.H / 4; // 96000

    private FrameProtocol() {}

    /**
     * 7-byte begin header: FF 01 <total length:4 BE> <type>. Total = 7 + image + 1 checksum.
     * The type byte is the device type from the frame's NFC tag (6 on the 480x800 four-ink frame).
     */
    public static byte[] header(int imageBytes, int type) {
        int len = 8 + imageBytes;
        return new byte[]{
                (byte) 0xFF, (byte) 0x01,
                (byte) ((len >> 24) & 0xFF), (byte) ((len >> 16) & 0xFF),
                (byte) ((len >> 8) & 0xFF), (byte) (len & 0xFF),
                (byte) type
        };
    }

    /** 7-byte commit/refresh command. */
    public static byte[] commit() {
        byte[] c = { (byte) 0xFF, 0x02, 0x00, 0x00, 0x00, 0x07, 0x00 };
        c[6] = checksum(c, 0, 6);
        return c;                                   // -> FF 02 00 00 00 07 C4
    }

    /** checksum = ((-sum) & 0xFF) ^ 0x3C over bytes[off..off+n). */
    public static byte checksum(byte[] b, int off, int n) {
        int sum = 0;
        for (int i = 0; i < n; i++) sum += (b[i + off] & 0xFF);
        return (byte) (((-sum) & 0xFF) ^ 0x3C);
    }

    /**
     * Build the ordered list of BLE writes for one image, matching the stock app on the wire:
     * the 8-byte header is prepended to the image, that single stream is chopped into
     * {@value #CHUNK}-byte writes, and the 7-byte commit is sent as its own final write.
     */
    public static List<byte[]> buildWrites(byte[] image, int type) {
        byte[] hdr = header(image.length, type);
        byte[] stream = new byte[hdr.length + image.length + 1];   // header + image + checksum
        System.arraycopy(hdr, 0, stream, 0, hdr.length);
        System.arraycopy(image, 0, stream, hdr.length, image.length);
        stream[stream.length - 1] = checksum(stream, 0, stream.length - 1);

        List<byte[]> w = new ArrayList<>(stream.length / CHUNK + 2);
        int i = 0;
        while (i < stream.length) {
            int n = Math.min(CHUNK, stream.length - i);
            byte[] c = new byte[n];
            System.arraycopy(stream, i, c, 0, n);
            w.add(c);
            i += n;
        }
        w.add(commit());
        return w;
    }

    /** True if a notification value is the "image accepted" ack. */
    public static boolean isAccepted(byte[] v) {
        return v != null && v.length >= 7
                && (v[0] & 0xFF) == 0xFF && (v[1] & 0xFF) == 0x02 && (v[6] & 0xFF) == 0x01;
    }

    /** True if a notification value is the "rejected / nothing received" response. */
    public static boolean isRejected(byte[] v) {
        return v != null && v.length >= 7
                && (v[0] & 0xFF) == 0xFF && (v[1] & 0xFF) == 0x02 && (v[6] & 0xFF) == 0x00;
    }
}
