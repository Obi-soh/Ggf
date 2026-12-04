package com.obi.skyhunter;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/** Lightweight Canvas game world. Game logic and drawing share the UI/render thread. */
final class SkyGameView extends View {
    interface StatsListener { void onStats(int shots, int hits); }
    private static final int MAX_BIRDS = 6;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cloudPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint birdPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint effectPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random random = new Random();
    private final List<Bird> birds = new ArrayList<>();
    private final List<Feather> feathers = new ArrayList<>();
    private final List<Cloud> clouds = new ArrayList<>();
    private final StatsListener statsListener;
    private float cursorX = 0.5f, cursorY = 0.5f;
    private float aimSensitivity = 1.45f;
    private float smoothX = 0.5f, smoothY = 0.5f;
    private boolean invertX, handDetected, aiming, paused;
    private long lastFrameNs, nextSpawnMs, flashUntilMs, lastStatsMs, lastTrackingAtMs, lastAimAtMs;
    private int shots, hits;
    private float widthPx, heightPx;

    SkyGameView(Context context, float sensitivity, boolean invertX, StatsListener listener) {
        super(context);
        this.aimSensitivity = sensitivity;
        this.invertX = invertX;
        this.statsListener = listener;
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        for (int i = 0; i < 5; i++) clouds.add(new Cloud(i * 0.23f, 0.13f + (i % 2) * 0.15f, 0.8f + i * 0.12f));
        setFocusable(true);
    }

    void updateTracking(HandTracker.TrackingState state) {
        handDetected = state.handDetected;
        aiming = state.handDetected && state.aiming;
        lastTrackingAtMs = SystemClock.elapsedRealtime();
        if (aiming) {
            lastAimAtMs = lastTrackingAtMs;
            float x = invertX ? 1f - state.x : state.x;
            float safeX = clamp((x - 0.08f) / 0.84f, 0f, 1f);
            float safeY = clamp((state.y - 0.08f) / 0.84f, 0f, 1f);
            float targetX = clamp(0.5f + (safeX - 0.5f) * aimSensitivity, 0.025f, 0.975f);
            float targetY = clamp(0.5f + (safeY - 0.5f) * aimSensitivity, 0.04f, 0.96f);
            float dx = targetX - smoothX, dy = targetY - smoothY;
            if (Math.abs(dx) > 0.004f) smoothX += 0.32f * dx;
            if (Math.abs(dy) > 0.004f) smoothY += 0.32f * dy;
            cursorX = smoothX; cursorY = smoothY;
        }
        postInvalidateOnAnimation();
    }

    void setInvertX(boolean invert) { invertX = invert; }
    void setSensitivity(float sensitivity) { aimSensitivity = clamp(sensitivity, 0.7f, 2.2f); }
    boolean canShoot(long nowMs) {
        return !paused && handDetected && aiming && SystemClock.elapsedRealtime() - lastTrackingAtMs < 650;
    }
    boolean isHandDetected() { return handDetected; }
    boolean isAiming() { return aiming; }
    void togglePause() { paused = !paused; lastFrameNs = 0L; invalidate(); }
    boolean isPaused() { return paused; }
    int getShots() { return shots; }
    int getHits() { return hits; }

    boolean shoot(long nowMs) {
        if (!canShoot(nowMs)) return false;
        shots++;
        flashUntilMs = nowMs + 150;
        float sx = cursorX * widthPx, sy = cursorY * heightPx;
        Bird target = null;
        float nearest = Float.MAX_VALUE;
        for (Bird bird : birds) {
            float dx = sx - bird.x, dy = sy - bird.y;
            float radius = bird.hitRadius();
            float d2 = dx * dx + dy * dy;
            if (d2 <= radius * radius && d2 < nearest) { target = bird; nearest = d2; }
        }
        if (target != null) {
            target.alive = false;
            hits++;
            for (int i = 0; i < 7; i++) feathers.add(new Feather(target.x, target.y, random.nextFloat() * 6.28f));
        }
        if (statsListener != null) statsListener.onStats(shots, hits);
        invalidate();
        return true;
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        widthPx = w; heightPx = h;
        if (birds.isEmpty() && w > 0 && h > 0) {
            addBird(-1, 0.26f); addBird(1, 0.50f); addBird(-1, 0.72f);
        }
        nextSpawnMs = System.currentTimeMillis() + 1100L;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (widthPx <= 0 || heightPx <= 0) { widthPx = getWidth(); heightPx = getHeight(); }
        long now = System.currentTimeMillis();
        float dt = lastFrameNs == 0 ? 0.016f : Math.min(0.045f, (System.nanoTime() - lastFrameNs) / 1_000_000_000f);
        lastFrameNs = System.nanoTime();
        drawSky(canvas, now);
        if (!paused) {
            updateClouds(dt);
            updateBirds(dt, now);
            updateFeathers(dt);
        }
        drawBirds(canvas, now);
        drawFeathers(canvas);
        drawReticle(canvas, now);
        if (now < flashUntilMs) drawShotFlash(canvas, now);
        if (paused) drawPause(canvas);
        if (statsListener != null && now - lastStatsMs > 250) { lastStatsMs = now; statsListener.onStats(shots, hits); }
        if (isAttachedToWindow()) postInvalidateDelayed(16);
    }

    private void drawSky(Canvas canvas, long now) {
        paint.setShader(new android.graphics.LinearGradient(0, 0, 0, heightPx,
                Color.rgb(105, 196, 246), Color.rgb(202, 235, 255), Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, widthPx, heightPx, paint); paint.setShader(null);
        for (Cloud cloud : clouds) {
            float x = cloud.x * widthPx, y = cloud.y * heightPx, s = cloud.scale * Math.min(widthPx, heightPx) * 0.13f;
            cloudPaint.setColor(Color.argb(168, 255, 255, 255)); cloudPaint.setStyle(Paint.Style.FILL);
            canvas.drawOval(x - s, y, x + s, y + s * 0.45f, cloudPaint);
            canvas.drawCircle(x - s * 0.38f, y - s * 0.05f, s * 0.37f, cloudPaint);
            canvas.drawCircle(x + s * 0.02f, y - s * 0.22f, s * 0.47f, cloudPaint);
            canvas.drawCircle(x + s * 0.42f, y - s * 0.05f, s * 0.34f, cloudPaint);
        }
    }

    private void updateClouds(float dt) {
        for (Cloud cloud : clouds) {
            cloud.x += dt * 0.012f * cloud.scale;
            if (cloud.x > 1.3f) cloud.x = -0.25f;
        }
    }

    private void updateBirds(float dt, long now) {
        if (birds.size() < MAX_BIRDS && now >= nextSpawnMs) {
            boolean fromLeft = random.nextBoolean();
            float y = 0.18f + random.nextFloat() * 0.65f;
            boolean spaced = true;
            for (Bird b : birds) if (Math.abs(y * heightPx - b.y) < heightPx * 0.12f) { spaced = false; break; }
            if (spaced || birds.isEmpty()) addBird(fromLeft ? 1 : -1, y);
            nextSpawnMs = now + 1250 + random.nextInt(1900);
        }
        Iterator<Bird> iterator = birds.iterator();
        while (iterator.hasNext()) {
            Bird b = iterator.next();
            if (!b.alive) { iterator.remove(); continue; }
            b.x += b.vx * dt; b.y += (float)Math.sin(now / 830.0 + b.phase) * b.drift * dt;
            if (b.x < -b.size * 2 || b.x > widthPx + b.size * 2) iterator.remove();
        }
    }

    private void addBird(int direction, float yFraction) {
        float size = Math.min(widthPx, heightPx) * (0.035f + random.nextFloat() * 0.018f);
        float speed = widthPx * (0.13f + random.nextFloat() * 0.12f);
        float x = direction > 0 ? -size * 2 : widthPx + size * 2;
        birds.add(new Bird(x, yFraction * heightPx, size, direction * speed, direction, random.nextFloat() * 7f));
    }

    private void drawBirds(Canvas canvas, long now) {
        for (Bird bird : birds) {
            canvas.save(); canvas.translate(bird.x, bird.y); canvas.scale(bird.direction, 1f);
            birdPaint.setColor(bird.color); birdPaint.setStrokeWidth(Math.max(2.5f, bird.size * 0.14f));
            birdPaint.setStrokeCap(Paint.Cap.ROUND); birdPaint.setStrokeJoin(Paint.Join.ROUND);
            birdPaint.setStyle(Paint.Style.FILL);
            canvas.drawOval(-bird.size * 0.48f, -bird.size * 0.12f, bird.size * 0.48f, bird.size * 0.16f, birdPaint);
            canvas.drawCircle(bird.size * 0.45f, -bird.size * 0.13f, bird.size * 0.16f, birdPaint);
            Path beak = new Path(); beak.moveTo(bird.size * 0.55f, -bird.size * 0.18f);
            beak.lineTo(bird.size * 0.82f, -bird.size * 0.12f); beak.lineTo(bird.size * 0.55f, -bird.size * 0.04f); beak.close();
            canvas.drawPath(beak, birdPaint);
            float wing = (float)Math.sin(now / 95.0 + bird.phase) * bird.size * 0.68f;
            birdPaint.setStyle(Paint.Style.STROKE);
            Path wings = new Path(); wings.moveTo(-bird.size * 0.05f, -bird.size * 0.02f);
            wings.quadTo(-bird.size * 0.05f, -bird.size * 0.42f - wing, -bird.size * 0.58f, -bird.size * 0.32f - wing * 0.25f);
            wings.moveTo(-bird.size * 0.05f, 0);
            wings.quadTo(-bird.size * 0.05f, bird.size * 0.35f + wing * 0.25f, -bird.size * 0.58f, bird.size * 0.27f + wing * 0.2f);
            canvas.drawPath(wings, birdPaint); canvas.restore();
        }
    }

    private void drawReticle(Canvas canvas, long now) {
        if (paused) return;
        long sinceAimMs = SystemClock.elapsedRealtime() - lastAimAtMs;
        float alpha = aiming ? 1f : clamp(1f - sinceAimMs / 420f, 0f, 1f);
        if (alpha <= 0f) return;
        float x = cursorX * widthPx, y = cursorY * heightPx, r = Math.min(widthPx, heightPx) * 0.024f;
        paint.setColor(Color.WHITE); paint.setAlpha((int)(255f * alpha));
        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(3.5f);
        canvas.drawCircle(x, y, r, paint); canvas.drawLine(x - r * 1.8f, y, x - r * 0.7f, y, paint);
        canvas.drawLine(x + r * 0.7f, y, x + r * 1.8f, y, paint); canvas.drawLine(x, y - r * 1.8f, x, y - r * 0.7f, paint);
        canvas.drawLine(x, y + r * 0.7f, x, y + r * 1.8f, paint);
        paint.setAlpha(255); paint.setStyle(Paint.Style.FILL);
    }

    private void drawShotFlash(Canvas canvas, long now) {
        float x = cursorX * widthPx, y = cursorY * heightPx;
        float alpha = Math.max(0f, (flashUntilMs - now) / 150f);
        paint.setShader(new RadialGradient(x, y, Math.min(widthPx, heightPx) * 0.055f,
                new int[]{Color.argb((int)(210 * alpha), 255, 255, 226), Color.TRANSPARENT}, null, Shader.TileMode.CLAMP));
        canvas.drawCircle(x, y, Math.min(widthPx, heightPx) * 0.06f, paint); paint.setShader(null);
    }

    private void updateFeathers(float dt) {
        Iterator<Feather> it = feathers.iterator();
        while (it.hasNext()) {
            Feather f = it.next(); f.life -= dt; f.x += f.vx * dt; f.y += f.vy * dt; f.vy += 38f * dt;
            if (f.life <= 0) it.remove();
        }
    }

    private void drawFeathers(Canvas canvas) {
        for (Feather f : feathers) {
            effectPaint.setColor(Color.argb((int)(255 * Math.max(0, f.life / 0.75f)), 255, 250, 232));
            effectPaint.setStrokeWidth(Math.max(2f, Math.min(widthPx, heightPx) * 0.004f));
            canvas.save(); canvas.rotate((float)Math.toDegrees(f.rotation), f.x, f.y);
            canvas.drawLine(f.x, f.y, f.x + f.length, f.y - f.length * 0.25f, effectPaint); canvas.restore();
        }
    }

    private void drawPause(Canvas canvas) {
        paint.setColor(0x99052238); canvas.drawRect(0, 0, widthPx, heightPx, paint);
        paint.setColor(Color.WHITE); paint.setTextAlign(Paint.Align.CENTER); paint.setTextSize(Math.min(widthPx, heightPx) * 0.07f);
        canvas.drawText("PAUSED", widthPx / 2, heightPx / 2, paint); paint.setTextAlign(Paint.Align.LEFT);
    }

    private float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    private static final class Bird {
        float x, y, size, vx, drift, phase; int direction, color; boolean alive = true;
        Bird(float x, float y, float size, float vx, int direction, float phase) {
            this.x = x; this.y = y; this.size = size; this.vx = vx; this.direction = direction; this.phase = phase;
            this.drift = size * 0.24f; this.color = new int[]{Color.rgb(35,45,55), Color.rgb(75,57,42), Color.rgb(45,57,66)}[new Random().nextInt(3)];
        }
        float hitRadius() { return size * 0.70f; }
    }
    private static final class Cloud { float x, y, scale; Cloud(float x, float y, float scale) { this.x=x; this.y=y; this.scale=scale; } }
    private static final class Feather {
        float x,y,vx,vy,life=0.75f,length,rotation;
        Feather(float x,float y,float angle) { this.x=x; this.y=y; vx=(float)Math.cos(angle)*48f; vy=(float)Math.sin(angle)*48f-28f; length=8f+new Random().nextFloat()*9f; rotation=angle; }
    }
}
