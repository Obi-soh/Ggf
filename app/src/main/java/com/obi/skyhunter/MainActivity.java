package com.obi.skyhunter;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.media.AudioAttributes;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.media.SoundPool;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** SKY HUNTER: front-camera gesture aiming with spoken firing. */
public final class MainActivity extends AppCompatActivity implements HandTracker.Listener, SkyGameView.StatsListener {
    private static final int PERMISSION_REQUEST = 72;
    private static final String PREFS = "sky_hunter_settings";
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService analysisExecutor;
    private ProcessCameraProvider cameraProvider;
    private HandTracker tracker;
    private PreviewView previewView;
    private FrameLayout root;
    private TextView calibrationStatus, gameStatus, hud;
    private Button startButton;
    private CalibrationAimOverlay calibrationAimOverlay;
    private SkyGameView gameView;
    private SpeechRecognizer speechRecognizer;
    private SoundPool soundPool;
    private int shotSoundId, hitSoundId;
    private boolean shotSoundLoaded, hitSoundLoaded;
    private boolean voiceActive, cameraReady, inCalibration, inGame, localVoice;
    private long lastShotAtMs;
    private int voiceErrorCount;
    private float sensitivity;
    private boolean invertX;
    private SharedPreferences preferences;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        preferences = getSharedPreferences(PREFS, MODE_PRIVATE);
        sensitivity = preferences.getFloat("sensitivity", 1.45f);
        invertX = preferences.getBoolean("invert_x", false);
        initSoundEffects();
        showHome();
    }

    private void initSoundEffects() {
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        soundPool = new SoundPool.Builder().setMaxStreams(4).setAudioAttributes(attributes).build();
        soundPool.setOnLoadCompleteListener((pool, sampleId, status) -> {
            if (status != 0) return;
            if (sampleId == shotSoundId) shotSoundLoaded = true;
            if (sampleId == hitSoundId) hitSoundLoaded = true;
        });
        shotSoundId = soundPool.load(this, R.raw.shot_pop, 1);
        hitSoundId = soundPool.load(this, R.raw.hit_chime, 1);
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private TextView label(String text, float size, int color) {
        TextView view = new TextView(this);
        view.setText(text); view.setTextSize(size); view.setTextColor(color);
        view.setGravity(Gravity.CENTER); view.setFontFeatureSettings("kern");
        return view;
    }

    private Button button(String text) {
        Button button = new Button(this);
        button.setText(text); button.setTextColor(Color.WHITE); button.setTextSize(16);
        button.setAllCaps(false); button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(18, 92, 132)));
        return button;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL); layout.setGravity(Gravity.CENTER);
        layout.setPadding(dp(24), dp(20), dp(24), dp(20));
        layout.setBackgroundColor(Color.rgb(15, 52, 78));
        return layout;
    }

    private void showHome() {
        stopSpeech(); stopCamera(); inGame = false; inCalibration = false;
        LinearLayout page = column();
        TextView title = label("SKY HUNTER", 34, Color.WHITE);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        page.addView(title, new LinearLayout.LayoutParams(-1, dp(90)));
        page.addView(label("لعبة تصويب باليد والصوت\nنسخة Android 1.0", 18, Color.rgb(210, 237, 255)),
                new LinearLayout.LayoutParams(-1, dp(90)));
        TextView message = label("وجّه بالسبابة والوسطى، وحرّك الإبهام أو قل «طااخ» أو «بام» لإطلاق النار. لا حاجة للمس الشاشة أثناء اللعب.", 16, Color.WHITE);
        page.addView(message, new LinearLayout.LayoutParams(-1, dp(118)));
        Button play = button("ابدأ المعايرة");
        page.addView(play, new LinearLayout.LayoutParams(-1, dp(60)));
        play.setOnClickListener(v -> requestPermissionsThenCalibrate());
        page.addView(label("يلزم السماح للكاميرا والميكروفون. قد يحتاج التعرّف الصوتي إلى اتصال حسب خدمة Android المتاحة على جهازك.",
                13, Color.rgb(192, 220, 235)), new LinearLayout.LayoutParams(-1, dp(100)));
        setContentView(page);
    }

    private void requestPermissionsThenCalibrate() {
        ArrayList<String> needed = new ArrayList<>();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            needed.add(Manifest.permission.CAMERA);
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            needed.add(Manifest.permission.RECORD_AUDIO);
        if (!needed.isEmpty()) ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), PERMISSION_REQUEST);
        else showCalibration();
    }

    private void showCalibration() {
        inGame = false; inCalibration = true; cameraReady = false;
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = column(); page.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        scroll.addView(page);
        TextView title = label("المعايرة", 25, Color.WHITE); title.setTypeface(null, Typeface.BOLD);
        page.addView(title, new LinearLayout.LayoutParams(-1, dp(54)));
        page.addView(label("1. ضع الهاتف أمامك وأظهر يدك للكاميرا الأمامية.\n2. مدّ السبابة والوسطى معًا، واطوِ البنصر والخنصر.\n3. وجّه بتحريك الوسطى؛ المؤشر يتبع طرفها.\n4. حرّك الإبهام بعيدًا عن وضع البداية ثم أعده لإطلاق طلقة أخرى.\n5. أو قل «طااخ» أو «بام» أثناء التصويب.\n6. ابدأ اللعب بعد ظهور الإشارة في حالة التصويب.",
                15, Color.WHITE), new LinearLayout.LayoutParams(-1, dp(190)));
        previewView = new PreviewView(this);
        previewView.setScaleType(PreviewView.ScaleType.FILL_CENTER);
        previewView.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        previewView.setBackgroundColor(Color.BLACK);
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(dp(232), dp(174));
        previewParams.gravity = Gravity.CENTER;
        FrameLayout cameraPreview = new FrameLayout(this);
        cameraPreview.addView(previewView, new FrameLayout.LayoutParams(-1, -1));
        calibrationAimOverlay = new CalibrationAimOverlay(this);
        cameraPreview.addView(calibrationAimOverlay, new FrameLayout.LayoutParams(-1, -1));
        page.addView(cameraPreview, previewParams);
        calibrationStatus = label("الكاميرا: جارٍ التشغيل…\nاليد: غير مكتشفة   |   الإشارة: غير فعالة", 15, Color.WHITE);
        page.addView(calibrationStatus, new LinearLayout.LayoutParams(-1, dp(64)));

        page.addView(label("حساسية التصويب", 15, Color.WHITE), new LinearLayout.LayoutParams(-1, dp(30)));
        SeekBar seek = new SeekBar(this); seek.setMax(15); seek.setProgress(Math.round((sensitivity - 0.7f) * 10));
        page.addView(seek, new LinearLayout.LayoutParams(-1, dp(44)));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean user) {
                sensitivity = 0.7f + progress / 10f;
                preferences.edit().putFloat("sensitivity", sensitivity).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        Switch reverse = new Switch(this); reverse.setText("عكس حركة اليمين واليسار"); reverse.setTextColor(Color.WHITE);
        reverse.setGravity(Gravity.CENTER_VERTICAL); reverse.setChecked(invertX);
        page.addView(reverse, new LinearLayout.LayoutParams(-1, dp(50)));
        reverse.setOnCheckedChangeListener((buttonView, checked) -> {
            invertX = checked; preferences.edit().putBoolean("invert_x", checked).apply();
        });
        startButton = button("ابدأ اللعب"); startButton.setEnabled(false); startButton.setAlpha(0.5f);
        page.addView(startButton, new LinearLayout.LayoutParams(-1, dp(56)));
        startButton.setOnClickListener(v -> { if (cameraReady) showGame(); });
        Button back = button("رجوع"); page.addView(back, new LinearLayout.LayoutParams(-1, dp(48)));
        back.setOnClickListener(v -> showHome());
        setContentView(scroll);
        startCamera();
    }

    private void showGame() {
        stopSpeech(); stopCamera();
        inCalibration = false; inGame = true; cameraReady = false;
        root = new FrameLayout(this);
        gameView = new SkyGameView(this, sensitivity, invertX, this);
        root.addView(gameView, new FrameLayout.LayoutParams(-1, -1));

        hud = label("SCORE 0     SHOTS 0     ACCURACY 0%", 15, Color.WHITE);
        hud.setTypeface(null, Typeface.BOLD); hud.setGravity(Gravity.TOP | Gravity.START);
        hud.setPadding(dp(15), dp(18), dp(8), dp(8)); hud.setShadowLayer(4f, 1f, 1f, Color.BLACK);
        root.addView(hud, new FrameLayout.LayoutParams(-1, dp(60), Gravity.TOP | Gravity.START));

        previewView = new PreviewView(this); previewView.setScaleType(PreviewView.ScaleType.FILL_CENTER);
        previewView.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        previewView.setBackgroundColor(Color.BLACK);
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(dp(128), dp(96), Gravity.TOP | Gravity.END);
        pp.setMargins(0, dp(62), dp(12), 0); root.addView(previewView, pp);
        Button cameraToggle = button("إخفاء المعاينة"); cameraToggle.setTextSize(11);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(dp(134), dp(42), Gravity.TOP | Gravity.END);
        tp.setMargins(0, dp(161), dp(8), 0); root.addView(cameraToggle, tp);
        cameraToggle.setOnClickListener(v -> {
            boolean visible = previewView.getVisibility() != View.VISIBLE;
            previewView.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
            cameraToggle.setText(visible ? "إخفاء المعاينة" : "إظهار المعاينة");
        });

        gameStatus = label("HAND: NO HAND       AIM: NOT AIMING\nVOICE: STARTING", 13, Color.WHITE);
        gameStatus.setShadowLayer(4f, 1f, 1f, Color.BLACK);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-1, dp(58), Gravity.BOTTOM | Gravity.START);
        sp.setMargins(dp(10), 0, dp(10), dp(8)); root.addView(gameStatus, sp);
        Button pauseButton = button("إيقاف مؤقت"); pauseButton.setTextSize(12);
        FrameLayout.LayoutParams pauseParams = new FrameLayout.LayoutParams(dp(126), dp(46), Gravity.BOTTOM | Gravity.END);
        pauseParams.setMargins(0, 0, dp(12), dp(72)); root.addView(pauseButton, pauseParams);
        pauseButton.setOnClickListener(v -> {
            if (gameView == null) return;
            gameView.togglePause();
            pauseButton.setText(gameView.isPaused() ? "متابعة" : "إيقاف مؤقت");
            updateGameStatus();
        });
        setContentView(root);
        startCamera();
        startSpeech();
    }

    private void startCamera() {
        if (previewView == null || !hasCameraPermission()) return;
        if (analysisExecutor == null || analysisExecutor.isShutdown()) analysisExecutor = Executors.newSingleThreadExecutor();
        try { tracker = new HandTracker(getApplicationContext(), this); }
        catch (Exception e) { showTrackingError(e.getMessage()); return; }
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        final PreviewView activePreview = previewView;
        final HandTracker activeTracker = tracker;
        final ExecutorService activeExecutor = analysisExecutor;
        future.addListener(() -> {
            if (activePreview != previewView || activeTracker != tracker || activeExecutor != analysisExecutor
                    || (!inCalibration && !inGame)) return;
            try {
                cameraProvider = future.get();
                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(activePreview.getSurfaceProvider());
                ImageAnalysis analysis = new ImageAnalysis.Builder()
                        .setTargetResolution(new android.util.Size(320, 240))
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build();
                analysis.setAnalyzer(activeExecutor, activeTracker::analyze);
                cameraProvider.unbindAll();
                // Deliberately bind only the selfie camera.
                cameraProvider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis);
                cameraReady = true;
                if (calibrationStatus != null && inCalibration) calibrationStatus.setText("الكاميرا الأمامية تعمل\nاليد: بانتظار الكشف…");
            } catch (Exception e) {
                cameraReady = false; showTrackingError("تعذر فتح كاميرا السيلفي: " + e.getMessage());
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private boolean hasCameraPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void stopCamera() {
        cameraReady = false;
        if (cameraProvider != null) { try { cameraProvider.unbindAll(); } catch (Exception ignored) { } }
        cameraProvider = null;
        if (analysisExecutor != null) {
            analysisExecutor.shutdown();
            try { if (!analysisExecutor.awaitTermination(1200, TimeUnit.MILLISECONDS)) analysisExecutor.shutdownNow(); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); analysisExecutor.shutdownNow(); }
            analysisExecutor = null;
        }
        if (tracker != null) { try { tracker.close(); } catch (Exception ignored) { } tracker = null; }
        previewView = null;
    }

    private void showTrackingError(String message) {
        String detail = message == null ? "خطأ غير معروف" : message;
        runOnUiThread(() -> {
            if (calibrationStatus != null && inCalibration) calibrationStatus.setText("خطأ في التتبع: " + detail);
            if (gameStatus != null && inGame) gameStatus.setText("HAND: ERROR\n" + detail);
            Toast.makeText(this, "تعذر تشغيل تتبع اليد", Toast.LENGTH_LONG).show();
        });
    }

    @Override public void onTracking(HandTracker.TrackingState state) {
        runOnUiThread(() -> {
            if (inCalibration && calibrationStatus != null) {
                calibrationStatus.setText("الكاميرا الأمامية تعمل\nاليد: " + (state.handDetected ? "مكتشفة" : "غير مكتشفة")
                        + "   |   الإشارة: " + (state.aiming ? "تصويب" : "غير فعالة"));
                if (calibrationAimOverlay != null) calibrationAimOverlay.update(state);
                if (startButton != null) { startButton.setEnabled(state.handDetected && state.aiming); startButton.setAlpha(state.aiming ? 1f : 0.5f); }
            }
            if (inGame && gameView != null) {
                gameView.updateTracking(state);
                if (state.thumbFire) fireFromThumb();
                updateGameStatus();
            }
        });
    }

    @Override public void onTrackingError(String message) { showTrackingError(message); }

    private void updateGameStatus() {
        if (gameStatus == null || gameView == null) return;
        String hand = gameView.isHandDetected() ? "HAND: DETECTED" : "HAND: NO HAND";
        String aim = gameView.isAiming() ? "AIMING" : "NOT AIMING";
        String voice = voiceActive ? (localVoice ? "VOICE: ON-DEVICE" : "VOICE: READY*") : "VOICE: ERROR";
        if (gameView.isPaused()) voice = "PAUSED | " + voice;
        gameStatus.setText(hand + "       AIM: " + aim + "\n" + voice);
    }

    private void updateHud(int shots, int hits) {
        if (hud == null) return;
        int accuracy = shots == 0 ? 0 : Math.round(hits * 100f / shots);
        hud.setText("SCORE " + hits + "     SHOTS " + shots + "     ACCURACY " + accuracy + "%");
    }
    @Override public void onStats(int shots, int hits) { runOnUiThread(() -> updateHud(shots, hits)); }

    private void startSpeech() {
        stopSpeech();
        voiceErrorCount = 0;
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            voiceActive = false; updateGameStatus();
            if (gameStatus != null) gameStatus.setText("HAND: WAITING       AIM: NOT AIMING\nVOICE: unavailable — Android speech service not found");
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
                speechRecognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this); localVoice = true;
            } else { speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this); localVoice = false; }
            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) { voiceErrorCount = 0; voiceActive = true; updateGameStatus(); }
                @Override public void onBeginningOfSpeech() { }
                @Override public void onRmsChanged(float rmsdB) { }
                @Override public void onBufferReceived(byte[] buffer) { }
                @Override public void onEndOfSpeech() { }
                @Override public void onError(int error) { handleSpeechError(error); }
                @Override public void onResults(Bundle results) { voiceErrorCount = 0; handleSpeechResults(results); scheduleNextListen(150); }
                @Override public void onPartialResults(Bundle partialResults) { handleSpeechResults(partialResults); }
                @Override public void onEvent(int eventType, Bundle params) { }
            });
            voiceActive = true; listenAgain();
        } catch (Exception e) { voiceActive = false; updateGameStatus(); }
    }

    private void listenAgain() {
        if (!voiceActive || speechRecognizer == null || !inGame) return;
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-SA");
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ar-SA");
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, localVoice);
        try { speechRecognizer.startListening(intent); }
        catch (Exception e) { handleSpeechError(SpeechRecognizer.ERROR_CLIENT); }
    }

    private void handleSpeechError(int error) {
        if (!voiceActive || !inGame) return;
        if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
            scheduleNextListen(400);
            return;
        }
        voiceErrorCount++;
        if (voiceErrorCount < 4) { scheduleNextListen(700); return; }
        voiceActive = false;
        mainHandler.removeCallbacks(listenRunnable);
        if (speechRecognizer != null) {
            try { speechRecognizer.cancel(); speechRecognizer.destroy(); } catch (Exception ignored) { }
            speechRecognizer = null;
        }
        updateGameStatus();
        mainHandler.removeCallbacks(voiceRetryRunnable);
        mainHandler.postDelayed(voiceRetryRunnable, 4000);
    }

    private void scheduleNextListen(long delayMs) {
        mainHandler.removeCallbacks(listenRunnable);
        if (voiceActive) mainHandler.postDelayed(listenRunnable, delayMs);
    }
    private final Runnable listenRunnable = this::listenAgain;
    private final Runnable voiceRetryRunnable = () -> { if (inGame && speechRecognizer == null) startSpeech(); };

    private void handleSpeechResults(Bundle results) {
        ArrayList<String> candidates = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (candidates == null) return;
        for (String candidate : candidates) {
            if (candidate == null) continue;
            String phrase = candidate.toLowerCase(Locale.ROOT).replace('إ', 'ا').replace('أ', 'ا').replace('آ', 'ا')
                    .replace('ى', 'ي').replaceAll("[\\u064B-\\u065F\\u0670]", "")
                    .replaceAll("[\\p{Punct}\\s]+", "");
            boolean fire = phrase.contains("بام") || phrase.contains("طااخ") || phrase.contains("طاااخ")
                    || phrase.contains("طاخ") || phrase.contains("تاخ") || phrase.contains("اطلاق") || phrase.contains("اطلق")
                    || phrase.contains("fire") || phrase.contains("shoot");
            if (fire) { fireShot(); break; }
        }
    }

    private void fireFromThumb() { fireShot(); }

    private void fireShot() {
        long now = System.currentTimeMillis();
        if (now - lastShotAtMs < 720 || gameView == null || !gameView.canShoot(now)) return;
        int previousHits = gameView.getHits();
        if (!gameView.shoot(now)) return;
        lastShotAtMs = now;
        if (soundPool != null && shotSoundLoaded) soundPool.play(shotSoundId, 0.72f, 0.72f, 1, 0, 1f);
        if (gameView.getHits() > previousHits && soundPool != null && hitSoundLoaded)
            soundPool.play(hitSoundId, 0.92f, 0.92f, 2, 0, 1f);
    }

    private void stopSpeech() {
        voiceActive = false; mainHandler.removeCallbacks(listenRunnable); mainHandler.removeCallbacks(voiceRetryRunnable);
        if (speechRecognizer != null) {
            try { speechRecognizer.cancel(); speechRecognizer.destroy(); } catch (Exception ignored) { }
            speechRecognizer = null;
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grants) {
        super.onRequestPermissionsResult(requestCode, permissions, grants);
        if (requestCode == PERMISSION_REQUEST) {
            boolean granted = hasCameraPermission() && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            if (granted) showCalibration();
            else Toast.makeText(this, "يلزم إذن الكاميرا والميكروفون لتشغيل اللعبة", Toast.LENGTH_LONG).show();
        }
    }

    @Override public void onBackPressed() {
        if (inGame || inCalibration) showHome(); else super.onBackPressed();
    }

    @Override protected void onPause() {
        if (inGame) stopSpeech();
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (inGame && speechRecognizer == null) startSpeech();
    }

    private final class CalibrationAimOverlay extends View {
        private final Paint reticle = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float x = 0.5f, y = 0.5f;
        private boolean active;
        CalibrationAimOverlay(Context context) { super(context); setWillNotDraw(false); }
        void update(HandTracker.TrackingState state) {
            x = state.x; y = state.y; active = state.handDetected && state.aiming; invalidate();
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (!active) return;
            float cx = x * getWidth(), cy = y * getHeight(), r = dp(10);
            reticle.setColor(Color.WHITE); reticle.setStyle(Paint.Style.STROKE); reticle.setStrokeWidth(dp(2));
            canvas.drawCircle(cx, cy, r, reticle);
            canvas.drawLine(cx - r * 1.8f, cy, cx - r * 0.7f, cy, reticle);
            canvas.drawLine(cx + r * 0.7f, cy, cx + r * 1.8f, cy, reticle);
            canvas.drawLine(cx, cy - r * 1.8f, cx, cy - r * 0.7f, reticle);
            canvas.drawLine(cx, cy + r * 0.7f, cx, cy + r * 1.8f, reticle);
        }
    }

    @Override protected void onDestroy() {
        stopSpeech(); stopCamera();
        if (soundPool != null) { soundPool.release(); soundPool = null; }
        super.onDestroy();
    }
}
