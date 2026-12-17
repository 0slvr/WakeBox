package com.wakebox.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.Camera;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Phone only: opens the camera and reads the QR code that the home box shows. Returns the scanned text in
 * EXTRA_TEXT. Uses the plain Camera API + ZXing core, so it needs no Google Play Services and no AndroidX.
 */
public class ScanActivity extends Activity implements SurfaceHolder.Callback, Camera.PreviewCallback {
    public static final String EXTRA_TEXT = "text";
    private static final int REQ_CAMERA = 77;

    private SurfaceView surface;
    private SurfaceHolder holder;
    private Camera camera;
    private boolean surfaceReady;
    private boolean done;
    private volatile boolean busy;
    private int previewW;
    private int previewH;
    private ExecutorService worker;
    private MultiFormatReader reader;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Lang.wrap(base));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.init(this);

        Map<DecodeHintType, Object> hints = new EnumMap<DecodeHintType, Object>(DecodeHintType.class);
        List<BarcodeFormat> formats = new ArrayList<BarcodeFormat>();
        formats.add(BarcodeFormat.QR_CODE);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, formats);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        reader = new MultiFormatReader();
        reader.setHints(hints);
        worker = Executors.newSingleThreadExecutor();

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.BLACK);

        surface = new SurfaceView(this);
        holder = surface.getHolder();
        holder.addCallback(this);
        frame.addView(surface, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // square guide in the middle
        View guide = new View(this);
        Ui.setBg(guide, Ui.rounded(this, Color.TRANSPARENT, 16, Ui.accent, 3));
        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(Ui.dp(this, 250), Ui.dp(this, 250));
        gp.gravity = Gravity.CENTER;
        frame.addView(guide, gp);

        // hint + cancel at the bottom
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = Ui.dp(this, 20);
        bottom.setPadding(pad, pad, pad, pad);
        bottom.setBackgroundColor(0x99000000);

        TextView hint = new TextView(this);
        hint.setText(getString(R.string.scan_hint));
        hint.setTextColor(Color.WHITE);
        hint.setTextSize(15);
        hint.setGravity(Gravity.CENTER);
        bottom.addView(hint, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        Button cancel = Ui.button(this, getString(R.string.scan_cancel), 1);
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                setResult(RESULT_CANCELED);
                finish();
            }
        });
        Ui.add(bottom, cancel, 14);

        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        bp.gravity = Gravity.BOTTOM;
        frame.addView(bottom, bp);
        Ui.insets(bottom, false, true);

        setContentView(frame);
    }

    private boolean hasCameraPermission() {
        return Build.VERSION.SDK_INT < 23
                || checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!hasCameraPermission()) {
            if (Build.VERSION.SDK_INT >= 23) requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
            return;
        }
        if (surfaceReady) startCamera();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        if (req != REQ_CAMERA) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            if (surfaceReady) startCamera();
        } else {
            Toast.makeText(this, getString(R.string.scan_denied), Toast.LENGTH_LONG).show();
            setResult(RESULT_CANCELED);
            finish();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopCamera();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (worker != null) worker.shutdownNow();
    }

    // ---------------- camera ----------------

    private void startCamera() {
        if (camera != null || done || !hasCameraPermission()) return;
        try {
            int id = -1;
            Camera.CameraInfo info = new Camera.CameraInfo();
            for (int i = 0; i < Camera.getNumberOfCameras(); i++) {
                Camera.getCameraInfo(i, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) {
                    id = i;
                    break;
                }
            }
            if (id < 0) id = 0;
            Camera.getCameraInfo(id, info);
            camera = Camera.open(id);
            camera.setPreviewDisplay(holder);

            try {
                Camera.Parameters p = camera.getParameters();
                List<String> modes = p.getSupportedFocusModes();
                if (modes != null && modes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                    p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
                }
                Camera.Size best = pickSize(p.getSupportedPreviewSizes());
                if (best != null) p.setPreviewSize(best.width, best.height);
                camera.setParameters(p);
            } catch (Exception ignored) {
                // some phones refuse a setting: keep the camera's defaults
            }

            Camera.Size cur = camera.getParameters().getPreviewSize();
            previewW = cur.width;
            previewH = cur.height;
            camera.setDisplayOrientation(displayOrientation(info));
            camera.setPreviewCallback(this);
            camera.startPreview();
        } catch (Exception e) {
            stopCamera();
            Toast.makeText(this, getString(R.string.scan_no_camera), Toast.LENGTH_LONG).show();
            setResult(RESULT_CANCELED);
            finish();
        }
    }

    private void stopCamera() {
        if (camera == null) return;
        try {
            camera.setPreviewCallback(null);
            camera.stopPreview();
        } catch (Exception ignored) {
            // already stopped
        }
        try {
            camera.release();
        } catch (Exception ignored) {
            // already released
        }
        camera = null;
    }

    /** Preview size whose shape is closest to the screen's, not bigger than 1080p (keeps decoding fast). */
    private Camera.Size pickSize(List<Camera.Size> sizes) {
        if (sizes == null || sizes.isEmpty()) return null;
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        double target = (double) Math.max(sw, sh) / Math.min(sw, sh);
        Camera.Size best = null;
        double bestDiff = 0;
        for (Camera.Size s : sizes) {
            long area = (long) s.width * s.height;
            if (area > 1920L * 1080L || area < 640L * 480L) continue;
            double diff = Math.abs((double) s.width / s.height - target);
            if (best == null || diff < bestDiff - 0.001
                    || (Math.abs(diff - bestDiff) <= 0.001 && area > (long) best.width * best.height)) {
                best = s;
                bestDiff = diff;
            }
        }
        return best;
    }

    private int displayOrientation(Camera.CameraInfo info) {
        int rotation = getWindowManager().getDefaultDisplay().getRotation();
        int degrees = 0;
        if (rotation == Surface.ROTATION_90) degrees = 90;
        else if (rotation == Surface.ROTATION_180) degrees = 180;
        else if (rotation == Surface.ROTATION_270) degrees = 270;
        if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) {
            return (360 - ((info.orientation + degrees) % 360)) % 360;
        }
        return (info.orientation - degrees + 360) % 360;
    }

    // ---------------- decoding ----------------

    @Override
    public void onPreviewFrame(final byte[] data, Camera cam) {
        if (done || busy || data == null || previewW == 0) return;
        busy = true;
        final int w = previewW;
        final int h = previewH;
        try {
            worker.execute(new Runnable() {
                public void run() {
                    String text = null;
                    try {
                        // a QR code reads the same in any rotation, so the raw (landscape) frame is fine
                        PlanarYUVLuminanceSource src = new PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false);
                        Result r = reader.decodeWithState(new BinaryBitmap(new HybridBinarizer(src)));
                        text = r.getText();
                    } catch (Exception ignored) {
                        // nothing readable in this frame
                    } finally {
                        reader.reset();
                    }
                    if (text != null && Pairing.extract(text) != null) {
                        final String found = text;
                        runOnUiThread(new Runnable() {
                            public void run() {
                                finishWith(found);
                            }
                        });
                    }
                    busy = false;
                }
            });
        } catch (Exception e) {
            busy = false;
        }
    }

    private void finishWith(String text) {
        if (done) return;
        done = true;
        stopCamera();
        Intent i = new Intent();
        i.putExtra(EXTRA_TEXT, text);
        setResult(RESULT_OK, i);
        finish();
    }

    // ---------------- surface ----------------

    @Override
    public void surfaceCreated(SurfaceHolder h) {
        surfaceReady = true;
        if (hasCameraPermission()) startCamera();
    }

    @Override
    public void surfaceChanged(SurfaceHolder h, int format, int w, int hh) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder h) {
        surfaceReady = false;
        stopCamera();
    }
}
