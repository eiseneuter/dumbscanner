package app.dumbscanner;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Naher Ausschnitt einer fertigen Seite, so wie er in der gewählten PDF-Qualitätsstufe aussehen wird:
 * verkleinert (und bei Farbseiten JPEG-komprimiert) wie beim Export, dann wieder vergrößert gezeigt.
 * Mit dem Finger verschiebt man den Ausschnitt über die Seite, um eine kritische Stelle zu suchen.
 */
class Ausschnitt extends View {
    private static final float ZOOM = 2.2f;          // Bildschirmpixel je Seitenpixel (bei voller Auflösung)
    private final ExecutorService rechner = Executors.newSingleThreadExecutor();
    private final Paint glatt = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF ziel = new RectF();
    private BitmapRegionDecoder seite;
    private boolean farbe;
    private int stufe = 4;
    private float mx = -1, my;                       // Mitte des Ausschnitts in Seitenpixeln
    private Bitmap bild;                             // zuletzt gerechneter Ausschnitt …
    private float bildX, bildY, bildW, bildH;        // … und welches Stück der Seite er zeigt
    private volatile int auftrag;
    private float letztX, letztY;

    Ausschnitt(Context c) {
        super(c);
        setBackgroundColor(0xFF808080);
    }

    /** farbe: die Seite wird als JPEG ins PDF geschrieben (sonst verlustfrei grau). */
    void setzen(File datei, boolean farbe) {
        this.farbe = farbe;
        try {
            seite = BitmapRegionDecoder.newInstance(datei.getPath(), false);
        } catch (Throwable e) {
            seite = null;
        }
        mx = -1;
        rechnen();
    }

    void stufe(int s) {
        stufe = s;
        rechnen();
    }

    void schliessen() {
        auftrag++;
        rechner.shutdown();
    }

    @Override
    protected void onSizeChanged(int w, int h, int aw, int ah) {
        rechnen();
    }

    private void rechnen() {
        BitmapRegionDecoder s = seite;
        if (s == null || getWidth() == 0) return;
        int sw = s.getWidth(), sh = s.getHeight();
        float w = Math.min(sw, getWidth() / ZOOM), h = Math.min(sh, getHeight() / ZOOM);
        if (mx < 0) {            // Anfang: oberes Drittel, dort steht meist Schrift
            mx = sw / 2f;
            my = sh / 3f;
        }
        mx = Math.max(w / 2, Math.min(sw - w / 2, mx));
        my = Math.max(h / 2, Math.min(sh - h / 2, my));
        Rect r = new Rect(Math.round(mx - w / 2), Math.round(my - h / 2), Math.round(mx + w / 2), Math.round(my + h / 2));
        int nr = ++auftrag, st = stufe;
        boolean bunt = farbe;
        rechner.execute(() -> {
            if (nr != auftrag) return;
            try {
                Bitmap b = s.decodeRegion(r, null);
                float skala = MainActivity.PDF_SKALA[st - 1];
                if (skala < 0.999f) {
                    Bitmap k = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * skala)), Math.max(1, Math.round(b.getHeight() * skala)), true);
                    if (k != b) b.recycle();
                    b = k;
                }
                if (bunt && st < 5) {
                    ByteArrayOutputStream puffer = new ByteArrayOutputStream();
                    b.compress(Bitmap.CompressFormat.JPEG, MainActivity.PDF_JPEG[st - 1], puffer);
                    b.recycle();
                    b = BitmapFactory.decodeByteArray(puffer.toByteArray(), 0, puffer.size());
                }
                Bitmap fertig = b;
                post(() -> {
                    if (nr != auftrag) return;
                    bild = fertig;
                    bildX = r.left;
                    bildY = r.top;
                    bildW = r.width();
                    bildH = r.height();
                    invalidate();
                });
            } catch (Throwable egal) {
                // kein Ausschnitt – die Stufen lassen sich trotzdem wählen
            }
        });
    }

    @Override
    protected void onDraw(Canvas c) {
        if (bild == null) return;
        // Solange der neue Ausschnitt noch gerechnet wird, wandert der alte mit dem Finger mit
        float z = getWidth() / Math.min(seite.getWidth(), getWidth() / ZOOM);
        float links = getWidth() / 2f + (bildX - mx) * z, oben = getHeight() / 2f + (bildY - my) * z;
        ziel.set(links, oben, links + bildW * z, oben + bildH * z);
        c.drawBitmap(bild, null, ziel, glatt);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (seite == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            case MotionEvent.ACTION_MOVE: {
                float z = getWidth() / Math.min(seite.getWidth(), getWidth() / ZOOM);
                mx -= (e.getX() - letztX) / z;
                my -= (e.getY() - letztY) / z;
                rechnen();
                invalidate();
                break;
            }
            default:
                break;
        }
        letztX = e.getX();
        letztY = e.getY();
        return true;
    }
}
