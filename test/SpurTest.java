import app.dumbscanner.Kanten;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Random;
import javax.imageio.ImageIO;

/**
 * PC-Test der Rahmen-Nachführung: simuliert Sucherbilder einer leicht wackelnden Kamera (Versatz + Rauschen)
 * und misst, wie stark die rohe Erkennung und der nachgeführte Rahmen zittern (in % der Bildkante,
 * Kamerabewegung herausgerechnet). SpurTest foto [bilder]
 */
public class SpurTest {
    public static void main(String[] a) throws Exception {
        BufferedImage b = ImageIO.read(new File(a[0]));
        int W = b.getWidth(), H = b.getHeight(), bilder = a.length > 1 ? Integer.parseInt(a[1]) : 40;
        double wackel = a.length > 2 ? Double.parseDouble(a[2]) : 1;   // 0 = Stativ, 1 = bis ±1 % des Bildes
        StringBuilder verlauf = new StringBuilder();
        int[] px = b.getRGB(0, 0, W, H, null, 0, W);
        int f = Math.round(Math.max(W, H) / 300f), rand = 3 * f, gw = (W - 2 * rand) / f, gh = (H - 2 * rand) / f;
        Random z = new Random(1);
        float[] spur = null;
        float[] letzterFremd = null;
        int fehl = 0, fremd = 0, leer = 0, spruenge = 0;
        double rohMax = 0, spurMax = 0;
        float[] rohErst = null, spurErst = null;
        for (int n = 0; n < bilder; n++) {
            int dx = (int) Math.round((z.nextInt(2 * rand + 1) - rand) * wackel), dy = (int) Math.round((z.nextInt(2 * rand + 1) - rand) * wackel);
            byte[] g = new byte[gw * gh], gu = new byte[gw * gh], gv = new byte[gw * gh];
            for (int y = 0; y < gh; y++)
                for (int x = 0; x < gw; x++) {
                    int s = 0, r = 0, gr = 0, bl = 0;
                    for (int j = 0; j < f; j++)
                        for (int k = 0; k < f; k++) {
                            int c = px[(rand + dy + y * f + j) * W + rand + dx + x * f + k];
                            s += (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 151 + (c & 255) * 28) >> 8;
                            r += (c >> 16) & 255; gr += (c >> 8) & 255; bl += c & 255;
                        }
                    r /= f * f; gr /= f * f; bl /= f * f;
                    g[y * gw + x] = (byte) Math.max(0, Math.min(255, s / (f * f) + (int) Math.round(z.nextGaussian() * 4)));
                    gu[y * gw + x] = (byte) Math.max(0, Math.min(255, 128 + ((-43 * r - 85 * gr + 128 * bl) >> 8) + (int) Math.round(z.nextGaussian() * 3)));
                    gv[y * gw + x] = (byte) Math.max(0, Math.min(255, 128 + ((128 * r - 107 * gr - 21 * bl) >> 8) + (int) Math.round(z.nextGaussian() * 3)));
                }
            float[] vorher = null;
            if (spur != null) {
                vorher = new float[8];
                for (int i = 0; i < 8; i += 2) { vorher[i] = spur[i] * gw - 0.5f; vorher[i + 1] = spur[i + 1] * gh - 0.5f; }
            }
            float[] fund = Kanten.finden(new byte[][]{g, gu, gv}, gw, gh, vorher);
            if (fund != null) {
                fund = Kanten.verfeinern(g, gw, gh, fund, 3);
                for (int i = 0; i < 8; i += 2) { fund[i] = (fund[i] + 0.5f) / gw; fund[i + 1] = (fund[i + 1] + 0.5f) / gh; }
            } else leer++;
            if (a.length > 3 && fund != null) {
                StringBuilder s = new StringBuilder(n + ":");
                for (int i = 0; i < 8; i += 2) s.append(String.format(" %.0f,%.0f", fund[i] * gw * f + rand + dx, fund[i + 1] * gh * f + rand + dy));
                System.out.println(s);
            }
            // dieselbe Nachführung wie in KameraActivity
            if (fund == null) { if (++fehl >= 4) spur = null; }
            else {
                fehl = 0;
                if (spur == null) {
                    spur = fund;
                    fremd = 0;
                } else if (abstand(fund, spur) < 0.015f) {
                    // dasselbe Viereck: gedämpft folgen, Winziges ignorieren
                    fremd = 0;
                    letzterFremd = null;
                    for (int i = 0; i < 8; i++) {
                        float d = fund[i] - spur[i];
                        if (Math.abs(d) > 0.003f) spur[i] += 0.35f * d;
                    }
                } else if (verschoben(fund, spur)) {
                    // alle vier Ecken gleich versetzt: das Telefon wurde bewegt, zügig mitgehen
                    fremd = 0;
                    letzterFremd = null;
                    for (int i = 0; i < 8; i++) spur[i] += 0.7f * (fund[i] - spur[i]);
                } else {
                    // ein anderes Viereck (z. B. eine Seite springt auf eine Nachbarkante): erst übernehmen,
                    // wenn es sich vier Bilder in Folge unverändert zeigt
                    fremd = letzterFremd != null && abstand(fund, letzterFremd) < 0.02f ? fremd + 1 : 1;
                    letzterFremd = fund;
                    if (fremd >= 4) {
                        spur = fund;
                        fremd = 0;
                        letzterFremd = null;
                        spruenge++;
                    }
                }
            }
            // Kamerabewegung herausrechnen und mit dem ersten Bild vergleichen
            float[] roh = fund == null ? null : fund.clone(), sp = spur == null ? null : spur.clone();
            for (float[] q : new float[][]{roh, sp}) if (q != null) for (int i = 0; i < 8; i += 2) { q[i] += (float) dx / f / gw; q[i + 1] += (float) dy / f / gh; }
            if (roh != null) { if (rohErst == null) rohErst = roh; rohMax = Math.max(rohMax, abstand(roh, rohErst)); verlauf.append(String.format(" %.1f", 100 * abstand(roh, rohErst))); }
            if (sp != null && n >= 5) { if (spurErst == null) spurErst = sp; spurMax = Math.max(spurMax, abstand(sp, spurErst)); }
            if (n == bilder - 1 && sp != null) {
                StringBuilder s = new StringBuilder("Ecken zuletzt (Foto-Pixel):");
                for (int i = 0; i < 8; i += 2) s.append(' ').append(Math.round(sp[i] * gw * f + rand - f / 2f)).append(',').append(Math.round(sp[i + 1] * gh * f + rand - f / 2f));
                System.out.println(s);
            }
        }
        System.out.println("roh je Bild (%):" + verlauf);
        System.out.printf("%s: %d Bilder, %d ohne Fund, %d Rahmenwechsel, Zittern roh %.2f %%, nachgeführt %.2f %%%n",
                new File(a[0]).getName(), bilder, leer, spruenge, 100 * rohMax, 100 * spurMax);
    }

    /** Sind alle vier Ecken um (fast) denselben Betrag in dieselbe Richtung versetzt? */
    static boolean verschoben(float[] a, float[] b) {
        float mx = 0, my = 0;
        for (int i = 0; i < 8; i += 2) { mx += (a[i] - b[i]) / 4; my += (a[i + 1] - b[i + 1]) / 4; }
        for (int i = 0; i < 8; i += 2)
            if (Math.abs(a[i] - b[i] - mx) > 0.012f || Math.abs(a[i + 1] - b[i + 1] - my) > 0.012f) return false;
        return true;
    }

    static float abstand(float[] a, float[] b) {
        float m = 0;
        for (int i = 0; i < 8; i++) m = Math.max(m, Math.abs(a[i] - b[i]));
        return m;
    }
}
