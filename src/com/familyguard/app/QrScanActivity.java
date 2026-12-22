package com.familyguard.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Vibrator;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Built-in QR scanner for config-backup import (v3.1.1).
 *
 * Camera2 preview + Y-plane frames decoded on a background thread with the
 * vendored ZXing core QR decoder subset (Apache-2.0, see NOTICE-ZXing.txt).
 * No external scanner app is involved. Returns the decoded text in the
 * "SCAN_RESULT" extra, same contract MainActivity already used.
 */
public class QrScanActivity extends Activity {

    private static final int REQ_CAMERA = 7101;

    private TextureView preview;
    private TextView hint;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private HandlerThread bgThread;
    private Handler bgHandler;
    private volatile boolean decoding;
    private volatile boolean done;
    private boolean torchOn;
    private String cameraId;
    private boolean hasFlash;

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);

        preview = new TextureView(this);
        root.addView(preview, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Scan frame overlay: centered square outline.
        View frame = new View(this) {
            @Override
            protected void onDraw(android.graphics.Canvas c) {
                super.onDraw(c);
                int w = getWidth(), h = getHeight();
                int side = Math.min(w, h) * 72 / 100;
                int left = (w - side) / 2, top = (h - side) / 2;
                android.graphics.Paint dim = new android.graphics.Paint();
                dim.setColor(0x88000000);
                c.drawRect(0, 0, w, top, dim);
                c.drawRect(0, top + side, w, h, dim);
                c.drawRect(0, top, left, top + side, dim);
                c.drawRect(left + side, top, w, top + side, dim);
                android.graphics.Paint line = new android.graphics.Paint();
                line.setColor(0xFFFFFFFF);
                line.setStyle(android.graphics.Paint.Style.STROKE);
                line.setStrokeWidth(dp(3));
                int r = dp(16), len = dp(36);
                // Four corner brackets.
                c.drawLine(left, top + len, left, top + r, line);
                c.drawLine(left + r, top, left + len, top, line);
                c.drawLine(left + side - len, top, left + side - r, top, line);
                c.drawLine(left + side, top + r, left + side, top + len, line);
                c.drawLine(left + side, top + side - len,
                        left + side, top + side - r, line);
                c.drawLine(left + side - r, top + side,
                        left + side - len, top + side, line);
                c.drawLine(left + len, top + side, left + r, top + side, line);
                c.drawLine(left, top + side - r, left, top + side - len, line);
            }
        };
        root.addView(frame, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        bottom.setPadding(dp(24), dp(12), dp(24), dp(28));

        hint = new TextView(this);
        hint.setText("把备份二维码放进框里，自动识别");
        hint.setTextColor(0xFFFFFFFF);
        hint.setTextSize(16);
        hint.setGravity(Gravity.CENTER);
        bottom.addView(hint);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, dp(14), 0, 0);

        final Button torch = new Button(this);
        torch.setText("🔦 开灯");
        torch.setTextSize(15);
        torch.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!hasFlash) {
                    Toast.makeText(QrScanActivity.this,
                            "这台设备没有闪光灯", Toast.LENGTH_SHORT).show();
                    return;
                }
                torchOn = !torchOn;
                torch.setText(torchOn ? "🔦 关灯" : "🔦 开灯");
                startPreview();
            }
        });
        row.addView(torch);

        Button cancel = new Button(this);
        cancel.setText("取消");
        cancel.setTextSize(15);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(16);
        cancel.setLayoutParams(clp);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                setResult(RESULT_CANCELED);
                finish();
            }
        });
        row.addView(cancel);
        bottom.addView(row);

        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.BOTTOM;
        root.addView(bottom, blp);

        setContentView(root);

        preview.setSurfaceTextureListener(
                new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st,
                                                  int w, int h) {
                maybeOpenCamera();
            }
            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st,
                                                    int w, int h) { }
            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                closeCamera();
                return true;
            }
            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) { }
        });

        if (checkSelfPermission(Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            AlertDialog permDlg = new AlertDialog.Builder(this)
                    .setTitle("📷 需要相机权限")
                    .setMessage("扫码导入要用相机扫备份二维码，"
                            + "只在本机识别，不拍照、不上传。"
                            + "不授权也可以改用“从文件导入”或“粘贴备份码”。")
                    .setPositiveButton("授权扫码",
                            new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            requestPermissions(new String[]{
                                    Manifest.permission.CAMERA}, REQ_CAMERA);
                        }
                    })
                    .setNegativeButton("不用了",
                            new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            denied();
                        }
                    })
                    .setCancelable(false)
                    .create();
            permDlg.show();
            // Camera page is always dark: paint panel dark + light
            // text so OEM white panels don't clash (v3.3.0 QA).
            try {
                android.graphics.drawable.GradientDrawable bg =
                        new android.graphics.drawable.GradientDrawable();
                bg.setColor(Color.rgb(30, 41, 59));
                bg.setCornerRadius(dp(20));
                if (permDlg.getWindow() != null) {
                    permDlg.getWindow().setBackgroundDrawable(bg);
                }
                TextView t = (TextView) permDlg.findViewById(
                        android.R.id.title);
                if (t != null) t.setTextColor(Color.rgb(241, 245, 249));
                TextView m = (TextView) permDlg.findViewById(
                        android.R.id.message);
                if (m != null) m.setTextColor(Color.rgb(148, 163, 184));
                Button ok = permDlg.getButton(
                        AlertDialog.BUTTON_POSITIVE);
                if (ok != null) {
                    ok.setAllCaps(false);
                    ok.setMinHeight(dp(50));
                    ok.setTextColor(Color.WHITE);
                    android.graphics.drawable.GradientDrawable bb =
                            new android.graphics.drawable.GradientDrawable();
                    bb.setColor(Color.rgb(37, 99, 235));
                    bb.setCornerRadius(dp(14));
                    ok.setBackground(bb);
                }
                Button no = permDlg.getButton(
                        AlertDialog.BUTTON_NEGATIVE);
                if (no != null) {
                    no.setAllCaps(false);
                    no.setMinHeight(dp(50));
                    no.setTextColor(Color.rgb(148, 163, 184));
                }
            } catch (Exception ignored) {}
        }
    }

    private void denied() {
        Intent i = new Intent();
        i.putExtra("SCAN_DENIED", true);
        setResult(RESULT_CANCELED, i);
        finish();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
                                           String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions,
                grantResults);
        if (requestCode == REQ_CAMERA) {
            if (grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                maybeOpenCamera();
            } else {
                denied();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        bgThread = new HandlerThread("qr-decode");
        bgThread.start();
        bgHandler = new Handler(bgThread.getLooper());
        if (preview.isAvailable()) maybeOpenCamera();
    }

    @Override
    protected void onPause() {
        closeCamera();
        if (bgThread != null) {
            bgThread.quitSafely();
            bgThread = null;
            bgHandler = null;
        }
        super.onPause();
    }

    private void maybeOpenCamera() {
        if (camera != null || done) return;
        if (checkSelfPermission(Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) return;
        if (!preview.isAvailable()) return;
        try {
            CameraManager cm = (CameraManager)
                    getSystemService(Context.CAMERA_SERVICE);
            String chosen = null;
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics ch =
                        cm.getCameraCharacteristics(id);
                Integer facing = ch.get(
                        CameraCharacteristics.LENS_FACING);
                if (facing != null && facing
                        == CameraCharacteristics.LENS_FACING_BACK) {
                    chosen = id;
                    Boolean flash = ch.get(
                            CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    hasFlash = flash != null && flash;
                    break;
                }
            }
            if (chosen == null && cm.getCameraIdList().length > 0) {
                chosen = cm.getCameraIdList()[0];
            }
            if (chosen == null) {
                Toast.makeText(this, "这台设备没有可用相机",
                        Toast.LENGTH_LONG).show();
                denied();
                return;
            }
            cameraId = chosen;
            Size size = pickSize(cm, chosen);
            reader = ImageReader.newInstance(size.getWidth(),
                    size.getHeight(), ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(
                    new ImageReader.OnImageAvailableListener() {
                @Override
                public void onImageAvailable(ImageReader r) {
                    onFrame(r);
                }
            }, bgHandler);
            cm.openCamera(chosen, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice d) {
                    camera = d;
                    startPreview();
                }
                @Override
                public void onDisconnected(CameraDevice d) {
                    d.close();
                    camera = null;
                }
                @Override
                public void onError(CameraDevice d, int error) {
                    d.close();
                    camera = null;
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(QrScanActivity.this,
                                    "相机打开失败，可改用文件或粘贴备份码导入",
                                    Toast.LENGTH_LONG).show();
                            denied();
                        }
                    });
                }
            }, bgHandler);
        } catch (CameraAccessException | SecurityException e) {
            Toast.makeText(this, "相机打开失败：" + e.getMessage(),
                    Toast.LENGTH_LONG).show();
            denied();
        }
    }

    private Size pickSize(CameraManager cm, String id)
            throws CameraAccessException {
        CameraCharacteristics ch = cm.getCameraCharacteristics(id);
        android.hardware.camera2.params.StreamConfigurationMap map = ch.get(
                CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Size best = new Size(1280, 720);
        if (map != null) {
            Size[] sizes = map.getOutputSizes(ImageFormat.YUV_420_888);
            if (sizes != null) {
                int bestScore = Integer.MAX_VALUE;
                for (Size s : sizes) {
                    int score = Math.abs(s.getWidth() - 1280)
                            + Math.abs(s.getHeight() - 720);
                    if (s.getWidth() >= 640 && score < bestScore) {
                        bestScore = score;
                        best = s;
                    }
                }
            }
        }
        return best;
    }

    private void startPreview() {
        if (camera == null || !preview.isAvailable()) return;
        try {
            SurfaceTexture st = preview.getSurfaceTexture();
            Surface surface = new Surface(st);
            final CaptureRequest.Builder req = camera.createCaptureRequest(
                    CameraDevice.TEMPLATE_PREVIEW);
            req.addTarget(surface);
            if (reader != null) req.addTarget(reader.getSurface());
            req.set(CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            req.set(CaptureRequest.FLASH_MODE, torchOn
                    ? CaptureRequest.FLASH_MODE_TORCH
                    : CaptureRequest.FLASH_MODE_OFF);
            camera.createCaptureSession(
                    Arrays.asList(surface, reader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(CameraCaptureSession s) {
                    session = s;
                    try {
                        s.setRepeatingRequest(req.build(), null, bgHandler);
                    } catch (CameraAccessException ignored) { }
                }
                @Override
                public void onConfigureFailed(CameraCaptureSession s) { }
            }, bgHandler);
        } catch (CameraAccessException ignored) { }
    }

    private void closeCamera() {
        try {
            if (session != null) { session.close(); session = null; }
        } catch (Exception ignored) { }
        try {
            if (camera != null) { camera.close(); camera = null; }
        } catch (Exception ignored) { }
        try {
            if (reader != null) { reader.close(); reader = null; }
        } catch (Exception ignored) { }
    }

    private void onFrame(ImageReader r) {
        Image image;
        try {
            image = r.acquireLatestImage();
        } catch (Exception e) {
            return;
        }
        if (image == null) return;
        try {
            if (done || decoding) return;
            decoding = true;
            int w = image.getWidth(), h = image.getHeight();
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            int rowStride = plane.getRowStride();
            byte[] yuv = new byte[rowStride * h];
            buf.get(yuv, 0, Math.min(yuv.length, buf.remaining()));
            String text = decode(yuv, w, h, rowStride);
            if (text != null && !text.isEmpty()) {
                done = true;
                onDecoded(text);
            }
        } catch (Exception ignored) {
        } finally {
            decoding = false;
            image.close();
        }
    }

    private String decode(byte[] yuv, int w, int h, int rowStride) {
        // PlanarYUVLuminanceSource expects tightly packed rows; repack
        // when the camera pads rows, and crop to the center square that
        // matches the scan frame for speed and accuracy.
        byte[] data = yuv;
        int dataWidth = w;
        if (rowStride != w) {
            data = new byte[w * h];
            for (int y = 0; y < h; y++) {
                System.arraycopy(yuv, y * rowStride, data, y * w, w);
            }
        }
        int side = Math.min(w, h);
        int left = (w - side) / 2, top = (h - side) / 2;
        Map<DecodeHintType, Object> hints =
                new EnumMap<DecodeHintType, Object>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        hints.put(DecodeHintType.POSSIBLE_FORMATS,
                Collections.singletonList(
                        com.google.zxing.BarcodeFormat.QR_CODE));
        QRCodeReader reader = new QRCodeReader();
        // Center crop first, then the full frame as a fallback.
        int[][] crops = {{left, top, side, side}, {0, 0, w, h}};
        for (int[] crop : crops) {
            try {
                PlanarYUVLuminanceSource src = new PlanarYUVLuminanceSource(
                        data, dataWidth, h, crop[0], crop[1],
                        crop[2], crop[3], false);
                BinaryBitmap bitmap = new BinaryBitmap(
                        new HybridBinarizer(src));
                Result result = reader.decode(bitmap, hints);
                if (result != null && result.getText() != null) {
                    return result.getText();
                }
            } catch (Exception ignored) {
                reader.reset();
            }
        }
        return null;
    }

    private void onDecoded(final String text) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    Vibrator v = (Vibrator)
                            getSystemService(Context.VIBRATOR_SERVICE);
                    if (v != null) v.vibrate(80);
                } catch (Exception ignored) { }
                Intent i = new Intent();
                i.putExtra("SCAN_RESULT", text);
                setResult(RESULT_OK, i);
                finish();
            }
        });
    }
}
