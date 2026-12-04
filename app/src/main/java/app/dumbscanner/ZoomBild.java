package app.dumbscanner;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/** Bild zum Reinzoomen: zwei Finger zum Vergrößern, ziehen zum Verschieben, Doppeltipp für 3x und zurück. */
class ZoomBild extends View {
    private static final float MAX = 8f;
    private Bitmap bild;
    private float zoom = 1, tx, ty;
    private final RectF platz = new RectF();
    private final Paint glatt = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final ScaleGestureDetector zwei;
    private final GestureDetector einer;

    ZoomBild(Context c) {
        super(c);
        zwei = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                zoomen(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                return true;
            }
        });
        einer = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) { return true; }

            @Override
            public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                tx -= dx;
                ty -= dy;
                invalidate();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                zoomen(zoom > 1.5f ? 1f : 3f, e.getX(), e.getY());
                return true;
            }
        });
    }

    Bitmap bild() { return bild; }

    /** Neues Bild zeigen; die Vergrößerung beginnt wieder bei „ganz sichtbar“. */
    void setzen(Bitmap b) {
        bild = b;
        zoom = 1;
        tx = ty = 0;
        invalidate();
    }

    /** Vergrößerung ändern, der Punkt (fx, fy) bleibt dabei unter dem Finger. */
    private void zoomen(float neu, float fx, float fy) {
        if (bild == null) return;
        neu = Math.max(1f, Math.min(MAX, neu));
        rechnen();
        float ix = (fx - platz.left) / platz.width(), iy = (fy - platz.top) / platz.height();
        zoom = neu;
        tx = ty = 0;
        rechnen();
        tx = fx - (platz.left + ix * platz.width());
        ty = fy - (platz.top + iy * platz.height());
        invalidate();
    }

    /** Legt fest, wo das Bild liegt; hält es dabei im Sichtfeld. */
    private void rechnen() {
        float m = Math.min((float) getWidth() / bild.getWidth(), (float) getHeight() / bild.getHeight()) * zoom;
        float w = bild.getWidth() * m, h = bild.getHeight() * m;
        float gx = Math.max(0, (w - getWidth()) / 2), gy = Math.max(0, (h - getHeight()) / 2);
        tx = Math.max(-gx, Math.min(gx, tx));
        ty = Math.max(-gy, Math.min(gy, ty));
        float l = (getWidth() - w) / 2 + tx, o = (getHeight() - h) / 2 + ty;
        platz.set(l, o, l + w, o + h);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (bild == null || getWidth() == 0) return;
        rechnen();
        c.drawBitmap(bild, null, platz, glatt);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        zwei.onTouchEvent(e);
        if (!zwei.isInProgress()) einer.onTouchEvent(e);
        return true;
    }
}
