package app.dumbscanner;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Dumb Scanner: Hauptansicht mit den Seiten der Sitzung, S/W-Schalter und PDF-Export
 * nach Download/DumbScanner. Fotografiert wird in KameraActivity, gerechnet in Werk.
 */
public class MainActivity extends Activity {
    private static final int ANFRAGE_SPEICHER = 2, ANFRAGE_KAMERA = 3, ANFRAGE_BEARBEITEN = 4;
    static final float[] PDF_SKALA = {1 / 3f, 0.5f, 2 / 3f, 5 / 6f, 1f};   // Stufe 1..5: 100, 150, 200, 250, 300 dpi (bei A4)
    static final int[] PDF_JPEG = {50, 65, 76, 85, 92};                    // JPEG-Güte der Farbseiten (Stufe 5: Datei unverändert)
    private static final int SCHWARZ = 0xFF111111, PINK = 0xFFFF2E93, GIFT = 0xFFC6FF00;
    // Farben, je nach hellem oder dunklem System-Thema (siehe farben())
    private int TINTE, PAPIER, KARTE, GRAU, RAND, ROT, HAUPT, HAUPT_TEXT;

    private File ordner;
    private final List<File> seiten = new ArrayList<>();   // die .jpg-Originale, sortiert
    private boolean filter = true;
    private int pdfStufe = 4;                                    // 1 (kleine Datei) .. 5 (beste Qualität)
    private TextView gueteKnopf;
    private boolean zeigenVonKamera;
    private final ExecutorService lader = Executors.newFixedThreadPool(2);
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> vorschau = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    private final Raster raster = new Raster();
    private GridView gitter;
    private TextView zaehler, leer, wartetext;
    private View warten, pdfAlle, pdfEinzeln;
    private TextView leeren, markAb, markWeg, sprache;
    private final HashSet<String> markiert = new HashSet<>();   // Seitennamen; nicht leer = Markiermodus
    private boolean markieren;
    private boolean wischen, wischZustand;                       // nach langem Druck: überfahrene Seiten bekommen diesen Zustand
    private int wischPos = -1;
    private String zeigen;                                       // Seite, die aufgehen soll, sobald sie fertig gerechnet ist
    private Runnable vorschauNeu;                                // lädt die offene Seitenansicht nach

    @Override
    protected void attachBaseContext(android.content.Context basis) {
        super.attachBaseContext(Sprache.anwenden(basis));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ordner = new File(getFilesDir(), "sitzung");
        ordner.mkdirs();
        filter = getPreferences(MODE_PRIVATE).getBoolean("filter", true);
        pdfStufe = Math.max(1, Math.min(5, getPreferences(MODE_PRIVATE).getInt("pdfStufe", 4)));
        farben();
        setContentView(oberflaeche());
    }

    /** Wählt die Farben nach dem System-Thema. Beim Umschalten startet Android die Ansicht neu. */
    private void farben() {
        boolean dunkel = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        TINTE = dunkel ? 0xFFEDEAE2 : SCHWARZ;
        PAPIER = dunkel ? 0xFF151412 : 0xFFF4F1EA;
        KARTE = dunkel ? 0xFF26231F : Color.WHITE;
        GRAU = dunkel ? 0xFF9A958A : 0xFF6B665C;
        RAND = dunkel ? 0xFF3A3732 : 0xFFD9D4C7;
        ROT = dunkel ? 0xFFFF6B81 : 0xFFC4002B;
        HAUPT = dunkel ? GIFT : SCHWARZ;          // der dicke Knopf: hell schwarz mit Giftgrün, dunkel umgekehrt
        HAUPT_TEXT = dunkel ? SCHWARZ : GIFT;
    }

    @Override
    protected void onResume() {
        super.onResume();
        Werk.beobachter = this::neuLesen;
        neuLesen();
    }

    /** ersetzt != null: das neue Foto tritt an die Stelle dieser Seite (gleicher Platz in der Reihenfolge). */
    private void kamera(String ersetzt) {
        startActivityForResult(new Intent(this, KameraActivity.class).putExtra("ersetzt", ersetzt), ANFRAGE_KAMERA);
    }

    /** Kamera (Selbstauslöser-Foto) oder Bearbeiten melden eine Seite: deren Vorschau öffnen, sobald die Werkbank fertig ist. */
    @Override
    protected void onActivityResult(int anfrage, int ergebnis, Intent daten) {
        super.onActivityResult(anfrage, ergebnis, daten);
        if ((anfrage != ANFRAGE_KAMERA && anfrage != ANFRAGE_BEARBEITEN) || ergebnis != RESULT_OK || daten == null) return;
        zeigenVonKamera = anfrage == ANFRAGE_KAMERA;
        zeigen = daten.getStringExtra("name");
        if (zeigen != null) wartenAn(R.string.arbeite);
    }

    @Override
    protected void onPause() {
        super.onPause();
        Werk.beobachter = null;
    }

    // ---------------------------------------------------------------- Oberfläche

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable form(int farbe, float radiusDp, int rand) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(farbe);
        g.setCornerRadius(dp(radiusDp));
        if (rand != 0) g.setStroke(dp(2), rand);
        return g;
    }

    private TextView knopf(int text, int hintergrund, int schrift, int rand) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(schrift);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setBackground(form(hintergrund, 14, rand));
        t.setPadding(dp(12), dp(12), dp(12), dp(12));
        return t;
    }

    private View oberflaeche() {
        LinearLayout wurzel = new LinearLayout(this);
        wurzel.setOrientation(LinearLayout.VERTICAL);
        wurzel.setBackgroundColor(PAPIER);
        wurzel.setFitsSystemWindows(true);

        // Kopf: Name, Seitenzahl, Leeren
        LinearLayout kopf = new LinearLayout(this);
        kopf.setGravity(Gravity.CENTER_VERTICAL);
        kopf.setPadding(dp(16), dp(12), dp(12), dp(8));
        LinearLayout titel = new LinearLayout(this);
        titel.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(R.string.app_name);
        name.setTextColor(TINTE);
        name.setTextSize(24);
        name.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
        zaehler = new TextView(this);
        zaehler.setTextColor(GRAU);
        zaehler.setTextSize(13);
        titel.addView(name);
        titel.addView(zaehler);
        kopf.addView(titel, new LinearLayout.LayoutParams(0, -2, 1));
        // Im Markiermodus: Abbrechen + Löschen, sonst: Leeren
        markAb = knopf(R.string.abbrechen, Color.TRANSPARENT, TINTE, TINTE);
        markAb.setOnClickListener(v -> markierenAus());
        markWeg = knopf(R.string.loeschen, 0xFFC4002B, Color.WHITE, 0);
        markWeg.setOnClickListener(v -> {
            for (String n : markiert) seiteLoeschen(n);
            markierenAus();
        });
        leeren = knopf(R.string.leeren, Color.TRANSPARENT, TINTE, TINTE);
        leeren.setOnClickListener(v -> leerenFragen());
        LinearLayout.LayoutParams luft = new LinearLayout.LayoutParams(-2, -2);
        luft.rightMargin = dp(8);
        // Sprache: zeigt die aktuelle, Tippen wechselt Deutsch/Englisch
        sprache = knopf(R.string.ok, Color.TRANSPARENT, GRAU, RAND);
        sprache.setText(Sprache.jetzt(this).toUpperCase(Locale.ROOT));
        sprache.setOnClickListener(v -> Sprache.wechseln(this));
        kopf.addView(sprache, luft);
        kopf.addView(markAb, luft);
        kopf.addView(markWeg);
        kopf.addView(leeren);
        wurzel.addView(kopf);

        // Mitte: Seiten oder Hinweis
        FrameLayout mitte = new FrameLayout(this);
        gitter = new GridView(this);
        gitter.setNumColumns(2);
        gitter.setHorizontalSpacing(dp(12));
        gitter.setVerticalSpacing(dp(12));
        gitter.setPadding(dp(16), dp(8), dp(16), dp(16));
        gitter.setClipToPadding(false);
        gitter.setSelector(new GradientDrawable());
        gitter.setAdapter(raster);
        gitter.setOnItemClickListener((p, v, i, id) -> {
            if (markieren) markierenUm(i); else seiteZeigen(i, false);
        });
        gitter.setOnItemLongClickListener((p, v, i, id) -> {
            markieren = true;
            markierenUm(i);
            // Finger liegen lassen und weiterwischen: alles Überfahrene wird wie diese Seite (de)markiert
            wischen = true;
            wischPos = i;
            wischZustand = markiert.contains(name(seiten.get(i)));
            return true;
        });
        gitter.setOnTouchListener((v, e) -> {
            if (!wischen) return false;
            int was = e.getActionMasked();
            if (was == android.view.MotionEvent.ACTION_MOVE) {
                int pos = gitter.pointToPosition((int) e.getX(), (int) e.getY());
                if (pos >= 0 && pos != wischPos && pos < seiten.size()) {
                    wischPos = pos;
                    String n = name(seiten.get(pos));
                    if (wischZustand) markiert.add(n); else markiert.remove(n);
                    markieren = true;
                    neuLesen();
                }
                // am oberen und unteren Rand weiterrollen
                if (e.getY() < dp(70)) gitter.smoothScrollBy(-dp(60), 80);
                else if (e.getY() > gitter.getHeight() - dp(70)) gitter.smoothScrollBy(dp(60), 80);
                return true;
            }
            if (was == android.view.MotionEvent.ACTION_UP || was == android.view.MotionEvent.ACTION_CANCEL) {
                wischen = false;
                wischPos = -1;
                android.view.MotionEvent ab = android.view.MotionEvent.obtain(e);
                ab.setAction(android.view.MotionEvent.ACTION_CANCEL);
                gitter.onTouchEvent(ab);
                ab.recycle();
                return true;
            }
            return true;
        });
        mitte.addView(gitter, new FrameLayout.LayoutParams(-1, -1));
        leer = new TextView(this);
        leer.setText(R.string.leer);
        leer.setTextColor(GRAU);
        leer.setTextSize(17);
        leer.setGravity(Gravity.CENTER);
        leer.setCompoundDrawablePadding(dp(8));
        leer.setCompoundDrawablesWithIntrinsicBounds(0, R.drawable.ic_launcher_foreground, 0, 0);
        mitte.addView(leer, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        wurzel.addView(mitte, new LinearLayout.LayoutParams(-1, 0, 1));

        // Fuß: Filter-Schalter, PDF-Knöpfe, Scannen
        LinearLayout fuss = new LinearLayout(this);
        fuss.setOrientation(LinearLayout.VERTICAL);
        fuss.setPadding(dp(16), dp(8), dp(16), dp(16));
        Switch schalter = new Switch(this);
        schalter.setText(R.string.filter);
        schalter.setTextColor(TINTE);
        schalter.setTextSize(16);
        schalter.setChecked(filter);
        schalter.setPadding(dp(4), dp(6), dp(4), dp(10));
        schalter.setOnCheckedChangeListener((v, an) -> {
            filter = an;
            getPreferences(MODE_PRIVATE).edit().putBoolean("filter", an).apply();
            raster.notifyDataSetChanged();
        });
        fuss.addView(schalter);
        LinearLayout pdfs = new LinearLayout(this);
        pdfAlle = knopf(R.string.pdf_alle, KARTE, TINTE, TINTE);
        pdfEinzeln = knopf(R.string.pdf_einzeln, KARTE, TINTE, TINTE);
        pdfAlle.setOnClickListener(v -> exportieren(null, false));
        pdfEinzeln.setOnClickListener(v -> exportieren(null, true));
        LinearLayout.LayoutParams links = new LinearLayout.LayoutParams(0, -2, 1);
        links.rightMargin = dp(12);
        pdfs.addView(pdfAlle, links);
        pdfs.addView(pdfEinzeln, new LinearLayout.LayoutParams(0, -2, 1));
        fuss.addView(pdfs);
        // PDF-Qualität in fünf Stufen; der Dialog zeigt einen nahen Ausschnitt in der gewählten Stufe
        gueteKnopf = knopf(R.string.ok, KARTE, TINTE, RAND);
        gueteKnopf.setText(getString(R.string.pdf_qualitaet, pdfStufe));
        gueteKnopf.setOnClickListener(v -> qualitaetZeigen());
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-1, -2);
        gp.topMargin = dp(12);
        fuss.addView(gueteKnopf, gp);
        TextView scan = knopf(R.string.scannen, HAUPT, HAUPT_TEXT, 0);
        scan.setTextSize(20);
        scan.setPadding(dp(12), dp(18), dp(12), dp(18));
        scan.setOnClickListener(v -> kamera(null));
        LinearLayout.LayoutParams unten = new LinearLayout.LayoutParams(-1, -2);
        unten.topMargin = dp(12);
        fuss.addView(scan, unten);
        wurzel.addView(fuss);

        // Warte-Schleier über allem
        FrameLayout alles = new FrameLayout(this);
        alles.addView(wurzel);
        LinearLayout w = new LinearLayout(this);
        w.setOrientation(LinearLayout.VERTICAL);
        w.setGravity(Gravity.CENTER);
        w.setBackgroundColor((PAPIER & 0x00FFFFFF) | 0xE6000000);
        w.setClickable(true);
        w.addView(new ProgressBar(this));
        wartetext = new TextView(this);
        wartetext.setTextColor(TINTE);
        wartetext.setTextSize(17);
        wartetext.setPadding(0, dp(16), 0, 0);
        w.addView(wartetext);
        w.setVisibility(View.GONE);
        warten = w;
        alles.addView(w, new FrameLayout.LayoutParams(-1, -1));
        return alles;
    }

    /** PDF-Qualität wählen, mit nahem Ausschnitt der ersten Seite, der sofort zeigt, was die Stufe aus der Schrift macht. */
    private void qualitaetZeigen() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(20), dp(12), dp(20), dp(4));
        Ausschnitt nah = new Ausschnitt(this);
        TextView info = new TextView(this);
        info.setTextColor(TINTE);
        info.setTextSize(15);
        info.setTypeface(Typeface.DEFAULT_BOLD);
        info.setGravity(Gravity.CENTER);
        info.setPadding(0, dp(10), 0, dp(6));
        TextView hinweis = new TextView(this);
        hinweis.setTextColor(GRAU);
        hinweis.setTextSize(13);
        hinweis.setGravity(Gravity.CENTER);
        hinweis.setPadding(0, dp(8), 0, 0);
        if (seiten.isEmpty()) {
            hinweis.setText(R.string.qual_leer);
        } else {
            File jpg = seiten.get(0), png = bild(jpg, true);
            boolean grau = filter && png.exists();
            nah.setzen(grau ? png : jpg, !grau);
            l.addView(nah, new LinearLayout.LayoutParams(-1, dp(250)));
            hinweis.setText(R.string.qual_hinweis);
        }
        l.addView(info);
        LinearLayout reihe = new LinearLayout(this);
        TextView[] knoepfe = new TextView[5];
        Runnable zeig = () -> {
            for (int i = 0; i < 5; i++) {
                boolean an = i + 1 == pdfStufe;
                knoepfe[i].setBackground(form(an ? HAUPT : KARTE, 14, an ? 0 : RAND));
                knoepfe[i].setTextColor(an ? HAUPT_TEXT : TINTE);
            }
            info.setText(getString(R.string.qual_info, pdfStufe, Math.round(300 * PDF_SKALA[pdfStufe - 1])));
            gueteKnopf.setText(getString(R.string.pdf_qualitaet, pdfStufe));
            nah.stufe(pdfStufe);
        };
        for (int i = 0; i < 5; i++) {
            int stufe = i + 1;
            TextView t = knopf(R.string.ok, KARTE, TINTE, RAND);
            t.setText(String.valueOf(stufe));
            t.setTextSize(17);
            t.setOnClickListener(v -> {
                pdfStufe = stufe;
                getPreferences(MODE_PRIVATE).edit().putInt("pdfStufe", stufe).apply();
                zeig.run();
            });
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i < 4) sp.rightMargin = dp(8);
            reihe.addView(t, sp);
            knoepfe[i] = t;
        }
        l.addView(reihe);
        l.addView(hinweis);
        zeig.run();
        new AlertDialog.Builder(this).setTitle(R.string.qual_titel).setView(l).setPositiveButton(R.string.ok, null)
                .setOnDismissListener(x -> nah.schliessen()).show();
    }

    private void wartenAn(int text) {
        wartetext.setText(text);
        warten.setVisibility(View.VISIBLE);
    }

    private void neuLesen() {
        seiten.clear();
        File[] f = ordner.listFiles((d, n) -> n.endsWith(".jpg"));
        if (f != null) seiten.addAll(Arrays.asList(f));
        Collections.sort(seiten);
        boolean da = !seiten.isEmpty();
        HashSet<String> vorhanden = new HashSet<>();
        for (File j : seiten) vorhanden.add(name(j));
        markiert.retainAll(vorhanden);
        if (markiert.isEmpty()) markieren = false;
        int offen = Werk.offen();
        zaehler.setText(markieren ? getString(R.string.markiert, markiert.size())
                : offen > 0 ? getString(R.string.in_arbeit, seiten.size(), offen) : getString(R.string.seiten, seiten.size()));
        markAb.setVisibility(markieren ? View.VISIBLE : View.GONE);
        markWeg.setVisibility(markieren ? View.VISIBLE : View.GONE);
        markWeg.setText(getString(R.string.loeschen_n, markiert.size()));
        leeren.setVisibility(markieren ? View.GONE : View.VISIBLE);
        sprache.setVisibility(markieren ? View.GONE : View.VISIBLE);
        if (vorschauNeu != null) vorschauNeu.run();
        if (zeigen != null && !Werk.wartet(zeigen)) {
            String n = zeigen;
            zeigen = null;
            warten.setVisibility(View.GONE);
            for (int i = 0; i < seiten.size(); i++) if (name(seiten.get(i)).equals(n)) seiteZeigen(i, zeigenVonKamera);
        }
        String panne = Werk.fehler;
        if (panne != null) {
            Werk.fehler = null;
            meldung(getString(R.string.fehler, panne));
        }
        leer.setVisibility(da ? View.GONE : View.VISIBLE);
        for (View v : new View[]{pdfAlle, pdfEinzeln, leeren}) {
            v.setEnabled(da);
            v.setAlpha(da ? 1f : 0.35f);
        }
        raster.notifyDataSetChanged();
    }

    private void markierenUm(int i) {
        String n = name(seiten.get(i));
        if (!markiert.remove(n)) markiert.add(n);
        neuLesen();
    }

    private void markierenAus() {
        markiert.clear();
        markieren = false;
        neuLesen();
    }

    @Override
    public void onBackPressed() {
        if (markieren) markierenAus(); else super.onBackPressed();
    }

    private void seiteLoeschen(String name) {
        for (String e : new String[]{"jpg", "png", "roh", "eck"}) Werk.datei(ordner, name, e).delete();
    }

    private void alleLoeschen() {
        File[] alle = ordner.listFiles();
        if (alle != null) for (File f : alle) f.delete();
        vorschau.evictAll();
        markiert.clear();
        neuLesen();
    }

    private void meldung(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private static String name(File jpg) {
        String n = jpg.getName();
        return n.substring(0, n.length() - 4);
    }

    /** Zur Seite gehörende Datei: gefiltert (.png) oder in Farbe (.jpg). */
    private File bild(File jpg, boolean gefiltert) {
        return gefiltert ? Werk.datei(ordner, name(jpg), "png") : jpg;
    }

    private Bitmap laden(File f, int breite) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        o.inSampleSize = 1;
        while (o.outWidth / (o.inSampleSize * 2) >= breite) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    private class Raster extends BaseAdapter {
        @Override public int getCount() { return seiten.size(); }
        @Override public Object getItem(int i) { return seiten.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int i, View alt, ViewGroup eltern) {
            FrameLayout z = (FrameLayout) alt;
            if (z == null) {
                z = new FrameLayout(MainActivity.this);
                z.setBackground(form(KARTE, 6, RAND));
                z.setPadding(dp(2), dp(2), dp(2), dp(2));
                ImageView iv = new ImageView(MainActivity.this);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                z.addView(iv, new FrameLayout.LayoutParams(-1, -1));
                TextView nr = new TextView(MainActivity.this);
                nr.setTextColor(SCHWARZ);
                nr.setTextSize(13);
                nr.setTypeface(Typeface.DEFAULT_BOLD);
                nr.setBackground(form(GIFT, 10, SCHWARZ));
                nr.setPadding(dp(9), dp(3), dp(9), dp(3));
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
                lp.setMargins(0, 0, dp(6), dp(6));
                z.addView(nr, lp);
                TextView mk = new TextView(MainActivity.this);
                mk.setGravity(Gravity.CENTER);
                mk.setTextColor(Color.WHITE);
                mk.setTextSize(15);
                mk.setTypeface(Typeface.DEFAULT_BOLD);
                FrameLayout.LayoutParams ml = new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP | Gravity.START);
                ml.setMargins(dp(6), dp(6), 0, 0);
                z.addView(mk, ml);
            }
            TextView mk = (TextView) z.getChildAt(2);
            boolean an = markiert.contains(name(seiten.get(i)));
            mk.setVisibility(markieren ? View.VISIBLE : View.GONE);
            mk.setText(an ? "✓" : "");
            mk.setBackground(form(an ? PINK : 0xCCFFFFFF, 15, SCHWARZ));
            int breite = (eltern.getWidth() - dp(44)) / 2;
            z.setLayoutParams(new GridView.LayoutParams(-1, Math.max(dp(120), Math.round(breite * 1.4f))));
            ImageView iv = (ImageView) z.getChildAt(0);
            ((TextView) z.getChildAt(1)).setText(String.valueOf(i + 1));
            File f = bild(seiten.get(i), filter);
            String schluessel = f.getPath() + ":" + f.lastModified();
            iv.setTag(schluessel);
            Bitmap b = vorschau.get(schluessel);
            iv.setImageBitmap(b);
            if (b == null) lader.execute(() -> {
                Bitmap neu = laden(f, 360);
                if (neu == null) return;
                ui.post(() -> {
                    vorschau.put(schluessel, neu);
                    if (schluessel.equals(iv.getTag())) iv.setImageBitmap(neu);
                });
            });
            return z;
        }
    }

    // ---------------------------------------------------------------- Einzelne Seite, Leeren

    /** vonKamera: zusätzlich ein Knopf, um gleich das nächste Blatt zu scannen. */
    private void seiteZeigen(int i, boolean vonKamera) {
        File jpg = seiten.get(i);
        Dialog d = new Dialog(this, R.style.Thema);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(PAPIER);
        l.setFitsSystemWindows(true);
        ZoomBild zb = new ZoomBild(this);
        l.addView(zb, new LinearLayout.LayoutParams(-1, 0, 1));
        String name = name(jpg);
        boolean roh = Werk.datei(ordner, name, "roh").exists();
        // Lädt die Seite (neu), sobald die Werkbank eine andere Fassung abgelegt hat
        long[] stand = {-1};
        vorschauNeu = () -> {
            File f = bild(jpg, filter);
            long t = f.lastModified();
            if (t == stand[0]) return;
            stand[0] = t;
            lader.execute(() -> {
                Bitmap b = laden(f, 2000);
                ui.post(() -> {
                    if (b != null && d.isShowing()) zb.setzen(b);
                });
            });
        };
        vorschauNeu.run();
        d.setOnDismissListener(x -> vorschauNeu = null);
        TextView weg = knopf(R.string.loeschen, KARTE, ROT, ROT);
        TextView bearbeiten = knopf(R.string.bearbeiten, KARTE, TINTE, TINTE);
        TextView nochmal = knopf(R.string.nochmal, KARTE, TINTE, TINTE);
        TextView pdf = knopf(R.string.als_pdf, KARTE, TINTE, TINTE);
        TextView zu = knopf(R.string.schliessen, HAUPT, HAUPT_TEXT, 0);
        weg.setOnClickListener(v -> {
            seiteLoeschen(name);
            d.dismiss();
            neuLesen();
        });
        // Bearbeiten (Ecken, Drehen, S/W-Stärke): danach geht diese Vorschau mit der neuen Fassung wieder auf
        bearbeiten.setOnClickListener(v -> {
            d.dismiss();
            startActivityForResult(new Intent(this, EckenActivity.class).putExtra("name", name), ANFRAGE_BEARBEITEN);
        });
        bearbeiten.setEnabled(roh);
        bearbeiten.setAlpha(roh ? 1f : 0.35f);
        // Nochmal: die alte Seite bleibt, bis wirklich ein neues Foto gemacht ist
        nochmal.setOnClickListener(v -> {
            d.dismiss();
            kamera(name);
        });
        pdf.setOnClickListener(v -> {
            d.dismiss();
            exportieren(Collections.singletonList(jpg), true);
        });
        zu.setOnClickListener(v -> d.dismiss());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.rightMargin = dp(10);
        LinearLayout oben = new LinearLayout(this), unten = new LinearLayout(this);
        oben.setPadding(dp(16), dp(8), dp(16), 0);
        unten.setPadding(dp(16), dp(10), dp(16), dp(16));
        oben.addView(weg, lp);
        oben.addView(bearbeiten, lp);
        oben.addView(nochmal, new LinearLayout.LayoutParams(0, -2, 1));
        unten.addView(pdf, lp);
        unten.addView(zu, new LinearLayout.LayoutParams(0, -2, 1));
        l.addView(oben);
        l.addView(unten);
        if (vonKamera) {
            unten.setPadding(dp(16), dp(10), dp(16), 0);
            zu.setBackground(form(KARTE, 14, TINTE));
            zu.setTextColor(TINTE);
            TextView weiter = knopf(R.string.naechstes, HAUPT, HAUPT_TEXT, 0);
            weiter.setTextSize(18);
            weiter.setOnClickListener(v -> {
                d.dismiss();
                kamera(null);
            });
            LinearLayout.LayoutParams breit = new LinearLayout.LayoutParams(-1, -2);
            breit.setMargins(dp(16), dp(10), dp(16), dp(16));
            l.addView(weiter, breit);
        }
        d.setContentView(l);
        d.show();
    }

    private void leerenFragen() {
        new AlertDialog.Builder(this)
                .setMessage(getString(R.string.leeren_frage, seiten.size()))
                .setNegativeButton(R.string.abbrechen, null)
                .setPositiveButton(R.string.leeren, (d, w) -> alleLoeschen())
                .show();
    }

    // ---------------------------------------------------------------- PDF

    /** auswahl == null: alle Seiten der Sitzung, auch die, die gerade noch in Arbeit sind. */
    private void exportieren(List<File> gewaehlt, boolean einzeln) {
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, ANFRAGE_SPEICHER);
            return;   // danach einfach noch einmal drücken
        }
        // Dateiname erfragen (ohne „.pdf“), vorbelegt mit Datum und Uhrzeit; rechts im Feld ein Kreuz zum Leeren
        String vorschlag = "Scan_" + new SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.ROOT).format(new Date());
        android.widget.EditText feld = new android.widget.EditText(this);
        feld.setSingleLine(true);
        feld.setText(vorschlag);
        feld.setSelection(vorschlag.length());
        feld.setTextColor(TINTE);
        feld.setTextSize(17);
        feld.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        feld.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        feld.setPadding(dp(4), dp(10), dp(44), dp(10));
        TextView kreuz = new TextView(this);
        kreuz.setText("\u2715");
        kreuz.setTextColor(GRAU);
        kreuz.setTextSize(18);
        kreuz.setGravity(Gravity.CENTER);
        kreuz.setContentDescription(getString(R.string.loeschen));
        kreuz.setOnClickListener(v -> {
            feld.setText("");
            feld.requestFocus();
        });
        FrameLayout rahmen = new FrameLayout(this);
        rahmen.setPadding(dp(20), dp(8), dp(20), 0);
        rahmen.addView(feld, new FrameLayout.LayoutParams(-1, -2));
        rahmen.addView(kreuz, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END | Gravity.CENTER_VERTICAL));
        AlertDialog d = new AlertDialog.Builder(this).setTitle(R.string.pdf_name).setView(rahmen)
                .setNegativeButton(R.string.abbrechen, null)
                .setPositiveButton(R.string.speichern, (x, w) -> {
                    // Zeichen, die in Dateinamen nicht gehen, fallen weg; ein mitgetipptes „.pdf“ auch
                    String n = feld.getText().toString().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "").trim();
                    if (n.toLowerCase(Locale.ROOT).endsWith(".pdf")) n = n.substring(0, n.length() - 4).trim();
                    while (n.startsWith(".")) n = n.substring(1);
                    exportieren(gewaehlt, einzeln, n.isEmpty() ? vorschlag : n);
                }).create();
        feld.setOnEditorActionListener((v, aktion, e) -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            return true;
        });
        if (d.getWindow() != null) d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
        feld.requestFocus();
    }

    private void exportieren(List<File> gewaehlt, boolean einzeln, String stamm) {
        boolean gefiltert = filter;
        int stufe = pdfStufe;
        wartenAn(R.string.exportiere);
        // Auf der Werkbank einreihen: so sind alle vorher fotografierten Seiten sicher fertig
        Werk.arbeiter.execute(() -> {
            List<File> auswahl = gewaehlt;
            if (auswahl == null) {
                File[] alle = ordner.listFiles((d, n) -> n.endsWith(".jpg"));
                auswahl = alle == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(alle));
                Collections.sort(auswahl);
            }
            if (auswahl.isEmpty()) {
                ui.post(() -> warten.setVisibility(View.GONE));
                return;
            }
            int gesamt = gewaehlt == null ? auswahl.size() : seiten.size();
            ArrayList<Uri> fertig = new ArrayList<>();
            StringBuilder namen = new StringBuilder();
            String fehler = null;
            try {
                if (einzeln) {
                    for (File f : auswahl) {
                        String n = gesamt == 1 ? stamm + ".pdf"
                                : stamm + "_S" + ((gewaehlt == null ? auswahl : seiten).indexOf(f) + 1) + ".pdf";
                        fertig.add(pdfSchreiben(n, Collections.singletonList(f), gefiltert, stufe));
                        namen.append(n).append('\n');
                    }
                } else {
                    fertig.add(pdfSchreiben(stamm + ".pdf", auswahl, gefiltert, stufe));
                    namen.append(stamm).append(".pdf\n");
                }
            } catch (Throwable e) {
                fehler = String.valueOf(e);
            }
            String f = fehler;
            ui.post(() -> {
                warten.setVisibility(View.GONE);
                if (f != null) meldung(getString(R.string.fehler, f));
                if (!fertig.isEmpty()) fertigZeigen(fertig, namen.toString().trim());
            });
        });
    }

    /** Schreibt ein PDF nach Download/DumbScanner und gibt seine content-Adresse zurück. */
    private Uri pdfSchreiben(String name, List<File> blaetter, boolean gefiltert, int stufe) throws Exception {
        float skala = PDF_SKALA[stufe - 1];
        Uri uri;
        File datei = null;
        OutputStream roh;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/DumbScanner");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new Exception("Download-Ordner nicht beschreibbar");
            roh = getContentResolver().openOutputStream(uri);
        } else {
            File ziel = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "DumbScanner");
            ziel.mkdirs();
            datei = new File(ziel, name);
            uri = null;
            roh = new FileOutputStream(datei);
        }
        try (OutputStream aus = new java.io.BufferedOutputStream(roh, 1 << 16)) {
            PdfWriter pdf = new PdfWriter(aus);
            for (File jpg : blaetter) {
                File png = bild(jpg, true);
                if (gefiltert && png.exists()) {
                    // S/W-Seite: verlustfrei, in niedrigeren Stufen verkleinert
                    Bitmap b = BitmapFactory.decodeFile(png.getPath());
                    double dpi = Entzerren.dpi(b.getWidth(), b.getHeight()) * skala;
                    b = kleiner(b, skala);
                    int w = b.getWidth(), h = b.getHeight();
                    int[] px = new int[w * h];
                    b.getPixels(px, 0, w, 0, 0, w, h);
                    b.recycle();
                    byte[] grau = new byte[w * h];
                    for (int i = 0; i < grau.length; i++) grau[i] = (byte) px[i];
                    px = null;
                    pdf.grauSeite(grau, w, h, dpi);
                } else if (stufe == 5) {
                    // Farbseite in bester Qualität: die abgelegte Datei unverändert
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeFile(jpg.getPath(), o);
                    pdf.jpegSeite(Files.readAllBytes(jpg.toPath()), o.outWidth, o.outHeight, Entzerren.dpi(o.outWidth, o.outHeight), false);
                } else {
                    // Farbseite verkleinert und stärker komprimiert
                    Bitmap b = BitmapFactory.decodeFile(jpg.getPath());
                    double dpi = Entzerren.dpi(b.getWidth(), b.getHeight()) * skala;
                    b = kleiner(b, skala);
                    java.io.ByteArrayOutputStream puffer = new java.io.ByteArrayOutputStream();
                    b.compress(Bitmap.CompressFormat.JPEG, PDF_JPEG[stufe - 1], puffer);
                    pdf.jpegSeite(puffer.toByteArray(), b.getWidth(), b.getHeight(), dpi, false);
                    b.recycle();
                }
            }
            pdf.fertig();
        } catch (Throwable e) {
            if (uri != null) getContentResolver().delete(uri, null, null);
            else datei.delete();
            throw e;
        }
        if (uri != null) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(uri, v, null, null);
            return uri;
        }
        // Android 9 und älter: Medienverzeichnis liefert die teilbare Adresse
        Uri[] gefunden = new Uri[1];
        CountDownLatch warte = new CountDownLatch(1);
        MediaScannerConnection.scanFile(this, new String[]{datei.getPath()}, new String[]{"application/pdf"}, (p, u) -> {
            gefunden[0] = u;
            warte.countDown();
        });
        warte.await(10, java.util.concurrent.TimeUnit.SECONDS);
        if (gefunden[0] == null) throw new Exception("Gespeichert, aber nicht teilbar: " + datei);
        return gefunden[0];
    }

    /** Nach dem Export: Öffnen, Teilen, Sitzung leeren. Öffnen und Teilen lassen den Dialog stehen, damit man danach noch leeren kann. */
    private static Bitmap kleiner(Bitmap b, float skala) {
        if (skala >= 0.999f) return b;
        Bitmap k = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * skala)), Math.max(1, Math.round(b.getHeight() * skala)), true);
        if (k != b) b.recycle();
        return k;
    }

    private void fertigZeigen(ArrayList<Uri> pdfs, String namen) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(24), dp(8), dp(24), dp(8));
        TextView text = new TextView(this);
        text.setText(getString(R.string.gespeichert_text, namen));
        text.setTextColor(TINTE);
        text.setTextSize(15);
        text.setPadding(0, 0, 0, dp(12));
        l.addView(text);
        AlertDialog d = new AlertDialog.Builder(this).setTitle(R.string.gespeichert).setView(l).create();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        if (pdfs.size() == 1) {
            TextView auf = knopf(R.string.oeffnen, KARTE, TINTE, TINTE);
            auf.setOnClickListener(v -> {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(pdfs.get(0), "application/pdf");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try {
                    startActivity(i);
                } catch (ActivityNotFoundException e) {
                    meldung(getString(R.string.kein_betrachter));
                }
            });
            l.addView(auf, lp);
        }
        TextView teilen = knopf(R.string.teilen, KARTE, TINTE, TINTE);
        teilen.setOnClickListener(v -> {
            Intent i = new Intent(pdfs.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
            i.setType("application/pdf");
            if (pdfs.size() == 1) i.putExtra(Intent.EXTRA_STREAM, pdfs.get(0));
            else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, pdfs);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, null));
        });
        l.addView(teilen, lp);
        TextView weg = knopf(R.string.sitzung_leeren, KARTE, ROT, ROT);
        weg.setOnClickListener(v -> {
            d.dismiss();
            alleLoeschen();
        });
        l.addView(weg, lp);
        TextView ok = knopf(R.string.ok, HAUPT, HAUPT_TEXT, 0);
        ok.setOnClickListener(v -> d.dismiss());
        l.addView(ok, lp);
        d.show();
    }
}
