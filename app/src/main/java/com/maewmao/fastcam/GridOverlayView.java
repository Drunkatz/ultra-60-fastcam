package com.maewmao.fastcam;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

public class GridOverlayView extends View {
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean showGrid = true;
    private float focusX = -1f;
    private float focusY = -1f;
    private float focusRadius = 0f;
    private final Runnable hideFocusRunnable = () -> {
        focusX = -1f;
        focusY = -1f;
        invalidate();
    };

    public GridOverlayView(Context context) {
        this(context, null);
    }

    public GridOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        gridPaint.setColor(0x55FFFFFF);
        gridPaint.setStrokeWidth(1.5f);

        focusPaint.setColor(0xFFFBBF24);
        focusPaint.setStyle(Paint.Style.STROKE);
        focusPaint.setStrokeWidth(3.5f);
        setWillNotDraw(false);
    }

    public void setShowGrid(boolean show) {
        if (this.showGrid != show) {
            this.showGrid = show;
            invalidate();
        }
    }

    public void showFocusRing(float x, float y) {
        removeCallbacks(hideFocusRunnable);
        focusX = x;
        focusY = y;
        focusRadius = 72f;
        invalidate();
        postDelayed(hideFocusRunnable, 900L);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (showGrid && w > 0 && h > 0) {
            float x1 = w / 3f;
            float x2 = w * 2f / 3f;
            float y1 = h / 3f;
            float y2 = h * 2f / 3f;
            canvas.drawLine(x1, 0, x1, h, gridPaint);
            canvas.drawLine(x2, 0, x2, h, gridPaint);
            canvas.drawLine(0, y1, w, y1, gridPaint);
            canvas.drawLine(0, y2, w, y2, gridPaint);
        }
        if (focusX >= 0 && focusY >= 0) {
            canvas.drawCircle(focusX, focusY, focusRadius, focusPaint);
            canvas.drawLine(focusX - 10, focusY, focusX + 10, focusY, focusPaint);
            canvas.drawLine(focusX, focusY - 10, focusX, focusY + 10, focusPaint);
        }
    }
}
