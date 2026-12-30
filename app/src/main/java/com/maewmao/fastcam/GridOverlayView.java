package com.maewmao.fastcam;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

public class GridOverlayView extends View {
    private final Paint gridMajorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridMinorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint panoGuidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int gridMode = CameraSettings.GRID_3X3;
    private boolean showPanoGuide = false;
    private boolean panoVertical = false;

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
        gridMajorPaint.setColor(0x66FFFFFF);
        gridMajorPaint.setStrokeWidth(1.6f);

        gridMinorPaint.setColor(0x2EFFFFFF);
        gridMinorPaint.setStrokeWidth(1.0f);

        focusPaint.setColor(0xFFFBBF24);
        focusPaint.setStyle(Paint.Style.STROKE);
        focusPaint.setStrokeWidth(3.5f);

        panoGuidePaint.setColor(0xAA4F8CFF);
        panoGuidePaint.setStyle(Paint.Style.STROKE);
        panoGuidePaint.setStrokeWidth(3.0f);
        setWillNotDraw(false);
    }

    public void setShowGrid(boolean show) {
        setGridMode(show ? CameraSettings.GRID_3X3 : CameraSettings.GRID_OFF);
    }

    public void setGridMode(int mode) {
        if (this.gridMode != mode) {
            this.gridMode = mode;
            invalidate();
        }
    }

    public int getGridMode() {
        return gridMode;
    }

    public void setPanoGuide(boolean show, boolean vertical) {
        if (this.showPanoGuide != show || this.panoVertical != vertical) {
            this.showPanoGuide = show;
            this.panoVertical = vertical;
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
        if (w > 0 && h > 0) {
            if (gridMode == CameraSettings.GRID_3X3) {
                float x1 = w / 3f;
                float x2 = w * 2f / 3f;
                float y1 = h / 3f;
                float y2 = h * 2f / 3f;
                canvas.drawLine(x1, 0, x1, h, gridMajorPaint);
                canvas.drawLine(x2, 0, x2, h, gridMajorPaint);
                canvas.drawLine(0, y1, w, y1, gridMajorPaint);
                canvas.drawLine(0, y2, w, y2, gridMajorPaint);
            } else if (gridMode == CameraSettings.GRID_9X9) {
                for (int i = 1; i < 9; i++) {
                    boolean major = (i % 3 == 0);
                    Paint p = major ? gridMajorPaint : gridMinorPaint;
                    float x = w * i / 9f;
                    float y = h * i / 9f;
                    canvas.drawLine(x, 0, x, h, p);
                    canvas.drawLine(0, y, w, y, p);
                }
            }

            if (showPanoGuide) {
                if (panoVertical) {
                    float cx = w / 2f;
                    canvas.drawLine(cx, h * 0.15f, cx, h * 0.85f, panoGuidePaint);
                    canvas.drawCircle(cx, h / 2f, 18f, panoGuidePaint);
                } else {
                    float cy = h / 2f;
                    canvas.drawLine(w * 0.10f, cy, w * 0.90f, cy, panoGuidePaint);
                    canvas.drawCircle(w / 2f, cy, 18f, panoGuidePaint);
                }
            }
        }
        if (focusX >= 0 && focusY >= 0) {
            canvas.drawCircle(focusX, focusY, focusRadius, focusPaint);
            canvas.drawLine(focusX - 10, focusY, focusX + 10, focusY, focusPaint);
            canvas.drawLine(focusX, focusY - 10, focusX, focusY + 10, focusPaint);
        }
    }
}
