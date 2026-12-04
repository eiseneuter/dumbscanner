import app.dumbscanner.Filter;
import app.dumbscanner.PdfWriter;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileOutputStream;
import javax.imageio.ImageIO;

/** PC-Test: FilterTest aus.pdf bild1 [bild2 …] -> gefilterte PNGs neben das PDF und ein PDF mit allen Seiten. */
public class FilterTest {
    public static void main(String[] a) throws Exception {
        File pdf = new File(a[0]);
        try (FileOutputStream f = new FileOutputStream(pdf)) {
            PdfWriter p = new PdfWriter(f);
            for (int k = 1; k < a.length; k++) {
                BufferedImage b = ImageIO.read(new File(a[k]));
                int w = b.getWidth(), h = b.getHeight();
                int[] px = b.getRGB(0, 0, w, h, null, 0, w);
                long t = System.currentTimeMillis();
                Filter.anwenden(px, w, h);
                System.out.println(a[k] + ": " + w + "x" + h + ", " + (System.currentTimeMillis() - t) + " ms");
                BufferedImage o = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
                o.setRGB(0, 0, w, h, px, 0, w);
                ImageIO.write(o, "png", new File(pdf.getParentFile(), "seite" + k + ".png"));
                byte[] g = new byte[w * h];
                for (int i = 0; i < g.length; i++) g[i] = (byte) px[i];
                p.grauSeite(g, w, h, 300);
            }
            p.fertig();
        }
    }
}
