import app.dumbscanner.Entzerren;
import app.dumbscanner.Filter;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/**
 * PC-Test der Blatterkennung: KantenTest ausOrdner foto [x0 y0 x1 y1 x2 y2 x3 y3]
 * (-Dbrennweite=… setzt die Brennweite in Pixeln des Fotos, sonst wird eine übliche Handykamera angenommen)
 * Gibt die gefundenen Ecken (in Pixeln) und, falls Soll-Ecken angegeben sind, den größten Fehler aus;
 * schreibt das entzerrte und das gefilterte Blatt.
 */
public class KantenTest {
    public static void main(String[] a) throws Exception {
        File f = new File(a[1]);
        BufferedImage b = ImageIO.read(f);
        int w = b.getWidth(), h = b.getHeight();
        int[] px = b.getRGB(0, 0, w, h, null, 0, w);
        long t = System.currentTimeMillis();
        float[] q = Entzerren.ecken(px, w, h, null);
        long t1 = System.currentTimeMillis();
        String name = f.getName().replaceAll("\\.\\w+$", "");
        if (q == null) { System.out.println(name + ": NICHTS GEFUNDEN (" + (t1 - t) + " ms)"); return; }
        StringBuilder s = new StringBuilder(name + ": ");
        double fehler = 0;
        for (int i = 0; i < 8; i++) {
            double p = q[i] * ((i % 2 == 0 ? w : h) - 1);
            s.append(Math.round(p)).append(i % 2 == 0 ? "," : " ");
            if (a.length >= 10) fehler = Math.max(fehler, Math.abs(p - Double.parseDouble(a[2 + i])));
        }
        int[] aus = new int[2];
        int[] z = Entzerren.zuschneiden(px, w, h, q, Double.parseDouble(System.getProperty("brennweite", "0")), aus);
        long t2 = System.currentTimeMillis();
        s.append("-> ").append(aus[0]).append("x").append(aus[1]).append(String.format(" (%.3f)", aus[0] / (double) aus[1]));
        if (a.length >= 10) s.append(String.format("  Fehler max %.1f px = %.2f %%", fehler, 100 * fehler / Math.max(w, h)));
        s.append("  ").append(t1 - t).append("+").append(t2 - t1).append(" ms");
        System.out.println(s);
        BufferedImage o = new BufferedImage(aus[0], aus[1], BufferedImage.TYPE_INT_RGB);
        o.setRGB(0, 0, aus[0], aus[1], z, 0, aus[0]);
        ImageIO.write(o, "jpg", new File(a[0], name + "_blatt.jpg"));
        Filter.anwenden(z, aus[0], aus[1]);
        o.setRGB(0, 0, aus[0], aus[1], z, 0, aus[0]);
        ImageIO.write(o, "png", new File(a[0], name + "_sw.png"));
    }
}
