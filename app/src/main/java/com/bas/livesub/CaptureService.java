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
import android.widget.ScrollView;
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
    private ScrollView scroll;
    private LinearLayout history;
    private TextView tvHint;
    private TextView tvStatus;
    private TextView tvNew;
    private TextView tvLive;
    private long lastRequestAt = 0;
    private long statusId = 0;
    private WindowManager.LayoutParams lp;

    private Prefs prefs;
    private GeminiClient client;
    private String lastText = "";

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
            showStatus("เริ่มดักเสียงไม่ได้ ลองปิดแล้วเปิดใหม่");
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
        captureThread = new Thread(prefs.mode() == Prefs.MODE_GEMINI ? this::captureLoop : this::voskLoop,
                "capture");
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
        // คุมจังหวะ: ไม่เกิน ~14 ครั้งต่อนาที จะได้ไม่ชนโควตาฟรี (15 RPM)
        long wait = lastRequestAt + 4300 - System.currentTimeMillis();
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                return;
            }
        }
        lastRequestAt = System.currentTimeMillis();
        GeminiClient.Result r = client.translate(wav, lastText);
        if (!running) return;
        if (r.error != null) {
            showStatus("⚠ " + r.error);
            return;
        }
        if (r.translation.isEmpty()) return;
        lastText = r.translation;
        addLine(r.translation, r.original);
    }

    // ---------- โหมดฟังในเครื่อง (Vosk) + แปลด้วย Google ----------

    private void voskLoop() {
        final int src = prefs.srcIndex();
        showLive("กำลังโหลดโมเดลฟังเสียง…");
        org.vosk.Model model;
        org.vosk.Recognizer rec;
        try {
            model = new org.vosk.Model(ModelManager.modelDir(this, src).getAbsolutePath());
            rec = new org.vosk.Recognizer(model, SAMPLE_RATE);
        } catch (Throwable e) {
            showLive("");
            showStatus("โหลดโมเดลฟังเสียงไม่ได้ ลองลบแล้วโหลดใหม่ในหน้าตั้งค่า");
            return;
        }
        showLive("");

        final long maxSentenceMs = Math.max(4, prefs.chunkSec() + 2) * 1000L;
        byte[] buf = new byte[SAMPLE_RATE / 5 * 2];      // ทีละ 0.2 วินาที
        long speechStart = 0;
        long lastUi = 0;
        try {
            while (capturing) {
                int n;
                try {
                    n = recorder.read(buf, 0, buf.length);
                } catch (Exception e) {
                    break;
                }
                if (n <= 0) {
                    if (n < 0) break;
                    continue;
                }
                long now = System.currentTimeMillis();
                if (rec.acceptWaveForm(buf, n)) {
                    submitText(jsonField(rec.getResult(), "text"));
                    speechStart = 0;
                    showLive("");
                } else if (now - lastUi > 350) {
                    lastUi = now;
                    String partial = jsonField(rec.getPartialResult(), "partial");
                    if (partial.isEmpty()) {
                        speechStart = 0;
                    } else {
                        if (speechStart == 0) speechStart = now;
                        if (now - speechStart > maxSentenceMs) {
                            // ประโยคยาวเกิน ตัดส่งไปแปลก่อน ไม่ต้องรอจบ
                            submitText(jsonField(rec.getFinalResult(), "text"));
                            speechStart = 0;
                            partial = "";
                        }
                    }
                    showLive(partial);
                }
            }
        } finally {
            try {
                rec.close();
                model.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private String jsonField(String json, String key) {
        try {
            String t = new org.json.JSONObject(json).optString(key, "").trim();
            String sc = prefs.srcCode();
            if (sc.equals("zh") || sc.equals("ja")) t = t.replace(" ", "");   // จีน/ญี่ปุ่นไม่เว้นวรรค
            return t;
        } catch (Exception e) {
            return "";
        }
    }

    private void submitText(String text) {
        if (text == null || text.length() < 2) return;
        if (text.equals("the") || text.equals("huh")) return;   // เสียงรบกวนที่ชอบถูกถอดเป็นคำนี้
        sender.execute(() -> translateText(text));
    }

    private void translateText(String text) {
        String sl = prefs.srcCode();
        String tl = prefs.targetCode();
        String out;
        if (sl.equals(tl)) {
            out = text;
        } else if (prefs.mode() == Prefs.MODE_GOOGLE) {
            try {
                out = Translators.googleWeb(text, sl, tl);
            } catch (Exception e) {
                // เน็ตหลุดหรือ Google ไม่ตอบ ใช้ตัวแปลออฟไลน์แทน
                try {
                    out = Translators.mlkit(text, sl, tl);
                    showStatus("ไม่มีเน็ต ใช้ตัวแปลออฟไลน์แทน");
                } catch (Exception e2) {
                    showStatus("⚠ แปลไม่ได้: " + e.getMessage());
                    return;
                }
            }
        } else {
            try {
                out = Translators.mlkit(text, sl, tl);
            } catch (Exception e) {
                showStatus("⚠ แปลออฟไลน์ไม่ได้: " + e.getMessage());
                return;
            }
        }
        if (!running || out == null || out.isEmpty()) return;
        addLine(out, text);
    }

    private void showLive(String text) {
        main.post(() -> {
            if (tvLive == null) return;
            tvLive.setText(text);
            tvLive.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        });
    }

    /** เปิดข้อความในแอป Google แปลภาษา (ถ้าไม่มีแอป เปิดเว็บแทน) */
    private void openInGoogleTranslate(String text) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, text)
                    .setPackage("com.google.android.apps.translate")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            try {
                String url = "https://translate.google.com/?sl=auto&tl=" + prefs.targetCode()
                        + "&op=translate&text=" + java.net.URLEncoder.encode(text, "UTF-8");
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e2) {
                showStatus("เปิด Google แปลภาษาไม่ได้");
            }
        }
    }

    /** แสดงข้อความสถานะ/ข้อผิดพลาดชั่วคราว (ไม่เก็บลงประวัติ) */
    private void showStatus(String msg) {
        main.post(() -> {
            if (tvStatus == null) return;
            tvStatus.setText(msg);
            tvStatus.setVisibility(View.VISIBLE);
            final long id = ++statusId;
            main.postDelayed(() -> {
                if (tvStatus != null && statusId == id) tvStatus.setVisibility(View.GONE);
            }, 7000);
        });
    }

    /** เพิ่มซับบรรทัดใหม่ต่อท้าย เก็บของเก่าไว้ให้เลื่อนย้อนอ่านได้ */
    private void addLine(String translation, String orig) {
        main.post(() -> {
            if (history == null) return;
            if (tvHint != null) {
                history.removeView(tvHint);
                tvHint = null;
            }
            // ทำให้บรรทัดก่อนหน้าจางลง
            for (int i = 0; i < history.getChildCount(); i++) {
                View v = history.getChildAt(i);
                if (v.getTag() != null) ((TextView) v).setTextColor(Color.argb(215, 255, 255, 255));
            }

            boolean nearBottom = isNearBottom();

            boolean showOrig = prefs.showOriginal() && !orig.isEmpty();
            if (showOrig) {
                TextView o = new TextView(this);
                o.setText(orig);
                o.setTextColor(Color.argb(170, 210, 210, 210));
                o.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(11, prefs.textSize() - 5));
                o.setPadding(0, dp(6), 0, 0);
                history.addView(o);
            }
            TextView t = new TextView(this);
            t.setTag("tr");
            t.setText(translation);
            t.setTextColor(Color.rgb(255, 235, 59));
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, prefs.textSize());
            t.setShadowLayer(4, 0, 0, Color.BLACK);
            t.setPadding(0, showOrig ? 0 : dp(6), 0, 0);
            final String forGoogle = orig.isEmpty() ? translation : orig;
            t.setOnClickListener(v -> openInGoogleTranslate(forGoogle));
            history.addView(t);

            // เก็บไว้ไม่เกิน 60 บรรทัด
            while (history.getChildCount() > 60) history.removeViewAt(0);

            // ถ้าผู้ใช้กำลังเลื่อนขึ้นไปอ่านของเก่า จะไม่ดึงกลับลงมา
            if (nearBottom) {
                scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
            } else if (tvNew != null) {
                tvNew.setVisibility(View.VISIBLE);
            }
        });
    }

    private boolean isNearBottom() {
        if (scroll == null || history == null) return true;
        int bottom = history.getHeight() - scroll.getHeight() - scroll.getScrollY();
        return bottom < dp(40);
    }

    private void clearHistory() {
        if (history == null) return;
        history.removeAllViews();
        tvHint = makeHint("ล้างแล้ว รอคำพูดถัดไป…");
        history.addView(tvHint);
        lastText = "";
    }

    private TextView makeHint(String s) {
        TextView h = new TextView(this);
        h.setText(s);
        h.setTextColor(Color.argb(180, 255, 255, 255));
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(12, prefs.textSize() - 3));
        return h;
    }

    private TextView barButton(String text) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        return b;
    }

    @SuppressLint("ClickableViewAccessibility")
    private void showOverlay() {
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        DisplayMetrics dm = getResources().getDisplayMetrics();

        overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(10);
        overlay.setPadding(pad, dp(4), pad, dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(190, 0, 0, 0));
        bg.setCornerRadius(dp(12));
        overlay.setBackground(bg);

        // แถบบน: จับลาก + ปุ่มล้าง + ปุ่มปิด
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView handle = new TextView(this);
        handle.setText("⠿ ลากตรงนี้เพื่อย้าย");
        handle.setTextColor(Color.argb(150, 255, 255, 255));
        handle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        handle.setPadding(0, dp(6), 0, dp(6));
        bar.addView(handle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        tvNew = barButton("↓ ล่าสุด");
        tvNew.setTextColor(Color.rgb(255, 235, 59));
        tvNew.setVisibility(View.GONE);
        tvNew.setOnClickListener(v -> {
            scroll.fullScroll(View.FOCUS_DOWN);
            tvNew.setVisibility(View.GONE);
        });
        bar.addView(tvNew);
        TextView clear = barButton("ล้าง");
        clear.setOnClickListener(v -> clearHistory());
        bar.addView(clear);
        TextView close = barButton("✕");
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        close.setOnClickListener(v -> stopSelf());
        bar.addView(close);
        overlay.addView(bar);

        tvStatus = new TextView(this);
        tvStatus.setTextColor(Color.rgb(252, 165, 165));
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvStatus.setVisibility(View.GONE);
        overlay.addView(tvStatus);

        // กล่องประวัติซับ เลื่อนขึ้นลงได้ สูงไม่เกินจำนวนบรรทัดที่ตั้งไว้
        float lineSp = prefs.textSize() * 1.45f + (prefs.showOriginal() ? prefs.textSize() * 0.9f : 0);
        final int maxH = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                lineSp * prefs.historyLines(), dm) + dp(8);
        scroll = new ScrollView(this) {
            @Override
            protected void onMeasure(int w, int h) {
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST));
            }
        };
        scroll.setVerticalScrollBarEnabled(true);
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            if (tvNew != null && isNearBottom()) tvNew.setVisibility(View.GONE);
        });
        history = new LinearLayout(this);
        history.setOrientation(LinearLayout.VERTICAL);
        tvHint = makeHint("กำลังฟังเสียง… เปิดคลิปหรือเกมได้เลย");
        history.addView(tvHint);
        scroll.addView(history);
        overlay.addView(scroll);

        // บรรทัดสด: คำที่กำลังได้ยิน (โหมดฟังในเครื่อง)
        tvLive = new TextView(this);
        tvLive.setTextColor(Color.argb(190, 200, 230, 255));
        tvLive.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(12, prefs.textSize() - 4));
        tvLive.setTypeface(null, android.graphics.Typeface.ITALIC);
        tvLive.setVisibility(View.GONE);
        overlay.addView(tvLive);

        lp = new WindowManager.LayoutParams(
                (int) (dm.widthPixels * 0.94),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = (int) (dm.heightPixels * 0.55);

        handle.setOnTouchListener(new View.OnTouchListener() {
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
            history = null;
            tvStatus = null;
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
        history = null;
        tvStatus = null;
        tvLive = null;
        Translators.closeAll();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
