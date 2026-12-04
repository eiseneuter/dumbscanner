package app.dumbscanner;

import java.util.Arrays;

/**
 * Schwarz-Weiß-Filter für Dokumentfotos: Papier wird reinweiß, Schrift schwarz,
 * die Kanten der Buchstaben bleiben aber weich (Graustufen, kein hartes 1-Bit).
 * Reines Java ohne Android, damit es sich am PC testen lässt.
 */
public final class Filter {
    private Filter() {}

    /** Wandelt ARGB-Pixel an Ort und Stelle in das gefilterte Graubild um, mit mittlerer Stärke. */
    public static void anwenden(int[] px, int w, int h) {
        anwenden(px, w, h, 0.5f);
    }

    /**
     * Wie oben, mit einstellbarer Stärke 0..1 – ein Regler für alles:
     * 0 = sanft (fast nur gleichmäßig ausgeleuchtetes Graubild), 0,5 = normal, 1 = hart (kräftiges Schwarz, viel Weiß,
     * stark nachgeschärft). Mit der Stärke wandern Weißpunkt, Schwarzpunkt, Steilheit der Tonkurve und Schärfung zugleich.
     */
    public static void anwenden(int[] px, int w, int h, float staerke) {
        float s0 = Math.max(0f, Math.min(1f, staerke));
        int schaerfe = Math.round(512 * s0);                    // 256 = einfach nachschärfen
        float weiss = 0.98f - 0.16f * s0;                       // ab hier reinweiß (normal 0,90)
        float schwarzFaktor = 0.3f + 1.4f * s0;                 // Schwarzpunkt relativ zur Tinte (normal 1)
        double gamma = 0.75 * Math.pow(2.35, s0);               // normal 1,15
        int n = w * h;
        byte[] grau = new byte[n];
        for (int i = 0; i < n; i++) {
            int c = px[i];
            grau[i] = (byte) ((((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 151 + (c & 255) * 28) >> 8);
        }

        // 1. Papierhelligkeit je Zelle schätzen (helles Perzentil ignoriert die Schrift)
        int zelle = Math.max(8, Math.max(w, h) / 90);
        int gw = (w + zelle - 1) / zelle, gh = (h + zelle - 1) / zelle;
        float[] bg = new float[gw * gh];
        int[] hist = new int[256];
        for (int gy = 0; gy < gh; gy++) {
            for (int gx = 0; gx < gw; gx++) {
                Arrays.fill(hist, 0);
                int x1 = Math.min(w, (gx + 1) * zelle), y1 = Math.min(h, (gy + 1) * zelle), anz = 0;
                for (int y = gy * zelle; y < y1; y++)
                    for (int x = gx * zelle, i = y * w + x; x < x1; x++, i++) { hist[grau[i] & 255]++; anz++; }
                int ziel = Math.max(1, anz * 15 / 100), s = 0, v = 255;
                while (v > 0 && (s += hist[v]) < ziel) v--;
                bg[gy * gw + gx] = v;
            }
        }
        // Schließen (erst hellstes, dann dunkelstes der Umgebung): füllt große Schrift und Logos auf
        bg = rang(rang(bg, gw, gh, 2, true), gw, gh, 2, false);
        // Sehr dunkle Flächen sind eher Bildinhalt als Schatten: nicht komplett aufhellen
        float[] sortiert = bg.clone();
        Arrays.sort(sortiert);
        float boden = Math.max(1f, sortiert[sortiert.length / 2] * 0.5f);
        for (int i = 0; i < bg.length; i++) if (bg[i] < boden) bg[i] = boden;
        bg = weich(weich(bg, gw, gh), gw, gh);

        // 2. Durch die Papierhelligkeit teilen -> gleichmäßig beleuchtetes Blatt (0..1023 = 0..1)
        short[] norm = new short[n];
        int[] nh = new int[1024];
        for (int y = 0; y < h; y++) {
            float fy = Math.max(0f, Math.min(gh - 1f, (y + 0.5f) / zelle - 0.5f));
            int y0 = (int) fy, y1 = Math.min(gh - 1, y0 + 1);
            float ty = fy - y0;
            for (int x = 0, i = y * w; x < w; x++, i++) {
                float fx = Math.max(0f, Math.min(gw - 1f, (x + 0.5f) / zelle - 0.5f));
                int x0 = (int) fx, x1 = Math.min(gw - 1, x0 + 1);
                float tx = fx - x0;
                float o = bg[y0 * gw + x0] * (1 - tx) + bg[y0 * gw + x1] * tx;
                float u = bg[y1 * gw + x0] * (1 - tx) + bg[y1 * gw + x1] * tx;
                int v = (int) ((grau[i] & 255) * 1023f / (o * (1 - ty) + u * ty));
                if (v > 1023) v = 1023;
                norm[i] = (short) v;
            }
        }
        // Papierrauschen glätten: wo die Umgebung (3x3) nach Papier aussieht, zählt ihr Mittelwert,
        // an Schriftkanten bleibt der scharfe Wert
        short[] mittel = mittel3(norm, w, h);
        for (int i = 0; i < n; i++) {
            int m = mittel[i], v = norm[i];
            if (m > 767) {
                int a = Math.min(256, (m - 767) * 256 / 102);
                v = (v * (256 - a) + m * a) >> 8;
            } else {
                // an Schrift leicht nachschärfen, damit unscharfe Fotos keine fetten Buchstaben geben
                v += ((v - m) * schaerfe) >> 8;
                v = v < 0 ? 0 : v > 1023 ? 1023 : v;
            }
            norm[i] = (short) v;
            nh[v]++;
        }

        // 3. Schwarzpunkt aus der Tinte selbst: das dunkelste Viertel der Schrift wird tiefschwarz
        final int tinteBis = 767;   // unter 75 % Papierhelligkeit gilt als Tinte
        long tinte = 0;
        for (int v = 0; v <= tinteBis; v++) tinte += nh[v];
        int sp = 0;
        long s = 0;
        while (sp < tinteBis && (s += nh[sp]) < tinte / 4) sp++;
        float lo = Math.max(0.03f, Math.min(0.60f, Math.max(0.10f, Math.min(0.50f, sp / 1023f)) * schwarzFaktor));
        final float hi = weiss;

        // 4. Tonkurve: weich, aber mit klarem Schwarz und Weiß
        int[] kurve = new int[1024];
        for (int v = 0; v < 1024; v++) {
            float t = (v / 1023f - lo) / (hi - lo);
            t = t < 0 ? 0 : t > 1 ? 1 : t;
            int a = Math.round(255f * (float) Math.pow(t, gamma));
            kurve[v] = 0xFF000000 | a << 16 | a << 8 | a;
        }
        for (int i = 0; i < n; i++) px[i] = kurve[norm[i]];
    }

    /** Größter (max=true) oder kleinster Wert im Quadrat mit Radius r. */
    private static float[] rang(float[] a, int w, int h, int r, boolean max) {
        float[] t = new float[a.length], b = new float[a.length];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                float m = a[y * w + x];
                for (int k = Math.max(0, x - r); k <= Math.min(w - 1, x + r); k++) {
                    float v = a[y * w + k];
                    if (max ? v > m : v < m) m = v;
                }
                t[y * w + x] = m;
            }
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                float m = t[y * w + x];
                for (int k = Math.max(0, y - r); k <= Math.min(h - 1, y + r); k++) {
                    float v = t[k * w + x];
                    if (max ? v > m : v < m) m = v;
                }
                b[y * w + x] = m;
            }
        return b;
    }

    /** 3x3-Mittelwert auf dem ganzen Bild, getrennt in Zeilen und Spalten. */
    private static short[] mittel3(short[] a, int w, int h) {
        short[] t = new short[a.length], b = new short[a.length];
        for (int y = 0; y < h; y++)
            for (int x = 0, i = y * w; x < w; x++, i++)
                t[i] = (short) ((a[x > 0 ? i - 1 : i] + a[i] + a[x < w - 1 ? i + 1 : i]) / 3);
        for (int y = 0; y < h; y++)
            for (int x = 0, i = y * w; x < w; x++, i++)
                b[i] = (short) ((t[y > 0 ? i - w : i] + t[i] + t[y < h - 1 ? i + w : i]) / 3);
        return b;
    }

    /** 3x3-Mittelwert. */
    private static float[] weich(float[] a, int w, int h) {
        float[] b = new float[a.length];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                float s = 0;
                int c = 0;
                for (int j = Math.max(0, y - 1); j <= Math.min(h - 1, y + 1); j++)
                    for (int k = Math.max(0, x - 1); k <= Math.min(w - 1, x + 1); k++) { s += a[j * w + k]; c++; }
                b[y * w + x] = s / c;
            }
        return b;
    }
}
