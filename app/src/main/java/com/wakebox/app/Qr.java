package com.wakebox.app;

import android.graphics.Bitmap;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.util.HashMap;
import java.util.Map;

/** Draws the pairing code as a QR code. The text inside is "WAKEBOX:ABCD-EFGH-JKMN"; Pairing.extract() reads it back. */
public class Qr {
    public static final String PREFIX = "WAKEBOX:";

    public static String payload(String code) {
        return PREFIX + Pairing.format(code);
    }

    /** Black-on-white square bitmap, or null if it could not be drawn. */
    public static Bitmap bitmap(String text, int px) {
        try {
            Map<EncodeHintType, Object> hints = new HashMap<EncodeHintType, Object>();
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            hints.put(EncodeHintType.MARGIN, 2);
            BitMatrix m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, px, px, hints);
            int w = m.getWidth();
            int h = m.getHeight();
            int[] pix = new int[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    pix[y * w + x] = m.get(x, y) ? 0xFF000000 : 0xFFFFFFFF;
                }
            }
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            b.setPixels(pix, 0, w, 0, 0, w, h);
            return b;
        } catch (Exception e) {
            return null;
        }
    }
}
