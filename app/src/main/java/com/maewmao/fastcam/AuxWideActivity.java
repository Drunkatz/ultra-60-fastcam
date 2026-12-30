package com.maewmao.fastcam;

import android.annotation.SuppressLint;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.MediaStore;
import android.util.Size;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Direct Camera2 launcher for hidden Auxiliary Lenses (Ultrawide 0.6x / Telephoto 3x)
 * discovered inside com.tcl.camera (IDs 2..9). Falls back gracefully if OEM HAL blocks access.
 */
public class AuxWideActivity extends AppCompatActivity {
    public static final String EXTRA_CAM_ID = "aux_camera_id";

    private SurfaceView surfaceView;
    private View flashView, shutterBtn;
    private TextView hudText, badgeText, switchBtn;

    private HandlerThread camThread;
    private Handler camHandler;
    private ExecutorService ioExecutor;
    private WatermarkProcessor watermark;

    private CameraManager camManager;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private CaptureRequest.Builder previewBuilder;
    private CameraCharacteristics chars;
    private ImageReader jpegReader;
    private Size jpegSize;

    private List<String> auxIds;
    private int auxIdx = 0;
    private String cameraId = "2";
    private boolean isCapturing = false;
    private long capStartMs = 0L;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_raw);

        surfaceView = findViewById(R.id.rawSurface);
        flashView = findViewById(R.id.rawFlash);
        shutterBtn = findViewById(R.id.rawShutterBtn);
        hudText = findViewById(R.id.rawHud);
        badgeText = findViewById(R.id.rawBadge);
        switchBtn = findViewById(R.id.rawSwitchBtn);

        // Hide manual ISO/Shutter sliders in simple aux JPEG mode
        findViewById(R.id.rawIsoLbl).setVisibility(View.GONE);
        findViewById(R.id.rawIsoSeek).setVisibility(View.GONE);
        findViewById(R.id.rawShutterLbl).setVisibility(View.GONE);
        findViewById(R.id.rawShutterSeek).setVisibility(View.GONE);

        View topBar = findViewById(R.id.rawTopBar);
        View bottomBar = findViewById(R.id.rawBottomBar);
        float dp = getResources().getDisplayMetrics().density;
        ViewCompat.setOnApplyWindowInsetsListener(topBar, (v, wi) -> {
            Insets ins = wi.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding((int) (12 * dp) + ins.left, ins.top + (int) (10 * dp), (int) (12 * dp) + ins.right, (int) (10 * dp));
            return wi;
        });
        ViewCompat.setOnApplyWindowInsetsListener(bottomBar, (v, wi) -> {
            Insets ins = wi.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding((int) (14 * dp) + ins.left, (int) (12 * dp), (int) (14 * dp) + ins.right, ins.bottom + (int) (14 * dp));
            return wi;
        });

        camManager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        ioExecutor = Executors.newSingleThreadExecutor();
        watermark = new WatermarkProcessor(this);

        auxIds = Camera2Probe.listAccessibleAuxIds(this);
        String requested = getIntent().getStringExtra(EXTRA_CAM_ID);
        if (requested != null && !requested.isEmpty()) {
            cameraId = requested;
            int found = auxIds.indexOf(requested);
            if (found >= 0) auxIdx = found;
        } else if (!auxIds.isEmpty()) {
            cameraId = auxIds.get(0);
        }

        findViewById(R.id.rawBackBtn).setOnClickListener(v -> finish());
        switchBtn.setOnClickListener(v -> {
            if (auxIds.size() <= 1) {
                Toast.makeText(this, "พบเลนส์เสริมที่เปิดได้เพียง ID " + cameraId, Toast.LENGTH_SHORT).show();
                return;
            }
            auxIdx = (auxIdx + 1) % auxIds.size();
            cameraId = auxIds.get(auxIdx);
            closeCamera();
            openCamera();
        });
        shutterBtn.setOnClickListener(v -> captureJpeg());

        surfaceView.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(@NonNull SurfaceHolder holder) { openCamera(); }
            @Override public void surfaceChanged(@NonNull SurfaceHolder holder, int f, int w, int h) {}
            @Override public void surfaceDestroyed(@NonNull SurfaceHolder holder) { closeCamera(); }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        camThread = new HandlerThread("AuxWideThread");
        camThread.start();
        camHandler = new Handler(camThread.getLooper());
        if (surfaceView.getHolder().getSurface().isValid()) openCamera();
    }

    @Override
    protected void onPause() {
        closeCamera();
        if (camThread != null) {
            camThread.quitSafely();
            try { camThread.join(); } catch (InterruptedException ignored) {}
            camThread = null;
            camHandler = null;
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (ioExecutor != null) ioExecutor.shutdown();
    }

    @SuppressLint("MissingPermission")
    private void openCamera() {
        if (camHandler == null || cameraDevice != null) return;
        try {
            chars = camManager.getCameraCharacteristics(cameraId);
            float[] focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            String label = (focals != null && focals.length > 0 && focals[0] < 3.8f) ? "ULTRAWIDE 0.6×"
                    : (focals != null && focals.length > 0 && focals[0] > 7.5f) ? "TELE 3×"
                    : "AUX LENS";

            StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] sizes = map != null ? map.getOutputSizes(ImageFormat.JPEG) : null;
            if (sizes == null || sizes.length == 0) {
                throw new IllegalStateException("No JPEG output sizes on ID " + cameraId);
            }
            jpegSize = sizes[0];
            for (Size s : sizes) {
                if ((long) s.getWidth() * s.getHeight() > (long) jpegSize.getWidth() * jpegSize.getHeight()) {
                    jpegSize = s;
                }
            }
            jpegReader = ImageReader.newInstance(jpegSize.getWidth(), jpegSize.getHeight(), ImageFormat.JPEG, 2);
            jpegReader.setOnImageAvailableListener(reader -> {
                Image img = reader.acquireNextImage();
                if (img != null) saveImage(img);
            }, camHandler);

            String fStr = (focals != null && focals.length > 0) ? String.format(Locale.US, "%.2fmm", focals[0]) : "?";
            runOnUiThread(() -> {
                badgeText.setText(label + " • ID " + cameraId);
                hudText.setText(jpegSize.getWidth() + "×" + jpegSize.getHeight() + " | " + fStr);
            });

            camManager.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override public void onOpened(@NonNull CameraDevice cd) {
                    cameraDevice = cd;
                    createSession();
                }
                @Override public void onDisconnected(@NonNull CameraDevice cd) { closeCamera(); }
                @Override public void onError(@NonNull CameraDevice cd, int err) {
                    closeCamera();
                    runOnUiThread(() -> {
                        hudText.setText("OEM/HAL BLOCKED ID " + cameraId + " (err " + err + ")");
                        Toast.makeText(AuxWideActivity.this, "รอมของ TCL บล็อกการเปิดเลนส์เสริม ID " + cameraId, Toast.LENGTH_LONG).show();
                    });
                }
            }, camHandler);
        } catch (Exception e) {
            runOnUiThread(() -> {
                hudText.setText("BLOCKED: " + e.getClass().getSimpleName());
                Toast.makeText(this, "เปิดเลนส์เสริม ID " + cameraId + " ไม่ได้: " + e.getMessage(), Toast.LENGTH_LONG).show();
            });
        }
    }

    private void createSession() {
        if (cameraDevice == null || jpegReader == null) return;
        try {
            Surface previewSurface = surfaceView.getHolder().getSurface();
            previewBuilder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            previewBuilder.addTarget(previewSurface);
            previewBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            previewBuilder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);

            cameraDevice.createCaptureSession(
                    Arrays.asList(previewSurface, jpegReader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(@NonNull CameraCaptureSession s) {
                            captureSession = s;
                            try {
                                captureSession.setRepeatingRequest(previewBuilder.build(), null, camHandler);
                            } catch (Exception ignored) {}
                        }
                        @Override public void onConfigureFailed(@NonNull CameraCaptureSession s) {
                            runOnUiThread(() -> Toast.makeText(AuxWideActivity.this, "สร้าง Session เลนส์เสริมไม่สำเร็จ", Toast.LENGTH_SHORT).show());
                        }
                    },
                    camHandler
            );
        } catch (Exception e) {
            runOnUiThread(() -> Toast.makeText(this, "Session error: " + e.getMessage(), Toast.LENGTH_SHORT).show());
        }
    }

    private void captureJpeg() {
        if (cameraDevice == null || captureSession == null || jpegReader == null || isCapturing) return;
        isCapturing = true;
        capStartMs = SystemClock.elapsedRealtime();

        Vibrator vib = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (vib != null && Build.VERSION.SDK_INT >= 26) {
            vib.vibrate(VibrationEffect.createOneShot(18, VibrationEffect.DEFAULT_AMPLITUDE));
        }
        flashView.setVisibility(View.VISIBLE);
        flashView.setAlpha(0.6f);
        flashView.animate().alpha(0f).setDuration(110L).withEndAction(() -> flashView.setVisibility(View.GONE)).start();

        try {
            CaptureRequest.Builder req = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            req.addTarget(jpegReader.getSurface());
            req.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_FAST);
            req.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_FAST);
            Integer orient = chars.get(CameraCharacteristics.SENSOR_ORIENTATION);
            if (orient != null) req.set(CaptureRequest.JPEG_ORIENTATION, orient);
            captureSession.capture(req.build(), null, camHandler);
        } catch (Exception e) {
            isCapturing = false;
            runOnUiThread(() -> Toast.makeText(this, "ถ่ายไม่สำเร็จ: " + e.getMessage(), Toast.LENGTH_SHORT).show());
        }
    }

    private void saveImage(Image img) {
        ByteBuffer buf = img.getPlanes()[0].getBuffer();
        byte[] bytes = new byte[buf.remaining()];
        buf.get(bytes);
        img.close();

        ioExecutor.execute(() -> {
            String name = "FCX_WIDE_ID" + cameraId + "_" +
                    new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(System.currentTimeMillis()) + ".jpg";
            try {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/FastCamX");
                Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                        if (os != null) {
                            if (watermark.isEnabled()) {
                                Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                                if (bmp != null) {
                                    Bitmap stamped = watermark.apply(bmp);
                                    stamped.compress(Bitmap.CompressFormat.JPEG, 92, os);
                                    if (stamped != bmp) bmp.recycle();
                                    stamped.recycle();
                                } else {
                                    os.write(bytes);
                                }
                            } else {
                                os.write(bytes);
                            }
                        }
                    }
                }
                long ms = SystemClock.elapsedRealtime() - capStartMs;
                runOnUiThread(() -> {
                    hudText.setText("WIDE OK • " + ms + "ms [" + jpegSize.getWidth() + "×" + jpegSize.getHeight() + "]");
                    Toast.makeText(this, "บันทึกแล้ว: DCIM/FastCamX/" + name, Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "บันทึกไม่สำเร็จ: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            } finally {
                isCapturing = false;
            }
        });
    }

    private void closeCamera() {
        try { if (captureSession != null) { captureSession.close(); captureSession = null; } } catch (Exception ignored) {}
        try { if (cameraDevice != null) { cameraDevice.close(); cameraDevice = null; } } catch (Exception ignored) {}
        try { if (jpegReader != null) { jpegReader.close(); jpegReader = null; } } catch (Exception ignored) {}
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) && event.getRepeatCount() == 0) {
            captureJpeg();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
