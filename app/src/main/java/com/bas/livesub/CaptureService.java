package com.bas.livesub;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** บริการที่ดักเสียงจากแอปอื่น ส่งไปแปล แล้วโชว์ซับลอยบนจอ */
public class CaptureService extends Service {

    public static final String EXTRA_CODE = "code";
    public static final String EXTRA_DATA = "data";
    public static final String ACTION_STOP = "com.bas.livesub.STOP";
    public static volatile boolean running = false;

    private static final int SAMPLE_RATE = 16000;
    private static final int NOTIF_ID = 7;
    private static final String CHANNEL = "livesub";

    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private AudioRecord recorder;
    private Thread captureThread;
    private volatile boolean capturing = false;
    private ThreadPoolExecutor sender;

    private WindowManager wm;
    private LinearLayout overlay;
    private TextView tvMain;
    private TextView tvOrig;
    private WindowManager.LayoutParams lp;

    private Prefs prefs;
    private GeminiClient client;
    private String lastText = "";
    private long lastShownAt = 0;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;

        prefs = new Prefs(this);
        startForegroundNow();

        int code = intent.getIntExtra(EXTRA_CODE, 0);
        Intent data;
        if (Build.VERSION.SDK_INT >= 33) {
            data = intent.getParcelableExtra(EXTRA_DATA, Intent.class);
        } else {
            data = intent.getParcelableExtra(EXTRA_DATA);
        }
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        try {
            projection = mpm.getMediaProjection(code, data);
        } catch (Exception e) {
            projection = null;
        }
        if (projection == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                stopSelf();
            }
        }, main);

        running = true;
        client = new GeminiClient(prefs.apiKey(), prefs.model(), Prefs.LANG_PROMPT[prefs.langIndex()]);
        sender = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(2), new ThreadPoolExecutor.DiscardOldestPolicy());

        showOverlay();
        if (!startCapture()) {
            setSubtitle("เริ่มดักเสียงไม่ได้ ลองปิดแล้วเปิดใหม่", "");
        }
        return START_NOT_STICKY;
    }

    private void startForegroundNow() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "ซับแปลสด", NotificationManager.IMPORTANCE_LOW));

        Intent stop = new Intent(this, CaptureService.class).setAction(ACTION_STOP);
        PendingIntent piStop = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent piOpen = PendingIntent.getActivity(this, 2,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("กำลังแปลเสียงเป็นซับ")
                .setContentText("แตะ \"หยุด\" เพื่อปิด")
                .setContentIntent(piOpen)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "หยุด", piStop).build())
                .build();

        int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
        if (Build.VERSION.SDK_INT >= 30) {
            type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        }
        try {
            startForeground(NOTIF_ID, n, type);
        } catch (Exception e) {
            // บางเครื่องไม่ยอมชนิด microphone ให้ลองแบบ mediaProjection อย่างเดียว
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        }
    }

    @SuppressLint("MissingPermission")
    private boolean startCapture() {
        try {
            AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build();
            AudioFormat fmt = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build();
            int min = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            recorder = new AudioRecord.Builder()
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(Math.max(min * 4, SAMPLE_RATE))
                    .setAudioPlaybackCaptureConfig(cfg)
                    .build();
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) return false;
            recorder.startRecording();
        } catch (Exception e) {
            return false;
        }

        capturing = true;
        captureThread = new Thread(this::captureLoop, "capture");
        captureThread.start();
        return true;
    }

    private void captureLoop() {
        final int chunkBytes = SAMPLE_RATE * 2 * prefs.chunkSec();
        final int minBytes = SAMPLE_RATE * 2 * 3 / 2;          // อย่างน้อย 1.5 วินาที
        final int silenceCutBytes = SAMPLE_RATE * 2 * 6 / 10;   // เงียบ 0.6 วิ = จบประโยค
        byte[] buf = new byte[SAMPLE_RATE / 5 * 2];             // อ่านทีละ 0.2 วินาที
        ByteArrayOutputStream chunk = new ByteArrayOutputStream();
        long sumSq = 0;
        long samples = 0;
        int silentRun = 0;

        while (capturing) {
            int n;
            try {
                n = recorder.read(buf, 0, buf.length);
            } catch (Exception e) {
                break;
            }
            if (n <= 0) {
                if (n < 0) break;   // เกิดข้อผิดพลาดกับตัวอัดเสียง
                continue;
            }
            chunk.write(buf, 0, n);

            long blockSq = 0;
            for (int i = 0; i + 1 < n; i += 2) {
                int s = (short) ((buf[i] & 0xff) | (buf[i + 1] << 8));
                blockSq += (long) s * s;
            }
            int blockSamples = n / 2;
            sumSq += blockSq;
            samples += blockSamples;
            double blockRms = Math.sqrt(blockSq / (double) Math.max(1, blockSamples));
            silentRun = blockRms < 300 ? silentRun + n : 0;

            int size = chunk.size();
            boolean full = size >= chunkBytes;
            boolean pause = size >= minBytes && silentRun >= silenceCutBytes;
            if (full || pause) {
                double rms = Math.sqrt(sumSq / (double) Math.max(1, samples));
                byte[] pcm = chunk.toByteArray();
                chunk.reset();
                sumSq = 0;
                samples = 0;
                silentRun = 0;
                if (rms > 250) {   // ข้ามช่วงที่เงียบ จะได้ไม่เปลืองโควตา
                    final byte[] wav = GeminiClient.toWav(pcm, SAMPLE_RATE);
                    sender.execute(() -> handleChunk(wav));
                }
            }
        }
    }

    private void handleChunk(byte[] wav) {
        GeminiClient.Result r = client.translate(wav, lastText);
        if (!running) return;
        if (r.error != null) {
            setSubtitle("⚠ " + r.error, "");
            return;
        }
        if (r.translation.isEmpty()) return;
        lastText = r.translation;
        setSubtitle(r.translation, prefs.showOriginal() ? r.original : "");
    }

    private void setSubtitle(String main, String orig) {
        this.main.post(() -> {
            if (tvMain == null) return;
            tvMain.setText(main);
            tvOrig.setText(orig);
            tvOrig.setVisibility(orig.isEmpty() ? View.GONE : View.VISIBLE);
            lastShownAt = System.currentTimeMillis();
            final long shown = lastShownAt;
            // ซับหายเองถ้าไม่มีเสียงพูดต่อ 8 วินาที
            this.main.postDelayed(() -> {
                if (tvMain != null && lastShownAt == shown) {
                    tvMain.setText("…");
                    tvOrig.setVisibility(View.GONE);
                }
            }, 8000);
        });
    }

    @SuppressLint("ClickableViewAccessibility")
    private void showOverlay() {
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        DisplayMetrics dm = getResources().getDisplayMetrics();

        overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(10);
        overlay.setPadding(pad, dp(6), pad, dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(190, 0, 0, 0));
        bg.setCornerRadius(dp(12));
        overlay.setBackground(bg);

        // แถบบน: จับลาก + ปุ่มปิด
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView handle = new TextView(this);
        handle.setText("⠿ ลากเพื่อย้าย");
        handle.setTextColor(Color.argb(150, 255, 255, 255));
        handle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        bar.addView(handle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = new TextView(this);
        close.setText("  ✕  ");
        close.setTextColor(Color.WHITE);
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        close.setOnClickListener(v -> stopSelf());
        bar.addView(close);
        overlay.addView(bar);

        tvOrig = new TextView(this);
        tvOrig.setTextColor(Color.argb(200, 220, 220, 220));
        tvOrig.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(11, prefs.textSize() - 5));
        tvOrig.setVisibility(View.GONE);
        overlay.addView(tvOrig);

        tvMain = new TextView(this);
        tvMain.setTextColor(Color.rgb(255, 235, 59));
        tvMain.setTextSize(TypedValue.COMPLEX_UNIT_SP, prefs.textSize());
        tvMain.setShadowLayer(4, 0, 0, Color.BLACK);
        tvMain.setText("กำลังฟังเสียง… เปิดคลิปหรือเกมได้เลย");
        overlay.addView(tvMain);

        lp = new WindowManager.LayoutParams(
                (int) (dm.widthPixels * 0.94),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = (int) (dm.heightPixels * 0.62);

        overlay.setOnTouchListener(new View.OnTouchListener() {
            float startY;
            float startX;
            int origY;
            int origX;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startY = e.getRawY();
                        startX = e.getRawX();
                        origY = lp.y;
                        origX = lp.x;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        lp.y = origY + (int) (e.getRawY() - startY);
                        lp.x = origX + (int) (e.getRawX() - startX);
                        try {
                            wm.updateViewLayout(overlay, lp);
                        } catch (Exception ignored) {
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        try {
            wm.addView(overlay, lp);
        } catch (Exception e) {
            overlay = null;
            tvMain = null;
        }
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    @Override
    public void onDestroy() {
        running = false;
        capturing = false;
        if (captureThread != null) {
            try {
                captureThread.join(600);
            } catch (InterruptedException ignored) {
            }
        }
        if (recorder != null) {
            try {
                recorder.stop();
            } catch (Exception ignored) {
            }
            recorder.release();
            recorder = null;
        }
        if (sender != null) sender.shutdownNow();
        if (projection != null) {
            try {
                projection.stop();
            } catch (Exception ignored) {
            }
            projection = null;
        }
        if (overlay != null && wm != null) {
            try {
                wm.removeView(overlay);
            } catch (Exception ignored) {
            }
        }
        overlay = null;
        tvMain = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
