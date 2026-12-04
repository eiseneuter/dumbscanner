package app.dumbscanner;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;

/**
 * Ecken von Hand nachziehen, wenn die Automatik danebenlag: einzelne Ecken an den Punkten,
 * ganze Seiten am dicken Griff in der Linienmitte. Erwartet den Seitennamen im Extra „name“.
 */
public class EckenActivity extends Activity {
    private static final int GIFT = 0xFFC6FF00;
    private File ordner;
    private String name;
    private Werk.Eck eck;
    private Feld feld;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ordner = new File(getFilesDir(), "sitzung");
        name = getIntent().getStringExtra("name");
        eck = Werk.lesen(ordner, name);
        if (eck.q == null) eck.q = new float[]{0, 0, 1, 0, 1, 1, 0, 1};

        LinearLayout wurzel = new LinearLayout(this);
        wurzel.setOrientation(LinearLayout.VERTICAL);
        wurzel.setBackgroundColor(Color.BLACK);
        wurzel.setFitsSystemWindows(true);
        TextView hinweis = new TextView(this);
        hinweis.setText(R.string.ecken_hinweis);
        hinweis.setTextColor(0xFFBBBBBB);
        hinweis.setGravity(Gravity.CENTER);
        hinweis.setPadding(0, dp(10), 0, dp(4));
        wurzel.addView(hinweis);
        feld = new Feld();
        wurzel.addView(feld, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout zeile = new LinearLayout(this);
        zeile.setPadding(dp(16), dp(8), dp(16), dp(16));
        TextView ab = knopf(R.string.abbrechen, false), ganz = knopf(R.string.ganzes_bild, false), ok = knopf(R.string.uebernehmen, true);
        ab.setOnClickListener(v -> finish());
        ganz.setOnClickListener(v -> {
            eck.q = new float[]{0, 0, 1, 0, 1, 1, 0, 1};
            feld.invalidate();
        });
        ok.setOnClickListener(v -> {
            try {
                Werk.schreiben(ordner, name, eck);
                Werk.einreihen(ordner, name);
            } catch (Exception e) {
                Werk.fehler = String.valueOf(e);
            }
            finish();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.rightMargin = dp(10);
        zeile.addView(ab, lp);
        zeile.addView(ganz, lp);
        zeile.addView(ok, new LinearLayout.LayoutParams(0, -2, 1));
        wurzel.addView(zeile);
        setContentView(wurzel);

        new Thread(() -> {
            Bitmap bild = Werk.rohLaden(ordner, name, eck.rot, 1600);
            runOnUiThread(() -> {
                feld.bild = bild;
                feld.invalidate();
            });
        }).start();
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView knopf(int text, boolean voll) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(voll ? Color.BLACK : Color.WHITE);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(voll ? GIFT : Color.TRANSPARENT);
        g.setStroke(dp(2), voll ? GIFT : 0xFF888888);
        t.setBackground(g);
        t.setPadding(dp(8), dp(12), dp(8), dp(12));
        return t;
    }

    /** Foto mit vier ziehbaren Ecken, vier Seitengriffen und einer Lupe, damit der Finger die Stelle nicht verdeckt. */
    private class Feld extends View {
        Bitmap bild;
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
            float rand = dp(28), bw = getWidth() - 2 * rand, bh = getHeight() - 2 * rand;
            float m = Math.min(bw / bild.getWidth(), bh / bild.getHeight()), w = bild.getWidth() * m, h = bild.getHeight() * m;
            platz.set((getWidth() - w) / 2, (getHeight() - h) / 2, (getWidth() + w) / 2, (getHeight() + h) / 2);
            c.drawBitmap(bild, null, platz, glatt);
            umriss();
            weg.setFillType(Path.FillType.INVERSE_WINDING);
            c.drawPath(weg, dunkel);
            weg.setFillType(Path.FillType.WINDING);
            c.drawPath(weg, strich);
            for (int i = 0; i < 4; i++) {
                // Seitengriff: ein kurzes dickes Stück in der Mitte der Linie
                int j = (i + 1) % 4;
                float mx = (x(i) + x(j)) / 2, my = (y(i) + y(j)) / 2, len = (float) Math.hypot(x(j) - x(i), y(j) - y(i));
                if (len > dp(70)) {
                    float hx = (x(j) - x(i)) / len * dp(18), hy = (y(j) - y(i)) / len * dp(18);
                    c.drawLine(mx - hx, my - hy, mx + hx, my + hy, griff);
                }
                c.drawCircle(x(i), y(i), dp(i == aktiv ? 6 : 11), punkt);
            }

            if (aktiv >= 0) {
                // Lupe in der oberen Ecke, die dem Finger gegenüberliegt
                float ax = aktiv < 4 ? x(aktiv) : (x(aktiv - 4) + x((aktiv - 3) % 4)) / 2, ay = aktiv < 4 ? y(aktiv) : (y(aktiv - 4) + y((aktiv - 3) % 4)) / 2;
                float r = dp(64), lx = ax > getWidth() / 2f ? r + dp(8) : getWidth() - r - dp(8), ly = r + dp(8);
                kreis.rewind();
                kreis.addCircle(lx, ly, r, Path.Direction.CW);
                c.save();
                c.clipPath(kreis);
                c.drawColor(Color.BLACK);
                c.translate(lx, ly);
                c.scale(3, 3);
                c.translate(-ax, -ay);
                c.drawBitmap(bild, null, platz, glatt);
                strich.setStrokeWidth(dp(2) / 3f);
                c.drawPath(weg, strich);
                strich.setStrokeWidth(dp(2));
                c.restore();
                c.drawCircle(lx, ly, r, strich);
            }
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
        public boolean onTouchEvent(MotionEvent e) {
            if (bild == null) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    // Ecken haben Vorrang, sonst der nächste Seitengriff
                    float best = dp(44);
                    aktiv = -1;
                    for (int i = 0; i < 4; i++) {
                        float d = (float) Math.hypot(e.getX() - x(i), e.getY() - y(i));
                        if (d < best) { best = d; aktiv = i; }
                    }
                    if (aktiv < 0) {
                        best = dp(52);
                        for (int i = 0; i < 4; i++) {
                            int j = (i + 1) % 4;
                            float mx = (x(i) + x(j)) / 2, my = (y(i) + y(j)) / 2, d = (float) Math.hypot(e.getX() - mx, e.getY() - my);
                            if (d < best) { best = d; aktiv = 4 + i; zielX = mx; zielY = my; }
                        }
                    }
                    letztX = e.getX();
                    letztY = e.getY();
                    invalidate();
                    return aktiv >= 0;
                }
                case MotionEvent.ACTION_MOVE:
                    if (aktiv < 0) return false;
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
                    invalidate();
                    return true;
            }
        }
    }
}
