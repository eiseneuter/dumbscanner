package app.dumbscanner;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.Size;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.annotation.NonNull;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Die Kamera: Sucherbild mit eingezeichnetem Blatt; steht der Rahmen still, löst sie von selbst aus,
 * schließt sich und meldet den Seitennamen zurück (Extra „name“), damit die Hauptansicht die Seite gleich zeigt.
 * Mit dem Handauslöser bleibt sie offen, für mehrere Fotos am Stück.
 * Extra „ersetzt“ = Seitenname: das nächste Foto (egal wie ausgelöst) tritt an die Stelle dieser Seite.
 */
public class KameraActivity extends ComponentActivity implements SensorEventListener {
    private static final int GIFT = 0xFFC6FF00;
    private static final long RUHE_MS = 1500;      // so lange müssen Rahmen und Telefon stillstehen
    private static final long ANLAUF_MS = 2500;    // nach dem Öffnen der Kamera erst einmal gar nicht auslösen
    private static final float DREHGRENZE = 0.12f; // rad/s; darüber gilt das Telefon als bewegt

    private File ordner;
    private String ersetzt;
    private PreviewView sucher;
    private Rahmen rahmen;
    private View blitz;
    private TextView autoKnopf, lichtKnopf, fertig, hinweis;
    private ImageView ablageBild;   // das zuletzt abgelegte Foto, damit man sieht: ist drin
    private ImageCapture aufnahme;
    private Camera kamera;
    private boolean licht;
    private int gezaehlt;
    private final ExecutorService faden = Executors.newSingleThreadExecutor();    // Sucherbilder prüfen
    private final ExecutorService ablage = Executors.newSingleThreadExecutor();   // Fotos wegspeichern, nie von der Werkbank aufgehalten

    // Zustand des Selbstauslösers. Nach jedem Foto ist er gesperrt, bis im Bild wirklich etwas anderes liegt.
    private volatile boolean auto = true, beschaeftigt, merken;
    private float[] anker;                 // Rahmen zu Beginn der laufenden Ruhephase
    private long ruhigSeit;                // Beginn der Ruhephase des Rahmens
    private volatile long bewegtUm;        // letzter Moment, in dem das Telefon bewegt wurde (Drehratensensor)
    private volatile long offenSeit;       // Kamera sichtbar seit
    private int anders;
    // Nachführung: der gezeigte Rahmen folgt der Erkennung gedämpft und lässt sich von Ausreißern nicht beirren
    private float[] spur;                  // Anteile 0..1
    private int fehl, fremd;
    private float[] letzterFremd;
    private volatile float[] spurJetzt;    // Kopie für den Auslöser
    private boolean scharf = true, gezeigtScharf = true;
    private long ausgeloestUm;
    private int[] szeneBlatt, szeneBild;   // Fingerabdruck des fotografierten Blatts und des ganzen Sucherbilds

    @Override
    protected void attachBaseContext(Context basis) {
        super.attachBaseContext(Sprache.anwenden(basis));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ordner = new File(getFilesDir(), "sitzung");
        ordner.mkdirs();
        ersetzt = getIntent().getStringExtra("ersetzt");
        auto = getSharedPreferences("kamera", MODE_PRIVATE).getBoolean("auto", true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(oberflaeche());
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) starten();
        else requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
    }

    @Override
    public void onRequestPermissionsResult(int anfrage, @NonNull String[] was, @NonNull int[] antwort) {
        super.onRequestPermissionsResult(anfrage, was, antwort);
        if (antwort.length > 0 && antwort[0] == PackageManager.PERMISSION_GRANTED) starten();
        else {
            Toast.makeText(this, R.string.keine_kamera, Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        offenSeit = System.currentTimeMillis();
        SensorManager sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        Sensor kreisel = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if (kreisel != null) sm.registerListener(this, kreisel, SensorManager.SENSOR_DELAY_GAME);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ((SensorManager) getSystemService(SENSOR_SERVICE)).unregisterListener(this);
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        float x = e.values[0], y = e.values[1], z = e.values[2];
        if (x * x + y * y + z * z > DREHGRENZE * DREHGRENZE) bewegtUm = System.currentTimeMillis();
    }

    @Override
    public void onAccuracyChanged(Sensor s, int genauigkeit) {}

    @Override
    protected void onDestroy() {
        super.onDestroy();
        faden.shutdown();
        ablage.shutdown();
    }

    // ---------------------------------------------------------------- Oberfläche

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView pille(int text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(14);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(10), dp(16), dp(10));
        return t;
    }

    private void faerben(TextView t, boolean an) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(22));
        g.setColor(an ? GIFT : Color.TRANSPARENT);
        g.setStroke(dp(2), an ? GIFT : 0xFF888888);
        t.setBackground(g);
        t.setTextColor(an ? Color.BLACK : Color.WHITE);
    }

    private View oberflaeche() {
        LinearLayout wurzel = new LinearLayout(this);
        wurzel.setOrientation(LinearLayout.VERTICAL);
        wurzel.setBackgroundColor(Color.BLACK);
        wurzel.setFitsSystemWindows(true);
        wurzel.setGravity(Gravity.CENTER_HORIZONTAL);

        // Sucher im Format 3:4, damit Sucher, Analyse und Foto denselben Ausschnitt zeigen
        DisplayMetrics m = getResources().getDisplayMetrics();
        int bh = Math.min(m.widthPixels * 4 / 3, m.heightPixels - dp(250)), bw = bh * 3 / 4;
        FrameLayout bild = new FrameLayout(this);
        sucher = new PreviewView(this);
        sucher.setScaleType(PreviewView.ScaleType.FIT_CENTER);
        sucher.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);   // damit der weiße Blitz sicher darüberliegt
        bild.addView(sucher, new FrameLayout.LayoutParams(-1, -1));
        rahmen = new Rahmen();
        bild.addView(rahmen, new FrameLayout.LayoutParams(-1, -1));
        blitz = new View(this);
        blitz.setBackgroundColor(Color.WHITE);
        blitz.setAlpha(0f);
        bild.addView(blitz, new FrameLayout.LayoutParams(-1, -1));
        wurzel.addView(bild, new LinearLayout.LayoutParams(bw, bh));

        hinweis = new TextView(this);
        hinweis.setTextColor(0xFFBBBBBB);
        hinweis.setTextSize(13);
        hinweis.setGravity(Gravity.CENTER);
        hinweis.setPadding(dp(16), dp(10), dp(16), dp(4));
        wurzel.addView(hinweis, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout schalter = new LinearLayout(this);
        schalter.setGravity(Gravity.CENTER);
        schalter.setPadding(0, dp(8), 0, dp(8));
        autoKnopf = pille(R.string.auto_an);
        autoKnopf.setOnClickListener(v -> {
            auto = !auto;
            getSharedPreferences("kamera", MODE_PRIVATE).edit().putBoolean("auto", auto).apply();
            anzeigen();
        });
        lichtKnopf = pille(R.string.licht);
        lichtKnopf.setOnClickListener(v -> {
            if (kamera == null) return;
            licht = !licht;
            kamera.getCameraControl().enableTorch(licht);
            anzeigen();
        });
        LinearLayout.LayoutParams abstand = new LinearLayout.LayoutParams(-2, -2);
        abstand.rightMargin = dp(12);
        schalter.addView(autoKnopf, abstand);
        schalter.addView(lichtKnopf);
        wurzel.addView(schalter, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout unten = new FrameLayout(this);
        View ausloeser = new View(this);
        GradientDrawable kreis = new GradientDrawable();
        kreis.setShape(GradientDrawable.OVAL);
        kreis.setColor(Color.WHITE);
        kreis.setStroke(dp(5), 0xFF777777);
        ausloeser.setBackground(kreis);
        ausloeser.setOnClickListener(v -> ausloesen(false));
        unten.addView(ausloeser, new FrameLayout.LayoutParams(dp(74), dp(74), Gravity.CENTER));
        ablageBild = new ImageView(this);
        ablageBild.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ablageBild.setPadding(dp(2), dp(2), dp(2), dp(2));
        GradientDrawable rand = new GradientDrawable();
        rand.setStroke(dp(2), GIFT);
        rand.setCornerRadius(dp(4));
        ablageBild.setBackground(rand);
        ablageBild.setVisibility(View.INVISIBLE);
        ablageBild.setOnClickListener(v -> finish());
        // liegt unten links im Sucherbild
        FrameLayout.LayoutParams ecke = new FrameLayout.LayoutParams(dp(54), dp(72), Gravity.BOTTOM | Gravity.START);
        ecke.setMargins(dp(12), 0, 0, dp(12));
        bild.addView(ablageBild, ecke);
        // Abbrechen: zurück zur Übersicht, ohne (weiteres) Foto
        TextView abbrechen = pille(R.string.abbrechen);
        faerben(abbrechen, false);
        abbrechen.setOnClickListener(v -> {
            setResult(RESULT_CANCELED);
            finish();
        });
        FrameLayout.LayoutParams links = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL | Gravity.START);
        links.leftMargin = dp(16);
        unten.addView(abbrechen, links);
        fertig = pille(R.string.fertig);
        faerben(fertig, true);
        fertig.setOnClickListener(v -> finish());
        FrameLayout.LayoutParams rechts = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL | Gravity.END);
        rechts.rightMargin = dp(16);
        unten.addView(fertig, rechts);
        wurzel.addView(unten, new LinearLayout.LayoutParams(-1, 0, 1));
        anzeigen();
        return wurzel;
    }

    private void anzeigen() {
        autoKnopf.setText(auto ? R.string.auto_an : R.string.auto_aus);
        faerben(autoKnopf, auto);
        faerben(lichtKnopf, licht);
        hinweis.setText(!auto ? R.string.hinweis_hand : gezeigtScharf ? R.string.hinweis_auto : R.string.erfasst);
        hinweis.setTextColor(auto && !gezeigtScharf ? GIFT : 0xFFBBBBBB);
        fertig.setText(getString(R.string.fertig, gezaehlt));
    }

    /** Zeichnet das erkannte Blatt über das Sucherbild; in der Mitte läuft ein Ring von 0 bis 100 %, dann löst der Selbstauslöser aus. */
    private class Rahmen extends View {
        private float[] ziel, jetzt;
        private float fuellung;
        private final Paint strich = new Paint(Paint.ANTI_ALIAS_FLAG), flaeche = new Paint();
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG), zahl = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path weg = new Path();

        Rahmen() {
            super(KameraActivity.this);
            strich.setStyle(Paint.Style.STROKE);
            strich.setStrokeWidth(dp(3));
            strich.setStrokeJoin(Paint.Join.ROUND);
            strich.setColor(GIFT);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeCap(Paint.Cap.ROUND);
            zahl.setColor(Color.WHITE);
            zahl.setTextAlign(Paint.Align.CENTER);
            zahl.setTypeface(Typeface.DEFAULT_BOLD);
            zahl.setTextSize(dp(17));
            zahl.setShadowLayer(dp(3), 0, 0, Color.BLACK);
        }

        private boolean bereit = true;

        void zeigen(float[] q, float f, boolean bereit) {
            ziel = q;
            fuellung = f;
            this.bereit = bereit;
            if (q == null) jetzt = null;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            if (ziel == null) return;
            if (jetzt == null) jetzt = ziel.clone();
            else for (int i = 0; i < 8; i++) jetzt[i] += (ziel[i] - jetzt[i]) * 0.5f;   // sanft nachführen
            weg.rewind();
            for (int i = 0; i < 4; i++) {
                float x = jetzt[2 * i] * getWidth(), y = jetzt[2 * i + 1] * getHeight();
                if (i == 0) weg.moveTo(x, y); else weg.lineTo(x, y);
            }
            weg.close();
            // Schon fotografiert: nur ein dünner weißer Umriss
            strich.setColor(bereit ? GIFT : Color.WHITE);
            strich.setStrokeWidth(dp(bereit ? 3 : 1.5f));
            if (bereit) {
                flaeche.setColor(GIFT);
                flaeche.setAlpha(36);
                c.drawPath(weg, flaeche);
            }
            c.drawPath(weg, strich);
            if (bereit && fuellung > 0) {
                // Ladering in der Blattmitte: voller Kreis = Auslösung
                float mx = (jetzt[0] + jetzt[2] + jetzt[4] + jetzt[6]) / 4 * getWidth(), my = (jetzt[1] + jetzt[3] + jetzt[5] + jetzt[7]) / 4 * getHeight(), r = dp(34);
                flaeche.setColor(Color.BLACK);
                flaeche.setAlpha(110);
                c.drawCircle(mx, my, r + dp(7), flaeche);
                ring.setStrokeWidth(dp(7));
                ring.setColor(0x55FFFFFF);
                c.drawCircle(mx, my, r, ring);
                ring.setColor(GIFT);
                c.drawArc(mx - r, my - r, mx + r, my + r, -90, 360 * fuellung, false, ring);
                c.drawText(Math.round(100 * fuellung) + " %", mx, my + dp(6), zahl);
            }
        }
    }

    // ---------------------------------------------------------------- Kamera

    private void starten() {
        ListenableFuture<ProcessCameraProvider> zukunft = ProcessCameraProvider.getInstance(this);
        zukunft.addListener(() -> {
            try {
                ProcessCameraProvider anbieter = zukunft.get();
                Preview vorschau = new Preview.Builder().setResolutionSelector(wahl(null, 0)).build();
                vorschau.setSurfaceProvider(sucher.getSurfaceProvider());
                aufnahme = new ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        .setResolutionSelector(wahl(new Size(4000, 3000), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                        .build();
                ImageAnalysis analyse = new ImageAnalysis.Builder()
                        .setResolutionSelector(wahl(new Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build();
                analyse.setAnalyzer(faden, this::pruefen);
                anbieter.unbindAll();
                kamera = anbieter.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, vorschau, aufnahme, analyse);
            } catch (Exception e) {
                Toast.makeText(this, getString(R.string.fehler_kamera, e.getMessage()), Toast.LENGTH_LONG).show();
                finish();
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private static ResolutionSelector wahl(Size groesse, int regel) {
        ResolutionSelector.Builder b = new ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY);
        if (groesse != null) b.setResolutionStrategy(new ResolutionStrategy(groesse, regel));
        return b.build();
    }

    /** Läuft für jedes Sucherbild: Blatt suchen, Rahmen zeichnen, bei Stillstand auslösen. */
    private void pruefen(ImageProxy bild) {
        float[] q = null;
        int[] abBild = null, abBlatt = null;
        try {
            // Sucherbild (YUV) klein rechnen: Helligkeit gemittelt, die beiden Farbkanäle abgetastet
            int w = bild.getWidth(), h = bild.getHeight();
            int f = Math.max(1, Math.round(Math.max(w, h) / 300f)), kw = w / f, kh = h / f;
            int rot = bild.getImageInfo().getRotationDegrees(), gw = rot % 180 == 0 ? kw : kh, gh = rot % 180 == 0 ? kh : kw;
            ImageProxy.PlaneProxy[] ebenen = bild.getPlanes();
            byte[][] kan = new byte[ebenen.length >= 3 ? 3 : 1][];
            for (int c = 0; c < kan.length; c++) {
                ByteBuffer puffer = ebenen[c].getBuffer();
                byte[] roh = new byte[puffer.remaining()];
                puffer.get(roh);
                int zeile = ebenen[c].getRowStride(), schritt = ebenen[c].getPixelStride();
                byte[] klein = new byte[kw * kh];
                for (int ky = 0; ky < kh; ky++)
                    for (int kx = 0; kx < kw; kx++) {
                        if (c == 0) {
                            int s = 0;
                            for (int j = 0; j < f; j++)
                                for (int k = 0; k < f; k++) s += roh[(ky * f + j) * zeile + (kx * f + k) * schritt] & 255;
                            klein[ky * kw + kx] = (byte) (s / (f * f));
                        } else {
                            // Farbe liegt in halber Auflösung vor
                            int i = ((ky * f + f / 2) / 2) * zeile + ((kx * f + f / 2) / 2) * schritt;
                            klein[ky * kw + kx] = i < roh.length ? roh[i] : (byte) 128;
                        }
                    }
                // aufrecht drehen
                byte[] g = klein;
                if (rot != 0) {
                    g = new byte[kw * kh];
                    for (int ky = 0; ky < kh; ky++)
                        for (int kx = 0; kx < kw; kx++) {
                            int nx = rot == 90 ? kh - 1 - ky : rot == 180 ? kw - 1 - kx : ky;
                            int ny = rot == 90 ? kx : rot == 180 ? kh - 1 - ky : kw - 1 - kx;
                            g[ny * gw + nx] = klein[ky * kw + kx];
                        }
                }
                kan[c] = g;
            }
            byte[] g = kan[0];
            float[] vorher = null;
            if (spur != null) {
                vorher = new float[8];
                for (int i = 0; i < 8; i += 2) { vorher[i] = spur[i] * gw - 0.5f; vorher[i + 1] = spur[i + 1] * gh - 0.5f; }
            }
            float[] fund = Kanten.finden(kan, gw, gh, vorher);
            if (fund != null) {
                fund = Kanten.verfeinern(g, gw, gh, fund, 3);   // genauer als das Pixelraster: weniger Zittern
                for (int i = 0; i < 8; i += 2) {
                    fund[i] = (fund[i] + 0.5f) / gw;
                    fund[i + 1] = (fund[i + 1] + 0.5f) / gh;
                }
            }
            // Nachführen: kleine Abweichungen gedämpft übernehmen, winzige gar nicht; ein ganz anderes Viereck
            // erst, wenn es sich mehrere Bilder lang hält; Aussetzer kurz überbrücken
            if (fund == null) {
                if (++fehl >= 4) spur = null;
            } else {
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
                    }
                }
            }
            q = spur == null ? null : spur.clone();
            spurJetzt = q;
            abBild = abdruck(g, gw, gh, new float[]{0, 0, gw - 1, 0, gw - 1, gh - 1, 0, gh - 1});
            if (q != null) {
                float[] qp = new float[8];
                for (int i = 0; i < 8; i += 2) { qp[i] = q[i] * gw - 0.5f; qp[i + 1] = q[i + 1] * gh - 0.5f; }
                abBlatt = abdruck(g, gw, gh, qp);
            }
        } catch (Throwable egal) {
            // ein kaputtes Sucherbild ist kein Drama
        } finally {
            bild.close();
        }

        long zeit = System.currentTimeMillis();
        if (merken && abBild != null) {
            // Gerade wurde fotografiert (von Hand oder selbst): diese Szene merken und sperren
            merken = false;
            scharf = false;
            ausgeloestUm = zeit;
            szeneBild = abBild;
            szeneBlatt = abBlatt;
            anders = 0;
        }
        if (!scharf && zeit - ausgeloestUm > 1200 && abBild != null) {
            // Entsperren erst, wenn mehrere Sucherbilder lang etwas anderes zu sehen ist:
            // anderes Blatt im Rahmen – oder, ohne Rahmen, ein deutlich anderes Gesamtbild (Hand, leerer Tisch)
            boolean neu = abBlatt != null && szeneBlatt != null ? verschieden(abBlatt, szeneBlatt, 35, 0.20f)
                    : verschieden(abBild, szeneBild, 40, 0.25f);
            anders = neu ? anders + 1 : 0;
            if (anders >= 3) scharf = true;
        }
        // Ruhephase: der Rahmen darf sich seit ihrem Beginn kaum vom Fleck gerührt haben
        if (q == null) {
            anker = null;
        } else if (anker == null || abstand(q, anker) > 0.025f) {
            anker = q;
            ruhigSeit = zeit;
        }
        // Ausgelöst wird erst, wenn Rahmen UND Telefon lange genug stillstehen – und nie direkt nach dem Öffnen
        long still = anker == null ? 0 : zeit - Math.max(ruhigSeit, Math.max(bewegtUm, offenSeit + ANLAUF_MS - RUHE_MS));
        boolean jetzt = auto && scharf && !beschaeftigt && !merken && still >= RUHE_MS;
        float[] zeig = q;
        boolean bereit = scharf;
        float fuellung = auto && scharf && q != null ? Math.max(0f, Math.min(1f, still / (float) RUHE_MS)) : 0f;
        boolean los = jetzt;
        runOnUiThread(() -> {
            rahmen.zeigen(zeig, fuellung, bereit || !auto);
            if (gezeigtScharf != bereit) {
                gezeigtScharf = bereit;
                anzeigen();
            }
            if (los) ausloesen(true);
        });
    }

    /**
     * Fingerabdruck eines Vierecks im kleinen Graubild: 16x16 Helligkeiten, im Viereck gleichmäßig verteilt.
     * Folgt dem Blatt, auch wenn das Telefon wackelt oder wandert.
     */
    private static int[] abdruck(byte[] g, int w, int h, float[] q) {
        int n = 16;
        int[] a = new int[n * n];
        for (int j = 0; j < n; j++)
            for (int i = 0; i < n; i++) {
                float u = (i + 0.5f) / n, v = (j + 0.5f) / n;
                float x = (q[0] * (1 - u) + q[2] * u) * (1 - v) + (q[6] * (1 - u) + q[4] * u) * v;
                float y = (q[1] * (1 - u) + q[3] * u) * (1 - v) + (q[7] * (1 - u) + q[5] * u) * v;
                int xi = Math.max(1, Math.min(w - 2, Math.round(x))), yi = Math.max(1, Math.min(h - 2, Math.round(y))), s = 0;
                for (int dy = -1; dy <= 1; dy++)
                    for (int dx = -1; dx <= 1; dx++) s += g[(yi + dy) * w + xi + dx] & 255;
                a[j * n + i] = s / 9;
            }
        return a;
    }

    /** Unterscheiden sich zwei Fingerabdrücke deutlich? Gesamthelligkeit (Belichtung) wird vorher ausgeglichen. */
    private static boolean verschieden(int[] a, int[] b, int schwelle, float anteil) {
        if (a == null || b == null) return true;
        int sa = 0, sb = 0;
        for (int i = 0; i < a.length; i++) { sa += a[i]; sb += b[i]; }
        int versatz = (sa - sb) / a.length, zahl = 0;
        for (int i = 0; i < a.length; i++) if (Math.abs(a[i] - b[i] - versatz) > schwelle) zahl++;
        return zahl > anteil * a.length;
    }

    /** Zeigt das frische Foto in der Ablage: es fällt sichtbar hinein. */
    private void ablegen(Bitmap klein) {
        if (klein == null) return;
        ablageBild.setImageBitmap(klein);
        ablageBild.setVisibility(View.VISIBLE);
        ablageBild.animate().cancel();
        ablageBild.setScaleX(2.6f);
        ablageBild.setScaleY(2.6f);
        ablageBild.setAlpha(0.2f);
        ablageBild.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(350).start();
    }

    /** Sind alle vier Ecken um (fast) denselben Betrag in dieselbe Richtung versetzt? */
    private static boolean verschoben(float[] a, float[] b) {
        float mx = 0, my = 0;
        for (int i = 0; i < 8; i += 2) { mx += (a[i] - b[i]) / 4; my += (a[i + 1] - b[i + 1]) / 4; }
        for (int i = 0; i < 8; i += 2)
            if (Math.abs(a[i] - b[i] - mx) > 0.012f || Math.abs(a[i + 1] - b[i + 1] - my) > 0.012f) return false;
        return true;
    }

    private static float abstand(float[] a, float[] b) {
        float m = 0;
        for (int i = 0; i < 8; i++) m = Math.max(m, Math.abs(a[i] - b[i]));
        return m;
    }

    private void ausloesen(boolean selbst) {
        if (aufnahme == null || beschaeftigt) return;
        beschaeftigt = true;
        merken = true;
        // Weißer Blitz + kurzes Rütteln: unübersehbar, dass ausgelöst wurde
        blitz.animate().cancel();
        blitz.setAlpha(1f);
        blitz.animate().alpha(0f).setStartDelay(120).setDuration(450).start();
        blitz.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        String name = ersetzt != null ? ersetzt : String.format(Locale.ROOT, "%013d", System.currentTimeMillis());
        float[] hinweis = spurJetzt;   // was der Rahmen gerade zeigt, soll auch herauskommen
        aufnahme.takePicture(ablage, new ImageCapture.OnImageCapturedCallback() {
            @Override
            public void onCaptureSuccess(@NonNull ImageProxy bild) {
                String fehler = null;
                try {
                    ByteBuffer puffer = bild.getPlanes()[0].getBuffer();
                    byte[] jpeg = new byte[puffer.remaining()];
                    puffer.get(jpeg);
                    int rot = bild.getImageInfo().getRotationDegrees();
                    Werk.aufnehmen(ordner, name, jpeg, rot, hinweis);
                    // Kleines Abbild für die Ablage unten links
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inSampleSize = 16;
                    Bitmap k = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
                    if (k != null && rot != 0) {
                        Matrix m = new Matrix();
                        m.postRotate(rot);
                        k = Bitmap.createBitmap(k, 0, 0, k.getWidth(), k.getHeight(), m, true);
                    }
                    Bitmap klein = k;
                    runOnUiThread(() -> ablegen(klein));
                } catch (Throwable t) {
                    fehler = String.valueOf(t);
                } finally {
                    bild.close();
                }
                String f = fehler;
                runOnUiThread(() -> {
                    beschaeftigt = false;
                    if (f != null) fehlerZeigen(f);
                    else gezaehlt++;
                    anzeigen();
                    if (f == null && (selbst || ersetzt != null)) {
                        // Selbstauslöser oder Ersatzfoto: zurück zur Hauptansicht, die das Blatt gleich groß zeigt
                        setResult(RESULT_OK, new Intent().putExtra("name", name));
                        finish();
                    }
                });
            }

            @Override
            public void onError(@NonNull ImageCaptureException e) {
                runOnUiThread(() -> {
                    beschaeftigt = false;
                    fehlerZeigen(e.getMessage());
                });
            }
        });
    }

    /**
     * Fehler beim Fotografieren: als Dialog, der stehen bleibt, bis man ihn gelesen hat. Wird die Kamera gerade
     * verlassen (Abbrechen, Fertig), ist ein abgebrochenes Foto kein Fehler und wird nicht gemeldet.
     */
    private void fehlerZeigen(String text) {
        if (isFinishing() || isDestroyed() || !hasWindowFocus()) return;
        new android.app.AlertDialog.Builder(this).setMessage(getString(R.string.fehler_kamera, text)).setPositiveButton(R.string.ok, null).show();
    }
}
