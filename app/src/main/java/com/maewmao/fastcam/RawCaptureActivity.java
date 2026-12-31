package com.maewmao.fastcam;

import android.annotation.SuppressLint;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.DngCreator;
import android.hardware.camera2.TotalCaptureResult;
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
import android.util.Range;
import android.util.Size;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Dedicated Camera2 LEVEL_3 RAW_SENSOR (.dng) capture activity for TCL T951K (MT6878).
 * Back ID 0: 4096x3072 (12.6 MP) RAW DNG | Front ID 1: 3264x2448 (8.0 MP) RAW DNG.
 */
public class RawCaptureActivity extends AppCompatActivity {
    private static final int[] ISO_STEPS = {0, 100, 160, 200, 400, 800, 1600, 3200, 6400, 12800, 19200};
    private static final long[] SHUTTER_NS = {
            0L, 100_000L, 250_000L, 500_000L, 1_000_000L, 2_000_000L,
            4_000_000L, 8_000_000L, 16_666_666L, 33_333_333L, 100_000_000L, 400_000_000L
    };
    private static final String[] SHUTTER_LABELS = {
            "AUTO", "1/10000", "1/4000", "1/2000", "1/1000", "1/500",
            "1/250", "1/125", "1/60", "1/30", "1/10", "0.4s"
    };

    private SurfaceView surfaceView;
    private View rawFlash, rawShutterBtn;
    private TextView rawHud, rawBadge, rawIsoLbl, rawShutterLbl;
    private SeekBar rawIsoSeek, rawShutterSeek;

    private HandlerThread camThread;
    private Handler camHandler;
    private ExecutorService ioExecutor;

    private CameraManager camManager;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private CaptureRequest.Builder previewReqBuilder;
    private CameraCharacteristics chars;
    private ImageReader rawReader;
    private Size rawSize;
    private Range<Integer> isoRange;
    private Range<Long> expRange;
    private boolean hasOis = false;

    private String cameraId = "0";
    private int isoIdx = 0;
    private int shutterIdx = 0;
    private boolean isCapturing = false;
    private volatile long captureStartMs = 0L;
    private volatile TotalCaptureResult pendingResult;
    private volatile Image pendingImage;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Lang.init(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_raw);

        surfaceView = findViewById(R.id.rawSurface);
        rawFlash = findViewById(R.id.rawFlash);
        rawShutterBtn = findViewById(R.id.rawShutterBtn);
        rawHud = findViewById(R.id.rawHud);
        rawBadge = findViewById(R.id.rawBadge);
        rawIsoLbl = findViewById(R.id.rawIsoLbl);
        rawShutterLbl = findViewById(R.id.rawShutterLbl);
        rawIsoSeek = findViewById(R.id.rawIsoSeek);
        rawShutterSeek = findViewById(R.id.rawShutterSeek);

        View rawTopBar = findViewById(R.id.rawTopBar);
        View rawBottomBar = findViewById(R.id.rawBottomBar);
        float dp = getResources().getDisplayMetrics().density;
        ViewCompat.setOnApplyWindowInsetsListener(rawTopBar, (v, windowInsets) -> {
            Insets ins = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding((int) (12 * dp) + ins.left, ins.top + (int) (10 * dp), (int) (12 * dp) + ins.right, (int) (10 * dp));
            return windowInsets;
        });
        ViewCompat.setOnApplyWindowInsetsListener(rawBottomBar, (v, windowInsets) -> {
            Insets ins = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding((int) (14 * dp) + ins.left, (int) (12 * dp), (int) (14 * dp) + ins.right, ins.bottom + (int) (14 * dp));
            return windowInsets;
        });

        camManager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        ioExecutor = Executors.newSingleThreadExecutor();

        ((TextView) findViewById(R.id.rawHint)).setText(Lang.t("บันทึกไฟล์ .dng ดิบไม่ผ่าน Denoise/Sharpen → DCIM/FastCamX", "Saves raw .dng with zero Denoise/Sharpen → DCIM/FastCamX"));
        findViewById(R.id.rawBackBtn).setOnClickListener(v -> finish());
        findViewById(R.id.rawSwitchBtn).setOnClickListener(v -> {
            cameraId = "0".equals(cameraId) ? "1" : "0";
            closeCamera();
            openCamera();
        });
        rawShutterBtn.setOnClickListener(v -> captureRaw());

        rawIsoSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean u) {
                if (!u) return;
                isoIdx = p;
                rawIsoLbl.setText(p == 0 ? "ISO AUTO" : "ISO " + ISO_STEPS[p]);
                updateRepeatingRequest();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        rawShutterSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean u) {
                if (!u) return;
                shutterIdx = p;
                rawShutterLbl.setText("S " + SHUTTER_LABELS[p]);
                updateRepeatingRequest();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });

        surfaceView.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(@NonNull SurfaceHolder holder) { openCamera(); }
            @Override public void surfaceChanged(@NonNull SurfaceHolder holder, int f, int w, int h) {}
            @Override public void surfaceDestroyed(@NonNull SurfaceHolder holder) { closeCamera(); }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        camThread = new HandlerThread("RawCamThread");
        camThread.start();
        camHandler = new Handler(camThread.getLooper());
        if (surfaceView.getHolder().getSurface().isValid()) {
            openCamera();
        }
    }

    @Override
    protected void onPause() {
        closeCamera();
        if (camThread != null) {
            camThread.quitSafely();
            try { camThread.join(400L); } catch (InterruptedException ignored) {}
            camThread = null;
            camHandler = null;
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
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
            isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
            expRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
            int[] ois = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION);
            hasOis = false;
            if (ois != null) {
                for (int m : ois) if (m == CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) hasOis = true;
            }
            StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] rawSizes = map != null ? map.getOutputSizes(ImageFormat.RAW_SENSOR) : null;
            if (rawSizes == null || rawSizes.length == 0) {
                runOnUiThread(() -> {
                    Toast.makeText(this, "ID " + cameraId + Lang.t(" ไม่รองรับ RAW_SENSOR", " does not support RAW_SENSOR"), Toast.LENGTH_LONG).show();
                    finish();
                });
                return;
            }
            rawSize = rawSizes[0];
            for (Size s : rawSizes) {
                if ((long) s.getWidth() * s.getHeight() > (long) rawSize.getWidth() * rawSize.getHeight()) {
                    rawSize = s;
                }
            }
            rawReader = ImageReader.newInstance(rawSize.getWidth(), rawSize.getHeight(), ImageFormat.RAW_SENSOR, 2);
            rawReader.setOnImageAvailableListener(reader -> {
                Image img = reader.acquireNextImage();
                synchronized (this) {
                    if (pendingImage != null) pendingImage.close();
                    pendingImage = img;
                    tryFlushDng();
                }
            }, camHandler);

            runOnUiThread(() -> {
                double mp = (rawSize.getWidth() * rawSize.getHeight()) / 1_000_000.0;
                rawBadge.setText(String.format(Locale.US, "RAW ID %s • %.1f MP", cameraId, mp));
                rawHud.setText(rawSize.getWidth() + "×" + rawSize.getHeight() + " DNG | OIS: " + (hasOis ? "ON" : "NO"));
            });

            camManager.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override public void onOpened(@NonNull CameraDevice cd) {
                    cameraDevice = cd;
                    createSession();
                }
                @Override public void onDisconnected(@NonNull CameraDevice cd) { closeCamera(); }
                @Override public void onError(@NonNull CameraDevice cd, int err) {
                    closeCamera();
                    runOnUiThread(() -> Toast.makeText(RawCaptureActivity.this, "Camera2 Error: " + err, Toast.LENGTH_SHORT).show());
                }
            }, camHandler);
        } catch (Exception e) {
            runOnUiThread(() -> Toast.makeText(this, Lang.t("เปิด RAW ไม่สำเร็จ: ", "Failed to open RAW: ") + e.getMessage(), Toast.LENGTH_LONG).show());
        }
    }

    private void createSession() {
        if (cameraDevice == null || rawReader == null) return;
        try {
            Surface previewSurface = surfaceView.getHolder().getSurface();
            previewReqBuilder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            previewReqBuilder.addTarget(previewSurface);
            applyExposureOptions(previewReqBuilder);

            cameraDevice.createCaptureSession(
                    Arrays.asList(previewSurface, rawReader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(@NonNull CameraCaptureSession session) {
                            captureSession = session;
                            updateRepeatingRequest();
                        }
                        @Override public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                            runOnUiThread(() -> Toast.makeText(RawCaptureActivity.this, Lang.t("Session RAW ล้มเหลว", "RAW session failed"), Toast.LENGTH_SHORT).show());
                        }
                    },
                    camHandler
            );
        } catch (Exception e) {
            runOnUiThread(() -> Toast.makeText(this, Lang.t("สร้าง Session ไม่ได้: ", "Cannot create session: ") + e.getMessage(), Toast.LENGTH_SHORT).show());
        }
    }

    private void applyExposureOptions(CaptureRequest.Builder b) {
        if (hasOis) {
            b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON);
        }
        b.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
        if (isoIdx > 0 || shutterIdx > 0) {
            b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF);
            int iso = isoIdx > 0 ? ISO_STEPS[isoIdx] : 200;
            if (isoRange != null) iso = Math.max(isoRange.getLower(), Math.min(isoRange.getUpper(), iso));
            long exp = shutterIdx > 0 ? SHUTTER_NS[shutterIdx] : 8_000_000L;
            if (expRange != null) exp = Math.max(expRange.getLower(), Math.min(expRange.getUpper(), exp));
            b.set(CaptureRequest.SENSOR_SENSITIVITY, iso);
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp);
        } else {
            b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
        }
    }

    private void updateRepeatingRequest() {
        if (captureSession == null || previewReqBuilder == null) return;
        try {
            applyExposureOptions(previewReqBuilder);
            captureSession.setRepeatingRequest(previewReqBuilder.build(), null, camHandler);
        } catch (Exception ignored) {
        }
    }

    private void captureRaw() {
        if (cameraDevice == null || captureSession == null || rawReader == null || isCapturing) return;
        isCapturing = true;
        captureStartMs = SystemClock.elapsedRealtime();

        Vibrator vib = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (vib != null && Build.VERSION.SDK_INT >= 26) {
            vib.vibrate(VibrationEffect.createOneShot(20, VibrationEffect.DEFAULT_AMPLITUDE));
        }
        rawFlash.setVisibility(View.VISIBLE);
        rawFlash.setAlpha(0.6f);
        rawFlash.animate().alpha(0f).setDuration(110L).withEndAction(() -> rawFlash.setVisibility(View.GONE)).start();

        synchronized (this) {
            pendingResult = null;
            if (pendingImage != null) {
                pendingImage.close();
                pendingImage = null;
            }
        }

        try {
            CaptureRequest.Builder req = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            req.addTarget(rawReader.getSurface());
            req.set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE_ON);
            req.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_OFF);
            req.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_OFF);
            applyExposureOptions(req);
            Integer sensorOrient = chars.get(CameraCharacteristics.SENSOR_ORIENTATION);
            if (sensorOrient != null) {
                req.set(CaptureRequest.JPEG_ORIENTATION, sensorOrient);
            }

            captureSession.capture(req.build(), new CameraCaptureSession.CaptureCallback() {
                @Override public void onCaptureCompleted(@NonNull CameraCaptureSession s, @NonNull CaptureRequest r, @NonNull TotalCaptureResult res) {
                    synchronized (RawCaptureActivity.this) {
                        pendingResult = res;
                        tryFlushDng();
                    }
                }
            }, camHandler);
        } catch (Exception e) {
            isCapturing = false;
            runOnUiThread(() -> Toast.makeText(this, Lang.t("ถ่าย RAW ไม่สำเร็จ: ", "RAW capture failed: ") + e.getMessage(), Toast.LENGTH_SHORT).show());
        }
    }

    private void tryFlushDng() {
        final TotalCaptureResult res = pendingResult;
        final Image img = pendingImage;
        if (res == null || img == null) return;
        pendingResult = null;
        pendingImage = null;

        final long capMs = SystemClock.elapsedRealtime() - captureStartMs;
        final CameraCharacteristics cc = chars;
        runOnUiThread(() -> rawHud.setText("Saving DNG... (" + capMs + "ms capture)"));

        ioExecutor.execute(() -> {
            long tSave = SystemClock.elapsedRealtime();
            String name = "FCX_RAW_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(System.currentTimeMillis()) + ".dng";
            try (DngCreator dng = new DngCreator(cc, res)) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "image/x-adobe-dng");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/FastCamX");
                Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                        if (os != null) dng.writeImage(os, img);
                    }
                }
                long saveMs = SystemClock.elapsedRealtime() - tSave;
                runOnUiThread(() -> {
                    rawHud.setText(String.format(Locale.US, "DNG OK • %dms + %dms [%s]", capMs, saveMs, rawSize.getWidth() + "×" + rawSize.getHeight()));
                    Toast.makeText(this, Lang.t("บันทึก RAW แล้ว: DCIM/FastCamX/", "RAW saved: DCIM/FastCamX/") + name, Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    rawHud.setText("DNG ERR: " + e.getMessage());
                    Toast.makeText(this, Lang.t("บันทึก DNG ไม่สำเร็จ: ", "Failed to save DNG: ") + e.getMessage(), Toast.LENGTH_SHORT).show();
                });
            } finally {
                img.close();
                isCapturing = false;
            }
        });
    }

    private void closeCamera() {
        try { if (captureSession != null) { captureSession.close(); captureSession = null; } } catch (Exception ignored) {}
        try { if (cameraDevice != null) { cameraDevice.close(); cameraDevice = null; } } catch (Exception ignored) {}
        try { if (rawReader != null) { rawReader.close(); rawReader = null; } } catch (Exception ignored) {}
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) && event.getRepeatCount() == 0) {
            captureRaw();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
