package app.dumbscanner;

/**
 * Macht aus dem schräg fotografierten Viereck ein gerades Blatt.
 * Reines Java ohne Android, damit es sich am PC testen lässt.
 */
public final class Entzerren {
    private Entzerren() {}

    private static final double A4 = 1 / Math.sqrt(2);

    /**
     * Findet das Blatt im aufrechten Foto. Ergebnis: Ecken als Anteile 0..1 (x,y; oben links, oben rechts,
     * unten rechts, unten links) oder null, wenn nichts Brauchbares zu sehen ist.
     * vorher = Ecken aus dem Sucherbild (Anteile) als Anhaltspunkt, oder null.
     */
    public static float[] ecken(int[] px, int w, int h, float[] vorher) {
        int[] m = new int[2], k = new int[2];
        int lang = Math.max(w, h);
        byte[] mittel = Kanten.grau(px, w, h, Math.max(1, Math.round(lang / 1100f)), m);   // für die Feinarbeit an den Kanten
        int f1 = Math.max(1, Math.round(lang / 1100f)), f = Math.max(1, Math.round(Math.max(m[0], m[1]) / 300f));
        byte[][] klein = Kanten.farbe(px, w, h, f1 * f, k);
        float[] anhalt = null;
        if (vorher != null) {
            anhalt = new float[8];
            for (int i = 0; i < 8; i += 2) { anhalt[i] = vorher[i] * k[0] - 0.5f; anhalt[i + 1] = vorher[i + 1] * k[1] - 0.5f; }
        }
        float[] q = Kanten.finden(klein, k[0], k[1], anhalt);
        if (q == null) return null;
        for (int i = 0; i < 8; i++) q[i] = (q[i] + 0.5f) * f - 0.5f;
        q = Kanten.verfeinern(mittel, m[0], m[1], q, 2 * f + 3);
        for (int i = 0; i < 8; i += 2) {
            q[i] = Math.max(0f, Math.min(1f, (q[i] + 0.5f) / m[0]));
            q[i + 1] = Math.max(0f, Math.min(1f, (q[i + 1] + 0.5f) / m[1]));
        }
        return q;
    }

    /** Lange Kante des fertigen Bildes: A4 bei 300 dpi. */
    public static final int LANG = 3508;

    /** Standardformate: Verhältnis kurze/lange Kante, Toleranz, Pixel kurz x lang, dpi. */
    private static final double[][] FORMATE = {
            {A4, 0.07, 2480, 3508, 300},              // A-Reihe (A4, A5, …) -> A4 bei 300 dpi; großzügig, weil am häufigsten
            {8.5 / 11, 0.03, 2550, 3300, 300},        // US Letter
            {53.98 / 85.6, 0.03, 1275, 2022, 600},    // Scheckkarte, Ausweis
    };

    /**
     * Welches Standardformat passt zum gemessenen Verhältnis kurz/lang (k)? von..bis ist die Spanne, in der das wahre
     * Verhältnis liegen kann. Frontal fotografiert ist sie schmal: dann zählt das nächstliegende Format. Bei steilem
     * Blick aufs Blatt ist die Messung unsicher (in der Praxis gut 10 % daneben): dann gilt A4, das mit Abstand
     * häufigste, sobald es in die Spanne passt. huelle = Lochleiste gefunden, also Klarsichthülle, also A4.
     */
    private static double[] format(double k, double von, double bis, boolean huelle) {
        double[] a4 = FORMATE[0];
        if (huelle && Math.abs(k / a4[0] - 1) < 0.15) return a4;
        boolean unsicher = (bis - von) / k > 0.04;
        if (unsicher && a4[0] > von * 0.97 * (1 - a4[1]) && a4[0] < bis * 1.03 * (1 + a4[1])) return a4;
        double[] bestes = null;
        for (double[] f : FORMATE)
            if (Math.abs(k / f[0] - 1) < f[1] && (bestes == null || Math.abs(k / f[0] - 1) < Math.abs(k / bestes[0] - 1))) bestes = f;
        return bestes;
    }

    /** Auflösung, mit der ein fertiges Bild dieser Größe zu drucken ist (für die PDF-Seitengröße). */
    public static int dpi(int w, int h) {
        for (double[] f : FORMATE) if (Math.min(w, h) == f[2] && Math.max(w, h) == f[3]) return (int) f[4];
        return 300;
    }

    /**
     * Schneidet das Viereck aus und entzerrt es; mitfotografierter Untergrund am Rand fällt weg,
     * Standardformate bekommen feste Pixelmaße. q = Ecken als Anteile 0..1; brennweite in Pixeln des Fotos (0 = unbekannt); aus = {Breite, Höhe}.
     */
    public static int[] zuschneiden(int[] px, int w, int h, float[] q, double brennweite, int[] aus) {
        return zuschneiden(px, w, h, q, brennweite, aus, LANG);
    }

    /** Wie oben, aber mit höchstens lang Pixeln an der langen Kante (für schnelle Vorschauen). */
    public static int[] zuschneiden(int[] px, int w, int h, float[] q, double brennweite, int[] aus, int lang0) {
        double[] p = new double[8];
        for (int i = 0; i < 8; i += 2) { p[i] = q[i] * (w - 1); p[i + 1] = q[i + 1] * (h - 1); }
        double v = verhaeltnis(p, w, h, brennweite);
        // Unsicherheit der Messung: dasselbe mit etwas kürzerer und längerer Brennweite gerechnet
        double fAngenommen = brennweite > 0 ? brennweite : 26 / 43.27 * Math.hypot(w, h);
        double vKurz = verhaeltnis(p, w, h, fAngenommen * 0.8), vLang = verhaeltnis(p, w, h, fAngenommen * 1.25);

        // Ränder am groben Probeabzug messen, dann das Viereck entsprechend enger fassen
        double[] m = abbildung(p);
        double[] r = raender(px, w, h, m, v);
        double[] uv = {r[0], r[1], 1 - r[2], r[1], 1 - r[2], 1 - r[3], r[0], 1 - r[3]};
        for (int i = 0; i < 8; i += 2) {
            double z = m[6] * uv[i] + m[7] * uv[i + 1] + 1;
            p[i] = (m[0] * uv[i] + m[1] * uv[i + 1] + m[2]) / z;
            p[i + 1] = (m[3] * uv[i] + m[4] * uv[i + 1] + m[5]) / z;
        }
        m = abbildung(p);

        // Format erst jetzt bestimmen: ohne Tischrand und ohne Lochleiste einer Klarsichthülle
        double schnitt = (1 - r[0] - r[2]) / (1 - r[1] - r[3]);
        v *= schnitt;
        vKurz *= schnitt;
        vLang *= schnitt;
        boolean hoch = v < 1;
        double k0 = hoch ? v : 1 / v, k1 = hoch ? vKurz : 1 / vKurz, k2 = hoch ? vLang : 1 / vLang;
        double[] f = format(k0, Math.min(k0, Math.min(k1, k2)), Math.max(k0, Math.max(k1, k2)), r[4] > 0);
        int bw, bh;
        if (f != null) {
            double klein = Math.min(1.0, lang0 / f[3]);
            bw = (int) Math.round((v < 1 ? f[2] : f[3]) * klein);
            bh = (int) Math.round((v < 1 ? f[3] : f[2]) * klein);
        } else {
            double oben = Math.hypot(p[2] - p[0], p[3] - p[1]), unten = Math.hypot(p[4] - p[6], p[5] - p[7]);
            double links = Math.hypot(p[6] - p[0], p[7] - p[1]), rechts = Math.hypot(p[4] - p[2], p[5] - p[3]);
            double ow = Math.max(Math.max(oben, unten), Math.max(links, rechts) * v), oh = ow / v;
            double lang = Math.max(ow, oh);
            if (lang > lang0) { ow *= lang0 / lang; oh *= lang0 / lang; }
            bw = Math.max(8, (int) Math.round(ow));
            bh = Math.max(8, (int) Math.round(oh));
        }
        aus[0] = bw;
        aus[1] = bh;

        int[] ziel = new int[bw * bh];
        for (int y = 0; y < bh; y++) {
            double vv = (y + 0.5) / bh;
            for (int x = 0; x < bw; x++) {
                double uu = (x + 0.5) / bw, z = m[6] * uu + m[7] * vv + 1;
                double qx = (m[0] * uu + m[1] * vv + m[2]) / z, qy = (m[3] * uu + m[4] * vv + m[5]) / z;
                if (qx < 0) qx = 0; else if (qx > w - 1.001) qx = w - 1.001;
                if (qy < 0) qy = 0; else if (qy > h - 1.001) qy = h - 1.001;
                int xi = (int) qx, yi = (int) qy, fx = (int) ((qx - xi) * 256), fy = (int) ((qy - yi) * 256), i = yi * w + xi;
                int c00 = px[i], c10 = px[i + 1], c01 = px[i + w], c11 = px[i + w + 1];
                int rr = misch((c00 >> 16) & 255, (c10 >> 16) & 255, (c01 >> 16) & 255, (c11 >> 16) & 255, fx, fy);
                int g = misch((c00 >> 8) & 255, (c10 >> 8) & 255, (c01 >> 8) & 255, (c11 >> 8) & 255, fx, fy);
                int bl = misch(c00 & 255, c10 & 255, c01 & 255, c11 & 255, fx, fy);
                ziel[y * bw + x] = 0xFF000000 | rr << 16 | g << 8 | bl;
            }
        }
        return ziel;
    }

    /** Abbildung Einheitsquadrat -> Viereck (Heckbert): x = (m0 u + m1 v + m2) / (m6 u + m7 v + 1), y entsprechend mit m3..m5. */
    private static double[] abbildung(double[] p) {
        double x0 = p[0], y0 = p[1], x1 = p[2], y1 = p[3], x2 = p[4], y2 = p[5], x3 = p[6], y3 = p[7];
        double dx1 = x1 - x2, dx2 = x3 - x2, sx = x0 - x1 + x2 - x3, dy1 = y1 - y2, dy2 = y3 - y2, sy = y0 - y1 + y2 - y3;
        double nen = dx1 * dy2 - dy1 * dx2;
        double g = (sx * dy2 - dx2 * sy) / nen, hh = (dx1 * sy - sx * dy1) / nen;
        return new double[]{x1 - x0 + g * x1, x3 - x0 + hh * x3, x0, y1 - y0 + g * y1, y3 - y0 + hh * y3, y0, g, hh};
    }

    /**
     * Misst an einem groben Probeabzug, wie viel an jeder Seite noch Untergrund ist (Tisch, Schatten):
     * Streifen vom Rand nach innen, solange sie so aussehen wie das, was direkt AUSSERHALB des Vierecks liegt,
     * und zugleich anders als das Blatt weiter innen. Ein farbiger oder dunkler Rand, der zum Dokument gehört,
     * bleibt also stehen. Ergebnis: Anteile {links, oben, rechts, unten} (Tischrand je höchstens 4 %, dazu ggf. die
     * Lochleiste einer Klarsichthülle) und als fünfter Wert 1, wenn eine Lochleiste gefunden wurde.
     */
    private static double[] raender(int[] px, int w, int h, double[] m, double v) {
        int gw = v < 1 ? (int) Math.max(64, 480 * v) : 480, gh = v < 1 ? 480 : (int) Math.max(64, 480 / v);
        int[] hell = new int[gw * gh], cr = new int[gw * gh], cb = new int[gw * gh], probe = new int[3];
        for (int y = 0; y < gh; y++)
            for (int x = 0; x < gw; x++) {
                int i = y * gw + x;
                farbe(px, w, h, m, (x + 0.5) / gw, (y + 0.5) / gh, true, probe);
                hell[i] = probe[0];
                cr[i] = probe[1];
                cb[i] = probe[2];
            }
        double[] e = new double[5];   // vier Ränder + Merker „Lochleiste gefunden“
        for (int seite = 0; seite < 4; seite++) {
            boolean senkrecht = seite % 2 == 0;            // linker/rechter Rand: Streifen sind Spalten
            int tiefe = senkrecht ? gw : gh, laenge = senkrecht ? gh : gw;
            int max = Math.max(1, tiefe * 4 / 100), v1 = tiefe * 7 / 100 + 1, v2 = tiefe * 10 / 100 + 1, weg = 0;
            // Untergrund knapp außerhalb des Vierecks, je Stelle entlang des Randes (-1 = liegt außerhalb des Fotos)
            int[] ah = new int[laenge], ar = new int[laenge], ab = new int[laenge];
            for (int k = 0; k < laenge; k++) {
                double entlang = (k + 0.5) / laenge, aussen = -0.03;
                double uu = seite == 0 ? aussen : seite == 2 ? 1 - aussen : entlang, vv = seite == 1 ? aussen : seite == 3 ? 1 - aussen : entlang;
                boolean da = farbe(px, w, h, m, uu, vv, false, probe);
                ah[k] = da ? probe[0] : -1;
                ar[k] = probe[1];
                ab[k] = probe[2];
            }
            for (int d = 0; d < max; d++) {
                int fremd = 0, anz = 0;
                for (int k = laenge / 20; k < laenge - laenge / 20; k++) {
                    int i = ort(seite, d, k, gw, gh), a = ort(seite, v1, k, gw, gh), b = ort(seite, v2, k, gw, gh);
                    int ref = hell[a] >= hell[b] ? a : b;
                    boolean andersAlsInnen = hell[i] < 0.75 * hell[ref] || Math.abs(cr[i] - cr[ref]) + Math.abs(cb[i] - cb[ref]) > 36;
                    boolean wieAussen = ah[k] >= 0 && Math.abs(hell[i] - ah[k]) < 30 && Math.abs(cr[i] - ar[k]) + Math.abs(cb[i] - ab[k]) < 30;
                    if (andersAlsInnen && wieAussen) fremd++;
                    anz++;
                }
                if (fremd * 5 < anz) break;
                weg = d + 1;
            }
            // immer ein Hauch Sicherheitsabstand, nach einem Fund ein Streifen mehr (weicher Übergang)
            e[seite] = weg > 0 ? (weg + 1.0) / tiefe : 0.0025;
        }
        // Lochleiste einer Klarsichthülle: sitzt an einer langen Seite; die mit den meisten Löchern gewinnt
        int besteSeite = -1;
        double[] beste = null;
        for (int seite = gw <= gh ? 0 : 1; seite < 4; seite += 2) {
            double[] l = lochleiste(hell, gw, gh, seite);
            if (l != null && (beste == null || l[0] > beste[0])) { beste = l; besteSeite = seite; }
        }
        if (beste != null) e[besteSeite] = Math.max(e[besteSeite], beste[1]);
        e[4] = beste != null ? 1 : 0;
        return e;
    }

    /**
     * Sucht an einer Seite des Probeabzugs die Lochleiste einer Klarsichthülle: im Randstreifen (8 % der Breite)
     * mindestens sieben dunkle, etwa gleich große, rundliche Flecken (Löcher, 4–12 mm), über die Seite verteilt.
     * Gezählt wird je Stelle entlang des Randes, wie viel vom Streifen dunkel ist; durchlaufende Linien (Naht,
     * Schatten, ein Rest Tisch) heben nur den Grundwert und stören nicht, und die Lochreihe darf schräg zum Rand liegen.
     * Zwei oder vier Löcher eines normal gelochten Blatts reichen nicht – das bleibt ganz.
     * Ergebnis: {Zahl der Löcher, abzuschneidender Anteil der Breite} oder null.
     */
    private static double[] lochleiste(int[] hell, int gw, int gh, int seite) {
        boolean senkrecht = seite % 2 == 0;
        int tiefe = senkrecht ? gw : gh, laenge = senkrecht ? gh : gw, band = Math.max(8, tiefe * 8 / 100);
        // Wie hell ist der Streifen? Alles deutlich Dunklere zählt als „dunkel“.
        int[] alle = new int[band * laenge];
        for (int k = 0; k < laenge; k++)
            for (int d = 0; d < band; d++) alle[k * band + d] = hell[ort(seite, d, k, gw, gh)];
        int[] sortiert = alle.clone();
        java.util.Arrays.sort(sortiert);
        int grenze = (int) (0.72 * sortiert[sortiert.length / 2]);
        int[] zahl = new int[laenge];
        for (int k = 0; k < laenge; k++)
            for (int d = 0; d < band; d++) if (alle[k * band + d] < grenze) zahl[k]++;
        int[] zs = zahl.clone();
        java.util.Arrays.sort(zs);
        int grund = zs[laenge / 2];
        int minHoehe = Math.max(3, (int) Math.round(tiefe * 0.011));
        int minLoch = Math.max(3, (int) Math.round(laenge * 0.012)), maxLoch = (int) Math.round(laenge * 0.042);

        int loecher = 0, stoerer = 0, erstes = -1, letztes = -1, kurz = Integer.MAX_VALUE, lang = 0;
        int[] enden = new int[laenge];
        for (int k = 0; k < laenge; ) {
            if (zahl[k] - grund < minHoehe) { k++; continue; }
            int start = k;
            while (k < laenge && zahl[k] - grund >= minHoehe) k++;
            int lauf = k - start;
            if (lauf > maxLoch) { stoerer++; continue; }
            if (lauf < minLoch) continue;
            // Rundlich? In der Mitte des Flecks muss quer zum Rand ein zusammenhängendes dunkles Stück liegen
            int mitte = (start + k - 1) / 2, bestLang = 0, bestEnde = 0, an = 0;
            for (int d = 0; d <= band; d++) {
                if (d < band && alle[mitte * band + d] < grenze) an++;
                else {
                    if (an > bestLang) { bestLang = an; bestEnde = d; }
                    an = 0;
                }
            }
            if (bestLang < 0.45 * lauf || bestLang > 2.5 * lauf) continue;
            enden[loecher++] = bestEnde;
            if (erstes < 0) erstes = start;
            letztes = k;
            kurz = Math.min(kurz, lauf);
            lang = Math.max(lang, lauf);
        }
        if (loecher < 7 || stoerer > 2 || lang > 3 * kurz || letztes - erstes < 0.55 * laenge) return null;
        java.util.Arrays.sort(enden, 0, loecher);
        int lochEnde = enden[loecher * 8 / 10];

        // Wo endet die Leiste? Hinter den Löchern die deutlichste Kante parallel zum Rand (Naht, Papierkante);
        // ist keine zu sehen, gilt das übliche Maß (Leiste etwa 1,7-mal so tief wie die Löcher reichen).
        int von = lochEnde + Math.max(2, tiefe / 100), bis = Math.min(tiefe * 16 / 100, lochEnde + tiefe * 8 / 100), schnitt = -1;
        double staerkste = 10;
        int[] sprung = new int[laenge], reihe = new int[laenge];
        for (int d = von; d <= bis; d++) {
            for (int k = 0; k < laenge; k++) sprung[k] = Math.abs(hell[ort(seite, d + 1, k, gw, gh)] - hell[ort(seite, d - 1, k, gw, gh)]);
            java.util.Arrays.sort(sprung);
            if (sprung[laenge / 2] > staerkste) { staerkste = sprung[laenge / 2]; schnitt = d; }
        }
        double weg;
        if (schnitt < 0) weg = lochEnde * 1.7;
        else {
            // eine dunkle Naht ganz mitnehmen: weiter, solange die Reihe noch dunkler ist als das Blatt dahinter
            for (int k = 0; k < laenge; k++) reihe[k] = hell[ort(seite, Math.min(tiefe - 1, schnitt + tiefe * 4 / 100), k, gw, gh)];
            java.util.Arrays.sort(reihe);
            int blatt = reihe[laenge / 2], d = schnitt + 1;
            for (; d < schnitt + tiefe * 25 / 1000; d++) {
                for (int k = 0; k < laenge; k++) reihe[k] = hell[ort(seite, d, k, gw, gh)];
                java.util.Arrays.sort(reihe);
                if (reihe[laenge / 2] > 0.9 * blatt) break;
            }
            weg = d + 1;
        }
        return new double[]{loecher, weg / tiefe};
    }

    /** Helligkeit und Farbstich des Fotos an der Stelle (u, v) des Blatts; false, wenn die Stelle außerhalb des Fotos liegt. */
    private static boolean farbe(int[] px, int w, int h, double[] m, double uu, double vv, boolean klemmen, int[] aus) {
        double z = m[6] * uu + m[7] * vv + 1;
        int xi = (int) Math.round((m[0] * uu + m[1] * vv + m[2]) / z), yi = (int) Math.round((m[3] * uu + m[4] * vv + m[5]) / z);
        if (xi < 0 || yi < 0 || xi >= w || yi >= h) {
            if (!klemmen) return false;
            xi = xi < 0 ? 0 : xi >= w ? w - 1 : xi;
            yi = yi < 0 ? 0 : yi >= h ? h - 1 : yi;
        }
        int c = px[yi * w + xi], r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        aus[0] = (r * 77 + g * 151 + b * 28) >> 8;
        aus[1] = r - g;
        aus[2] = b - g;
        return true;
    }

    /** Index des Punkts in Tiefe d (vom Rand der Seite aus) an Stelle k entlang des Randes. */
    private static int ort(int seite, int d, int k, int gw, int gh) {
        switch (seite) {
            case 0: return k * gw + d;
            case 1: return d * gw + k;
            case 2: return k * gw + (gw - 1 - d);
            default: return (gh - 1 - d) * gw + k;
        }
    }

    private static int misch(int a, int b, int c, int d, int fx, int fy) {
        int o = a * (256 - fx) + b * fx, u = c * (256 - fx) + d * fx;
        return (o * (256 - fy) + u * fy) >> 16;
    }

    /**
     * Wahres Seitenverhältnis Breite/Höhe des Blatts aus der perspektivischen Verzerrung
     * (Zhang/He, „Whiteboard scanning“), mit bekannter Brennweite in Pixeln.
     * brennweite <= 0: übliche Handy-Hauptkamera (26 mm Kleinbild) annehmen.
     */
    static double verhaeltnis(double[] p, int w, int h, double brennweite) {
        double f = brennweite > 0 ? brennweite : 26 / 43.27 * Math.hypot(w, h), f2 = f * f;
        double u0 = (w - 1) / 2.0, v0 = (h - 1) / 2.0;
        double[] m1 = {p[0] - u0, p[1] - v0, 1}, m2 = {p[2] - u0, p[3] - v0, 1}, m3 = {p[6] - u0, p[7] - v0, 1}, m4 = {p[4] - u0, p[5] - v0, 1};
        double oben = Math.hypot(p[2] - p[0], p[3] - p[1]), unten = Math.hypot(p[4] - p[6], p[5] - p[7]);
        double links = Math.hypot(p[6] - p[0], p[7] - p[1]), rechts = Math.hypot(p[4] - p[2], p[5] - p[3]);
        double einfach = (oben + unten) / (links + rechts);
        double k2 = punkt(kreuz(m1, m4), m3) / punkt(kreuz(m2, m4), m3), k3 = punkt(kreuz(m1, m4), m2) / punkt(kreuz(m3, m4), m2);
        double[] n2 = {k2 * m2[0] - m1[0], k2 * m2[1] - m1[1], k2 - 1}, n3 = {k3 * m3[0] - m1[0], k3 * m3[1] - m1[1], k3 - 1};
        double v = Math.sqrt(((n2[0] * n2[0] + n2[1] * n2[1]) / f2 + n2[2] * n2[2]) / ((n3[0] * n3[0] + n3[1] * n3[1]) / f2 + n3[2] * n3[2]));
        if (!(v > einfach / 2 && v < einfach * 2)) return einfach;
        return v;
    }

    private static double[] kreuz(double[] a, double[] b) {
        return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double punkt(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    /** Dreht ein Bild um 90° im Uhrzeigersinn. */
    public static int[] drehen(int[] px, int w, int h) {
        int[] z = new int[w * h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) z[x * h + (h - 1 - y)] = px[y * w + x];
        return z;
    }
}
