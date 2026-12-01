package com.custom.tvlauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Mouse-style pointer drawn over the browser. Purely visual; does not take input. */
public class CursorView extends View {

    float x = -1, y = -1;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();
    private long pulseUntil;

    public CursorView(Context c) {
        super(c);
        setFocusable(false);
        setClickable(false);
        fill.setColor(0xFFFFFFFF);
        stroke.setColor(0xFF000000);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(3f);
        ring.setColor(0x80FF6A3D);
        ring.setStyle(Paint.Style.FILL);
    }

    void moveTo(float nx, float ny) {
        x = nx;
        y = ny;
        invalidate();
    }

    void pulse() {
        pulseUntil = System.currentTimeMillis() + 180;
        invalidate();
        postDelayed(this::invalidate, 200);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        if (x < 0) { x = w / 2f; y = h / 2f; }
    }

    @Override
    protected boolean onSetAlpha(int alpha) { return false; }

    @Override
    protected void onDraw(Canvas c) {
        float s = getResources().getDisplayMetrics().density * 1.4f;
        if (System.currentTimeMillis() < pulseUntil) c.drawCircle(x, y, 14 * s, ring);
        arrow.reset();
        arrow.moveTo(x, y);
        arrow.lineTo(x, y + 18 * s);
        arrow.lineTo(x + 5 * s, y + 13.5f * s);
        arrow.lineTo(x + 9 * s, y + 21 * s);
        arrow.lineTo(x + 12 * s, y + 19.5f * s);
        arrow.lineTo(x + 8 * s, y + 12.5f * s);
        arrow.lineTo(x + 13.5f * s, y + 12.5f * s);
        arrow.close();
        c.drawPath(arrow, fill);
        c.drawPath(arrow, stroke);
    }
}
