package com.tarjoman.farsi;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/**
 * Transparent trampoline Activity that requests Android MediaProjection permission
 * for either:
 *  - mode="screen": captures a single crisp screenshot for FloatingService
 *  - mode="audio": hands the MediaProjection token to FloatingService for crystal-clear
 *                  Android 10+ Internal System Audio Capture (AudioPlaybackCapture)!
 */
public class ScreenCaptureActivity extends Activity {

    public static final String EXTRA_MODE = "mode";
    public static final String MODE_SCREEN = "screen";
    public static final String MODE_AUDIO = "audio";

    private static final int REQ_MEDIA_PROJECTION = 8801;

    private String mode = MODE_SCREEN;
    private MediaProjectionManager mpm;
    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean captured = false;
    private boolean handedOffProjection = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getIntent() != null && getIntent().hasExtra(EXTRA_MODE)) {
            mode = getIntent().getStringExtra(EXTRA_MODE);
            if (mode == null) mode = MODE_SCREEN;
        }
        mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (mpm == null) {
            notifyCancelled();
            finish();
            return;
        }
        try {
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_MEDIA_PROJECTION);
        } catch (Exception e) {
            notifyCancelled();
            finish();
        }
    }

    private void notifyCancelled() {
        if (MODE_AUDIO.equals(mode)) {
            FloatingService.onAudioProjectionCancelled();
        } else {
            FloatingService.onScreenCaptureCancelled();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_MEDIA_PROJECTION) return;
        if (resultCode != RESULT_OK || data == null) {
            notifyCancelled();
            finish();
            return;
        }

        if (MODE_AUDIO.equals(mode)) {
            try {
                FloatingService.promoteForMediaProjection();
                MediaProjection mp = mpm.getMediaProjection(resultCode, data);
                if (mp != null) {
                    handedOffProjection = true;
                    FloatingService.onAudioProjectionReady(mp);
                } else {
                    FloatingService.onAudioProjectionCancelled();
                }
            } catch (Exception e) {
                FloatingService.onAudioProjectionCancelled();
            }
            finish();
            return;
        }

        // Screen mode: wait 420ms so the system permission dialog fully animates away before grabbing frame!
        final int rc = resultCode;
        final Intent intentData = data;
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                captureOnce(rc, intentData);
            }
        }, 420);
    }

    private void captureOnce(int resultCode, Intent data) {
        try {
            FloatingService.promoteForMediaProjection();
            projection = mpm.getMediaProjection(resultCode, data);
            if (projection == null) {
                FloatingService.onScreenCaptureCancelled();
                finish();
                return;
            }

            DisplayMetrics dm = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            final int w = Math.max(360, dm.widthPixels / 2);
            final int h = Math.max(640, dm.heightPixels / 2);
            final int dpi = dm.densityDpi;

            imageReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
            virtualDisplay = projection.createVirtualDisplay(
                "TarjomanCapture",
                w, h, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.getSurface(),
                null,
                handler
            );

            imageReader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override
                public void onImageAvailable(ImageReader reader) {
                    if (captured) return;
                    Image img = null;
                    try {
                        img = reader.acquireLatestImage();
                        if (img == null) return;
                        captured = true;

                        Image.Plane[] planes = img.getPlanes();
                        ByteBuffer buf = planes[0].getBuffer();
                        int pixelStride = planes[0].getPixelStride();
                        int rowStride = planes[0].getRowStride();
                        int rowPadding = rowStride - pixelStride * w;

                        Bitmap bmp = Bitmap.createBitmap(w + rowPadding / pixelStride, h, Bitmap.Config.ARGB_8888);
                        bmp.copyPixelsFromBuffer(buf);
                        Bitmap cropped = Bitmap.createBitmap(bmp, 0, 0, w, h);
                        bmp.recycle();

                        ByteArrayOutputStream bos = new ByteArrayOutputStream();
                        cropped.compress(Bitmap.CompressFormat.JPEG, 85, bos);
                        cropped.recycle();
                        final byte[] jpeg = bos.toByteArray();

                        cleanup();
                        FloatingService.onScreenCaptured(jpeg);
                        finish();
                    } catch (Exception e) {
                        cleanup();
                        FloatingService.onScreenCaptureCancelled();
                        finish();
                    } finally {
                        if (img != null) img.close();
                    }
                }
            }, handler);

            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!captured) {
                        cleanup();
                        FloatingService.onScreenCaptureCancelled();
                        Toast.makeText(ScreenCaptureActivity.this, "تعذّر التقاط الشاشة", Toast.LENGTH_SHORT).show();
                        finish();
                    }
                }
            }, 3000);
        } catch (Exception e) {
            cleanup();
            FloatingService.onScreenCaptureCancelled();
            Toast.makeText(this, "خطأ في التقاط الشاشة: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private void cleanup() {
        try { if (imageReader != null) { imageReader.setOnImageAvailableListener(null, null); imageReader.close(); } } catch (Exception ignored) {}
        try { if (virtualDisplay != null) virtualDisplay.release(); } catch (Exception ignored) {}
        if (!handedOffProjection) {
            try { if (projection != null) projection.stop(); } catch (Exception ignored) {}
        }
        imageReader = null;
        virtualDisplay = null;
        projection = null;
    }

    @Override
    protected void onDestroy() {
        cleanup();
        super.onDestroy();
    }
}
