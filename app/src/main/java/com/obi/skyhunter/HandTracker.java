package com.obi.skyhunter;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import androidx.camera.core.ImageProxy;
import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult;
import java.nio.ByteBuffer;
import java.util.List;

/** MediaPipe hand tracking performed synchronously on the CameraX analysis executor. */
final class HandTracker implements AutoCloseable {
    interface Listener { void onTracking(TrackingState state); void onTrackingError(String message); }

    static final class TrackingState {
        final boolean handDetected, aiming, thumbFire;
        final float x, y;
        final long timestampMs;
        TrackingState(boolean handDetected, boolean aiming, boolean thumbFire, float x, float y, long timestampMs) {
            this.handDetected = handDetected;
            this.aiming = aiming;
            this.thumbFire = thumbFire;
            this.x = x;
            this.y = y;
            this.timestampMs = timestampMs;
        }
    }

    private final HandLandmarker landmarker;
    private final Listener listener;
    private int aimFrames, releaseFrames;
    private boolean stableAim, closed;
    private boolean thumbBaselineSet, thumbTriggerArmed;
    private float thumbBaseWrist, thumbBaseMiddle;
    private float filteredX = 0.5f, filteredY = 0.5f;
    private long lastTimestampMs;

    HandTracker(Context context, Listener listener) {
        this.listener = listener;
        try {
            BaseOptions base = BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build();
            HandLandmarker.HandLandmarkerOptions options = HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(base).setRunningMode(RunningMode.VIDEO).setNumHands(1)
                    .setMinHandDetectionConfidence(0.55f).setMinHandPresenceConfidence(0.50f)
                    .setMinTrackingConfidence(0.55f).build();
            landmarker = HandLandmarker.createFromOptions(context, options);
        } catch (Exception e) {
            throw new IllegalStateException("تعذر تهيئة MediaPipe Hand Landmarker: " + e.getMessage(), e);
        }
    }

    void analyze(ImageProxy proxy) {
        Bitmap source = null, upright = null;
        MPImage image = null;
        try {
            source = rgbaToBitmap(proxy);
            upright = makeUprightMirrored(source, proxy.getImageInfo().getRotationDegrees());
            long time = proxy.getImageInfo().getTimestamp() / 1_000_000L;
            if (time <= lastTimestampMs) time = lastTimestampMs + 1;
            lastTimestampMs = time;
            image = new BitmapImageBuilder(upright).build();
            consumeResult(landmarker.detectForVideo(image, time), time);
        } catch (Exception e) {
            if (!closed) listener.onTrackingError(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        } finally {
            if (image != null) image.close();
            if (upright != null && upright != source) upright.recycle();
            if (source != null) source.recycle();
            proxy.close();
        }
    }

    private Bitmap rgbaToBitmap(ImageProxy proxy) {
        ImageProxy.PlaneProxy plane = proxy.getPlanes()[0];
        ByteBuffer bytes = plane.getBuffer().duplicate();
        int width = proxy.getWidth(), height = proxy.getHeight();
        int rowStride = plane.getRowStride(), pixelStride = plane.getPixelStride();
        int[] pixels = new int[width * height];
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            int i = y * rowStride + x * pixelStride;
            int r = bytes.get(i) & 255, g = bytes.get(i + 1) & 255, b = bytes.get(i + 2) & 255;
            int a = pixelStride >= 4 ? bytes.get(i + 3) & 255 : 255;
            pixels[y * width + x] = (a << 24) | (r << 16) | (g << 8) | b;
        }
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
        return bitmap;
    }

    private Bitmap makeUprightMirrored(Bitmap input, int degrees) {
        Matrix rotation = new Matrix(); rotation.postRotate(degrees);
        Bitmap rotated = Bitmap.createBitmap(input, 0, 0, input.getWidth(), input.getHeight(), rotation, true);
        Matrix mirror = new Matrix(); mirror.setScale(-1f, 1f, rotated.getWidth() / 2f, rotated.getHeight() / 2f);
        Bitmap output = Bitmap.createBitmap(rotated, 0, 0, rotated.getWidth(), rotated.getHeight(), mirror, true);
        if (rotated != input && rotated != output) rotated.recycle();
        return output;
    }

    private void consumeResult(HandLandmarkerResult result, long time) {
        List<List<NormalizedLandmark>> hands = result.landmarks();
        if (hands == null || hands.isEmpty() || hands.get(0).size() < 21) {
            aimFrames = 0; releaseFrames++;
            if (releaseFrames >= 3) stableAim = false;
            thumbBaselineSet = false; thumbTriggerArmed = false;
            listener.onTracking(new TrackingState(false, false, false, filteredX, filteredY, time));
            return;
        }
        List<NormalizedLandmark> p = hands.get(0);
        if (isTwoFingerAimGesture(p)) { aimFrames++; releaseFrames = 0; if (aimFrames >= 4) stableAim = true; }
        else { releaseFrames++; aimFrames = 0; if (releaseFrames >= 4) stableAim = false; }

        // Landmarker coordinates are already in the mirrored selfie frame. The cursor follows the middle fingertip (12).
        float x = clamp(p.get(12).x(), 0.06f, 0.94f), y = clamp(p.get(12).y(), 0.06f, 0.94f);
        filteredX += 0.24f * (x - filteredX); filteredY += 0.24f * (y - filteredY);

        boolean thumbFire = false;
        if (stableAim) {
            float palm = Math.max(distance(p.get(0), p.get(9)), 0.025f);
            float thumbToWrist = distance(p.get(4), p.get(0)) / palm;
            float thumbToMiddleBase = distance(p.get(4), p.get(9)) / palm;
            if (!thumbBaselineSet) {
                thumbBaseWrist = thumbToWrist;
                thumbBaseMiddle = thumbToMiddleBase;
                thumbBaselineSet = true;
                thumbTriggerArmed = true;
            } else {
                float movement = (float) Math.hypot(thumbToWrist - thumbBaseWrist,
                        thumbToMiddleBase - thumbBaseMiddle);
                if (thumbTriggerArmed && movement >= 0.18f) {
                    // One shot per thumb flick; return near the starting position to re-arm.
                    thumbFire = true;
                    thumbTriggerArmed = false;
                } else if (!thumbTriggerArmed && movement <= 0.065f) {
                    thumbBaseWrist = thumbToWrist;
                    thumbBaseMiddle = thumbToMiddleBase;
                    thumbTriggerArmed = true;
                }
            }
        } else {
            thumbBaselineSet = false;
            thumbTriggerArmed = false;
        }
        listener.onTracking(new TrackingState(true, stableAim, thumbFire, filteredX, filteredY, time));
    }

    /** Require index and middle extended, with ring and little fingers folded; thumb remains free for firing. */
    private boolean isTwoFingerAimGesture(List<NormalizedLandmark> p) {
        float palm = distance(p.get(0), p.get(9));
        if (palm < 0.02f) return false;
        boolean index = isFingerExtended(p, 8, 6, 5);
        boolean middle = isFingerExtended(p, 12, 10, 9);
        boolean ringFolded = isFingerFolded(p, 16, 14);
        boolean littleFolded = isFingerFolded(p, 20, 18);
        return index && middle && ringFolded && littleFolded;
    }

    private boolean isFingerExtended(List<NormalizedLandmark> p, int tip, int pip, int mcp) {
        return distance(p.get(tip), p.get(0)) > distance(p.get(pip), p.get(0)) * 1.08f
                && distance(p.get(tip), p.get(mcp)) > distance(p.get(pip), p.get(mcp)) * 1.12f;
    }

    private boolean isFingerFolded(List<NormalizedLandmark> p, int tip, int pip) {
        return distance(p.get(tip), p.get(0)) < distance(p.get(pip), p.get(0)) * 1.18f;
    }

    private float distance(NormalizedLandmark a, NormalizedLandmark b) {
        float x = a.x() - b.x(), y = a.y() - b.y(), z = a.z() - b.z();
        return (float) Math.sqrt(x * x + y * y + z * z);
    }
    private float clamp(float v, float min, float max) { return Math.max(min, Math.min(max, v)); }
    @Override public void close() { closed = true; landmarker.close(); }
}
