package app.dumbscanner;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Die Werkbank: macht im Hintergrund aus einem Kamerafoto eine fertige Seite.
 * Je Seite liegen in der Sitzung: name.roh (Kamerafoto), name.eck (Drehung, Brennweite, S/W-Stärke, Ecken),
 * name.jpg (zugeschnitten, Farbe) und name.png (zugeschnitten, S/W-Filter).
 */
final class Werk {
    private Werk() {}

    /** Ein Faden für alles Schwere, damit nie zwei große Bilder gleichzeitig im Speicher liegen. */
    static final ExecutorService arbeiter = Executors.newSingleThreadExecutor();
    /** Seitenname -> Zahl der Aufträge, die für diese Seite noch anstehen (der laufende zählt mit). */
    private static final HashMap<String, Integer> wartend = new HashMap<>();
    /** Wird im Oberflächen-Faden gerufen, sobald eine Seite fertig ist. */
    static volatile Runnable beobachter;
    static volatile String fehler;
    /** Seitenname -> Ecken aus dem Sucherbild im Moment der Aufnahme, als Anhaltspunkt für die genaue Suche. */
    static final ConcurrentHashMap<String, float[]> hinweise = new ConcurrentHashMap<>();
    private static final Handler ui = new Handler(Looper.getMainLooper());

    static final class Eck {
        int rot;       // Grad, um die das Kamerafoto zu drehen ist, damit es aufrecht steht
        int dreh;      // Vierteldrehungen, die der Nutzer der fertigen Seite verpasst hat
        float f35;     // Brennweite als Kleinbild-Äquivalent, 0 = unbekannt
        float sw = 0.5f; // Stärke des S/W-Filters, 0..1
        float[] q;     // Ecken als Anteile des aufrechten Fotos, null = noch nicht gesucht
    }

    static File datei(File ordner, String name, String endung) {
        return new File(ordner, name + "." + endung);
    }

    static Eck lesen(File ordner, String name) {
        Eck e = new Eck();
        try {
            String[] t = new String(Files.readAllBytes(datei(ordner, name, "eck").toPath()), StandardCharsets.UTF_8).trim().split(" ");
            e.rot = Integer.parseInt(t[0]);
            e.dreh = Integer.parseInt(t[1]);
            e.f35 = Float.parseFloat(t[2]);
            // Feld 4 (S/W-Stärke) kam später dazu: alte Dateien haben 3 oder 11 Felder, neue 4 oder 12
            int ab = 3;
            if (t.length == 4 || t.length == 12) e.sw = Float.parseFloat(t[ab++]);
            if (t.length >= ab + 8) {
                e.q = new float[8];
                for (int i = 0; i < 8; i++) e.q[i] = Float.parseFloat(t[ab + i]);
            }
        } catch (Exception egal) {
            // fehlende oder kaputte Datei: Vorgaben
        }
        return e;
    }

    static void schreiben(File ordner, String name, Eck e) throws Exception {
        StringBuilder s = new StringBuilder(e.rot + " " + e.dreh + " " + e.f35 + " " + e.sw);
        if (e.q != null) for (float v : e.q) s.append(' ').append(String.format(Locale.ROOT, "%.5f", v));
        Files.write(datei(ordner, name, "eck").toPath(), s.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Neues Kamerafoto ablegen und zur Verarbeitung einreihen. */
    static void aufnehmen(File ordner, String name, byte[] jpeg, int rot, float[] hinweis) throws Exception {
        if (hinweis != null) hinweise.put(name, hinweis); else hinweise.remove(name);
        Eck e = new Eck();
        e.rot = rot;
        try {
            e.f35 = new ExifInterface(new ByteArrayInputStream(jpeg)).getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0);
        } catch (Exception egal) {
            // dann eben ohne Brennweite
        }
        Files.write(datei(ordner, name, "roh").toPath(), jpeg);
        schreiben(ordner, name, e);
        einreihen(ordner, name);
    }

    /** Wie viele Seiten gerade in Arbeit sind. */
    static int offen() {
        synchronized (wartend) { return wartend.size(); }
    }

    static boolean wartet(String name) {
        synchronized (wartend) { return wartend.containsKey(name); }
    }

    /** Seite (neu) rechnen lassen. Stehen mehrere Aufträge für dieselbe Seite an, rechnet nur der letzte. */
    static void einreihen(File ordner, String name) {
        synchronized (wartend) { wartend.merge(name, 1, Integer::sum); }
        arbeiter.execute(() -> {
            boolean letzter;
            synchronized (wartend) {
                int n = wartend.getOrDefault(name, 1);
                letzter = n <= 1;
                if (!letzter) wartend.put(name, n - 1);
            }
            if (!letzter) return;
            try {
                verarbeiten(ordner, name);
            } catch (Throwable t) {
                fehler = String.valueOf(t);
            }
            synchronized (wartend) {
                int n = wartend.getOrDefault(name, 1);
                if (n <= 1) wartend.remove(name); else wartend.put(name, n - 1);
            }
            melden();
        });
    }

    static void melden() {
        ui.post(() -> {
            Runnable b = beobachter;
            if (b != null) b.run();
        });
    }

    /** Kamerafoto aufrecht laden; maxLang > 0 verkleinert grob auf etwa diese Kantenlänge. */
    static Bitmap rohLaden(File ordner, String name, int rot, int maxLang) {
        String pfad = datei(ordner, name, "roh").getPath();
        BitmapFactory.Options o = new BitmapFactory.Options();
        if (maxLang > 0) {
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(pfad, o);
            o.inSampleSize = 1;
            while (Math.max(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= maxLang) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
        }
        Bitmap b = BitmapFactory.decodeFile(pfad, o);
        if (b == null || rot % 360 == 0) return b;
        Matrix m = new Matrix();
        m.postRotate(rot);
        Bitmap d = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        if (d != b) b.recycle();
        return d;
    }

    /** Foto -> Blatt finden (falls noch keine Ecken da sind) -> zuschneiden, entzerren -> Farb- und S/W-Fassung. */
    static void verarbeiten(File ordner, String name) throws Exception {
        if (!datei(ordner, name, "roh").exists()) return;   // inzwischen gelöscht
        Eck e = lesen(ordner, name);
        Bitmap b = rohLaden(ordner, name, e.rot, 0);
        if (b == null) throw new Exception("Foto nicht lesbar");
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        b.recycle();
        if (e.q == null) {
            e.q = Entzerren.ecken(px, w, h, hinweise.remove(name));
            if (e.q == null) e.q = new float[]{0, 0, 1, 0, 1, 1, 0, 1};   // nichts gefunden: ganzes Bild
            schreiben(ordner, name, e);
        }
        int[] aus = new int[2];
        int[] z = Entzerren.zuschneiden(px, w, h, e.q, e.f35 > 0 ? e.f35 / 43.27 * Math.hypot(w, h) : 0, aus);
        px = null;
        int zw = aus[0], zh = aus[1];
        for (int i = 0; i < (e.dreh & 3); i++) {
            z = Entzerren.drehen(z, zw, zh);
            int t = zw;
            zw = zh;
            zh = t;
        }
        File jpg = datei(ordner, name, "jpg"), png = datei(ordner, name, "png"), tmp = datei(ordner, name, "tmp");
        Bitmap farbe = Bitmap.createBitmap(z, zw, zh, Bitmap.Config.ARGB_8888);
        try (OutputStream o = new FileOutputStream(tmp)) {
            farbe.compress(Bitmap.CompressFormat.JPEG, 90, o);
        }
        farbe.recycle();
        Filter.anwenden(z, zw, zh, e.sw);
        Bitmap sw = Bitmap.createBitmap(z, zw, zh, Bitmap.Config.ARGB_8888);
        z = null;
        try (OutputStream o = new FileOutputStream(png)) {
            sw.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
        sw.recycle();
        // Das .jpg erscheint erst, wenn beide Fassungen fertig sind
        if (!tmp.renameTo(jpg)) throw new Exception("Ablegen fehlgeschlagen");
    }
}
