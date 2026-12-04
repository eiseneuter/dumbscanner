package app.dumbscanner;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * Winziger PDF-Schreiber: eine Seite je Bild, das Bild füllt die Seite;
 * die Seitengröße ergibt sich aus Pixelmaß und dpi (2480x3508 bei 300 dpi = A4).
 * Graubilder verlustfrei (Flate), Farbfotos als JPEG durchgereicht.
 */
public final class PdfWriter {
    private final OutputStream aus;
    private long pos;
    private final ArrayList<Long> versatz = new ArrayList<>();   // Index = Objektnummer - 1
    private final ArrayList<Integer> seiten = new ArrayList<>();

    public PdfWriter(OutputStream aus) throws IOException {
        this.aus = aus;
        versatz.add(0L);   // 1 = Katalog
        versatz.add(0L);   // 2 = Seitenbaum
        s("%PDF-1.4\n%âãÏÓ\n");
    }

    /** Graubild, 1 Byte je Pixel. */
    public void grauSeite(byte[] grau, int w, int h, double dpi) throws IOException {
        // PNG-Vorhersage "Up": jede Zeile als Differenz zur Zeile darüber, packt deutlich besser
        ByteArrayOutputStream puffer = new ByteArrayOutputStream(grau.length / 8 + 1024);
        Deflater d = new Deflater(7);
        try (DeflaterOutputStream z = new DeflaterOutputStream(puffer, d, 1 << 16)) {
            byte[] zeile = new byte[w + 1];
            zeile[0] = 2;
            for (int y = 0; y < h; y++) {
                int i = y * w;
                if (y == 0) System.arraycopy(grau, 0, zeile, 1, w);
                else for (int x = 0; x < w; x++) zeile[x + 1] = (byte) (grau[i + x] - grau[i + x - w]);
                z.write(zeile);
            }
        } finally {
            d.end();
        }
        seite(puffer.toByteArray(), w, h, dpi, "/ColorSpace /DeviceGray /BitsPerComponent 8 /Filter /FlateDecode"
                + " /DecodeParms << /Predictor 15 /Colors 1 /BitsPerComponent 8 /Columns " + w + " >>");
    }

    /** Fertig kodiertes JPEG (Farbe oder Grau). */
    public void jpegSeite(byte[] jpeg, int w, int h, double dpi, boolean grau) throws IOException {
        seite(jpeg, w, h, dpi, "/ColorSpace " + (grau ? "/DeviceGray" : "/DeviceRGB") + " /BitsPerComponent 8 /Filter /DCTDecode");
    }

    private void seite(byte[] daten, int w, int h, double dpi, String art) throws IOException {
        float pw = (float) (w * 72 / dpi), ph = (float) (h * 72 / dpi);
        int bild = neu();
        s("<< /Type /XObject /Subtype /Image /Width " + w + " /Height " + h + " " + art + " /Length " + daten.length + " >>\nstream\n");
        aus.write(daten);
        pos += daten.length;
        s("\nendstream\nendobj\n");
        String inhalt = "q " + z(pw) + " 0 0 " + z(ph) + " 0 0 cm /Im0 Do Q";
        int strom = neu();
        s("<< /Length " + inhalt.length() + " >>\nstream\n" + inhalt + "\nendstream\nendobj\n");
        int seite = neu();
        s("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + z(pw) + " " + z(ph) + "] /Resources << /XObject << /Im0 "
                + bild + " 0 R >> >> /Contents " + strom + " 0 R >>\nendobj\n");
        seiten.add(seite);
    }

    /** Schreibt Verzeichnis und Schluss; der Strom bleibt offen. */
    public void fertig() throws IOException {
        versatz.set(0, pos);
        s("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
        versatz.set(1, pos);
        StringBuilder k = new StringBuilder();
        for (int nr : seiten) k.append(nr).append(" 0 R ");
        s("2 0 obj\n<< /Type /Pages /Count " + seiten.size() + " /Kids [ " + k + "] >>\nendobj\n");
        long xref = pos;
        s("xref\n0 " + (versatz.size() + 1) + "\n0000000000 65535 f \n");
        for (long v : versatz) s(String.format("%010d 00000 n \n", v));
        s("trailer\n<< /Size " + (versatz.size() + 1) + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
        aus.flush();
    }

    private int neu() throws IOException {
        versatz.add(pos);
        s(versatz.size() + " 0 obj\n");
        return versatz.size();
    }

    private static String z(float f) {
        return String.format(java.util.Locale.ROOT, "%.2f", f);
    }

    private void s(String t) throws IOException {
        byte[] b = t.getBytes(StandardCharsets.ISO_8859_1);
        aus.write(b);
        pos += b.length;
    }
}
