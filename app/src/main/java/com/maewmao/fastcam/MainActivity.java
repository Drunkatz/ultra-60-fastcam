package com.maewmao.fastcam;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CaptureRequest;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.MediaStore;
import android.util.Range;
import android.util.Size;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.camera2.interop.Camera2CameraControl;
import androidx.camera.camera2.interop.Camera2CameraInfo;
import androidx.camera.camera2.interop.Camera2Interop;
import androidx.camera.camera2.interop.CaptureRequestOptions;
import androidx.camera.camera2.interop.ExperimentalCamera2Interop;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraInfo;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ExposureState;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureCapabilities;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.MeteringPoint;
import androidx.camera.core.Preview;
import androidx.camera.core.ZoomState;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.extensions.ExtensionMode;
import androidx.camera.extensions.ExtensionsManager;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.FallbackStrategy;
import androidx.camera.video.MediaStoreOutputOptions;
import androidx.camera.video.Quality;
import androidx.camera.video.QualitySelector;
import androidx.camera.video.Recorder;
import androidx.camera.video.Recording;
import androidx.camera.video.VideoCapture;
import androidx.camera.video.VideoRecordEvent;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@OptIn(markerClass = ExperimentalCamera2Interop.class)
public class MainActivity extends AppCompatActivity {
    private static final int REQ_PERMS = 1001;
    private static final int REQ_PICK_WM_LOGO = 2002;
    private WatermarkProcessor watermark;
    // Matched to verified TCL T951K ISO range [100, 19200]
    private static final int[] ISO_STEPS = {0, 100, 160, 200, 400, 800, 1600, 3200, 6400, 12800, 19200};
    // Matched to verified TCL T951K shutter range [1/10000s, 0.40s]
    private static final long[] SHUTTER_NS = {
            0L,
            100_000L,      // 1/10000s
            250_000L,      // 1/4000s
            500_000L,      // 1/2000s
            1_000_000L,    // 1/1000s
            2_000_000L,    // 1/500s
            4_000_000L,    // 1/250s
            8_000_000L,    // 1/125s
            16_666_666L,   // 1/60s
            33_333_333L,   // 1/30s
            100_000_000L,  // 1/10s
            400_000_000L   // 0.40s
    };
    private static final String[] SHUTTER_LABELS = {
            "AUTO", "1/10000", "1/4000", "1/2000", "1/1000", "1/500",
            "1/250", "1/125", "1/60", "1/30", "1/10", "0.4s"
    };
    private static final int[] WB_MODES = {
            CaptureRequest.CONTROL_AWB_MODE_AUTO,
            CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
            CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
            CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT,
            CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT
    };
    private static final String[] WB_LABELS = {"AUTO", "DAYLIGHT", "CLOUDY", "TUNGSTEN", "FLUOR"};

    private CameraSettings settings;
    private ExecutorService ioExecutor;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private ProcessCameraProvider cameraProvider;
    private ExtensionsManager extensionsManager;
    private Camera camera;
    private ImageCapture imageCapture;
    private VideoCapture<Recorder> videoCapture;
    private Recording activeRecording;

    private int lensFacing = CameraSelector.LENS_FACING_BACK;
    private String currentMode = CameraSettings.MODE_FAST;
    private int flashMode = ImageCapture.FLASH_MODE_OFF;
    private boolean torchOn = false;

    private boolean zslSupported = false;
    private boolean ultraHdrSupported = false;
    private boolean hdrExtAvail = false;
    private boolean nightExtAvail = false;
    private boolean bokehExtAvail = false;
    private boolean autoExtAvail = false;
    private float minZoom = 1f;
    private float maxZoom = 10f;
    private float currentZoomRatio = 1.0f;
    private Runnable pendingZoomRestoreRunnable;
    private Range<Integer> isoRange;
    private Range<Long> expRange;
    private Range<Integer> evRange;
    private float evStep = 1f / 3f;
    private float maxFocusDiopters = 10f; // queried from LENS_INFO_MINIMUM_FOCUS_DISTANCE

    private int manualIsoIdx = 0;
    private int manualShutterIdx = 0;
    private int manualFocusProgress = 0; // 0 = AUTO, 1..100 = ∞ -> closest
    private int macroFocusProgress = 100; // default closest macro focus
    private boolean macroAutoFocus = false;
    private int wbIdx = 0;
    private int evIndex = 0;

    private long lastShutterMs = 0L;
    private long lastSaveMs = 0L;
    private int burstCount = 0;
    private boolean isBursting = false;
    private boolean isCountingDown = false;
    private boolean isMultiCapturing = false;
    private long recStartElapsed = 0L;
    private Uri lastSavedUri;

    // Views
    private PreviewView previewView;
    private GridOverlayView gridOverlay;
    private View shutterFlash;
    private TextView hudText, recTimerText, countdownText;
    private TextView btnFlash, btnTimer, btnRes, btnHdrFmt, btnCredit, btnProbe, btnSettings, btnSwitchCam;
    private View btnShutter;
    private ImageView thumbView;
    private LinearLayout proPanel, macroPanel;
    private TextView lblEv, lblIso, lblShutter, lblFocus, btnWb, btnProReset;
    private TextView lblMacroDist, btnMacroClose, btnMacro15, btnMacro30, btnMacroAf, btnMacroTorch;
    private SeekBar seekEv, seekIso, seekShutter, seekFocus, seekMacro;
    private TextView lblZoomDial;
    private SeekBar seekZoomDial;
    private TextView zoom1, zoom2, zoom3, zoom6;
    private TextView modeFast, modeAction, modeMacro, modeHdr, modeNight, modeRaw, modePro, modeLong, modeMultiExp, modePano, modeSweep, modeVideo;

    // New mode overlays & panels
    private ImageView ghostOverlay, panoPreviewThumb;
    private LinearLayout longPanel, multiExpPanel, panoPanel;
    private TextView lblLongStatus, btnLongAlgo, btnLongDuration, btnLongIso, btnLongNr, btnLongTimeLapse;
    private TextView lblMultiStatus, btnMultiBlend, btnMultiShots, btnMultiGrid, lblMultiGhost, btnMultiUndo, btnMultiDone;
    private SeekBar seekMultiGhost;
    private TextView lblPanoStatus, btnPanoDir, btnPanoReset, btnPanoDone;

    // Engines & state
    private final LongExposureEngine longEngine = new LongExposureEngine();
    private final MultiExposureProcessor multiExpProcessor = new MultiExposureProcessor();
    private final PanoramaStitcher panoStitcher = new PanoramaStitcher();
    private final PhotosphereEngine photosphereEngine = new PhotosphereEngine();

    private SensorManager sensorManager;
    private Sensor rotationSensor;
    private final float[] rotMatrix = new float[9];
    private volatile double[] latestBasis = null;
    private final SensorEventListener rotationListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            SensorManager.getRotationMatrixFromVector(rotMatrix, event.values);
            latestBasis = PhotosphereEngine.basisFromRotationMatrix(rotMatrix);
        }
        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
    };

    private boolean zoomLocked = false;

    // LONG⭐ state
    private boolean isLongCapturing = false;
    private int longAlgoIdx = LongExposureEngine.ALGO_STARS;
    private int longDurationIdx = 1; // default 30s (up to 60m)
    private static final int[] LONG_ISOS = {100, 200, 400, 800, 1600, 3200};
    private int longIsoIdx = 2; // default ISO 400
    private boolean longNrEnabled = true;
    private boolean longTimeLapseEnabled = false;
    private long longStartElapsed = 0L;
    private long lastLongTlMs = 0L;
    private long lastLongPreviewMs = 0L;

    // MULTIEXP state
    private int multiTargetShotsIdx = 0; // default 2 shots
    private int multiBlendIdx = MultiExposureProcessor.BLEND_SCREEN;
    private float multiGhostAlpha = 0.45f;

    // PANO / SWEEP/360° state
    private boolean panoVertical = false;
    private boolean isSweeping = false;
    private final Runnable sweepTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isSweeping || !CameraSettings.MODE_SWEEP.equals(currentMode)) return;
            double[] basis = latestBasis;
            if (basis != null && photosphereEngine.shouldCapture(basis)) {
                Bitmap frame = previewView.getBitmap();
                if (frame != null) {
                    photosphereEngine.addFrame(frame, basis);
                    panoPreviewThumb.setVisibility(View.VISIBLE);
                    panoPreviewThumb.setImageBitmap(frame);
                }
            }
            int pct = photosphereEngine.getProgressPercent();
            String dirLbl = photosphereEngine.getDetectedDirLabel();
            String poseStr = "";
            if (basis != null) {
                int yDeg = (int) Math.round(PhotosphereEngine.yawDegFromBasis(basis));
                int eDeg = (int) Math.round(PhotosphereEngine.elevDegFromBasis(basis));
                poseStr = " " + yDeg + "°/" + eDeg + "°";
            }
            lblPanoStatus.setText(dirLbl + " • " + pct + "% • " + photosphereEngine.getFrameCount() + "f" + poseStr);
            if (pct >= 100) {
                finishSweepPanorama();
                return;
            }
            mainHandler.postDelayed(this, 120L);
        }
    };
    private final Runnable longTimerRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isLongCapturing) return;
            long elapsedSec = (SystemClock.elapsedRealtime() - longStartElapsed) / 1000L;
            long targetSec = LongExposureEngine.DURATION_SECONDS[longDurationIdx];
            updateLongStatusText(elapsedSec, targetSec);
            if (elapsedSec >= targetSec) {
                stopAndSaveLongExposure();
                return;
            }
            mainHandler.postDelayed(this, 500L);
        }
    };

    private final Runnable burstRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isBursting || CameraSettings.MODE_VIDEO.equals(currentMode)) return;
            burstCount++;
            capturePhoto(true);
            mainHandler.postDelayed(this, 180L);
        }
    };

    private final Runnable recTimerRunnable = new Runnable() {
        @Override
        public void run() {
            if (activeRecording == null) return;
            long sec = (SystemClock.elapsedRealtime() - recStartElapsed) / 1000L;
            recTimerText.setText(String.format(Locale.US, "● REC %02d:%02d", sec / 60, sec % 60));
            mainHandler.postDelayed(this, 500L);
        }
    };

    private boolean isActivityResumed = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Lang.init(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_main);

        settings = new CameraSettings(this);
        watermark = new WatermarkProcessor(this);
        ioExecutor = Executors.newFixedThreadPool(2);
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            if (rotationSensor == null) {
                rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
            }
        }

        bindViews();
        applyEdgeToEdgeInsets();
        wireEvents();
        refreshTopBar();
        gridOverlay.setGridMode(settings.getGridMode());
        hudText.setVisibility(settings.isHudEnabled() ? View.VISIBLE : View.GONE);

        if (hasCameraPermission()) {
            initCameraProvider();
        } else {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO},
                    REQ_PERMS);
        }
        // Silent GitHub OTA check (only pops up if a newer release tag exists)
        OtaUpdater.check(this, getAppVersion(), true);
    }

    private String getAppVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "1.9.1";
        }
    }

    private void applyEdgeToEdgeInsets() {
        View topBar = findViewById(R.id.topBar);
        View bottomPanel = findViewById(R.id.bottomPanel);
        float dp = getResources().getDisplayMetrics().density;
        ViewCompat.setOnApplyWindowInsetsListener(topBar, (v, windowInsets) -> {
            Insets ins = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            v.setPadding(
                    (int) (10 * dp) + ins.left,
                    ins.top + (int) (8 * dp),
                    (int) (10 * dp) + ins.right,
                    (int) (10 * dp)
            );
            return windowInsets;
        });
        ViewCompat.setOnApplyWindowInsetsListener(bottomPanel, (v, windowInsets) -> {
            Insets ins = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            v.setPadding(
                    (int) (10 * dp) + ins.left,
                    (int) (8 * dp),
                    (int) (10 * dp) + ins.right,
                    ins.bottom + (int) (14 * dp)
            );
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(topBar);
        ViewCompat.requestApplyInsets(bottomPanel);
    }

    private void bindViews() {
        previewView = findViewById(R.id.previewView);
        gridOverlay = findViewById(R.id.gridOverlay);
        shutterFlash = findViewById(R.id.shutterFlash);
        hudText = findViewById(R.id.hudText);
        recTimerText = findViewById(R.id.recTimerText);
        countdownText = findViewById(R.id.countdownText);

        btnFlash = findViewById(R.id.btnFlash);
        btnTimer = findViewById(R.id.btnTimer);
        btnRes = findViewById(R.id.btnRes);
        btnHdrFmt = findViewById(R.id.btnHdrFmt);
        btnCredit = findViewById(R.id.btnCredit);
        btnProbe = findViewById(R.id.btnProbe);
        btnSettings = findViewById(R.id.btnSettings);
        btnShutter = findViewById(R.id.btnShutter);
        btnSwitchCam = findViewById(R.id.btnSwitchCam);
        thumbView = findViewById(R.id.thumbView);

        proPanel = findViewById(R.id.proPanel);
        macroPanel = findViewById(R.id.macroPanel);
        lblEv = findViewById(R.id.lblEv);
        lblIso = findViewById(R.id.lblIso);
        lblShutter = findViewById(R.id.lblShutter);
        lblFocus = findViewById(R.id.lblFocus);
        btnWb = findViewById(R.id.btnWb);
        btnProReset = findViewById(R.id.btnProReset);
        btnProReset.setText(Lang.t("รีเซ็ต Auto", "Reset Auto"));
        seekEv = findViewById(R.id.seekEv);
        seekIso = findViewById(R.id.seekIso);
        seekShutter = findViewById(R.id.seekShutter);
        seekFocus = findViewById(R.id.seekFocus);

        lblMacroDist = findViewById(R.id.lblMacroDist);
        seekMacro = findViewById(R.id.seekMacro);
        btnMacroClose = findViewById(R.id.btnMacroClose);
        btnMacro15 = findViewById(R.id.btnMacro15);
        btnMacro30 = findViewById(R.id.btnMacro30);
        btnMacroAf = findViewById(R.id.btnMacroAf);
        btnMacroTorch = findViewById(R.id.btnMacroTorch);

        lblZoomDial = findViewById(R.id.lblZoomDial);
        seekZoomDial = findViewById(R.id.seekZoomDial);
        seekZoomDial.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser || zoomLocked) return;
                float target = 1.00f + (progress / 100.0f);
                lblZoomDial.setText(String.format(Locale.US, "%.1f×", target));
                setZoomRatioInternal(target, false);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        zoom1 = findViewById(R.id.zoom1);
        zoom2 = findViewById(R.id.zoom2);
        zoom3 = findViewById(R.id.zoom3);
        zoom6 = findViewById(R.id.zoom6);

        modeFast = findViewById(R.id.modeFast);
        modeAction = findViewById(R.id.modeAction);
        modeMacro = findViewById(R.id.modeMacro);
        modeHdr = findViewById(R.id.modeHdr);
        modeNight = findViewById(R.id.modeNight);
        modeRaw = findViewById(R.id.modeRaw);
        modePro = findViewById(R.id.modePro);
        modeLong = findViewById(R.id.modeLong);
        modeMultiExp = findViewById(R.id.modeMultiExp);
        modePano = findViewById(R.id.modePano);
        modeSweep = findViewById(R.id.modeSweep);
        modeVideo = findViewById(R.id.modeVideo);

        ghostOverlay = findViewById(R.id.ghostOverlay);
        panoPreviewThumb = findViewById(R.id.panoPreviewThumb);

        longPanel = findViewById(R.id.longPanel);
        lblLongStatus = findViewById(R.id.lblLongStatus);
        btnLongAlgo = findViewById(R.id.btnLongAlgo);
        btnLongDuration = findViewById(R.id.btnLongDuration);
        btnLongIso = findViewById(R.id.btnLongIso);
        btnLongNr = findViewById(R.id.btnLongNr);
        btnLongTimeLapse = findViewById(R.id.btnLongTimeLapse);

        multiExpPanel = findViewById(R.id.multiExpPanel);
        lblMultiStatus = findViewById(R.id.lblMultiStatus);
        btnMultiBlend = findViewById(R.id.btnMultiBlend);
        btnMultiShots = findViewById(R.id.btnMultiShots);
        btnMultiGrid = findViewById(R.id.btnMultiGrid);
        lblMultiGhost = findViewById(R.id.lblMultiGhost);
        seekMultiGhost = findViewById(R.id.seekMultiGhost);
        btnMultiUndo = findViewById(R.id.btnMultiUndo);
        btnMultiDone = findViewById(R.id.btnMultiDone);

        panoPanel = findViewById(R.id.panoPanel);
        lblPanoStatus = findViewById(R.id.lblPanoStatus);
        btnPanoDir = findViewById(R.id.btnPanoDir);
        btnPanoReset = findViewById(R.id.btnPanoReset);
        btnPanoDone = findViewById(R.id.btnPanoDone);
    }

    @SuppressLint("ClickableViewAccessibility")
    private void wireEvents() {
        btnFlash.setOnClickListener(v -> cycleFlash());
        btnTimer.setOnClickListener(v -> {
            int t = settings.getTimerSeconds();
            int next = (t == 0) ? 3 : (t == 3) ? 10 : 0;
            settings.setTimerSeconds(next);
            refreshTopBar();
        });
        btnRes.setOnClickListener(v -> {
            int next = settings.getResolutionMode() == CameraSettings.RES_BINNED_12MP
                    ? CameraSettings.RES_MAX : CameraSettings.RES_BINNED_12MP;
            settings.setResolutionMode(next);
            refreshTopBar();
            bindCamera();
        });
        btnHdrFmt.setOnClickListener(v -> {
            if (!ultraHdrSupported) {
                Toast.makeText(this, Lang.t("เครื่องนี้ไม่เปิด Ultra HDR — ใช้โหมด HDR (3-frame EV Bracket) แทนได้เลยครับ", "Ultra HDR not exposed — use HDR (3-frame EV Bracket) mode instead"), Toast.LENGTH_SHORT).show();
                return;
            }
            int next = settings.getOutputFormat() == CameraSettings.FMT_JPEG
                    ? CameraSettings.FMT_ULTRA_HDR : CameraSettings.FMT_JPEG;
            settings.setOutputFormat(next);
            refreshTopBar();
            bindCamera();
        });
        btnCredit.setOnClickListener(v -> showCreditDialog());
        btnProbe.setOnClickListener(v -> showProbeDialog());
        btnSettings.setOnClickListener(v -> showSettingsDialog());

        btnSwitchCam.setOnClickListener(v -> {
            stopRecordingIfActive();
            cancelPendingZoomRestore();
            currentZoomRatio = 1.0f;
            lensFacing = (lensFacing == CameraSelector.LENS_FACING_BACK)
                    ? CameraSelector.LENS_FACING_FRONT : CameraSelector.LENS_FACING_BACK;
            bindCamera();
        });

        thumbView.setOnClickListener(v -> openGallery());

        // Mode strip
        modeFast.setOnClickListener(v -> switchMode(CameraSettings.MODE_FAST));
        modeAction.setOnClickListener(v -> switchMode(CameraSettings.MODE_ACTION));
        modeMacro.setOnClickListener(v -> switchMode(CameraSettings.MODE_MACRO));
        modeHdr.setOnClickListener(v -> switchMode(CameraSettings.MODE_HDR));
        modeNight.setOnClickListener(v -> switchMode(CameraSettings.MODE_NIGHT));
        modeRaw.setOnClickListener(v -> {
            stopRecordingIfActive();
            if (cameraProvider != null) cameraProvider.unbindAll();
            startActivity(new Intent(this, RawCaptureActivity.class));
        });
        modePro.setOnClickListener(v -> switchMode(CameraSettings.MODE_PRO));
        modeLong.setOnClickListener(v -> switchMode(CameraSettings.MODE_LONG));
        modeMultiExp.setOnClickListener(v -> switchMode(CameraSettings.MODE_MULTIEXP));
        modePano.setOnClickListener(v -> switchMode(CameraSettings.MODE_PANO));
        modeSweep.setOnClickListener(v -> switchMode(CameraSettings.MODE_SWEEP));
        modeVideo.setOnClickListener(v -> switchMode(CameraSettings.MODE_VIDEO));

        // LONG⭐ controls
        btnLongAlgo.setOnClickListener(v -> {
            if (isLongCapturing) return;
            longAlgoIdx = (longAlgoIdx + 1) % LongExposureEngine.ALGO_LABELS.length;
            refreshLongPanel();
        });
        btnLongDuration.setOnClickListener(v -> {
            if (isLongCapturing) return;
            longDurationIdx = (longDurationIdx + 1) % LongExposureEngine.DURATION_SECONDS.length;
            refreshLongPanel();
        });
        btnLongIso.setOnClickListener(v -> {
            if (isLongCapturing) return;
            longIsoIdx = (longIsoIdx + 1) % LONG_ISOS.length;
            refreshLongPanel();
            applyLongExposureCameraSettings();
        });
        btnLongNr.setOnClickListener(v -> {
            longNrEnabled = !longNrEnabled;
            refreshLongPanel();
        });
        btnLongTimeLapse.setOnClickListener(v -> {
            if (isLongCapturing) return;
            longTimeLapseEnabled = !longTimeLapseEnabled;
            refreshLongPanel();
        });

        // MULTIEXP controls
        btnMultiBlend.setOnClickListener(v -> {
            multiBlendIdx = (multiBlendIdx + 1) % MultiExposureProcessor.BLEND_LABELS.length;
            multiExpProcessor.setBlendMode(multiBlendIdx);
            refreshMultiExpPanel();
            updateMultiExpGhost();
        });
        btnMultiShots.setOnClickListener(v -> {
            multiTargetShotsIdx = (multiTargetShotsIdx + 1) % MultiExposureProcessor.SHOT_COUNTS.length;
            refreshMultiExpPanel();
        });
        btnMultiGrid.setOnClickListener(v -> {
            int next = (settings.getGridMode() + 1) % 3;
            settings.setGridMode(next);
            gridOverlay.setGridMode(next);
            refreshMultiExpPanel();
        });
        seekMultiGhost.setOnSeekBarChangeListener(new SimpleSeek(() -> {
            multiGhostAlpha = seekMultiGhost.getProgress() / 100f;
            lblMultiGhost.setText("Ghost " + seekMultiGhost.getProgress() + "%");
            if (CameraSettings.MODE_MULTIEXP.equals(currentMode)) {
                ghostOverlay.setAlpha(multiGhostAlpha);
            }
        }));
        btnMultiUndo.setOnClickListener(v -> {
            multiExpProcessor.undo();
            refreshMultiExpPanel();
            updateMultiExpGhost();
        });
        btnMultiDone.setOnClickListener(v -> saveMultiExposure());

        // PANO / SWEEP controls
        btnPanoDir.setOnClickListener(v -> {
            if (isSweeping || panoStitcher.getShotCount() > 0 || photosphereEngine.getFrameCount() > 0) {
                Toast.makeText(this, Lang.t("กด RESET ก่อนเปลี่ยนโหมดครับ", "Tap RESET before changing mode"), Toast.LENGTH_SHORT).show();
                return;
            }
            if (CameraSettings.MODE_SWEEP.equals(currentMode)) {
                int next = photosphereEngine.getSubMode() == PhotosphereEngine.SUBMODE_AUTO_SWEEP
                        ? PhotosphereEngine.SUBMODE_SPHERE_360 : PhotosphereEngine.SUBMODE_AUTO_SWEEP;
                photosphereEngine.setSubMode(next);
                gridOverlay.setPanoGuide(next == PhotosphereEngine.SUBMODE_AUTO_SWEEP, false);
            } else {
                panoVertical = !panoVertical;
                panoStitcher.setVertical(panoVertical);
                gridOverlay.setPanoGuide(true, panoVertical);
            }
            refreshPanoPanel();
        });
        btnPanoReset.setOnClickListener(v -> resetPanoOrSweep());
        btnPanoDone.setOnClickListener(v -> {
            if (CameraSettings.MODE_SWEEP.equals(currentMode)) finishSweepPanorama();
            else finishMultiShotPanorama();
        });

        // Zoom quick buttons (verified T951K 1.0x - 6.0x range)
        zoom1.setOnClickListener(v -> { if (!zoomLocked) setZoomRatio(1.0f); });
        zoom2.setOnClickListener(v -> { if (!zoomLocked) setZoomRatio(2.0f); });
        zoom3.setOnClickListener(v -> { if (!zoomLocked) setZoomRatio(3.0f); });
        zoom6.setOnClickListener(v -> { if (!zoomLocked) setZoomRatio(6.0f); });

        // Shutter tap + long-press burst
        btnShutter.setOnClickListener(v -> {
            if (CameraSettings.MODE_VIDEO.equals(currentMode)) {
                toggleRecording();
            } else if (CameraSettings.MODE_LONG.equals(currentMode)) {
                if (isLongCapturing) stopAndSaveLongExposure();
                else startLongExposure();
            } else if (CameraSettings.MODE_MULTIEXP.equals(currentMode)) {
                captureMultiExpShot();
            } else if (CameraSettings.MODE_PANO.equals(currentMode)) {
                capturePanoShot();
            } else if (CameraSettings.MODE_SWEEP.equals(currentMode)) {
                if (isSweeping) finishSweepPanorama();
                else startSweepPanorama();
            } else if (!isCountingDown) {
                int timer = settings.getTimerSeconds();
                if (timer > 0) startCountdown(timer);
                else capturePhoto(false);
            }
        });
        btnShutter.setOnLongClickListener(v -> {
            if (CameraSettings.MODE_VIDEO.equals(currentMode)
                    || CameraSettings.MODE_LONG.equals(currentMode)
                    || CameraSettings.MODE_MULTIEXP.equals(currentMode)
                    || CameraSettings.MODE_PANO.equals(currentMode)
                    || CameraSettings.MODE_SWEEP.equals(currentMode)) return false;
            isBursting = true;
            burstCount = 0;
            mainHandler.post(burstRunnable);
            return true;
        });
        btnShutter.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                if (isBursting) {
                    isBursting = false;
                    mainHandler.removeCallbacks(burstRunnable);
                    Toast.makeText(this, "Burst: " + burstCount + Lang.t(" ช็อต", " shots"), Toast.LENGTH_SHORT).show();
                }
            }
            return false;
        });

        // Pinch-to-zoom + Tap-to-focus
        ScaleGestureDetector scaleDetector = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(@NonNull ScaleGestureDetector detector) {
                        if (camera == null || zoomLocked) return false;
                        ZoomState zs = camera.getCameraInfo().getZoomState().getValue();
                        float cur = zs != null ? zs.getZoomRatio() : 1f;
                        setZoomRatio(cur * detector.getScaleFactor());
                        return true;
                    }
                });
        previewView.setOnTouchListener((v, event) -> {
            scaleDetector.onTouchEvent(event);
            if (event.getAction() == MotionEvent.ACTION_UP && !scaleDetector.isInProgress() && camera != null) {
                if (CameraSettings.MODE_LONG.equals(currentMode)) {
                    Toast.makeText(this, Lang.t("LONG⭐ ล็อกโฟกัส ∞ อยู่ครับ", "LONG⭐ focus locked at ∞"), Toast.LENGTH_SHORT).show();
                    return true;
                }
                gridOverlay.showFocusRing(event.getX(), event.getY());
                MeteringPoint mp = previewView.getMeteringPointFactory().createPoint(event.getX(), event.getY());
                FocusMeteringAction.Builder fmb = new FocusMeteringAction.Builder(mp, FocusMeteringAction.FLAG_AF | FocusMeteringAction.FLAG_AE);
                if (settings.isAfHoldEnabled()) {
                    fmb.disableAutoCancel();
                } else {
                    fmb.setAutoCancelDuration(8, TimeUnit.SECONDS);
                }
                camera.getCameraControl().startFocusAndMetering(fmb.build());
            }
            return true;
        });

        // Pro manual controls
        seekEv.setOnSeekBarChangeListener(new SimpleSeek(() -> {
            if (evRange != null) {
                evIndex = evRange.getLower() + seekEv.getProgress();
                lblEv.setText(String.format(Locale.US, "EV %+.1f", evIndex * evStep));
                if (camera != null) camera.getCameraControl().setExposureCompensationIndex(evIndex);
            }
        }));
        seekIso.setOnSeekBarChangeListener(new SimpleSeek(() -> {
            manualIsoIdx = seekIso.getProgress();
            lblIso.setText(manualIsoIdx == 0 ? "ISO AUTO" : "ISO " + ISO_STEPS[manualIsoIdx]);
            applyLiveProSettings();
        }));
        seekShutter.setOnSeekBarChangeListener(new SimpleSeek(() -> {
            manualShutterIdx = seekShutter.getProgress();
            lblShutter.setText("S " + SHUTTER_LABELS[manualShutterIdx]);
            applyLiveProSettings();
        }));
        seekFocus.setOnSeekBarChangeListener(new SimpleSeek(() -> {
            manualFocusProgress = seekFocus.getProgress();
            lblFocus.setText(formatFocusLabel(manualFocusProgress, false));
            applyLiveProSettings();
        }));
        seekMacro.setOnSeekBarChangeListener(new SimpleSeek(() -> {
            macroAutoFocus = false;
            macroFocusProgress = seekMacro.getProgress();
            updateMacroButtons(macroFocusProgress == 100 ? "CLOSE" : "");
            lblMacroDist.setText(formatFocusLabel(macroFocusProgress, true));
            applyMacroFocus();
        }));
        btnMacroClose.setOnClickListener(v -> setMacroPreset(100, false, "CLOSE"));
        btnMacro15.setOnClickListener(v -> setMacroPreset(diopterToProgress(100f / 15f), false, "15cm"));
        btnMacro30.setOnClickListener(v -> setMacroPreset(diopterToProgress(100f / 30f), false, "30cm"));
        btnMacroAf.setOnClickListener(v -> setMacroPreset(0, true, "AF"));
        btnMacroTorch.setOnClickListener(v -> {
            torchOn = !torchOn;
            if (camera != null && camera.getCameraInfo().hasFlashUnit()) {
                camera.getCameraControl().enableTorch(torchOn);
            }
            btnMacroTorch.setBackgroundResource(torchOn ? R.drawable.bg_pill_hdr : R.drawable.bg_pill);
            refreshTopBar();
        });
        btnWb.setOnClickListener(v -> {
            wbIdx = (wbIdx + 1) % WB_MODES.length;
            btnWb.setText("WB: " + WB_LABELS[wbIdx]);
            applyLiveProSettings();
        });
        btnProReset.setOnClickListener(v -> {
            manualIsoIdx = 0;
            manualShutterIdx = 0;
            manualFocusProgress = 0;
            wbIdx = 0;
            evIndex = 0;
            seekIso.setProgress(0);
            seekShutter.setProgress(0);
            seekFocus.setProgress(0);
            if (evRange != null) seekEv.setProgress(-evRange.getLower());
            lblIso.setText("ISO AUTO");
            lblShutter.setText("S AUTO");
            lblFocus.setText("MF AUTO");
            lblEv.setText("EV 0.0");
            btnWb.setText("WB: AUTO");
            if (camera != null) camera.getCameraControl().setExposureCompensationIndex(0);
            applyLiveProSettings();
        });
    }

    private boolean hasCameraPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS && hasCameraPermission()) {
            initCameraProvider();
        } else {
            Toast.makeText(this, Lang.t("กรุณาอนุญาตสิทธิ์กล้องเพื่อใช้งาน Ultra 60 Fastcam", "Please grant camera permission to use Ultra 60 Fastcam"), Toast.LENGTH_LONG).show();
        }
    }

    private void initCameraProvider() {
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                cameraProvider = future.get();
                ListenableFuture<ExtensionsManager> extFuture =
                        ExtensionsManager.getInstanceAsync(this, cameraProvider);
                extFuture.addListener(() -> {
                    try {
                        extensionsManager = extFuture.get();
                    } catch (Exception ignored) {
                    }
                    bindCamera();
                }, ContextCompat.getMainExecutor(this));
            } catch (Exception e) {
                Toast.makeText(this, Lang.t("เปิด CameraX ไม่สำเร็จ: ", "Failed to start CameraX: ") + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private CameraSelector buildCameraSelector() {
        CameraSelector base = new CameraSelector.Builder().requireLensFacing(lensFacing).build();
        if (extensionsManager == null) return base;
        int extMode = ExtensionMode.NONE;
        if (CameraSettings.MODE_HDR.equals(currentMode) && extensionsManager.isExtensionAvailable(base, ExtensionMode.HDR)) {
            extMode = ExtensionMode.HDR;
        } else if (CameraSettings.MODE_NIGHT.equals(currentMode) && extensionsManager.isExtensionAvailable(base, ExtensionMode.NIGHT)) {
            extMode = ExtensionMode.NIGHT;
        }
        if (extMode != ExtensionMode.NONE) {
            return extensionsManager.getExtensionEnabledCameraSelector(base, extMode);
        }
        return base;
    }

    private void bindCamera() {
        if (cameraProvider == null || !isActivityResumed || isFinishing() || isDestroyed()) return;
        cameraProvider.unbindAll();

        CameraSelector base = new CameraSelector.Builder().requireLensFacing(lensFacing).build();
        if (extensionsManager != null) {
            hdrExtAvail = extensionsManager.isExtensionAvailable(base, ExtensionMode.HDR);
            nightExtAvail = extensionsManager.isExtensionAvailable(base, ExtensionMode.NIGHT);
            bokehExtAvail = extensionsManager.isExtensionAvailable(base, ExtensionMode.BOKEH);
            autoExtAvail = extensionsManager.isExtensionAvailable(base, ExtensionMode.AUTO);
        }

        CameraSelector selector = buildCameraSelector();
        boolean isVideo = CameraSettings.MODE_VIDEO.equals(currentMode);

        // 4:3 Preview matching sensor readout
        Preview preview = new Preview.Builder()
                .setResolutionSelector(new ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .build())
                .build();
        preview.setSurfaceProvider(previewView.getSurfaceProvider());

        try {
            if (isVideo) {
                Quality preferred = settings.isVideo4k() ? Quality.UHD : Quality.FHD;
                QualitySelector qs = QualitySelector.from(
                        preferred,
                        FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD)
                );
                Recorder recorder = new Recorder.Builder()
                        .setQualitySelector(qs)
                        .setExecutor(ioExecutor)
                        .build();
                videoCapture = VideoCapture.withOutput(recorder);
                imageCapture = null;
                camera = cameraProvider.bindToLifecycle(this, selector, preview, videoCapture);
            } else {
                // Probe capabilities before finalizing ZSL / Ultra HDR
                Camera tempCam = cameraProvider.bindToLifecycle(this, selector, preview);
                CameraInfo info = tempCam.getCameraInfo();
                zslSupported = info.isZslSupported();
                ImageCaptureCapabilities caps = ImageCapture.getImageCaptureCapabilities(info);
                Set<Integer> fmts = caps.getSupportedOutputFormats();
                ultraHdrSupported = Build.VERSION.SDK_INT >= 34 && fmts.contains(ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR);
                cameraProvider.unbindAll();

                ResolutionSelector.Builder resBuilder = new ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY);
                if (settings.getResolutionMode() == CameraSettings.RES_BINNED_12MP) {
                    resBuilder.setResolutionStrategy(new ResolutionStrategy(
                            new Size(4096, 3072),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                    ));
                } else {
                    resBuilder.setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY);
                }

                // T951K: Back ID 0 has ZSL-Reproc: NO -> use MINIMIZE_LATENCY for speed, or MAXIMIZE_QUALITY when MAX DETAIL is ON
                // Front ID 1 has ZSL-Reproc: YES -> use ZERO_SHUTTER_LAG when enabled
                int capMode;
                if (settings.isMaxDetailMode() && !CameraSettings.MODE_ACTION.equals(currentMode)) {
                    capMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY;
                } else if (settings.isZslEnabled() && zslSupported) {
                    capMode = ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG;
                } else {
                    capMode = ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY;
                }

                ImageCapture.Builder icBuilder = new ImageCapture.Builder()
                        .setCaptureMode(capMode)
                        .setFlashMode(flashMode)
                        .setJpegQuality(settings.getJpegQuality())
                        .setResolutionSelector(resBuilder.build())
                        .setIoExecutor(ioExecutor);

                if (Build.VERSION.SDK_INT >= 34
                        && settings.getOutputFormat() == CameraSettings.FMT_ULTRA_HDR
                        && ultraHdrSupported) {
                    icBuilder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR);
                }

                // Apply Camera2Interop ISP speed + stock-matched detail-preserving keys (when not inside vendor extension)
                boolean usingExtension = (CameraSettings.MODE_HDR.equals(currentMode) && hdrExtAvail)
                        || (CameraSettings.MODE_NIGHT.equals(currentMode) && nightExtAvail);
                if (!usingExtension) {
                    Camera2Interop.Extender<ImageCapture> ext = new Camera2Interop.Extender<>(icBuilder);
                    boolean maxDet = settings.isMaxDetailMode() && !CameraSettings.MODE_ACTION.equals(currentMode);
                    int nrMode = CameraSettings.MODE_ACTION.equals(currentMode)
                            ? CaptureRequest.NOISE_REDUCTION_MODE_OFF
                            : (maxDet ? CaptureRequest.NOISE_REDUCTION_MODE_MINIMAL : settings.getNrMode());
                    int edgeMode = CameraSettings.MODE_ACTION.equals(currentMode)
                            ? CaptureRequest.EDGE_MODE_OFF
                            : (maxDet ? CaptureRequest.EDGE_MODE_HIGH_QUALITY : settings.getEdgeMode());
                    ext.setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, nrMode);
                    ext.setCaptureRequestOption(CaptureRequest.EDGE_MODE, edgeMode);
                    ext.setCaptureRequestOption(CaptureRequest.CONTROL_SCENE_MODE, CaptureRequest.CONTROL_SCENE_MODE_DISABLED);

                    // Keep aberration/hot-pixel corrections without forcing destructive spatial NR or flat tonemap
                    if (!CameraSettings.MODE_ACTION.equals(currentMode)) {
                        ext.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY);
                        ext.setCaptureRequestOption(CaptureRequest.HOT_PIXEL_MODE, CaptureRequest.HOT_PIXEL_MODE_HIGH_QUALITY);
                        if (maxDet) {
                            ext.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_HIGH_QUALITY);
                            ext.setCaptureRequestOption(CaptureRequest.SHADING_MODE, CaptureRequest.SHADING_MODE_HIGH_QUALITY);
                        }
                    }

                    if (settings.isOisEnabled()) {
                        ext.setCaptureRequestOption(
                                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON
                        );
                    }
                }

                imageCapture = icBuilder.build();
                videoCapture = null;
                camera = cameraProvider.bindToLifecycle(this, selector, preview, imageCapture);
            }

            inspectBoundCamera();
            refreshTopBar();
            updateHud("READY");
        } catch (Exception e) {
            Toast.makeText(this, Lang.t("สลับโหมดไม่สำเร็จ: ", "Failed to switch mode: ") + e.getMessage(), Toast.LENGTH_SHORT).show();
            if (!CameraSettings.MODE_FAST.equals(currentMode)) {
                currentMode = CameraSettings.MODE_FAST;
                updateModeButtons();
                bindCamera();
            }
        }
    }

    private void inspectBoundCamera() {
        if (camera == null) return;
        CameraInfo info = camera.getCameraInfo();
        ZoomState zs = info.getZoomState().getValue();
        if (zs != null) {
            minZoom = zs.getMinZoomRatio();
            maxZoom = zs.getMaxZoomRatio();
        }
        zoom3.setVisibility(maxZoom >= 2.8f ? View.VISIBLE : View.GONE);
        zoom6.setVisibility(maxZoom >= 5.5f ? View.VISIBLE : View.GONE);

        ExposureState es = info.getExposureState();
        if (es.isExposureCompensationSupported()) {
            evRange = es.getExposureCompensationRange();
            evStep = es.getExposureCompensationStep().floatValue();
            seekEv.setMax(evRange.getUpper() - evRange.getLower());
            seekEv.setProgress(Math.max(0, Math.min(seekEv.getMax(), evIndex - evRange.getLower())));
        }

        try {
            Camera2CameraInfo c2 = Camera2CameraInfo.from(info);
            isoRange = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
            expRange = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
            Float minFocusD = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
            maxFocusDiopters = (minFocusD != null && minFocusD > 0f) ? minFocusD : 0f;
        } catch (Exception ignored) {
        }

        if (torchOn && camera.getCameraInfo().hasFlashUnit()) {
            camera.getCameraControl().enableTorch(true);
        }
        if (CameraSettings.MODE_PRO.equals(currentMode)) {
            applyLiveProSettings();
        } else if (CameraSettings.MODE_ACTION.equals(currentMode)) {
            applyActionShutterLock();
        } else if (CameraSettings.MODE_MACRO.equals(currentMode)) {
            if (maxFocusDiopters <= 0f) {
                lblMacroDist.setText("MACRO FIXED");
            } else {
                lblMacroDist.setText(macroAutoFocus ? "MACRO AF" : formatFocusLabel(macroFocusProgress, true));
            }
            applyMacroFocus();
        } else if (CameraSettings.MODE_LONG.equals(currentMode)) {
            applyLongExposureCameraSettings();
        } else {
            resetAutoExposureControl();
        }

        // CameraX resets hardware zoom to 1.0x whenever a camera session is re-bound.
        // Restore the user's current zoom ratio immediately and re-apply once after HAL init.
        currentZoomRatio = Math.max(minZoom, Math.min(maxZoom, currentZoomRatio));
        setZoomRatioInternal(currentZoomRatio, true);
        cancelPendingZoomRestore();
        pendingZoomRestoreRunnable = () -> {
            if (camera != null) {
                setZoomRatioInternal(currentZoomRatio, true);
            }
        };
        mainHandler.postDelayed(pendingZoomRestoreRunnable, 120L);
    }

    private int diopterToProgress(float targetDiopters) {
        if (maxFocusDiopters <= 0f) return 0;
        float ratio = Math.max(0.01f, Math.min(1f, targetDiopters / maxFocusDiopters));
        return Math.max(1, Math.min(100, Math.round(ratio * 100f)));
    }

    private float progressToDiopters(int progress) {
        if (maxFocusDiopters <= 0f || progress <= 0) return 0f;
        return maxFocusDiopters * (progress / 100f);
    }

    private String formatFocusLabel(int progress, boolean isMacro) {
        String prefix = isMacro ? "MACRO " : "MF ";
        if (maxFocusDiopters <= 0f) return prefix + "FIXED";
        if (progress <= 0) return prefix + "AUTO";
        float d = progressToDiopters(progress);
        if (d < 0.05f) return prefix + "∞";
        float cm = 100f / d;
        if (cm < 100f) return String.format(Locale.US, "%s~%.0fcm", prefix, cm);
        return String.format(Locale.US, "%s~%.1fm", prefix, cm / 100f);
    }

    private void setMacroPreset(int progress, boolean autoFocus, String activeKey) {
        macroAutoFocus = autoFocus;
        macroFocusProgress = progress;
        seekMacro.setProgress(autoFocus ? 0 : progress);
        lblMacroDist.setText(autoFocus ? "MACRO AF" : formatFocusLabel(progress, true));
        updateMacroButtons(activeKey);
        applyMacroFocus();
    }

    private void updateMacroButtons(String activeKey) {
        TextView[] btns = {btnMacroClose, btnMacro15, btnMacro30, btnMacroAf};
        String[] keys = {"CLOSE", "15cm", "30cm", "AF"};
        for (int i = 0; i < btns.length; i++) {
            boolean active = keys[i].equals(activeKey);
            btns[i].setBackgroundResource(active ? R.drawable.bg_pill_hdr : R.drawable.bg_pill);
            btns[i].setTextColor(active ? 0xFF000000 : (i == 3 ? 0xFF22C55E : 0xFFFFFFFF));
        }
    }

    private void applyMacroFocus() {
        if (camera == null) return;
        try {
            CaptureRequestOptions.Builder b = new CaptureRequestOptions.Builder();
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
            if (!macroAutoFocus && maxFocusDiopters > 0f) {
                b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
                b.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, progressToDiopters(macroFocusProgress));
            } else {
                b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            }
            Camera2CameraControl.from(camera.getCameraControl()).setCaptureRequestOptions(b.build());
        } catch (Exception ignored) {
        }
    }

    private void applyActionShutterLock() {
        if (camera == null) return;
        try {
            CaptureRequestOptions.Builder b = new CaptureRequestOptions.Builder();
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF);
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            long exp = 2_000_000L; // 1/500s freeze motion
            if (expRange != null) exp = Math.max(expRange.getLower(), Math.min(expRange.getUpper(), exp));
            int iso = 800;
            if (isoRange != null) iso = Math.max(isoRange.getLower(), Math.min(isoRange.getUpper(), iso));
            b.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, exp);
            b.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso);
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
            Camera2CameraControl.from(camera.getCameraControl()).setCaptureRequestOptions(b.build());
        } catch (Exception ignored) {
        }
    }

    private void resetAutoExposureControl() {
        if (camera == null) return;
        try {
            CaptureRequestOptions.Builder b = new CaptureRequestOptions.Builder();
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
            Camera2CameraControl.from(camera.getCameraControl()).setCaptureRequestOptions(b.build());
        } catch (Exception ignored) {
        }
    }

    private void applyLiveProSettings() {
        if (camera == null) return;
        try {
            CaptureRequestOptions.Builder b = new CaptureRequestOptions.Builder();
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, WB_MODES[wbIdx]);
            boolean manualExposure = (manualIsoIdx > 0 || manualShutterIdx > 0);
            if (manualExposure) {
                b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF);
                int iso = manualIsoIdx > 0 ? ISO_STEPS[manualIsoIdx] : 200;
                if (isoRange != null) iso = Math.max(isoRange.getLower(), Math.min(isoRange.getUpper(), iso));
                long exp = manualShutterIdx > 0 ? SHUTTER_NS[manualShutterIdx] : 8_000_000L;
                if (expRange != null) exp = Math.max(expRange.getLower(), Math.min(expRange.getUpper(), exp));
                b.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso);
                b.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, exp);
            } else {
                b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            }
            if (manualFocusProgress > 0 && maxFocusDiopters > 0f) {
                b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
                b.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, progressToDiopters(manualFocusProgress));
            } else {
                b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            }
            Camera2CameraControl.from(camera.getCameraControl()).setCaptureRequestOptions(b.build());
        } catch (Exception ignored) {
        }
    }

    private void switchMode(String newMode) {
        if (currentMode.equals(newMode)) return;
        stopRecordingIfActive();
        if (isLongCapturing) stopAndSaveLongExposure();
        if (isSweeping) finishSweepPanorama();
        setZoomLocked(false);
        ghostOverlay.setVisibility(View.GONE);
        ghostOverlay.setImageDrawable(null);
        panoPreviewThumb.setVisibility(View.GONE);
        panoPreviewThumb.setImageDrawable(null);

        currentMode = newMode;
        updateModeButtons();
        proPanel.setVisibility(CameraSettings.MODE_PRO.equals(newMode) ? View.VISIBLE : View.GONE);
        macroPanel.setVisibility(CameraSettings.MODE_MACRO.equals(newMode) ? View.VISIBLE : View.GONE);
        longPanel.setVisibility(CameraSettings.MODE_LONG.equals(newMode) ? View.VISIBLE : View.GONE);
        multiExpPanel.setVisibility(CameraSettings.MODE_MULTIEXP.equals(newMode) ? View.VISIBLE : View.GONE);
        boolean isPanoOrSweep = CameraSettings.MODE_PANO.equals(newMode) || CameraSettings.MODE_SWEEP.equals(newMode);
        panoPanel.setVisibility(isPanoOrSweep ? View.VISIBLE : View.GONE);
        gridOverlay.setPanoGuide(isPanoOrSweep, panoVertical);

        btnShutter.setBackgroundResource(
                CameraSettings.MODE_VIDEO.equals(newMode) ? R.drawable.bg_shutter_video : R.drawable.bg_shutter_photo
        );
        if (CameraSettings.MODE_HDR.equals(newMode) && !hdrExtAvail) {
            Toast.makeText(this, Lang.t("In-App HDR Fusion: ถ่าย 3 เฟรม ±", "In-App HDR Fusion: 3 frames ±") + settings.getHdrEvStep() + Lang.t(" EV แล้วรวมภาพอัตโนมัติ", " EV merged automatically"), Toast.LENGTH_SHORT).show();
        } else if (CameraSettings.MODE_NIGHT.equals(newMode) && !nightExtAvail) {
            Toast.makeText(this, Lang.t("In-App Night Stack: รวม ", "In-App Night Stack: ") + settings.getNightFrames() + Lang.t(" เฟรม + OIS ลด noise", " frames + OIS noise reduction"), Toast.LENGTH_SHORT).show();
        } else if (CameraSettings.MODE_ACTION.equals(newMode)) {
            Toast.makeText(this, Lang.t("ACTION: ล็อกชัตเตอร์ไว 1/500s + ปิด NR/Edge", "ACTION: Fast 1/500s shutter + NR/Edge OFF"), Toast.LENGTH_SHORT).show();
        } else if (CameraSettings.MODE_MACRO.equals(newMode)) {
            Toast.makeText(this, Lang.t("SUPER MACRO: เลื่อนสไลเดอร์ปรับระยะโฟกัสใกล้สุดได้เลย", "SUPER MACRO: Drag slider to tune closest focus distance"), Toast.LENGTH_SHORT).show();
        } else if (CameraSettings.MODE_LONG.equals(newMode)) {
            refreshLongPanel();
            Toast.makeText(this, Lang.t("LONG⭐: ล็อกโฟกัส ∞ อัตโนมัติ (สูงสุด 60 นาที + Time-Lapse MP4)", "LONG⭐: Auto ∞ focus lock (up to 60 min + Time-Lapse MP4)"), Toast.LENGTH_SHORT).show();
        } else if (CameraSettings.MODE_MULTIEXP.equals(newMode)) {
            multiExpProcessor.clear();
            multiExpProcessor.setBlendMode(multiBlendIdx);
            if (settings.getGridMode() == CameraSettings.GRID_OFF) {
                settings.setGridMode(CameraSettings.GRID_9X9);
                gridOverlay.setGridMode(CameraSettings.GRID_9X9);
            }
            refreshMultiExpPanel();
            Toast.makeText(this, Lang.t("MULTIEXP: กดถ่ายซ้อนตามจำนวนช็อต (สลับเส้นกะ 9×9 ได้)", "MULTIEXP: Shoot multiple frames (supports 9×9 grid)"), Toast.LENGTH_SHORT).show();
        } else if (isPanoOrSweep) {
            panoStitcher.reset();
            panoStitcher.setVertical(panoVertical);
            refreshPanoPanel();
            Toast.makeText(this, Lang.t("ซูมได้ก่อนเริ่ม — ระบบจะล็อกซูมอัตโนมัติระหว่างถ่าย", "Adjust zoom before start — auto-locked during capture"), Toast.LENGTH_SHORT).show();
        }
        cancelPendingZoomRestore();
        bindCamera();
    }

    private void updateModeButtons() {
        TextView[] all = {modeFast, modeAction, modeMacro, modeHdr, modeNight, modePro, modeLong, modeMultiExp, modePano, modeSweep, modeVideo};
        String[] keys = {CameraSettings.MODE_FAST, CameraSettings.MODE_ACTION, CameraSettings.MODE_MACRO,
                CameraSettings.MODE_HDR, CameraSettings.MODE_NIGHT, CameraSettings.MODE_PRO,
                CameraSettings.MODE_LONG, CameraSettings.MODE_MULTIEXP, CameraSettings.MODE_PANO,
                CameraSettings.MODE_SWEEP, CameraSettings.MODE_VIDEO};
        for (int i = 0; i < all.length; i++) {
            boolean active = currentMode.equals(keys[i]);
            if (active && (CameraSettings.MODE_HDR.equals(keys[i]) || CameraSettings.MODE_MACRO.equals(keys[i]) || CameraSettings.MODE_LONG.equals(keys[i]))) {
                all[i].setBackgroundResource(R.drawable.bg_pill_hdr);
                all[i].setTextColor(0xFF000000);
            } else if (active) {
                all[i].setBackgroundResource(R.drawable.bg_pill_active);
                all[i].setTextColor(0xFFFFFFFF);
            } else {
                all[i].setBackgroundResource(R.drawable.bg_pill);
                int txtCol = (CameraSettings.MODE_HDR.equals(keys[i]) || CameraSettings.MODE_MACRO.equals(keys[i]) || CameraSettings.MODE_LONG.equals(keys[i])) ? 0xFFFBBF24
                        : (CameraSettings.MODE_ACTION.equals(keys[i]) || CameraSettings.MODE_PANO.equals(keys[i]) || CameraSettings.MODE_SWEEP.equals(keys[i])) ? 0xFF22C55E
                        : CameraSettings.MODE_MULTIEXP.equals(keys[i]) ? 0xFF4F8CFF : 0xFFFFFFFF;
                all[i].setTextColor(txtCol);
            }
        }
    }

    private void cancelPendingZoomRestore() {
        if (pendingZoomRestoreRunnable != null) {
            mainHandler.removeCallbacks(pendingZoomRestoreRunnable);
            pendingZoomRestoreRunnable = null;
        }
    }

    private void setZoomRatio(float target) {
        setZoomRatioInternal(target, true);
    }

    private void setZoomRatioInternal(float target, boolean updateDial) {
        if (camera == null) return;
        float clamped = Math.max(minZoom, Math.min(maxZoom, target));
        currentZoomRatio = clamped;
        camera.getCameraControl().setZoomRatio(clamped);
        if (updateDial && seekZoomDial != null && lblZoomDial != null) {
            int prog = Math.max(0, Math.min(seekZoomDial.getMax(), Math.round((clamped - 1.00f) * 100f)));
            seekZoomDial.setProgress(prog);
            lblZoomDial.setText(String.format(Locale.US, "%.1f×", clamped));
        }
        TextView[] pills = {zoom1, zoom2, zoom3, zoom6};
        float[] vals = {1.0f, 2.0f, 3.0f, 6.0f};
        for (int i = 0; i < pills.length; i++) {
            boolean match = Math.abs(clamped - vals[i]) < 0.35f;
            pills[i].setBackgroundResource(match ? R.drawable.bg_pill_active : 0);
            pills[i].setTextColor(match ? 0xFFFFFFFF : 0xB3C0C8D4);
        }
    }

    private void cycleFlash() {
        if (torchOn) {
            torchOn = false;
            flashMode = ImageCapture.FLASH_MODE_OFF;
            if (camera != null) camera.getCameraControl().enableTorch(false);
        } else if (flashMode == ImageCapture.FLASH_MODE_OFF) {
            flashMode = ImageCapture.FLASH_MODE_AUTO;
        } else if (flashMode == ImageCapture.FLASH_MODE_AUTO) {
            flashMode = ImageCapture.FLASH_MODE_ON;
        } else {
            torchOn = true;
            if (camera != null && camera.getCameraInfo().hasFlashUnit()) {
                camera.getCameraControl().enableTorch(true);
            }
        }
        if (imageCapture != null) imageCapture.setFlashMode(flashMode);
        refreshTopBar();
    }

    private void refreshTopBar() {
        if (torchOn) btnFlash.setText("🔦 TORCH");
        else if (flashMode == ImageCapture.FLASH_MODE_AUTO) btnFlash.setText("⚡ AUTO");
        else if (flashMode == ImageCapture.FLASH_MODE_ON) btnFlash.setText("⚡ ON");
        else btnFlash.setText("⚡ OFF");

        btnTimer.setText("⏱ " + settings.getTimerSeconds() + "s");
        boolean isBack = (lensFacing == CameraSelector.LENS_FACING_BACK);
        if (settings.getResolutionMode() == CameraSettings.RES_BINNED_12MP) {
            btnRes.setText(isBack ? "9.4M" : "6.0M");
            btnRes.setTextColor(0xFF4F8CFF);
        } else {
            btnRes.setText(isBack ? "12.6M" : "8.0M");
            btnRes.setTextColor(0xFFFBBF24);
        }
        if (settings.getOutputFormat() == CameraSettings.FMT_ULTRA_HDR && ultraHdrSupported) {
            btnHdrFmt.setText("U-HDR");
            btnHdrFmt.setTextColor(0xFFFBBF24);
        } else {
            btnHdrFmt.setText("JPEG " + settings.getJpegQuality());
            btnHdrFmt.setTextColor(0xFFFFFFFF);
        }
    }

    private void startCountdown(int seconds) {
        isCountingDown = true;
        countdownText.setVisibility(View.VISIBLE);
        final int[] left = {seconds};
        Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (left[0] <= 0) {
                    countdownText.setVisibility(View.GONE);
                    isCountingDown = false;
                    capturePhoto(false);
                    return;
                }
                countdownText.setText(String.valueOf(left[0]));
                left[0]--;
                mainHandler.postDelayed(this, 1000L);
            }
        };
        tick.run();
    }

    private void triggerShutterFeedback() {
        if (settings.isHapticEnabled()) {
            btnShutter.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            Vibrator vib = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vib != null && Build.VERSION.SDK_INT >= 26) {
                vib.vibrate(VibrationEffect.createOneShot(18, VibrationEffect.DEFAULT_AMPLITUDE));
            }
        }
        shutterFlash.setVisibility(View.VISIBLE);
        shutterFlash.setAlpha(0.65f);
        shutterFlash.animate().alpha(0f).setDuration(110L).withEndAction(() -> shutterFlash.setVisibility(View.GONE)).start();
    }

    private void capturePhoto(boolean isBurst) {
        if (imageCapture == null) return;
        if (!isBurst && !isMultiCapturing) {
            if (CameraSettings.MODE_HDR.equals(currentMode) && !hdrExtAvail) {
                captureHdrBracket();
                return;
            }
            if (CameraSettings.MODE_NIGHT.equals(currentMode) && !nightExtAvail) {
                captureNightStack();
                return;
            }
        }
        triggerShutterFeedback();

        final long tStart = SystemClock.elapsedRealtime();
        final String name = "FCX_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(System.currentTimeMillis()) + ".jpg";

        // Fast zero-overhead direct file path when watermark is OFF
        if (!watermark.isEnabled()) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/FastCamX");

            ImageCapture.OutputFileOptions opts = new ImageCapture.OutputFileOptions.Builder(
                    getContentResolver(),
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    cv
            ).build();

            imageCapture.takePicture(opts, ioExecutor, new ImageCapture.OnImageSavedCallback() {
                @Override
                public void onCaptureStarted() {
                    lastShutterMs = SystemClock.elapsedRealtime() - tStart;
                }

                @Override
                public void onImageSaved(@NonNull ImageCapture.OutputFileResults results) {
                    long totalMs = SystemClock.elapsedRealtime() - tStart;
                    lastSaveMs = Math.max(0, totalMs - lastShutterMs);
                    Uri uri = results.getSavedUri();
                    runOnUiThread(() -> {
                        if (uri != null) {
                            lastSavedUri = uri;
                            thumbView.setImageURI(null);
                            thumbView.setImageURI(uri);
                        }
                        updateHud(isBurst ? ("BURST #" + burstCount) : "SAVED");
                    });
                }

                @Override
                public void onError(@NonNull ImageCaptureException exc) {
                    runOnUiThread(() ->
                            Toast.makeText(MainActivity.this, Lang.t("ถ่ายไม่สำเร็จ: ", "Capture failed: ") + exc.getMessage(), Toast.LENGTH_SHORT).show()
                    );
                }
            });
            return;
        }

        // Watermark + Timestamp enabled path (runs async on ioExecutor)
        imageCapture.takePicture(ioExecutor, new ImageCapture.OnImageCapturedCallback() {
            @Override
            public void onCaptureStarted() {
                lastShutterMs = SystemClock.elapsedRealtime() - tStart;
            }

            @Override
            public void onCaptureSuccess(@NonNull ImageProxy image) {
                Bitmap bmp = imageProxyToBitmap(image);
                image.close();
                if (bmp == null) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, Lang.t("ประมวลผลภาพไม่สำเร็จ", "Failed to process image"), Toast.LENGTH_SHORT).show());
                    return;
                }
                Bitmap stamped = watermark.apply(bmp);
                if (stamped != bmp && !bmp.isRecycled()) bmp.recycle();
                Uri uri = saveBitmapToGallery(stamped, name);
                stamped.recycle();
                long totalMs = SystemClock.elapsedRealtime() - tStart;
                lastSaveMs = Math.max(0, totalMs - lastShutterMs);
                runOnUiThread(() -> {
                    if (uri != null) {
                        lastSavedUri = uri;
                        thumbView.setImageURI(null);
                        thumbView.setImageURI(uri);
                    }
                    updateHud(isBurst ? ("BURST+WM #" + burstCount) : "WM SAVED");
                });
            }

            @Override
            public void onError(@NonNull ImageCaptureException exc) {
                runOnUiThread(() ->
                        Toast.makeText(MainActivity.this, Lang.t("ถ่ายไม่สำเร็จ: ", "Capture failed: ") + exc.getMessage(), Toast.LENGTH_SHORT).show()
                );
            }
        });
    }

    private void captureHdrBracket() {
        if (camera == null || imageCapture == null || isMultiCapturing) return;
        isMultiCapturing = true;
        triggerShutterFeedback();
        final long tStart = SystemClock.elapsedRealtime();
        final int step = Math.max(2, Math.min(12, settings.getHdrEvStep()));
        final int lo = evRange != null ? Math.max(evRange.getLower(), -step) : -step;
        final int hi = evRange != null ? Math.min(evRange.getUpper(), step) : step;
        final int[] evSeq = {lo, 0, hi};
        final List<Bitmap> frames = new ArrayList<>();

        updateHud("HDR 0/3");
        captureBracketStep(evSeq, 0, frames, tStart, () -> {
            if (camera != null) camera.getCameraControl().setExposureCompensationIndex(evIndex);
            lastShutterMs = SystemClock.elapsedRealtime() - tStart;
            runOnUiThread(() -> updateHud("FUSING HDR..."));
            ioExecutor.execute(() -> {
                long tFuse = SystemClock.elapsedRealtime();
                Bitmap fused = HdrProcessor.fuseHdr(frames, settings.getHdrStrength());
                for (Bitmap b : frames) {
                    if (b != fused && !b.isRecycled()) b.recycle();
                }
                if (fused != null) {
                    if (watermark.isEnabled()) {
                        Bitmap stamped = watermark.apply(fused);
                        if (stamped != fused && !fused.isRecycled()) fused.recycle();
                        fused = stamped;
                    }
                    String name = "FCX_HDR_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(System.currentTimeMillis()) + ".jpg";
                    Uri uri = saveBitmapToGallery(fused, name);
                    fused.recycle();
                    lastSaveMs = SystemClock.elapsedRealtime() - tFuse;
                    runOnUiThread(() -> {
                        if (uri != null) {
                            lastSavedUri = uri;
                            thumbView.setImageURI(null);
                            thumbView.setImageURI(uri);
                        }
                        isMultiCapturing = false;
                        updateHud("HDR OK");
                    });
                } else {
                    runOnUiThread(() -> {
                        isMultiCapturing = false;
                        updateHud("HDR FAIL");
                    });
                }
            });
        });
    }

    private void captureBracketStep(int[] evSeq, int idx, List<Bitmap> frames, long tStart, Runnable onAllDone) {
        if (idx >= evSeq.length || camera == null || imageCapture == null) {
            onAllDone.run();
            return;
        }
        camera.getCameraControl().setExposureCompensationIndex(evSeq[idx]);
        // Brief settle for MT6878 AE pipeline before firing frame
        mainHandler.postDelayed(() -> {
            if (imageCapture == null) {
                isMultiCapturing = false;
                return;
            }
            imageCapture.takePicture(ioExecutor, new ImageCapture.OnImageCapturedCallback() {
                @Override
                public void onCaptureSuccess(@NonNull ImageProxy image) {
                    Bitmap bmp = imageProxyToBitmap(image);
                    image.close();
                    if (bmp != null) frames.add(bmp);
                    runOnUiThread(() -> {
                        updateHud("HDR " + (idx + 1) + "/" + evSeq.length);
                        captureBracketStep(evSeq, idx + 1, frames, tStart, onAllDone);
                    });
                }

                @Override
                public void onError(@NonNull ImageCaptureException exc) {
                    runOnUiThread(() -> {
                        if (camera != null) camera.getCameraControl().setExposureCompensationIndex(evIndex);
                        isMultiCapturing = false;
                        updateHud("HDR ERR");
                        Toast.makeText(MainActivity.this, Lang.t("HDR ไม่สำเร็จ: ", "HDR failed: ") + exc.getMessage(), Toast.LENGTH_SHORT).show();
                    });
                }
            });
        }, 120L);
    }

    private void captureNightStack() {
        if (camera == null || imageCapture == null || isMultiCapturing) return;
        isMultiCapturing = true;
        triggerShutterFeedback();
        final long tStart = SystemClock.elapsedRealtime();
        final int total = Math.max(2, Math.min(4, settings.getNightFrames()));
        final List<Bitmap> frames = new ArrayList<>();

        updateHud("NIGHT 0/" + total);
        captureNightStep(0, total, frames, () -> {
            lastShutterMs = SystemClock.elapsedRealtime() - tStart;
            runOnUiThread(() -> updateHud("STACKING..."));
            ioExecutor.execute(() -> {
                long tStack = SystemClock.elapsedRealtime();
                Bitmap stacked = HdrProcessor.stackNight(frames, settings.isNightLiftEnabled());
                for (Bitmap b : frames) {
                    if (b != stacked && !b.isRecycled()) b.recycle();
                }
                if (stacked != null) {
                    if (watermark.isEnabled()) {
                        Bitmap stamped = watermark.apply(stacked);
                        if (stamped != stacked && !stacked.isRecycled()) stacked.recycle();
                        stacked = stamped;
                    }
                    String name = "FCX_NIGHT_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(System.currentTimeMillis()) + ".jpg";
                    Uri uri = saveBitmapToGallery(stacked, name);
                    stacked.recycle();
                    lastSaveMs = SystemClock.elapsedRealtime() - tStack;
                    runOnUiThread(() -> {
                        if (uri != null) {
                            lastSavedUri = uri;
                            thumbView.setImageURI(null);
                            thumbView.setImageURI(uri);
                        }
                        isMultiCapturing = false;
                        updateHud("NIGHT OK");
                    });
                } else {
                    runOnUiThread(() -> {
                        isMultiCapturing = false;
                        updateHud("NIGHT FAIL");
                    });
                }
            });
        });
    }

    private void captureNightStep(int idx, int total, List<Bitmap> frames, Runnable onAllDone) {
        if (idx >= total || imageCapture == null) {
            onAllDone.run();
            return;
        }
        imageCapture.takePicture(ioExecutor, new ImageCapture.OnImageCapturedCallback() {
            @Override
            public void onCaptureSuccess(@NonNull ImageProxy image) {
                Bitmap bmp = imageProxyToBitmap(image);
                image.close();
                if (bmp != null) frames.add(bmp);
                runOnUiThread(() -> {
                    updateHud("NIGHT " + (idx + 1) + "/" + total);
                    captureNightStep(idx + 1, total, frames, onAllDone);
                });
            }

            @Override
            public void onError(@NonNull ImageCaptureException exc) {
                runOnUiThread(() -> {
                    isMultiCapturing = false;
                    updateHud("NIGHT ERR");
                    Toast.makeText(MainActivity.this, Lang.t("Night ไม่สำเร็จ: ", "Night stack failed: ") + exc.getMessage(), Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private Bitmap imageProxyToBitmap(ImageProxy image) {
        try {
            ByteBuffer buffer = image.getPlanes()[0].getBuffer();
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            Bitmap raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            if (raw == null) return null;
            int rot = image.getImageInfo().getRotationDegrees();
            if (rot == 0) return raw;
            Matrix m = new Matrix();
            m.postRotate(rot);
            Bitmap rotated = Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), raw.getHeight(), m, true);
            if (rotated != raw) raw.recycle();
            return rotated;
        } catch (Exception e) {
            return null;
        }
    }

    private Uri saveBitmapToGallery(Bitmap bmp, String filename) {
        boolean lossless = settings.isLosslessPngSave();
        String finalName = filename;
        String mime = "image/jpeg";
        if (lossless) {
            finalName = filename.endsWith(".jpg")
                    ? filename.substring(0, filename.length() - 4) + ".png"
                    : (filename.endsWith(".png") ? filename : filename + ".png");
            mime = "image/png";
        }
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, finalName);
        cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/FastCamX");
        Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
        if (uri == null) return null;
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
            if (os != null) {
                if (lossless) {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                } else {
                    bmp.compress(Bitmap.CompressFormat.JPEG, settings.getJpegQuality(), os);
                }
            }
            return uri;
        } catch (Exception e) {
            return null;
        }
    }

    private void toggleRecording() {
        if (activeRecording != null) {
            stopRecordingIfActive();
            return;
        }
        if (videoCapture == null) return;
        String name = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis());
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, "FCX_VID_" + name);
        cv.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
        cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/FastCamX");

        MediaStoreOutputOptions out = new MediaStoreOutputOptions.Builder(
                getContentResolver(), MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(cv).build();

        var pending = videoCapture.getOutput().prepareRecording(this, out);
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            pending = pending.withAudioEnabled();
        }
        activeRecording = pending.start(ContextCompat.getMainExecutor(this), event -> {
            if (event instanceof VideoRecordEvent.Start) {
                recStartElapsed = SystemClock.elapsedRealtime();
                recTimerText.setVisibility(View.VISIBLE);
                btnShutter.setBackgroundResource(R.drawable.bg_shutter_recording);
                mainHandler.post(recTimerRunnable);
            } else if (event instanceof VideoRecordEvent.Finalize) {
                VideoRecordEvent.Finalize fin = (VideoRecordEvent.Finalize) event;
                recTimerText.setVisibility(View.GONE);
                btnShutter.setBackgroundResource(R.drawable.bg_shutter_video);
                mainHandler.removeCallbacks(recTimerRunnable);
                activeRecording = null;
                if (!fin.hasError()) {
                    Toast.makeText(this, Lang.t("บันทึกวิดีโอแล้ว: DCIM/FastCamX", "Video saved: DCIM/FastCamX"), Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, Lang.t("วิดีโอขัดข้อง: ", "Video error: ") + fin.getError(), Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void stopRecordingIfActive() {
        if (activeRecording != null) {
            activeRecording.stop();
            activeRecording = null;
        }
    }

    private void updateHud(String tag) {
        if (!settings.isHudEnabled()) {
            hudText.setVisibility(View.GONE);
            return;
        }
        hudText.setVisibility(View.VISIBLE);
        String pipe = (settings.isZslEnabled() && zslSupported) ? "ZSL" : "FAST";
        String res = settings.getResolutionMode() == CameraSettings.RES_BINNED_12MP ? "12MP" : "MAX";
        String timing = lastShutterMs > 0
                ? String.format(Locale.US, " | %dms + %dms", lastShutterMs, lastSaveMs)
                : "";
        hudText.setText(currentMode + " • " + pipe + " • " + res + timing + " [" + tag + "]");
    }

    private void showSettingsDialog() {
        String[] items = {
                Lang.t("Zero-Shutter-Lag (ZSL หน้ากล้องที่รองรับ): ", "Zero-Shutter-Lag (when supported): ") + (settings.isZslEnabled() ? "ON" : "OFF"),
                Lang.t("💎 MAX DETAIL (ISP HQ + ไม่ลดรายละเอียด): ", "💎 MAX DETAIL (ISP HQ + Full Detail): ") + (settings.isMaxDetailMode() ? "ON" : "OFF"),
                Lang.t("🖼️ บันทึกแบบ Lossless PNG (HDR/LONG/PANO/WM): ", "🖼️ Lossless PNG Save (HDR/LONG/PANO/WM): ") + (settings.isLosslessPngSave() ? "ON" : "OFF"),
                Lang.t("🎯 ล็อกโฟกัสค้าง (AF Hold ไม่หลุดใน 3 วิ): ", "🎯 AF Lock Hold (No 3s auto-cancel): ") + (settings.isAfHoldEnabled() ? "ON" : "OFF"),
                "Noise Reduction: " + settings.getNrLabel(),
                "Edge Sharpen: " + settings.getEdgeLabel(),
                Lang.t("OIS กันสั่นเลนส์: ", "Optical Stabilization (OIS): ") + (settings.isOisEnabled() ? "ON" : "OFF"),
                "HDR EV Bracket: ±" + settings.getHdrEvStep() + Lang.t(" (3 เฟรม)", " (3 frames)"),
                "HDR Fusion Strength: " + Math.round(settings.getHdrStrength() * 100) + "%",
                "Night Stack Frames: " + settings.getNightFrames() + Lang.t(" เฟรม", " frames"),
                "Night Shadow Lift: " + (settings.isNightLiftEnabled() ? "ON" : "OFF"),
                "JPEG Quality: " + settings.getJpegQuality() + "%",
                "Video Resolution: " + (settings.isVideo4k() ? "4K UHD" : "1080p FHD"),
                Lang.t("เส้นตาราง (Grid): ", "Composition Grid: ") + settings.getGridLabel(),
                Lang.t("แสดงแถบความเร็ว HUD: ", "Speed Telemetry HUD: ") + (settings.isHudEnabled() ? "ON" : "OFF"),
                Lang.t("ปุ่มลด/เพิ่มเสียงถ่ายภาพ: ", "Volume Keys Shutter: ") + (settings.isVolumeShutterEnabled() ? "ON" : "OFF"),
                Lang.t("สั่นตอนกดชัตเตอร์ (Haptic): ", "Shutter Haptic Feedback: ") + (settings.isHapticEnabled() ? "ON" : "OFF"),
                Lang.t("💧 ลายน้ำ + Timestamp (Custom): ", "💧 Custom Watermark + Timestamp: ") + (watermark.isEnabled() ? "ON" : "OFF"),
                Lang.t("🔄 เช็กอัปเดต (GitHub OTA) — v", "🔄 Check Update (GitHub OTA) — v") + getAppVersion(),
                Lang.t("✨ อยากรูปสวย? เปิด Maewmao Photo Enhancer", "✨ Want prettier photos? Open Maewmao Photo Enhancer"),
        };
        new AlertDialog.Builder(this)
                .setTitle(Lang.t("ตั้งค่า Ultra 60 Fastcam v", "Ultra 60 Fastcam Settings v") + getAppVersion() + " (TCL T951K)")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: settings.setZslEnabled(!settings.isZslEnabled()); bindCamera(); break;
                        case 1: settings.setMaxDetailMode(!settings.isMaxDetailMode()); bindCamera(); break;
                        case 2: settings.setLosslessPngSave(!settings.isLosslessPngSave()); break;
                        case 3: settings.setAfHoldEnabled(!settings.isAfHoldEnabled()); break;
                        case 4: {
                            int m = settings.getNrMode();
                            settings.setNrMode(m == CameraSettings.NR_MINIMAL ? CameraSettings.NR_OFF
                                    : m == CameraSettings.NR_OFF ? CameraSettings.NR_FAST
                                    : m == CameraSettings.NR_FAST ? CameraSettings.NR_HIGH : CameraSettings.NR_MINIMAL);
                            bindCamera();
                            break;
                        }
                        case 5: {
                            int m = settings.getEdgeMode();
                            settings.setEdgeMode(m == CameraSettings.EDGE_FAST ? CameraSettings.EDGE_OFF
                                    : m == CameraSettings.EDGE_OFF ? CameraSettings.EDGE_HIGH : CameraSettings.EDGE_FAST);
                            bindCamera();
                            break;
                        }
                        case 6: settings.setOisEnabled(!settings.isOisEnabled()); bindCamera(); break;
                        case 7: {
                            int e = settings.getHdrEvStep();
                            settings.setHdrEvStep(e == 6 ? 8 : e == 8 ? 4 : 6);
                            break;
                        }
                        case 8: {
                            float s = settings.getHdrStrength();
                            settings.setHdrStrength(s < 0.7f ? 0.80f : s < 0.9f ? 1.0f : 0.60f);
                            break;
                        }
                        case 9: settings.setNightFrames(settings.getNightFrames() == 3 ? 4 : 3); break;
                        case 10: settings.setNightLiftEnabled(!settings.isNightLiftEnabled()); break;
                        case 11: {
                            int q = settings.getJpegQuality();
                            settings.setJpegQuality(q == 90 ? 95 : q == 95 ? 98 : q == 98 ? 100 : 90);
                            refreshTopBar();
                            bindCamera();
                            break;
                        }
                        case 12: settings.setVideo4k(!settings.isVideo4k()); if (CameraSettings.MODE_VIDEO.equals(currentMode)) bindCamera(); break;
                        case 13: {
                            int next = (settings.getGridMode() + 1) % 3;
                            settings.setGridMode(next);
                            gridOverlay.setGridMode(next);
                            break;
                        }
                        case 14: settings.setHudEnabled(!settings.isHudEnabled()); updateHud("HUD"); break;
                        case 15: settings.setVolumeShutterEnabled(!settings.isVolumeShutterEnabled()); break;
                        case 16: settings.setHapticEnabled(!settings.isHapticEnabled()); break;
                        case 17: {
                            showWatermarkDialog();
                            return;
                        }
                        case 18: {
                            Toast.makeText(this, Lang.t("กำลังเช็กอัปเดตจาก GitHub...", "Checking GitHub for updates..."), Toast.LENGTH_SHORT).show();
                            OtaUpdater.check(this, getAppVersion(), false);
                            return;
                        }
                        case 19: {
                            OtaUpdater.openUrl(this, OtaUpdater.ENHANCER_URL);
                            return;
                        }
                    }
                    showSettingsDialog();
                })
                .setPositiveButton(Lang.t("ปิด", "Close"), null)
                .show();
    }

    private void showWatermarkDialog() {
        String[] items = {
                Lang.t("เปิดใช้งานลายน้ำ + Timestamp: ", "Enable Watermark + Timestamp: ") + (watermark.isEnabled() ? "ON ✅" : "OFF"),
                Lang.t("ข้อความลายน้ำ: ", "Watermark Text: ") + (watermark.getText().isEmpty() ? Lang.t("(ไม่ใส่)", "(None)") : watermark.getText()),
                Lang.t("อัปโหลดภาพโลโก้: ", "Upload Logo Image: ") + (watermark.hasLogo() ? Lang.t("มีโลโก้แล้ว (แตะเปลี่ยน)", "Logo loaded (tap to change)") : Lang.t("ยังไม่ได้เลือก", "Not selected")),
                Lang.t("ลบรูปโลโก้ออก", "Remove Logo"),
                Lang.t("รูปแบบวันที่ (DMY/YMD): ", "Date Format (DMY/YMD): ") + WatermarkProcessor.dateLabels()[watermark.getDateFormatIdx()],
                Lang.t("ฟอนต์ (Font): ", "Font: ") + WatermarkProcessor.fontLabels()[watermark.getFontIdx()],
                Lang.t("ตำแหน่งวาง: ", "Position: ") + WatermarkProcessor.posLabels()[watermark.getPosIdx()],
                Lang.t("ขนาดลายน้ำ: ", "Size: ") + watermark.getScalePct() + "%",
                Lang.t("ความทึบแสง (Opacity): ", "Opacity: ") + watermark.getOpacityPct() + "%",
                Lang.t("แถบพื้นหลังสีดำอ่านง่าย: ", "Readable Dark Backing: ") + (watermark.isDarkBgEnabled() ? "ON" : "OFF"),
        };
        new AlertDialog.Builder(this)
                .setTitle(Lang.t("💧 ตั้งค่าลายน้ำ + Timestamp", "💧 Custom Watermark + Timestamp"))
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0:
                            watermark.setEnabled(!watermark.isEnabled());
                            showWatermarkDialog();
                            break;
                        case 1: {
                            EditText et = new EditText(this);
                            et.setText(watermark.getText());
                            et.setHint(Lang.t("เช่น Shot on Ultra 60 / ชื่อร้าน / พิกัด", "e.g. Shot on Ultra 60 / Shop Name / Location"));
                            int pad = (int) (20 * getResources().getDisplayMetrics().density);
                            et.setPadding(pad, pad, pad, pad);
                            new AlertDialog.Builder(this)
                                    .setTitle(Lang.t("แก้ไขข้อความลายน้ำ", "Edit Watermark Text"))
                                    .setView(et)
                                    .setPositiveButton(Lang.t("บันทึก", "Save"), (dd, ww) -> {
                                        watermark.setText(et.getText().toString().trim());
                                        showWatermarkDialog();
                                    })
                                    .setNegativeButton(Lang.t("ยกเลิก", "Cancel"), (dd, ww) -> showWatermarkDialog())
                                    .show();
                            break;
                        }
                        case 2: {
                            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                            i.addCategory(Intent.CATEGORY_OPENABLE);
                            i.setType("image/*");
                            startActivityForResult(Intent.createChooser(i, Lang.t("เลือกรูปโลโก้ลายน้ำ (PNG/JPG)", "Pick Watermark Logo (PNG/JPG)")), REQ_PICK_WM_LOGO);
                            break;
                        }
                        case 3:
                            watermark.clearLogo();
                            Toast.makeText(this, Lang.t("ลบโลโก้ออกแล้ว", "Logo removed"), Toast.LENGTH_SHORT).show();
                            showWatermarkDialog();
                            break;
                        case 4:
                            new AlertDialog.Builder(this)
                                    .setTitle(Lang.t("เลือกรูปแบบวันที่ / Timestamp", "Choose Date / Timestamp Format"))
                                    .setSingleChoiceItems(WatermarkProcessor.dateLabels(), watermark.getDateFormatIdx(), (dd, idx) -> {
                                        watermark.setDateFormatIdx(idx);
                                        dd.dismiss();
                                        showWatermarkDialog();
                                    })
                                    .setNegativeButton(Lang.t("ยกเลิก", "Cancel"), (dd, ww) -> showWatermarkDialog())
                                    .show();
                            break;
                        case 5:
                            new AlertDialog.Builder(this)
                                    .setTitle(Lang.t("เลือกฟอนต์ (Font)", "Choose Font"))
                                    .setSingleChoiceItems(WatermarkProcessor.fontLabels(), watermark.getFontIdx(), (dd, idx) -> {
                                        watermark.setFontIdx(idx);
                                        dd.dismiss();
                                        showWatermarkDialog();
                                    })
                                    .setNegativeButton(Lang.t("ยกเลิก", "Cancel"), (dd, ww) -> showWatermarkDialog())
                                    .show();
                            break;
                        case 6:
                            new AlertDialog.Builder(this)
                                    .setTitle(Lang.t("เลือกตำแหน่งวางลายน้ำ", "Choose Watermark Position"))
                                    .setSingleChoiceItems(WatermarkProcessor.posLabels(), watermark.getPosIdx(), (dd, idx) -> {
                                        watermark.setPosIdx(idx);
                                        dd.dismiss();
                                        showWatermarkDialog();
                                    })
                                    .setNegativeButton(Lang.t("ยกเลิก", "Cancel"), (dd, ww) -> showWatermarkDialog())
                                    .show();
                            break;
                        case 7: {
                            int s = watermark.getScalePct();
                            watermark.setScalePct(s == 100 ? 125 : s == 125 ? 150 : s == 150 ? 75 : 100);
                            showWatermarkDialog();
                            break;
                        }
                        case 8: {
                            int o = watermark.getOpacityPct();
                            watermark.setOpacityPct(o == 88 ? 100 : o == 100 ? 65 : o == 65 ? 45 : 88);
                            showWatermarkDialog();
                            break;
                        }
                        case 9:
                            watermark.setDarkBgEnabled(!watermark.isDarkBgEnabled());
                            showWatermarkDialog();
                            break;
                    }
                })
                .setPositiveButton(Lang.t("เสร็จสิ้น", "Done"), null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_WM_LOGO && resultCode == RESULT_OK && data != null && data.getData() != null) {
            boolean ok = watermark.saveLogoFromUri(data.getData());
            Toast.makeText(this, ok ? Lang.t("✅ บันทึกโลโก้ลายน้ำแล้ว", "✅ Watermark logo saved") : Lang.t("โหลดรูปโลโก้ไม่สำเร็จ", "Failed to load logo image"), Toast.LENGTH_SHORT).show();
            showWatermarkDialog();
        }
    }

    private void showProbeDialog() {
        String report = Camera2Probe.buildReport(
                this, zslSupported, hdrExtAvail, nightExtAvail, bokehExtAvail, autoExtAvail,
                ultraHdrSupported, minZoom, maxZoom, lastShutterMs, lastSaveMs
        );
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(report);
        tv.setTextSize(11f);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setPadding(36, 28, 36, 28);
        tv.setTextColor(0xFFEEF1F6);
        sv.addView(tv);

        new AlertDialog.Builder(this)
                .setTitle("Camera2 API Probe")
                .setView(sv)
                .setPositiveButton(Lang.t("คัดลอกรายงาน", "Copy Report"), (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("Camera2 Probe", report));
                        Toast.makeText(this, Lang.t("คัดลอกรายงานแล้ว", "Report copied"), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(Lang.t("ปิด", "Close"), null)
                .show();
    }

    private void showCreditDialog() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        layout.setPadding(48, 36, 48, 24);

        ImageView cat = new ImageView(this);
        cat.setImageResource(R.drawable.maewmao_credit);
        cat.setAdjustViewBounds(true);
        cat.setMaxHeight(420);
        LinearLayout.LayoutParams imgLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        imgLp.bottomMargin = 28;
        cat.setLayoutParams(imgLp);
        layout.addView(cat);

        TextView msg = new TextView(this);
        msg.setText(Lang.t("แก้ช้า แก้แลค ถ่ายไวทันใจ!\nอยากรูปสวยจัดเต็ม เรามี Maewmao Photo Enhancer\n\nไม่ต้องการคำขอบคุณใดๆ ขอแค่ติดตามเพจ\n“แมวเมาเล่าเรื่อง” ก็เป็นพระคุณยิ่งแล้วครับ 🐾", "No more shutter lag — shoot fast, shoot crisp!\nWant enhanced photos? Try Maewmao Photo Enhancer!\n\nNo thanks needed — just follow our page\n“MaewMao Lao Ruang” (แมวเมาเล่าเรื่อง) 🐾"));
        msg.setTextSize(14f);
        msg.setTextColor(0xFFEEF1F6);
        msg.setGravity(android.view.Gravity.CENTER);
        layout.addView(msg);

        new AlertDialog.Builder(this)
                .setTitle(Lang.t("🐱 เครดิตผู้สร้าง — Ultra 60 Fastcam v", "🐱 Credits — Ultra 60 Fastcam v") + getAppVersion())
                .setView(layout)
                .setPositiveButton(Lang.t("👉 ติดตามเพจ แมวเมาเล่าเรื่อง", "👉 Follow MaewMao Page"), (d, w) ->
                        OtaUpdater.openUrl(this, "https://www.facebook.com/maewmaolao"))
                .setNeutralButton("✨ Photo Enhancer", (d, w) ->
                        OtaUpdater.openUrl(this, OtaUpdater.ENHANCER_URL))
                .setNegativeButton(Lang.t("ปิด", "Close"), null)
                .show();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (settings.isVolumeShutterEnabled()
                && (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)) {
            if (event.getRepeatCount() == 0) {
                if (CameraSettings.MODE_VIDEO.equals(currentMode)) toggleRecording();
                else capturePhoto(false);
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void openGallery() {
        // 1. Try viewing the last captured photo directly in Default Gallery
        if (lastSavedUri != null) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(lastSavedUri, "image/*");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(i);
                return;
            } catch (Exception ignored) {
            }
        }
        // 2. Fallback: open MediaStore images in Default Gallery
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*");
            startActivity(i);
            return;
        } catch (Exception ignored) {
        }
        // 3. Fallback: launch system Gallery app category
        try {
            Intent i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, Lang.t("ไม่พบแอพแกลเลอรีในเครื่อง", "No Gallery app found"), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        isActivityResumed = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (cameraProvider != null && hasCameraPermission() && previewView != null) {
            // Post camera bind after the window transition frame so launchers never stutter/freeze
            previewView.post(() -> {
                if (isActivityResumed && !isFinishing() && !isDestroyed()) {
                    bindCamera();
                }
            });
        }
    }

    @Override
    protected void onPause() {
        isActivityResumed = false;
        // Immediately stop all repeating loops, PixelCopy/getBitmap calls, and sensor Binder floods
        isBursting = false;
        isCountingDown = false;
        if (isSweeping) {
            isSweeping = false;
            mainHandler.removeCallbacks(sweepTickRunnable);
        }
        if (isLongCapturing) {
            stopAndSaveLongExposure();
        }
        cancelPendingZoomRestore();
        mainHandler.removeCallbacks(burstRunnable);
        mainHandler.removeCallbacks(longTimerRunnable);
        unregisterRotationSensor();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onPause();
    }

    @Override
    protected void onStop() {
        isActivityResumed = false;
        stopRecordingIfActive();
        unregisterRotationSensor();
        cancelPendingZoomRestore();
        // Release CameraX & SurfaceView immediately so TCL / Microsoft / Nova launchers never hang on SurfaceFlinger
        if (cameraProvider != null) {
            try {
                cameraProvider.unbindAll();
            } catch (Exception ignored) {
            }
        }
        camera = null;
        imageCapture = null;
        videoCapture = null;
        super.onStop();
    }

    // =========================================================================
    // LONG⭐ (Long Exposure, ∞ Focus, up to 60 min + 4 Algos + Time-Lapse MP4)
    // =========================================================================

    private void applyLongExposureCameraSettings() {
        if (camera == null) return;
        try {
            CaptureRequestOptions.Builder b = new CaptureRequestOptions.Builder();
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
            b.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, 0.0f); // true ∞ infinity focus
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF);
            long expNs = 400_000_000L; // max hardware shutter (0.40s on T951K)
            if (expRange != null) expNs = Math.max(expRange.getLower(), Math.min(expRange.getUpper(), expNs));
            int iso = LONG_ISOS[longIsoIdx];
            if (isoRange != null) iso = Math.max(isoRange.getLower(), Math.min(isoRange.getUpper(), iso));
            b.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, expNs);
            b.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso);
            b.setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_OFF);
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
            Camera2CameraControl.from(camera.getCameraControl()).setCaptureRequestOptions(b.build());
        } catch (Exception ignored) {
        }
    }

    private void refreshLongPanel() {
        if (btnLongAlgo == null) return;
        btnLongAlgo.setText("ALGO: " + LongExposureEngine.ALGO_LABELS[longAlgoIdx]);
        btnLongDuration.setText("⏱ " + LongExposureEngine.DURATION_LABELS[longDurationIdx]);
        btnLongIso.setText("ISO " + LONG_ISOS[longIsoIdx]);
        btnLongNr.setText("NR: " + (longNrEnabled ? "ON" : "OFF"));
        btnLongNr.setBackgroundResource(longNrEnabled ? R.drawable.bg_pill_active : R.drawable.bg_pill);
        btnLongTimeLapse.setText("🎬 TL: " + (longTimeLapseEnabled ? "ON" : "OFF"));
        btnLongTimeLapse.setBackgroundResource(longTimeLapseEnabled ? R.drawable.bg_pill_hdr : R.drawable.bg_pill);
        btnLongTimeLapse.setTextColor(longTimeLapseEnabled ? 0xFF000000 : 0xB3C0C8D4);
        long targetSec = LongExposureEngine.DURATION_SECONDS[longDurationIdx];
        updateLongStatusText(isLongCapturing ? (SystemClock.elapsedRealtime() - longStartElapsed) / 1000L : 0L, targetSec);
    }

    private void updateLongStatusText(long elapsedSec, long targetSec) {
        String eStr = formatDuration(elapsedSec);
        String tStr = formatDuration(targetSec);
        lblLongStatus.setText("LONG⭐ ∞ • " + eStr + " / " + tStr + " • " + longEngine.getFrameCount() + "f");
    }

    private String formatDuration(long sec) {
        if (sec >= 3600) {
            return String.format(Locale.US, "%d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60);
        }
        return String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60);
    }

    private void startLongExposure() {
        if (imageCapture == null || isLongCapturing) return;
        applyLongExposureCameraSettings();
        longEngine.start(longAlgoIdx);
        isLongCapturing = true;
        longStartElapsed = SystemClock.elapsedRealtime();
        lastLongTlMs = 0L;
        lastLongPreviewMs = 0L;
        btnShutter.setBackgroundResource(R.drawable.bg_shutter_recording);
        ghostOverlay.setVisibility(View.VISIBLE);
        ghostOverlay.setAlpha(0.75f);
        if (longTimeLapseEnabled) {
            ioExecutor.execute(() -> longEngine.startTimeLapse(MainActivity.this, 1280, 960));
        }
        Toast.makeText(this, Lang.t("เริ่ม LONG⭐ (กดชัตเตอร์อีกครั้งเพื่อหยุดและบันทึก)", "LONG⭐ started (tap shutter again to stop & save)"), Toast.LENGTH_SHORT).show();
        mainHandler.post(longTimerRunnable);
        captureLongLoopStep();
    }

    private void captureLongLoopStep() {
        if (!isLongCapturing || imageCapture == null) return;
        imageCapture.takePicture(ioExecutor, new ImageCapture.OnImageCapturedCallback() {
            @Override
            public void onCaptureSuccess(@NonNull ImageProxy image) {
                Bitmap bmp = imageProxyToBitmap(image);
                image.close();
                if (bmp != null && isLongCapturing) {
                    longEngine.addFrame(bmp);
                    long now = SystemClock.elapsedRealtime();
                    long targetSec = LongExposureEngine.DURATION_SECONDS[longDurationIdx];
                    long tlIntervalMs = targetSec <= 60 ? 1000L : targetSec <= 300 ? 2000L : targetSec <= 1800 ? 5000L : 10000L;

                    if (now - lastLongPreviewMs >= 1200L) {
                        lastLongPreviewMs = now;
                        Bitmap prev = longEngine.buildPreviewBitmap();
                        if (prev != null) {
                            runOnUiThread(() -> {
                                if (isLongCapturing) ghostOverlay.setImageBitmap(prev);
                                else prev.recycle();
                            });
                        }
                    }
                    if (longTimeLapseEnabled && (now - lastLongTlMs >= tlIntervalMs)) {
                        lastLongTlMs = now;
                        Bitmap tlFrame = longEngine.buildPreviewBitmap();
                        if (tlFrame != null) {
                            longEngine.appendTimeLapseFrame(tlFrame);
                            tlFrame.recycle();
                        }
                    }
                    bmp.recycle();
                }
                if (isLongCapturing) {
                    runOnUiThread(() -> captureLongLoopStep());
                }
            }

            @Override
            public void onError(@NonNull ImageCaptureException exc) {
                if (isLongCapturing) {
                    mainHandler.postDelayed(() -> captureLongLoopStep(), 250L);
                }
            }
        });
    }

    private void stopAndSaveLongExposure() {
        if (!isLongCapturing) return;
        isLongCapturing = false;
        mainHandler.removeCallbacks(longTimerRunnable);
        btnShutter.setBackgroundResource(R.drawable.bg_shutter_photo);
        updateHud("SAVING LONG⭐...");

        final boolean saveNr = longNrEnabled;
        final boolean saveTl = longTimeLapseEnabled;
        ioExecutor.execute(() -> {
            Bitmap result = longEngine.finalizeBitmap(saveNr);
            Uri tlUri = saveTl ? longEngine.stopTimeLapse(true) : null;
            Uri imgUri = null;
            if (result != null) {
                if (watermark.isEnabled()) {
                    Bitmap stamped = watermark.apply(result);
                    if (stamped != result && !result.isRecycled()) result.recycle();
                    result = stamped;
                }
                String name = "FCX_LONG_" + LongExposureEngine.ALGO_LABELS[longAlgoIdx] + "_"
                        + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis()) + ".jpg";
                imgUri = saveBitmapToGallery(result, name);
                result.recycle();
            }
            final Uri finalImgUri = imgUri;
            final Uri finalTlUri = tlUri;
            runOnUiThread(() -> {
                ghostOverlay.setVisibility(View.GONE);
                ghostOverlay.setImageDrawable(null);
                if (finalImgUri != null) {
                    lastSavedUri = finalImgUri;
                    thumbView.setImageURI(null);
                    thumbView.setImageURI(finalImgUri);
                    String msg = Lang.t("บันทึก LONG⭐ สำเร็จ", "LONG⭐ saved");
                    if (finalTlUri != null) msg += Lang.t(" + Time-Lapse MP4!", " + Time-Lapse MP4!");
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                }
                updateHud("LONG⭐ OK");
                refreshLongPanel();
            });
        });
    }

    // =========================================================================
    // MULTIEXP (Multiple Exposure + 9×9 Grid + Ghost Overlay)
    // =========================================================================

    private void refreshMultiExpPanel() {
        if (lblMultiStatus == null) return;
        int target = MultiExposureProcessor.SHOT_COUNTS[multiTargetShotsIdx];
        lblMultiStatus.setText("MULTIEXP • " + multiExpProcessor.getShotCount() + " / " + target + " shots");
        btnMultiBlend.setText(MultiExposureProcessor.BLEND_LABELS[multiBlendIdx]);
        btnMultiShots.setText(target + " SHOTS");
        btnMultiGrid.setText("GRID " + settings.getGridLabel());
        lblMultiGhost.setText("Ghost " + seekMultiGhost.getProgress() + "%");
    }

    private void captureMultiExpShot() {
        if (imageCapture == null) return;
        triggerShutterFeedback();
        updateHud("MULTIEXP...");
        imageCapture.takePicture(ioExecutor, new ImageCapture.OnImageCapturedCallback() {
            @Override
            public void onCaptureSuccess(@NonNull ImageProxy image) {
                Bitmap bmp = imageProxyToBitmap(image);
                image.close();
                if (bmp != null) {
                    multiExpProcessor.addShot(bmp);
                    bmp.recycle();
                }
                runOnUiThread(() -> {
                    refreshMultiExpPanel();
                    updateMultiExpGhost();
                    int target = MultiExposureProcessor.SHOT_COUNTS[multiTargetShotsIdx];
                    if (multiExpProcessor.getShotCount() >= target) {
                        saveMultiExposure();
                    } else {
                        updateHud("SHOT " + multiExpProcessor.getShotCount() + "/" + target);
                    }
                });
            }

            @Override
            public void onError(@NonNull ImageCaptureException exc) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "MULTIEXP Error: " + exc.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void updateMultiExpGhost() {
        if (multiExpProcessor.getShotCount() == 0) {
            ghostOverlay.setVisibility(View.GONE);
            ghostOverlay.setImageDrawable(null);
            return;
        }
        ioExecutor.execute(() -> {
            Bitmap comp = multiExpProcessor.buildComposite();
            runOnUiThread(() -> {
                if (comp != null && CameraSettings.MODE_MULTIEXP.equals(currentMode)) {
                    ghostOverlay.setAlpha(multiGhostAlpha);
                    ghostOverlay.setImageBitmap(comp);
                    ghostOverlay.setVisibility(View.VISIBLE);
                }
            });
        });
    }

    private void saveMultiExposure() {
        if (multiExpProcessor.getShotCount() == 0) {
            Toast.makeText(this, Lang.t("ยังไม่ได้ถ่ายภาพครับ", "No shots captured yet"), Toast.LENGTH_SHORT).show();
            return;
        }
        updateHud("MERGING...");
        ioExecutor.execute(() -> {
            Bitmap comp = multiExpProcessor.buildComposite();
            Uri uri = null;
            if (comp != null) {
                if (watermark.isEnabled()) {
                    Bitmap stamped = watermark.apply(comp);
                    if (stamped != comp && !comp.isRecycled()) comp.recycle();
                    comp = stamped;
                }
                String name = "FCX_MULTIEXP_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis()) + ".jpg";
                uri = saveBitmapToGallery(comp, name);
                comp.recycle();
            }
            multiExpProcessor.clear();
            final Uri finalUri = uri;
            runOnUiThread(() -> {
                ghostOverlay.setVisibility(View.GONE);
                ghostOverlay.setImageDrawable(null);
                refreshMultiExpPanel();
                if (finalUri != null) {
                    lastSavedUri = finalUri;
                    thumbView.setImageURI(null);
                    thumbView.setImageURI(finalUri);
                    Toast.makeText(this, Lang.t("บันทึก MULTIEXP สำเร็จ!", "MULTIEXP saved!"), Toast.LENGTH_SHORT).show();
                }
                updateHud("MULTIEXP OK");
            });
        });
    }

    // =========================================================================
    // PANO (Multi-Shot) & SWEEP (Continuous Sweep) Panorama (H & V, Zoom-Locked)
    // =========================================================================

    private void setZoomLocked(boolean locked) {
        this.zoomLocked = locked;
        float alpha = locked ? 0.4f : 1.0f;
        if (seekZoomDial != null) {
            seekZoomDial.setEnabled(!locked);
            seekZoomDial.setAlpha(alpha);
        }
        if (zoom1 != null) zoom1.setAlpha(alpha);
        if (zoom2 != null) zoom2.setAlpha(alpha);
        if (zoom3 != null) zoom3.setAlpha(alpha);
        if (zoom6 != null) zoom6.setAlpha(alpha);
    }

    private void refreshPanoPanel() {
        if (lblPanoStatus == null) return;
        boolean isSweep = CameraSettings.MODE_SWEEP.equals(currentMode);
        if (isSweep) {
            boolean is360 = photosphereEngine.getSubMode() == PhotosphereEngine.SUBMODE_SPHERE_360;
            btnPanoDir.setText(is360 ? "🌐 360° SPHERE" : "AUTO SWEEP ↔/↕");
            btnPanoDone.setText(isSweeping ? "RENDER" : "STOP");
            int pct = photosphereEngine.getProgressPercent();
            String dirLbl = photosphereEngine.getDetectedDirLabel();
            lblPanoStatus.setText(isSweeping
                    ? (dirLbl + " • " + pct + "% • " + photosphereEngine.getFrameCount() + "f (LOCKED)")
                    : Lang.t("ซูมได้ก่อนเริ่ม — ", "Zoom before start — ")
                    + (is360 ? Lang.t("กวาดรอบตัวเก็บ 360°", "Pan around for 360°")
                    : Lang.t("กวาดแนวนอน/ตั้งอัตโนมัติ", "Auto H/V from first pan")));
        } else {
            String dir = panoVertical ? "↕ VERTICAL" : "↔ HORIZONTAL";
            btnPanoDir.setText(dir);
            btnPanoDone.setText("STITCH");
            int count = panoStitcher.getShotCount();
            lblPanoStatus.setText("PANO " + (panoVertical ? "↕ " : "↔ ")
                    + (count == 0 ? Lang.t("พร้อม — ซูมได้ก่อนเริ่ม", "Ready — zoom before start")
                    : (count + " shots (ZOOM LOCKED)")));
        }
    }

    private void resetPanoOrSweep() {
        if (isSweeping) {
            isSweeping = false;
            mainHandler.removeCallbacks(sweepTickRunnable);
            btnShutter.setBackgroundResource(R.drawable.bg_shutter_photo);
            unregisterRotationSensor();
        }
        panoStitcher.reset();
        photosphereEngine.reset();
        setZoomLocked(false);
        ghostOverlay.setVisibility(View.GONE);
        ghostOverlay.setImageDrawable(null);
        panoPreviewThumb.setVisibility(View.GONE);
        panoPreviewThumb.setImageDrawable(null);
        refreshPanoPanel();
    }

    private void registerRotationSensor() {
        if (sensorManager != null && rotationSensor != null) {
            sensorManager.registerListener(rotationListener, rotationSensor, SensorManager.SENSOR_DELAY_GAME);
        }
    }

    private void unregisterRotationSensor() {
        if (sensorManager != null) {
            sensorManager.unregisterListener(rotationListener);
        }
    }

    private void capturePanoShot() {
        if (imageCapture == null) return;
        triggerShutterFeedback();
        setZoomLocked(true); // Lock zoom as soon as shot 1 begins
        updateHud("PANO SHOT...");
        imageCapture.takePicture(ioExecutor, new ImageCapture.OnImageCapturedCallback() {
            @Override
            public void onCaptureSuccess(@NonNull ImageProxy image) {
                Bitmap bmp = imageProxyToBitmap(image);
                image.close();
                if (bmp != null) {
                    panoStitcher.addMultiShot(bmp);
                    bmp.recycle();
                }
                Bitmap ghost = panoStitcher.getLastShotEdgeGhost();
                Bitmap preview = panoStitcher.getShotCount() >= 2 ? panoStitcher.stitchMultiShot() : null;
                runOnUiThread(() -> {
                    refreshPanoPanel();
                    if (ghost != null && CameraSettings.MODE_PANO.equals(currentMode)) {
                        ghostOverlay.setAlpha(0.32f);
                        ghostOverlay.setImageBitmap(ghost);
                        ghostOverlay.setVisibility(View.VISIBLE);
                    }
                    if (preview != null && CameraSettings.MODE_PANO.equals(currentMode)) {
                        panoPreviewThumb.setVisibility(View.VISIBLE);
                        panoPreviewThumb.setImageBitmap(preview);
                    }
                    updateHud("PANO " + panoStitcher.getShotCount() + " SHOTS");
                });
            }

            @Override
            public void onError(@NonNull ImageCaptureException exc) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "PANO Error: " + exc.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void finishMultiShotPanorama() {
        if (panoStitcher.getShotCount() < 2) {
            Toast.makeText(this, Lang.t("ต้องถ่ายอย่างน้อย 2 ช็อตเพื่อประกอบภาพครับ", "Capture at least 2 shots to stitch"), Toast.LENGTH_SHORT).show();
            return;
        }
        updateHud("STITCHING...");
        ioExecutor.execute(() -> {
            Bitmap stitched = panoStitcher.stitchMultiShot();
            Uri uri = null;
            if (stitched != null) {
                if (watermark.isEnabled()) {
                    Bitmap stamped = watermark.apply(stitched);
                    if (stamped != stitched && !stitched.isRecycled()) stitched.recycle();
                    stitched = stamped;
                }
                String name = "FCX_PANO_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis()) + ".jpg";
                uri = saveBitmapToGallery(stitched, name);
                stitched.recycle();
            }
            final Uri finalUri = uri;
            runOnUiThread(() -> {
                resetPanoOrSweep();
                if (finalUri != null) {
                    lastSavedUri = finalUri;
                    thumbView.setImageURI(null);
                    thumbView.setImageURI(finalUri);
                    Toast.makeText(this, Lang.t("ประกอบภาพ PANO สำเร็จ!", "Panorama saved!"), Toast.LENGTH_SHORT).show();
                }
                updateHud("PANO OK");
            });
        });
    }

    private void startSweepPanorama() {
        if (rotationSensor == null) {
            Toast.makeText(this, Lang.t("เครื่องนี้ไม่มี Rotation Vector sensor สำหรับ SWEEP/360°", "No Rotation Vector sensor available"), Toast.LENGTH_SHORT).show();
            return;
        }
        photosphereEngine.reset();
        photosphereEngine.setZoomRatio(currentZoomRatio);
        setZoomLocked(true); // Lock zoom during sweep/360°
        registerRotationSensor();
        isSweeping = true;
        btnShutter.setBackgroundResource(R.drawable.bg_shutter_recording);
        refreshPanoPanel();
        boolean is360 = photosphereEngine.getSubMode() == PhotosphereEngine.SUBMODE_SPHERE_360;
        Toast.makeText(this,
                is360 ? Lang.t("กวาดกล้องรอบตัวเก็บภาพ 360° (กดชัตเตอร์เมื่อเสร็จ)", "Pan around to capture 360° (tap shutter when done)")
                      : Lang.t("เริ่มกวาดแนวนอนหรือแนวตั้งได้เลย ระบบล็อกทิศอัตโนมัติ", "Pan horizontally or vertically — direction auto-locks"),
                Toast.LENGTH_SHORT).show();
        mainHandler.post(sweepTickRunnable);
    }

    private void finishSweepPanorama() {
        if (!isSweeping) return;
        isSweeping = false;
        mainHandler.removeCallbacks(sweepTickRunnable);
        unregisterRotationSensor();
        btnShutter.setBackgroundResource(R.drawable.bg_shutter_photo);
        final boolean is360 = photosphereEngine.getSubMode() == PhotosphereEngine.SUBMODE_SPHERE_360;
        updateHud(is360 ? "RENDER 360°..." : "RENDER SWEEP...");
        ioExecutor.execute(() -> {
            Bitmap res = photosphereEngine.renderEquirectangular();
            Uri uri = null;
            if (res != null) {
                if (watermark.isEnabled()) {
                    Bitmap stamped = watermark.apply(res);
                    if (stamped != res && !res.isRecycled()) res.recycle();
                    res = stamped;
                }
                String prefix = is360 ? "FCX_360_" : "FCX_SWEEP_";
                String name = prefix + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis()) + ".jpg";
                uri = saveBitmapToGallery(res, name);
                res.recycle();
            }
            final Uri finalUri = uri;
            runOnUiThread(() -> {
                resetPanoOrSweep();
                if (finalUri != null) {
                    lastSavedUri = finalUri;
                    thumbView.setImageURI(null);
                    thumbView.setImageURI(finalUri);
                    Toast.makeText(this,
                            is360 ? Lang.t("บันทึกภาพ 360° Sphere สำเร็จ!", "360° Photosphere saved!")
                                  : Lang.t("บันทึก SWEEP Equirectangular สำเร็จ!", "SWEEP Panorama saved!"),
                            Toast.LENGTH_SHORT).show();
                }
                updateHud(is360 ? "360° OK" : "SWEEP OK");
            });
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        unregisterRotationSensor();
        if (isLongCapturing) isLongCapturing = false;
        if (isSweeping) isSweeping = false;
        longEngine.release();
        multiExpProcessor.clear();
        panoStitcher.reset();
        photosphereEngine.reset();
        stopRecordingIfActive();
        if (ioExecutor != null) ioExecutor.shutdown();
    }

    private static class SimpleSeek implements SeekBar.OnSeekBarChangeListener {
        private final Runnable onChange;
        SimpleSeek(Runnable r) { this.onChange = r; }
        @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) { if (fromUser) onChange.run(); }
        @Override public void onStartTrackingTouch(SeekBar sb) {}
        @Override public void onStopTrackingTouch(SeekBar sb) {}
    }
}
