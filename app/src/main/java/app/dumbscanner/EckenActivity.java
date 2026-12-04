package app.dumbscanner;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Bearbeiten einer Seite, alles in einer Ansicht: das ganze Foto, schon mit dem S/W-Filter in der eingestellten
 * Stärke und in der gewählten Drehung. Darunter vier Symbolknöpfe (Zurück, Ecken, Drehen, Übernehmen) und der
 * S/W-Regler, der sofort wirkt. Die Ecken lassen sich ziehen, solange der Ecken-Knopf an ist.
 * Die Ansicht lässt sich mit zwei Fingern vergrößern und verschieben; die Griffe arbeiten auch im Ausschnitt.
 * Erwartet den Seitennamen im Extra „name“. „Übernehmen“ führt in die Übersicht; „Zurück“ gibt den Namen zurück,
 * damit die Vorschau der Seite wieder aufgeht.
 */
public class EckenActivity extends Activity {
    private static final int GIFT = 0xFFC6FF00;
    private static final float SW_NORMAL = 0.5f;
    private File ordner;
    private String name;
    private Werk.Eck eck;
    private Feld feld;
    private Symbol eckenKnopf;

    // Das gefilterte Foto wird im Hintergrund gerechnet, nur der neueste Auftrag zählt
    private final ExecutorService rechner = Executors.newSingleThreadExecutor();
    private volatile int auftrag;
    private volatile int[] rohPx;
    private int rohW, rohH;

    @Override
    protected void attachBaseContext(Context basis) {
        super.attachBaseContext(Sprache.anwenden(basis));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ordner = new File(getFilesDir(), "sitzung");
        name = getIntent().getStringExtra("name");
        eck = Werk.lesen(ordner, name);
        if (eck.q == null) eck.q = new float[]{0, 0, 1, 0, 1, 1, 0, 1};
        // nach „Zurück“ (ohne Übernehmen) geht die Vorschau der Seite wieder auf
        setResult(RESULT_OK, new Intent().putExtra("name", name));

        LinearLayout wurzel = new LinearLayout(this);
        wurzel.setOrientation(LinearLayout.VERTICAL);
        wurzel.setBackgroundColor(Color.BLACK);
        wurzel.setFitsSystemWindows(true);
        feld = new Feld();
        wurzel.addView(feld, new LinearLayout.LayoutParams(-1, 0, 1));

        // Symbolknöpfe: Zurück, Ecken, Drehen, Übernehmen
        LinearLayout knoepfe = new LinearLayout(this);
        knoepfe.setPadding(dp(16), dp(6), dp(16), dp(2));
        Symbol zurueck = new Symbol(Symbol.ZURUECK, R.string.abbrechen), drehen = new Symbol(Symbol.DREHEN, R.string.drehen), ok = new Symbol(Symbol.HAKEN, R.string.uebernehmen);
        eckenKnopf = new Symbol(Symbol.ECKEN, R.string.ecken);
        ok.an(true);
        zurueck.setOnClickListener(v -> finish());
        eckenKnopf.setOnClickListener(v -> {
            feld.griffe = !feld.griffe;
            eckenKnopf.an(feld.griffe);
            feld.invalidate();
        });
        drehen.setOnClickListener(v -> {
            eck.dreh = (eck.dreh + 3) & 3;   // immer 90° nach links
            feld.invalidate();
        });
        ok.setOnClickListener(v -> {
            try {
                Werk.schreiben(ordner, name, eck);
                Werk.einreihen(ordner, name);
            } catch (Exception e) {
                Werk.fehler = String.valueOf(e);
            }
            setResult(RESULT_CANCELED);   // fertig bearbeitet: zurück in die Übersicht, nicht in die Vorschau
            finish();
        });
        for (Symbol s : new Symbol[]{zurueck, eckenKnopf, drehen, ok}) {
            // gleichmäßig verteilt: jeder Knopf mittig in seinem Viertel
            LinearLayout fach = new LinearLayout(this);
            fach.setGravity(Gravity.CENTER);
            fach.addView(s, new LinearLayout.LayoutParams(dp(56), dp(56)));
            knoepfe.addView(fach, new LinearLayout.LayoutParams(0, -2, 1));
        }
        wurzel.addView(knoepfe);

        // S/W-Regler mit Rücksetzknopf
        LinearLayout regler = new LinearLayout(this);
        regler.setGravity(Gravity.CENTER_VERTICAL);
        regler.setPadding(dp(20), dp(6), dp(16), dp(14));
        TextView sw = new TextView(this);
        sw.setText(R.string.sw_regler);
        sw.setTextColor(Color.WHITE);
        sw.setTextSize(15);
        sw.setTypeface(Typeface.DEFAULT_BOLD);
        regler.addView(sw);
        SeekBar schieber = new SeekBar(this);
        schieber.setMax(100);
        schieber.setProgress(Math.round(eck.sw * 100));
        schieber.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int wert, boolean vomNutzer) {
                if (!vomNutzer) return;
                eck.sw = wert / 100f;
                rechnen();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        regler.addView(schieber, new LinearLayout.LayoutParams(0, dp(44), 1));
        TextView reset = new TextView(this);
        reset.setText(R.string.sw_reset);
        reset.setTextColor(Color.WHITE);
        reset.setTextSize(13);
        reset.setTypeface(Typeface.DEFAULT_BOLD);
        reset.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setStroke(dp(2), 0xFF888888);
        reset.setBackground(g);
        reset.setOnClickListener(v -> {
            eck.sw = SW_NORMAL;
            schieber.setProgress(Math.round(SW_NORMAL * 100));
            rechnen();
        });
        regler.addView(reset);
        wurzel.addView(regler);
        setContentView(wurzel);

        new Thread(() -> {
            Bitmap bild = Werk.rohLaden(ordner, name, eck.rot, 1600);
            if (bild == null) return;
            int[] px = new int[bild.getWidth() * bild.getHeight()];
            bild.getPixels(px, 0, bild.getWidth(), 0, 0, bild.getWidth(), bild.getHeight());
            rohW = bild.getWidth();
            rohH = bild.getHeight();
            rohPx = px;
            runOnUiThread(() -> {
                if (feld.bild == null) {      // bis der Filter durch ist, kurz das Foto selbst
                    feld.bild = bild;
                    feld.invalidate();
                }
                rechnen();
            });
        }).start();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        auftrag++;
        rechner.shutdown();
    }

    /** Filtert das ganze Foto mit der eingestellten Stärke neu und zeigt es. */
    private void rechnen() {
        int nr = ++auftrag;
        float staerke = eck.sw;
        rechner.execute(() -> {
            int[] roh = rohPx;
            if (nr != auftrag || roh == null) return;
            try {
                int[] p = roh.clone();
                Filter.anwenden(p, rohW, rohH, staerke);
                Bitmap b = Bitmap.createBitmap(p, rohW, rohH, Bitmap.Config.ARGB_8888);
                runOnUiThread(() -> {
                    if (nr != auftrag) return;
                    feld.bild = b;
                    feld.invalidate();
                });
            } catch (Throwable egal) {
                // die Ansicht bleibt beim letzten Stand; „Übernehmen“ rechnet trotzdem richtig
            }
        });
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    /** Runder Knopf mit gezeichnetem Symbol. */
    private class Symbol extends View {
        static final int ZURUECK = 0, ECKEN = 1, DREHEN = 2, HAKEN = 3;
        private final int art;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path weg = new Path();
        private boolean an;

        Symbol(int art, int beschreibung) {
            super(EckenActivity.this);
            this.art = art;
            setContentDescription(getString(beschreibung));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            an(false);
        }

        /** an: giftgrün gefüllt (Übernehmen, oder Ecken-Modus eingeschaltet). */
        void an(boolean an) {
            this.an = an;
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(an ? GIFT : Color.TRANSPARENT);
            g.setStroke(dp(2), an ? GIFT : 0xFF888888);
            setBackground(g);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy) * 0.42f;
            p.setColor(an ? Color.BLACK : Color.WHITE);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2.6f));
            weg.rewind();
            switch (art) {
                case ZURUECK:   // Pfeil nach links
                    c.drawLine(cx - r, cy, cx + r, cy, p);
                    weg.moveTo(cx - r * 0.25f, cy - r * 0.75f);
                    weg.lineTo(cx - r, cy);
                    weg.lineTo(cx - r * 0.25f, cy + r * 0.75f);
                    c.drawPath(weg, p);
                    break;
                case ECKEN:     // zwei Linien, an der Ecke mit einem Punkt verbunden
                    weg.moveTo(cx - r * 0.75f, cy + r);
                    weg.lineTo(cx - r * 0.75f, cy - r * 0.75f);
                    weg.lineTo(cx + r, cy - r * 0.75f);
                    c.drawPath(weg, p);
                    p.setStyle(Paint.Style.FILL);
                    c.drawCircle(cx - r * 0.75f, cy - r * 0.75f, dp(4.5f), p);
                    break;
                case DREHEN: {  // offener Kreis, die Pfeilspitze zeigt gegen den Uhrzeigersinn
                    double w = Math.toRadians(-125);
                    c.drawArc(cx - r, cy - r, cx + r, cy + r, -125, 290, false, p);
                    float px = cx + r * (float) Math.cos(w), py = cy + r * (float) Math.sin(w);
                    float tx = (float) Math.sin(w), ty = -(float) Math.cos(w);
                    float nx = (float) Math.cos(w), ny = (float) Math.sin(w), a = dp(6.5f);
                    weg.moveTo(px + tx * a, py + ty * a);
                    weg.lineTo(px + nx * a * 0.85f - tx * a * 0.2f, py + ny * a * 0.85f - ty * a * 0.2f);
                    weg.lineTo(px - nx * a * 0.85f - tx * a * 0.2f, py - ny * a * 0.85f - ty * a * 0.2f);
                    weg.close();
                    p.setStyle(Paint.Style.FILL);
                    c.drawPath(weg, p);
                    break;
                }
                default:        // Haken
                    weg.moveTo(cx - r, cy + r * 0.05f);
                    weg.lineTo(cx - r * 0.3f, cy + r * 0.75f);
                    weg.lineTo(cx + r, cy - r * 0.65f);
                    c.drawPath(weg, p);
            }
        }
    }

    /**
     * Das (gefilterte) Foto in der gewählten Drehung, mit dem Umriss der Seite. Mit griffe = true kommen vier ziehbare
     * Ecken, vier Seitengriffe und eine Lupe dazu, damit der Finger die Stelle nicht verdeckt.
     * Gezeichnet und gerechnet wird in den Koordinaten des ungedrehten Fotos; „lage“ dreht das Ganze auf den Bildschirm.
     */
    private class Feld extends View {
        Bitmap bild;
        boolean griffe;
        private final Matrix lage = new Matrix(), zurueck = new Matrix();
        private final float[] pt = new float[2];
        // Vergrößerung: zwei Finger zoomen und schieben, ein Finger neben den Griffen schiebt, Doppeltipp schaltet um
        private float zoom = 1, schubX, schubY;      // Verschiebung in ungedrehten Bildschirm-Pixeln
        private boolean schieben, mehrfinger;
        private float fokusX, fokusY;
        private final ScaleGestureDetector spreizen = new ScaleGestureDetector(EckenActivity.this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector d) {
                fokus(d);
                fokusX = pt[0];
                fokusY = pt[1];
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector d) {
                fokus(d);
                schubX += pt[0] - fokusX;
                schubY += pt[1] - fokusY;
                fokusX = pt[0];
                fokusY = pt[1];
                zoomen(zoom * d.getScaleFactor(), pt[0], pt[1]);
                return true;
            }

            private void fokus(ScaleGestureDetector d) {
                pt[0] = d.getFocusX();
                pt[1] = d.getFocusY();
                zurueck.mapPoints(pt);
            }
        });
        private final GestureDetector tippen = new GestureDetector(EckenActivity.this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                pt[0] = e.getX();
                pt[1] = e.getY();
                zurueck.mapPoints(pt);
                if (zoom > 1.05f) { zoom = 1; schubX = schubY = 0; invalidate(); }
                else zoomen(3, pt[0], pt[1]);
                return true;
            }
        });

        /** Ändert die Vergrößerung so, dass die Bildstelle unter (fx, fy) stehen bleibt. */
        private void zoomen(float neu, float fx, float fy) {
            neu = Math.max(1f, Math.min(8f, neu));
            boolean quer = (eck.dreh & 1) == 1;
            float mx = (quer ? getHeight() : getWidth()) / 2f, my = (quer ? getWidth() : getHeight()) / 2f;
            schubX = fx - mx - (fx - mx - schubX) * neu / zoom;
            schubY = fy - my - (fy - my - schubY) * neu / zoom;
            zoom = neu;
            invalidate();
        }
        private final RectF platz = new RectF();
        private final Paint strich = new Paint(Paint.ANTI_ALIAS_FLAG), punkt = new Paint(Paint.ANTI_ALIAS_FLAG), dunkel = new Paint(), glatt = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Path weg = new Path(), kreis = new Path();
        private final Paint griff = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int aktiv = -1;          // 0..3 = Ecke, 4..7 = Seite (von Ecke aktiv-4 zur nächsten), -1 = nichts
        private float letztX, letztY;
        private float zielX, zielY;      // Punkt, durch den die gezogene Seite laufen soll (Bildschirm-Pixel)

        Feld() {
            super(EckenActivity.this);
            strich.setStyle(Paint.Style.STROKE);
            strich.setStrokeWidth(dp(2));
            strich.setColor(GIFT);
            punkt.setColor(GIFT);
            dunkel.setColor(0x99000000);
            griff.setStyle(Paint.Style.STROKE);
            griff.setStrokeWidth(dp(8));
            griff.setStrokeCap(Paint.Cap.ROUND);
            griff.setColor(GIFT);
        }

        private float x(int i) { return platz.left + eck.q[2 * i] * platz.width(); }
        private float y(int i) { return platz.top + eck.q[2 * i + 1] * platz.height(); }

        private void umriss() {
            weg.rewind();
            for (int i = 0; i < 4; i++) if (i == 0) weg.moveTo(x(i), y(i)); else weg.lineTo(x(i), y(i));
            weg.close();
        }

        @Override
        protected void onDraw(Canvas c) {
            if (bild == null) return;
            // Bei 90° und 270° sind Breite und Höhe der ungedrehten Zeichenfläche vertauscht
            boolean quer = (eck.dreh & 1) == 1;
            float vw = quer ? getHeight() : getWidth(), vh = quer ? getWidth() : getHeight();
            lage.reset();
            lage.postTranslate(-vw / 2, -vh / 2);
            lage.postRotate(90 * (eck.dreh & 3));
            lage.postTranslate(getWidth() / 2f, getHeight() / 2f);
            lage.invert(zurueck);
            c.save();
            c.concat(lage);
            float rand = dp(griffe ? 28 : 12), bw = vw - 2 * rand, bh = vh - 2 * rand;
            float m = Math.min(bw / bild.getWidth(), bh / bild.getHeight()), w = bild.getWidth() * m, h = bild.getHeight() * m;
            // Vergrößert: das Foto darf so weit wandern, dass auch seine Ränder (mit etwas Luft für die Griffe) erreichbar sind
            w *= zoom;
            h *= zoom;
            float gx = Math.max(0, (w - vw) / 2 + rand), gy = Math.max(0, (h - vh) / 2 + rand);
            schubX = Math.max(-gx, Math.min(gx, schubX));
            schubY = Math.max(-gy, Math.min(gy, schubY));
            platz.set((vw - w) / 2 + schubX, (vh - h) / 2 + schubY, (vw + w) / 2 + schubX, (vh + h) / 2 + schubY);
            c.drawBitmap(bild, null, platz, glatt);
            umriss();
            weg.setFillType(Path.FillType.INVERSE_WINDING);
            c.drawPath(weg, dunkel);
            weg.setFillType(Path.FillType.WINDING);
            c.drawPath(weg, strich);
            for (int i = 0; griffe && i < 4; i++) {
                // Seitengriff: ein kurzes dickes Stück in der Mitte der Linie
                int j = (i + 1) % 4;
                float mx = (x(i) + x(j)) / 2, my = (y(i) + y(j)) / 2, len = (float) Math.hypot(x(j) - x(i), y(j) - y(i));
                if (len > dp(70)) {
                    float hx = (x(j) - x(i)) / len * dp(18), hy = (y(j) - y(i)) / len * dp(18);
                    c.drawLine(mx - hx, my - hy, mx + hx, my + hy, griff);
                }
                c.drawCircle(x(i), y(i), dp(i == aktiv ? 6 : 11), punkt);
            }

            if (griffe && aktiv >= 0) {
                // Lupe in der oberen Bildschirmecke, die dem Finger gegenüberliegt
                float ax = aktiv < 4 ? x(aktiv) : (x(aktiv - 4) + x((aktiv - 3) % 4)) / 2, ay = aktiv < 4 ? y(aktiv) : (y(aktiv - 4) + y((aktiv - 3) % 4)) / 2;
                float r = dp(64);
                pt[0] = ax;
                pt[1] = ay;
                lage.mapPoints(pt);
                pt[0] = pt[0] > getWidth() / 2f ? r + dp(8) : getWidth() - r - dp(8);
                pt[1] = r + dp(8);
                zurueck.mapPoints(pt);
                float lx = pt[0], ly = pt[1];
                kreis.rewind();
                kreis.addCircle(lx, ly, r, Path.Direction.CW);
                c.save();
                c.clipPath(kreis);
                c.drawColor(Color.BLACK);
                c.translate(lx, ly);
                float lupe = Math.max(1.5f, 3f / zoom);     // vergrößert braucht die Lupe weniger zuzulegen
                c.scale(lupe, lupe);
                c.translate(-ax, -ay);
                c.drawBitmap(bild, null, platz, glatt);
                strich.setStrokeWidth(dp(2) / lupe);
                c.drawPath(weg, strich);
                strich.setStrokeWidth(dp(2));
                c.restore();
                c.drawCircle(lx, ly, r, strich);
            }
            c.restore();
        }

        /**
         * Verschiebt die ganze Seite k so, dass sie durch (zielX, zielY) läuft – perspektivisch richtig:
         * Sie zielt weiter auf denselben Fluchtpunkt wie die gegenüberliegende Seite, und ihre beiden Ecken
         * gleiten an den Nachbarseiten entlang. Auf dem Blatt bleibt sie dadurch parallel zur Gegenseite.
         */
        private void seiteZiehen(int k) {
            int a = k, b = (k + 1) % 4, c = (k + 2) % 4, d = (k + 3) % 4;
            double[] seite = gerade(x(a), y(a), x(b), y(b)), gegen = gerade(x(c), y(c), x(d), y(d));
            double[] neu;
            double[] flucht = schnitt(seite, gegen);
            double groesse = Math.max(platz.width(), platz.height());
            if (flucht != null && Math.hypot(flucht[0] - zielX, flucht[1] - zielY) < 200 * groesse)
                neu = gerade(flucht[0], flucht[1], zielX, zielY);
            else   // Seiten (fast) parallel: einfach parallel verschieben
                neu = new double[]{seite[0], seite[1], seite[0] * zielX + seite[1] * zielY};
            double[] pa = schnitt(neu, gerade(x(d), y(d), x(a), y(a))), pb = schnitt(neu, gerade(x(b), y(b), x(c), y(c)));
            if (pa == null || pb == null) return;
            float ax = (float) ((pa[0] - platz.left) / platz.width()), ay = (float) ((pa[1] - platz.top) / platz.height());
            float bx = (float) ((pb[0] - platz.left) / platz.width()), by = (float) ((pb[1] - platz.top) / platz.height());
            // nicht aus dem Foto hinaus und nicht über die Gegenseite hinweg
            if (ax < 0 || ay < 0 || bx < 0 || by < 0 || ax > 1 || ay > 1 || bx > 1 || by > 1) return;
            float[] probe = eck.q.clone();
            probe[2 * a] = ax; probe[2 * a + 1] = ay; probe[2 * b] = bx; probe[2 * b + 1] = by;
            int vorzeichen = 0;
            for (int i = 0; i < 4; i++) {
                int j = (i + 1) % 4, m = (i + 2) % 4;
                float kreuz = (probe[2 * j] - probe[2 * i]) * (probe[2 * m + 1] - probe[2 * j + 1]) - (probe[2 * j + 1] - probe[2 * i + 1]) * (probe[2 * m] - probe[2 * j]);
                int v = kreuz > 0 ? 1 : -1;
                if (Math.abs(kreuz) < 1e-4f || (vorzeichen != 0 && v != vorzeichen)) return;
                vorzeichen = v;
            }
            eck.q = probe;
        }

        /** Gerade durch zwei Punkte als {nx, ny, rho} mit nx*x + ny*y = rho. */
        private double[] gerade(double x0, double y0, double x1, double y1) {
            double len = Math.hypot(x1 - x0, y1 - y0);
            if (len < 1e-6) return new double[]{1, 0, x0};
            double nx = -(y1 - y0) / len, ny = (x1 - x0) / len;
            return new double[]{nx, ny, nx * x0 + ny * y0};
        }

        private double[] schnitt(double[] a, double[] b) {
            double det = a[0] * b[1] - b[0] * a[1];
            if (Math.abs(det) < 1e-7) return null;
            return new double[]{(a[2] * b[1] - b[2] * a[1]) / det, (a[0] * b[2] - b[0] * a[2]) / det};
        }

        @Override
        public boolean onTouchEvent(MotionEvent roh) {
            if (bild == null) return false;
            spreizen.onTouchEvent(roh);
            tippen.onTouchEvent(roh);
            // Fingerposition in die ungedrehten Koordinaten zurückrechnen
            MotionEvent e = MotionEvent.obtain(roh);
            e.transform(zurueck);
            try {
                return beruehrt(e);
            } finally {
                e.recycle();
            }
        }

        private boolean beruehrt(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    // Ecken haben Vorrang, sonst der nächste Seitengriff; daneben wird das Bild verschoben
                    float best = dp(44);
                    aktiv = -1;
                    mehrfinger = false;
                    for (int i = 0; griffe && i < 4; i++) {
                        float d = (float) Math.hypot(e.getX() - x(i), e.getY() - y(i));
                        if (d < best) { best = d; aktiv = i; }
                    }
                    if (aktiv < 0 && griffe) {
                        best = dp(52);
                        for (int i = 0; i < 4; i++) {
                            int j = (i + 1) % 4;
                            float mx = (x(i) + x(j)) / 2, my = (y(i) + y(j)) / 2, d = (float) Math.hypot(e.getX() - mx, e.getY() - my);
                            if (d < best) { best = d; aktiv = 4 + i; zielX = mx; zielY = my; }
                        }
                    }
                    schieben = aktiv < 0;
                    letztX = e.getX();
                    letztY = e.getY();
                    invalidate();
                    return true;
                }
                case MotionEvent.ACTION_POINTER_DOWN:
                    // zweiter Finger: ab jetzt wird gezoomt, kein Griff und kein Schieben mehr bis zum Loslassen
                    aktiv = -1;
                    schieben = false;
                    mehrfinger = true;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_POINTER_UP:
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (mehrfinger) return true;
                    if (schieben) {
                        schubX += e.getX() - letztX;
                        schubY += e.getY() - letztY;
                        letztX = e.getX();
                        letztY = e.getY();
                        invalidate();
                        return true;
                    }
                    if (aktiv < 0) return true;
                    if (aktiv < 4) {
                        // Die Ecke folgt der Fingerbewegung, springt aber nicht unter den Finger
                        eck.q[2 * aktiv] = Math.max(0f, Math.min(1f, eck.q[2 * aktiv] + (e.getX() - letztX) / platz.width()));
                        eck.q[2 * aktiv + 1] = Math.max(0f, Math.min(1f, eck.q[2 * aktiv + 1] + (e.getY() - letztY) / platz.height()));
                    } else {
                        zielX += e.getX() - letztX;
                        zielY += e.getY() - letztY;
                        seiteZiehen(aktiv - 4);
                    }
                    letztX = e.getX();
                    letztY = e.getY();
                    invalidate();
                    return true;
                default:
                    aktiv = -1;
                    schieben = false;
                    invalidate();
                    return true;
            }
        }
    }
}
