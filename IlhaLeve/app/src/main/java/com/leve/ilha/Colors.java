package com.leve.ilha;

import android.graphics.Bitmap;
import android.graphics.Color;

/** Cor dominante "viva" de uma capa (sem bibliotecas). */
final class Colors {
    private Colors() { }

    static int dominant(Bitmap b) {
        try {
            Bitmap s = Bitmap.createScaledBitmap(b, 24, 24, true);
            int[] px = new int[24 * 24];
            s.getPixels(px, 0, 24, 0, 0, 24, 24);
            float[] hsv = new float[3];
            float[] w = new float[12], r = new float[12], g = new float[12], bl = new float[12];
            float tw = 0, tr = 0, tg = 0, tb = 0;
            for (int c : px) {
                Color.colorToHSV(c, hsv);
                tw += 1;
                tr += Color.red(c);
                tg += Color.green(c);
                tb += Color.blue(c);
                float sat = hsv[1], val = hsv[2];
                if (val < 0.2f) continue;
                float weight = sat * sat * (0.4f + val);
                if (sat < 0.15f) weight *= 0.05f;
                int k = Math.min(11, (int) (hsv[0] / 30f));
                w[k] += weight;
                r[k] += Color.red(c) * weight;
                g[k] += Color.green(c) * weight;
                bl[k] += Color.blue(c) * weight;
            }
            int best = 0;
            for (int i = 1; i < 12; i++) if (w[i] > w[best]) best = i;
            int color;
            if (w[best] > 0.3f) {
                color = Color.rgb(Math.round(r[best] / w[best]), Math.round(g[best] / w[best]),
                        Math.round(bl[best] / w[best]));
            } else {
                color = Color.rgb(Math.round(tr / tw), Math.round(tg / tw), Math.round(tb / tw));
            }
            Color.colorToHSV(color, hsv);
            hsv[1] = Math.min(1f, hsv[1] * 1.08f);
            hsv[2] = Math.max(0.38f, Math.min(0.82f, hsv[2]));
            return Color.HSVToColor(hsv);
        } catch (Exception e) {
            return 0xFF3A3A3A;
        }
    }
}
