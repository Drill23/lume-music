package com.adriano.lumemusic.ui.screens;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.ReaderException;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.Collections;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.NotFoundException;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.common.HybridBinarizer;

/** Decode the camera Y plane without retaining a frame or logging a pairing link. */
public final class ScreenQr {
    private ScreenQr() {}

    private static String decode(MultiFormatReader reader, LuminanceSource src) {
        try {
            return reader.decodeWithState(new BinaryBitmap(new HybridBinarizer(src))).getText();
        } catch (NotFoundException ignored) {
            return null;
        } finally {
            reader.reset();
        }
    }

    public static String read(MultiFormatReader reader, byte[] y, int w, int h) {
        LuminanceSource src = new PlanarYUVLuminanceSource(y, w, h, 0, 0, w, h, false);
        String code = decode(reader, src);
        if (code != null) return code;
        // A bright screen can make dark modules too thin. Retry with a local minimum
        // using a cross of radius 1 at preview resolution, 2 for high-res frames.
        int r = Math.min(w, h) >= 1600 ? 2 : 1;
        byte[] dark = y.clone();
        for (int row = r; row < h - r; row++) {
            for (int i = row * w + r; i < row * w + w - r; i++) {
                int v = y[i] & 255;
                for (int j = 1; j <= r; j++) {
                    v = Math.min(v, Math.min(y[i-j] & 255, y[i+j] & 255));
                    v = Math.min(v, Math.min(y[i-j*w] & 255, y[i+j*w] & 255));
                }
                dark[i] = (byte)v;
            }
        }
        code = decode(reader, new PlanarYUVLuminanceSource(dark, w, h, 0, 0, w, h, false));
        if (code != null) return code;
        // A tightly framed, square-on display can be sampled directly when
        // the pattern finder mistakes data inside the symbol for a corner.
        try {
            return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(src)),
                Collections.singletonMap(DecodeHintType.PURE_BARCODE, true)).getText();
        } catch (ReaderException ignored) {
            return decode(reader, src.invert());
        }
    }
}
