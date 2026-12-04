package app.dumbscanner;

import java.util.Arrays;

/**
 * Findet das Blatt im Foto: Kanten suchen, Geraden daraus bilden (Hough),
 * das Viereck wählen, dessen Umriss am besten auf Kanten liegt.
 * Reines Java ohne Android, damit es sich am PC testen lässt.
 */
public final class Kanten {
    private Kanten() {}

    /** ARGB -> Grau, dabei um einen ganzzahligen Faktor verkleinert (Mittelwert). aus = {Breite, Höhe}. */
    public static byte[] grau(int[] px, int w, int h, int faktor, int[] aus) {
        int f = Math.max(1, faktor), kw = w / f, kh = h / f;
        byte[] g = new byte[kw * kh];
        for (int y = 0; y < kh; y++)
            for (int x = 0; x < kw; x++) {
                int s = 0;
                for (int j = 0; j < f; j++)
                    for (int k = 0, i = (y * f + j) * w + x * f; k < f; k++, i++) {
                        int c = px[i];
                        s += (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 151 + (c & 255) * 28) >> 8;
                    }
                g[y * kw + x] = (byte) (s / (f * f));
            }
        aus[0] = kw;
        aus[1] = kh;
        return g;
    }

    /**
     * ARGB -> drei verkleinerte Kanäle {Helligkeit, Blau-Farbton, Rot-Farbton} (YUV), für die Blattsuche in Farbe.
     * aus = {Breite, Höhe}.
     */
    public static byte[][] farbe(int[] px, int w, int h, int faktor, int[] aus) {
        int f = Math.max(1, faktor), kw = w / f, kh = h / f, ff = f * f;
        byte[][] k = new byte[3][kw * kh];
        for (int y = 0; y < kh; y++)
            for (int x = 0; x < kw; x++) {
                int r = 0, g = 0, b = 0;
                for (int j = 0; j < f; j++)
                    for (int m = 0, i = (y * f + j) * w + x * f; m < f; m++, i++) {
                        int c = px[i];
                        r += (c >> 16) & 255;
                        g += (c >> 8) & 255;
                        b += c & 255;
                    }
                r /= ff; g /= ff; b /= ff;
                int i = y * kw + x;
                k[0][i] = (byte) ((r * 77 + g * 151 + b * 28) >> 8);
                k[1][i] = (byte) Math.max(0, Math.min(255, 128 + ((-43 * r - 85 * g + 128 * b) >> 8)));
                k[2][i] = (byte) Math.max(0, Math.min(255, 128 + ((128 * r - 107 * g - 21 * b) >> 8)));
            }
        aus[0] = kw;
        aus[1] = kh;
        return k;
    }

    /** Graubild um einen ganzzahligen Faktor verkleinern. */
    public static byte[] kleiner(byte[] g, int w, int h, int faktor, int[] aus) {
        int f = Math.max(1, faktor), kw = w / f, kh = h / f;
        byte[] k = new byte[kw * kh];
        for (int y = 0; y < kh; y++)
            for (int x = 0; x < kw; x++) {
                int s = 0;
                for (int j = 0; j < f; j++)
                    for (int m = 0, i = (y * f + j) * w + x * f; m < f; m++, i++) s += g[i] & 255;
                k[y * kw + x] = (byte) (s / (f * f));
            }
        aus[0] = kw;
        aus[1] = kh;
        return k;
    }

    private static final class Gerade {
        double c, s, rho;   // c*x + s*y = rho
        int grad;           // Winkel der Normalen, 0..179
        boolean rand;       // Bildrand als Ersatzkante
    }

    /**
     * Sucht das Blatt in einem kleinen Graubild (lange Kante etwa 250–400 Pixel).
     * Ergebnis: 8 Werte x,y in Pixeln, Reihenfolge oben links, oben rechts, unten rechts, unten links – oder null.
     */
    public static float[] finden(byte[] g, int w, int h) {
        return finden(new byte[][]{g}, w, h, null);
    }

    /**
     * Wie oben, in Farbe und mit Gedächtnis.
     * kan = Kanäle des kleinen Bildes: {Helligkeit} oder {Helligkeit, Blau-Farbton, Rot-Farbton}. Mit Farbe zählt
     * eine Kante auch dann, wenn sich nur der Farbton ändert (weißes Blatt auf gelber Mappe).
     * vorher = das zuletzt gefundene Viereck (Pixel dieses Bildes, gleiche Reihenfolge) oder null. Ecken, die dort
     * bleiben, wo sie waren, werden bevorzugt – so springt der Rahmen nicht zwischen gleich guten Kandidaten.
     */
    public static float[] finden(byte[][] kan, int w, int h, float[] vorher) {
        int n = w * h, nk = kan.length;
        int[][] ka = new int[nk][];
        for (int c = 0; c < nk; c++) {
            int[] a = new int[n];
            for (int i = 0; i < n; i++) a[i] = kan[c][i] & 255;
            // Schließen löscht Schrift, das helle Blatt bleibt als Fläche stehen
            ka[c] = glatt(rang(rang(a, w, h, 2, true), w, h, 2, false), w, h);
        }

        // Kantenstärke und -richtung: je Punkt der Kanal mit dem deutlichsten Sprung
        float[] gx = new float[n], gy = new float[n], st = new float[n];
        int[] hist = new int[1024];
        for (int y = 1; y < h - 1; y++)
            for (int x = 1, i = y * w + 1; x < w - 1; x++, i++) {
                float bx = 0, by = 0, b2 = -1;
                for (int c = 0; c < nk; c++) {
                    int[] a = ka[c];
                    float dx = a[i - w + 1] + 2 * a[i + 1] + a[i + w + 1] - a[i - w - 1] - 2 * a[i - 1] - a[i + w - 1];
                    float dy = a[i + w - 1] + 2 * a[i + w] + a[i + w + 1] - a[i - w - 1] - 2 * a[i - w] - a[i - w + 1];
                    float q2 = dx * dx + dy * dy;
                    if (q2 > b2) { b2 = q2; bx = dx; by = dy; }
                }
                gx[i] = bx;
                gy[i] = by;
                st[i] = (float) Math.sqrt(b2);
                hist[Math.min(1023, (int) st[i])]++;
            }
        int schwelle = 1023;
        for (int s = 0; schwelle > 0 && (s += hist[schwelle]) < n / 10; ) schwelle--;
        // In unruhigen Szenen (viele harte Kanten) dürfen schwächere Blattkanten nicht ganz unter den Tisch fallen
        schwelle = Math.max(24, Math.min(50, schwelle));

        // Hough: jeder Kantenpunkt stimmt für die Geraden, die zu seiner Kantenrichtung passen
        int d = (int) Math.ceil(Math.hypot(w, h)), nr = 2 * d + 1;
        int[] acc = new int[180 * nr];
        double[] co = new double[180], si = new double[180];
        for (int t = 0; t < 180; t++) { co[t] = Math.cos(Math.toRadians(t)); si[t] = Math.sin(Math.toRadians(t)); }
        for (int y = 1; y < h - 1; y++)
            for (int x = 1, i = y * w + 1; x < w - 1; x++, i++) {
                if (st[i] <= schwelle) continue;
                int phi = (int) Math.round(Math.toDegrees(Math.atan2(gy[i], gx[i])));
                for (int k = -3; k <= 3; k++) {
                    int t = ((phi + k) % 180 + 180) % 180;
                    acc[t * nr + (int) Math.round(x * co[t] + y * si[t]) + d]++;
                }
            }
        Gerade[] ger = new Gerade[18];
        int ng = 0, minStimmen = Math.max(12, Math.min(w, h) / 5);
        while (ng < 14) {
            // Gipfel suchen; Nachbarfächer zählen mit, damit eine Kante, die sich auf zwei Fächer verteilt, nicht verliert
            int best = 0, bi = -1;
            for (int t = 0; t < 180; t++)
                for (int r = 1, i = t * nr + 1; r < nr - 1; r++, i++) {
                    if (acc[i] == 0) continue;
                    int v = 2 * acc[i] + acc[i - 1] + acc[i + 1];
                    if (v > best) { best = v; bi = i; }
                }
            best /= 4;
            if (best < minStimmen) break;
            int t = bi / nr, r = bi % nr;
            Gerade l = new Gerade();
            l.c = co[t]; l.s = si[t]; l.rho = r - d; l.grad = t;
            anlegen(l, gx, gy, st, w, h, schwelle);
            ger[ng++] = l;
            for (int dt = -9; dt <= 9; dt++)
                for (int dr = -12; dr <= 12; dr++) {
                    int tt = t + dt, rr = r + dr;
                    if (tt < 0) { tt += 180; rr = 2 * d - rr; } else if (tt >= 180) { tt -= 180; rr = 2 * d - rr; }
                    if (rr >= 0 && rr < nr) acc[tt * nr + rr] = 0;
                }
        }
        if (ng < 2) return null;
        double[][] rand = {{1, 0, 1, 0}, {1, 0, w - 2, 0}, {0, 1, 1, 90}, {0, 1, h - 2, 90}};
        for (double[] r : rand) {
            Gerade l = new Gerade();
            l.c = r[0]; l.s = r[1]; l.rho = r[2]; l.grad = (int) r[3]; l.rand = true;
            ger[ng++] = l;
        }

        // Alle Vierecke aus zwei Paaren etwa gegenüberliegender Geraden durchprobieren
        int[] pa = new int[ng * ng], pb = new int[ng * ng];
        int np = 0;
        for (int i = 0; i < ng; i++)
            for (int j = i + 1; j < ng; j++)
                if (winkel(ger[i].grad, ger[j].grad) < 50) { pa[np] = i; pb[np++] = j; }   // gegenüberliegende Seiten; schräg fotografiert laufen sie stark zusammen
        double besteNote = 0;
        double[] bestes = null, q = new double[8];
        double flaecheBild = (double) w * h, minSeite = 0.15 * Math.min(w, h);
        for (int p = 0; p < np; p++)
            for (int r = p + 1; r < np; r++) {
                Gerade a1 = ger[pa[p]], a2 = ger[pb[p]], b1 = ger[pa[r]], b2 = ger[pb[r]];
                if (winkel(a1.grad, b1.grad) < 35 || winkel(a2.grad, b2.grad) < 35) continue;
                // Höchstens eine Seite darf am Bildrand abgeschnitten sein
                if ((a1.rand ? 1 : 0) + (a2.rand ? 1 : 0) + (b1.rand ? 1 : 0) + (b2.rand ? 1 : 0) > 1) continue;
                if (!schnitt(a1, b1, q, 0) || !schnitt(a1, b2, q, 2) || !schnitt(a2, b2, q, 4) || !schnitt(a2, b1, q, 6)) continue;
                boolean ok = true;
                for (int k = 0; k < 4 && ok; k++)
                    ok = q[2 * k] > -0.08 * w && q[2 * k] < 1.08 * w && q[2 * k + 1] > -0.08 * h && q[2 * k + 1] < 1.08 * h;
                if (!ok) continue;
                double fl = 0;
                int vorz = 0;
                for (int k = 0; k < 4 && ok; k++) {
                    int k1 = (k + 1) % 4, k2 = (k + 2) % 4;
                    fl += q[2 * k] * q[2 * k1 + 1] - q[2 * k1] * q[2 * k + 1];
                    double kreuz = (q[2 * k1] - q[2 * k]) * (q[2 * k2 + 1] - q[2 * k1 + 1]) - (q[2 * k1 + 1] - q[2 * k + 1]) * (q[2 * k2] - q[2 * k1]);
                    int v = kreuz > 0 ? 1 : -1;
                    if (vorz == 0) vorz = v; else if (v != vorz) ok = false;
                    if (Math.hypot(q[2 * k1] - q[2 * k], q[2 * k1 + 1] - q[2 * k + 1]) < minSeite) ok = false;
                }
                fl = Math.abs(fl) / 2;
                if (!ok || fl < 0.12 * flaecheBild) continue;

                // Ein Blatt ist eine Fläche, kein Strichmuster: jede Seite muss gut auf einer Kante liegen, und über jede
                // Seite hinweg muss es eine Stufe geben – in der Helligkeit (dann ringsum in dieselbe Richtung: innen
                // heller oder innen dunkler) oder wenigstens im Farbton. Maserung, Fugen und Schattenlinien fallen so durch.
                double mx = (q[0] + q[2] + q[4] + q[6]) / 4, my = (q[1] + q[3] + q[5] + q[7]) / 4;
                Gerade[] seite = {a1, b2, a2, b1};
                double summe = 0, umfang = 0, minStufe = 1e9;
                int seitenHeller = 0, seitenDunkler = 0, schwache = 0;
                double[] iMin = new double[nk], iMax = new double[nk];
                java.util.Arrays.fill(iMin, 1e9);
                java.util.Arrays.fill(iMax, -1e9);
                int[] heller = new int[nk], dunkler = new int[nk], sInnen = new int[nk], sAussen = new int[nk];
                for (int k = 0; k < 4 && ok; k++) {
                    int k1 = (k + 1) % 4;
                    double x0 = q[2 * k], y0 = q[2 * k + 1], x1 = q[2 * k1], y1 = q[2 * k1 + 1], len = Math.hypot(x1 - x0, y1 - y0);
                    Gerade l = seite[k];
                    umfang += len;
                    if (l.rand) { summe += 0.3 * len; continue; }
                    double innen = (mx - x0) * l.c + (my - y0) * l.s > 0 ? 1 : -1;
                    int tr = 0, gueltig = 0;
                    for (int c = 0; c < nk; c++) heller[c] = dunkler[c] = sInnen[c] = sAussen[c] = 0;
                    for (int m = 0; m < 32; m++) {
                        double t = 0.06 + 0.88 * m / 31, x = x0 + (x1 - x0) * t, y = y0 + (y1 - y0) * t;
                        for (int o = -2; o <= 2; o++) {
                            int xi = (int) Math.round(x + o * l.c), yi = (int) Math.round(y + o * l.s);
                            if (xi < 1 || yi < 1 || xi >= w - 1 || yi >= h - 1) continue;
                            int i = yi * w + xi;
                            if (st[i] > schwelle && Math.abs(gx[i] * l.c + gy[i] * l.s) > 0.85 * st[i]) { tr++; break; }
                        }
                        int xi = (int) Math.round(x + 5 * innen * l.c), yi = (int) Math.round(y + 5 * innen * l.s);
                        int xa = (int) Math.round(x - 5 * innen * l.c), ya = (int) Math.round(y - 5 * innen * l.s);
                        if (xi < 0 || yi < 0 || xi >= w || yi >= h || xa < 0 || ya < 0 || xa >= w || ya >= h) continue;
                        gueltig++;
                        for (int c = 0; c < nk; c++) {
                            int in = ka[c][yi * w + xi], au = ka[c][ya * w + xa];
                            sInnen[c] += in;
                            sAussen[c] += au;
                            if (in - au > 10) heller[c]++; else if (in - au < -10) dunkler[c]++;
                        }
                    }
                    // Eine der vier Seiten darf schwach sein (Kante nur auf einem Teil zu sehen, etwa weil der Rand der
                    // Klarsichthülle spiegelt): dann reicht ein Drittel – die anderen drei müssen umso klarer sein.
                    boolean schwach = tr < 18;
                    if (tr < 10 || gueltig < 16 || (schwach && ++schwache > 1)) { ok = false; break; }
                    double anteil = schwach ? 0.3 : 0.6;
                    double stufe = 0;
                    boolean farbstufe = false;
                    for (int c = 0; c < nk; c++) {
                        double mi = (double) sInnen[c] / gueltig, mo = (double) sAussen[c] / gueltig;
                        stufe = Math.max(stufe, Math.abs(mi - mo));
                        iMin[c] = Math.min(iMin[c], mi);
                        iMax[c] = Math.max(iMax[c], mi);
                        if (c > 0 && (heller[c] >= anteil * gueltig || dunkler[c] >= anteil * gueltig)) farbstufe = true;
                    }
                    if (heller[0] >= anteil * gueltig && heller[0] > dunkler[0]) seitenHeller++;
                    else if (dunkler[0] >= anteil * gueltig) seitenDunkler++;
                    else if (!farbstufe) { ok = false; break; }   // weder heller/dunkler noch andersfarbig: keine Blattkante
                    minStufe = Math.min(minStufe, stufe);
                    summe += tr / 32.0 * len;
                }
                if (!ok || (seitenHeller > 0 && seitenDunkler > 0)) continue;
                if (schwache > 0 && (a1.rand || a2.rand || b1.rand || b2.rand)) continue;   // schwache Seite und Bildrand zugleich: zu wenig Halt
                boolean alleHeller = seitenDunkler == 0;
                double hMin = iMin[0], hMax = iMax[0];
                double halt = summe / umfang;
                if (halt < 0.6) continue;
                // Gehört wirklich alles im Viereck zum Blatt? Reicht eine Seite über das Blatt hinaus, liegt an ihr
                // innen Tisch statt Papier: die Innenränder der vier Seiten sind dann sehr verschieden hell.
                double spanne = (hMax - hMin) / Math.max(1, (hMax + hMin) / 2);
                double gleich = 1 - 0.5 * Math.max(0, Math.min(1, (spanne - 0.35) / 0.45));
                // … oder verschieden gefärbt (an einer Seite liegt innen schon die gelbe Mappe)
                double farbspanne = 0;
                for (int c = 1; c < nk; c++) farbspanne += iMax[c] - iMin[c];
                gleich *= 1 - 0.5 * Math.max(0, Math.min(1, (farbspanne - 20) / 40));
                // Schwächste Kante: echte Papierkanten sind ringsum deutlich
                double kontrast = 0.6 + 0.4 * Math.min(1, minStufe / 40);
                // Formatprüfung: Vierecke mit dem Seitenverhältnis eines Standardformats sind eher ein Blatt
                float[] geordnet = ordnen(q);
                double[] gd = new double[8];
                for (int k = 0; k < 8; k++) gd[k] = geordnet[k];
                double v = Entzerren.verhaeltnis(gd, w, h, 0);
                v = Math.min(v, 1 / v);
                double form = Math.abs(v / 0.7071 - 1) < 0.06 || Math.abs(v / 0.7727 - 1) < 0.035 || Math.abs(v / 0.6306 - 1) < 0.035 ? 1.2 : 1.0;
                // Gedächtnis: jede Ecke, die bleibt, wo sie war, zählt für diesen Kandidaten
                double treue = 1;
                if (vorher != null)
                    for (int k = 0; k < 4; k++)
                        if (Math.hypot(geordnet[2 * k] - vorher[2 * k], geordnet[2 * k + 1] - vorher[2 * k + 1]) < 0.015 * Math.max(w, h)) treue += 0.12;
                double note = halt * gleich * kontrast * form * treue * (alleHeller ? 1.0 : 0.8) * Math.pow(fl / flaecheBild, 0.2);
                if (note > besteNote) { besteNote = note; bestes = q.clone(); }
            }
        if (bestes == null) return null;
        return ordnen(bestes);
    }

    /**
     * Legt eine grob gefundene Gerade genau an die Kante: Ausgleichsgerade durch die Kantenpunkte in ihrer Nähe
     * (erst ±3, dann ±1,5 Pixel). Das Raster der Geradensuche (1 Grad, 1 Pixel) allein lässt den Rahmen zittern
     * und Seiten gelegentlich um ein paar Grad kippen.
     */
    private static void anlegen(Gerade l, float[] gx, float[] gy, float[] st, int w, int h, int schwelle) {
        for (int runde = 0; runde < 2; runde++) {
            double weit = runde == 0 ? 3 : 1.5, n = 0, mx = 0, my = 0, sxx = 0, syy = 0, sxy = 0;
            for (int durchgang = 0; durchgang < 2; durchgang++) {
                for (int y = 1; y < h - 1; y++)
                    for (int x = 1, i = y * w + 1; x < w - 1; x++, i++) {
                        if (st[i] <= schwelle || Math.abs(x * l.c + y * l.s - l.rho) > weit) continue;
                        if (Math.abs(gx[i] * l.c + gy[i] * l.s) < 0.9 * st[i]) continue;
                        double g = Math.min(st[i], 4.0 * schwelle);
                        if (durchgang == 0) { n += g; mx += g * x; my += g * y; }
                        else { sxx += g * (x - mx) * (x - mx); syy += g * (y - my) * (y - my); sxy += g * (x - mx) * (y - my); }
                    }
                if (durchgang == 0) {
                    if (n == 0) return;
                    mx /= n;
                    my /= n;
                }
            }
            if (sxx + syy < 1e-6) return;
            double richtung = 0.5 * Math.atan2(2 * sxy, sxx - syy), c = -Math.sin(richtung), s = Math.cos(richtung);
            if (c * l.c + s * l.s < 0) { c = -c; s = -s; }
            if (c * l.c + s * l.s < 0.99) return;   // mehr als ~8 Grad gekippt: dem Ergebnis nicht trauen
            l.c = c;
            l.s = s;
            l.rho = c * mx + s * my;
        }
        int grad = (int) Math.round(Math.toDegrees(Math.atan2(l.s, l.c)));
        l.grad = ((grad % 180) + 180) % 180;
    }

    /** Winkel zwischen zwei Geradenrichtungen, 0..90 Grad. */
    private static int winkel(int a, int b) {
        int d = Math.abs(a - b);
        return Math.min(d, 180 - d);
    }

    private static boolean schnitt(Gerade a, Gerade b, double[] q, int i) {
        double det = a.c * b.s - b.c * a.s;
        if (Math.abs(det) < 1e-6) return false;
        q[i] = (a.rho * b.s - b.rho * a.s) / det;
        q[i + 1] = (a.c * b.rho - b.c * a.rho) / det;
        return true;
    }

    /** Ecken im Uhrzeigersinn, beginnend oben links. */
    static float[] ordnen(double[] q) {
        double mx = (q[0] + q[2] + q[4] + q[6]) / 4, my = (q[1] + q[3] + q[5] + q[7]) / 4;
        Integer[] idx = {0, 1, 2, 3};
        Arrays.sort(idx, (i, j) -> Double.compare(Math.atan2(q[2 * i + 1] - my, q[2 * i] - mx), Math.atan2(q[2 * j + 1] - my, q[2 * j] - mx)));
        int start = 0;
        for (int k = 1; k < 4; k++)
            if (q[2 * idx[k]] + q[2 * idx[k] + 1] < q[2 * idx[start]] + q[2 * idx[start] + 1]) start = k;
        float[] e = new float[8];
        for (int k = 0; k < 4; k++) {
            int i = idx[(start + k) % 4];
            e[2 * k] = (float) q[2 * i];
            e[2 * k + 1] = (float) q[2 * i + 1];
        }
        return e;
    }

    /**
     * Schiebt die vier Seiten in einem größeren Graubild genau auf die Papierkante:
     * quer zu jeder Seite den stärksten Helligkeitssprung suchen, Gerade durch die Fundstellen legen.
     * q in Pixeln dieses Bildes, r = Suchweite in Pixeln.
     */
    public static float[] verfeinern(byte[] g, int w, int h, float[] q, int r) {
        double[][] ger = new double[4][];
        for (int k = 0; k < 4; k++) {
            int k1 = (k + 1) % 4;
            double x0 = q[2 * k], y0 = q[2 * k + 1], x1 = q[2 * k1], y1 = q[2 * k1 + 1], len = Math.hypot(x1 - x0, y1 - y0);
            double nx = -(y1 - y0) / len, ny = (x1 - x0) / len;
            double[] alt = {nx, ny, nx * x0 + ny * y0};
            ger[k] = alt;
            int m = 48;
            double[][] sprung = new double[m][2 * r + 1];
            int plus = 0, minus = 0;
            for (int i = 0; i < m; i++) {
                double t = 0.08 + 0.84 * i / (m - 1), x = x0 + (x1 - x0) * t, y = y0 + (y1 - y0) * t;
                double best = 0;
                for (int o = -r; o <= r; o++) {
                    double v = wert(g, w, h, x + (o + 2) * nx, y + (o + 2) * ny) - wert(g, w, h, x + (o - 2) * nx, y + (o - 2) * ny);
                    sprung[i][o + r] = v;
                    if (Math.abs(v) > Math.abs(best)) best = v;
                }
                if (best > 10) plus++; else if (best < -10) minus++;
            }
            double vorz = plus >= minus ? 1 : -1;
            double[] px = new double[m], py = new double[m];
            int np = 0;
            for (int i = 0; i < m; i++) {
                int bo = 0;
                double best = 10;
                for (int o = -r; o <= r; o++) if (sprung[i][o + r] * vorz > best) { best = sprung[i][o + r] * vorz; bo = o; }
                if (best <= 10) continue;
                double t = 0.08 + 0.84 * i / (m - 1);
                px[np] = x0 + (x1 - x0) * t + bo * nx;
                py[np++] = y0 + (y1 - y0) * t + bo * ny;
            }
            if (np < 12) continue;
            double[] neu = ausgleich(px, py, np, null);
            // Ausreißer (Schrift, Schatten) verwerfen und noch einmal
            double[] rest = new double[np];
            for (int i = 0; i < np; i++) rest[i] = Math.abs(neu[0] * px[i] + neu[1] * py[i] - neu[2]);
            double[] sort = rest.clone();
            Arrays.sort(sort);
            double grenze = Math.max(1.0, 2 * sort[np / 2]);
            boolean[] drin = new boolean[np];
            int nd = 0;
            for (int i = 0; i < np; i++) if (drin[i] = rest[i] <= grenze) nd++;
            if (nd >= 10) neu = ausgleich(px, py, np, drin);
            if (neu[0] * nx + neu[1] * ny < 0) { neu[0] = -neu[0]; neu[1] = -neu[1]; neu[2] = -neu[2]; }
            ger[k] = neu;
        }
        float[] e = new float[8];
        for (int k = 0; k < 4; k++) {
            double[] a = ger[(k + 3) % 4], b = ger[k];
            double det = a[0] * b[1] - b[0] * a[1];
            if (Math.abs(det) < 1e-9) return q;
            e[2 * k] = (float) ((a[2] * b[1] - b[2] * a[1]) / det);
            e[2 * k + 1] = (float) ((a[0] * b[2] - b[0] * a[2]) / det);
            if (Math.hypot(e[2 * k] - q[2 * k], e[2 * k + 1] - q[2 * k + 1]) > 3 * r) return q;
        }
        return e;
    }

    /** Ausgleichsgerade (kleinste Abstände) durch Punkte: {nx, ny, rho}. */
    private static double[] ausgleich(double[] x, double[] y, int n, boolean[] drin) {
        double mx = 0, my = 0;
        int c = 0;
        for (int i = 0; i < n; i++) if (drin == null || drin[i]) { mx += x[i]; my += y[i]; c++; }
        mx /= c;
        my /= c;
        double sxx = 0, syy = 0, sxy = 0;
        for (int i = 0; i < n; i++) if (drin == null || drin[i]) {
            double dx = x[i] - mx, dy = y[i] - my;
            sxx += dx * dx; syy += dy * dy; sxy += dx * dy;
        }
        double richtung = 0.5 * Math.atan2(2 * sxy, sxx - syy);
        double nx = -Math.sin(richtung), ny = Math.cos(richtung);
        return new double[]{nx, ny, nx * mx + ny * my};
    }

    private static double wert(byte[] g, int w, int h, double x, double y) {
        int xi = (int) Math.round(x), yi = (int) Math.round(y);
        xi = xi < 0 ? 0 : xi >= w ? w - 1 : xi;
        yi = yi < 0 ? 0 : yi >= h ? h - 1 : yi;
        return g[yi * w + xi] & 255;
    }

    private static int[] rang(int[] a, int w, int h, int r, boolean max) {
        int[] t = new int[a.length], b = new int[a.length];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int m = a[y * w + x];
                for (int k = Math.max(0, x - r); k <= Math.min(w - 1, x + r); k++) {
                    int v = a[y * w + k];
                    if (max ? v > m : v < m) m = v;
                }
                t[y * w + x] = m;
            }
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int m = t[y * w + x];
                for (int k = Math.max(0, y - r); k <= Math.min(h - 1, y + r); k++) {
                    int v = t[k * w + x];
                    if (max ? v > m : v < m) m = v;
                }
                b[y * w + x] = m;
            }
        return b;
    }

    private static int[] glatt(int[] a, int w, int h) {
        int[] b = new int[a.length];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int s = 0, c = 0;
                for (int j = Math.max(0, y - 1); j <= Math.min(h - 1, y + 1); j++)
                    for (int k = Math.max(0, x - 1); k <= Math.min(w - 1, x + 1); k++) { s += a[j * w + k]; c++; }
                b[y * w + x] = s / c;
            }
        return b;
    }
}
