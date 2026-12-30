package dev.fingerpoint.probe;

import android.graphics.Bitmap;

/**
 * No model, no heat, no waiting. Reads colour, brightness and edge density of the crop.
 * It cannot read text. It exists so the touch-capture-crop-speak loop still works when the
 * model is missing, still downloading, or too slow to be useful.
 */
public final class PixelEngine implements Engine {
    @Override public String name() { return "pixel summary"; }
    @Override public boolean ready() { return true; }
    @Override public void start() {}
    @Override public void stop() {}

    @Override
    public String describe(Bitmap crop) {
        if (crop == null) return null;
        try {
            Bitmap small = Bitmap.createScaledBitmap(crop, 24, 16, true);
            int w = small.getWidth(), h = small.getHeight();
            int[] px = new int[w * h];
            small.getPixels(px, 0, w, 0, 0, w, h);
            if (small != crop) small.recycle();

            float[] hsv = new float[3];
            double sumV = 0, sumS = 0;
            double[] hueWeight = new double[8];
            double[] hueSum = new double[8];
            int bright = 0;
            int[] grey = new int[px.length];
            for (int i = 0; i < px.length; i++) {
                int p = px[i];
                android.graphics.Color.colorToHSV(p, hsv);
                sumV += hsv[2];
                sumS += hsv[1];
                grey[i] = (((p >> 16) & 0xff) * 77 + ((p >> 8) & 0xff) * 150 + (p & 0xff) * 29) >> 8;
                if (hsv[2] > 0.78) bright++;
                if (hsv[1] > 0.25 && hsv[2] > 0.20) {
                    int bucket = ((int) (hsv[0] / 45f)) % 8;
                    double weight = hsv[1] * hsv[2];
                    hueWeight[bucket] += weight;
                    hueSum[bucket] += weight;
                }
            }
            double v = sumV / px.length;
            double s = sumS / px.length;

            int best = -1;
            double bestW = 0;
            for (int i = 0; i < 8; i++) if (hueWeight[i] > bestW) { bestW = hueWeight[i]; best = i; }
            String colour;
            if (bestW < px.length * 0.08) {
                if (v > 0.72) colour = "white or very light";
                else if (v < 0.18) colour = "black";
                else colour = "grey";
            } else {
                String[] names = {"red", "orange", "yellow", "green", "cyan", "blue", "purple", "pink"};
                colour = names[best];
            }

            // Edge density: crude, but enough to tell flat colour from detail.
            double edges = 0;
            for (int y = 0; y < h; y++) {
                for (int x = 1; x < w; x++) {
                    edges += Math.abs(grey[y * w + x] - grey[y * w + x - 1]);
                }
            }
            edges /= (double) (h * (w - 1));

            String tone = v < 0.22 ? "dark" : v > 0.72 ? "bright" : "mid tone";
            String detail = edges < 8 ? "flat, almost no detail"
                    : edges < 22 ? "some shapes"
                    : "busy, lots of edges, probably text or a detailed graphic";
            String sat = s < 0.12 ? "washed out" : s > 0.5 ? "strongly coloured" : "coloured";
            int pctBright = (int) (100.0 * bright / px.length);

            StringBuilder sb = new StringBuilder();
            sb.append(colour).append(", ").append(tone).append(", ").append(sat).append(", ").append(detail);
            if (pctBright > 8) sb.append(", ").append(pctBright).append(" percent very bright");
            sb.append(".");
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }
}
