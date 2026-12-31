package com.bas.voicekey;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.function.IntSupplier;

/** คีย์บอร์ดไมค์: พูดแล้วพิมพ์ให้ พูดว่า Enter แล้วกด Enter ให้ */
public class VoiceKeyboard extends InputMethodService {

    static final String PREFS = "voicekey";
    static final String KEY_LANG_EN = "lang_en";
    static final String KEY_AUTO_SEND = "auto_tap";     // ชื่อใหม่ในรุ่น 1.2 ให้เริ่มที่ "เปิด" ทุกเครื่อง
    static final String KEY_MUTE_BEEP = "mute_beep";
    private static final String KEY_MUTED = "muted_now";

    // วิธีกดปุ่มส่งของรีโมทโดยไม่ใช้สิทธิ์พิเศษ: เลื่อนโฟกัสด้วย Tab ไปที่ปุ่ม แล้วกด Enter
    // แต่ละเว็บ/รุ่นตอบสนองไม่เหมือนกัน จึงลองทีละวิธี แล้วจำวิธีที่ได้ผลไว้
    private static final String KEY_SEND_MODE = "send_mode";
    private static final String KEY_BAR_SELF = "bar_self";       // เว็บพาโฟกัสกลับเองหลังกด ⌫ ↵
    private static final String KEY_BAR_OK = "bar_ok";
    private static final String KEY_SEND_OK = "send_ok";
    private static final int MODE_CTRL_ENTER = 0;
    // โหมด 1 ขึ้นไป = Tab, Enter แล้ว Shift+Tab กลับตามจำนวนนี้ (ปุ่มส่งหายไป ปุ่มอื่นโผล่แทน จึงต้องถอยไม่เท่ากัน)
    private static final int[] BACK_TABS = {0, 1, 3, 0, 2};
    private static final int CHECK_MS = 500;

    private static final int MAX_SILENT_ROUNDS = 12;   // เงียบราว 1 นาทีแล้วปิดไมค์เอง
    private static final int KEY_GAP_MS = 12;          // เว้นจังหวะปุ่ม กันคอมปลายทางรับไม่ทัน
    private static final int ENTER_GAP_MS = 500;
    private static final int BOX_GAP_MS = 200;         // รอให้กล่องข้อความรับข้อความก่อนกดส่ง
    private static final long RESUME_MS = 5 * 60 * 1000;

    // ส่งเข้าคอมเองเฉพาะในแอปรีโมท/เบราว์เซอร์ จะได้ไม่เผลอส่งแชตใน LINE
    private static final String[] REMOTE_APPS = {
            "com.google.chromeremotedesktop", "com.android.chrome", "com.chrome.",
            "com.sec.android.app.sbrowser", "com.microsoft.emmx"};

    private static final int C_BG = Color.rgb(17, 24, 39);
    private static final int C_KEY = Color.rgb(55, 65, 81);
    private static final int C_ACCENT = Color.rgb(15, 118, 110);
    private static final int C_REC = Color.rgb(200, 30, 30);

    private final Handler main = new Handler(Looper.getMainLooper());
    private final TypedBuffer typed = new TypedBuffer();

    // คิวการพิมพ์: ทุกอย่างส่งเรียงลำดับ ข้อความจะไม่แซง Backspace
    private static final class Op {
        final Runnable run;
        final IntSupplier gapAfter;

        Op(Runnable run, IntSupplier gapAfter) {
            this.run = run;
            this.gapAfter = gapAfter;
        }
    }

    private final ArrayDeque<Op> ops = new ArrayDeque<>();
    private boolean pumping = false;

    private SharedPreferences prefs;
    private SpeechRecognizer recognizer;
    private boolean listening = false;
    private int silentRounds = 0;

    private TextView tvStatus;
    private TextView btnMic;
    private TextView btnLang;
    private TextView btnAuto;

    private boolean remoteApp = false;
    private int barLost = 0;
    private int sendLost = 0;
    private long busyUntil = 0;    // กำลังเลื่อนโฟกัสไปกดปุ่มอยู่ ช่องพิมพ์จะหลุดแวบหนึ่ง อย่าเพิ่งล้างคิวหรือปิดไมค์
    private long pausedAt = 0;     // เวลาที่ไมค์ถูกปิดเพราะคีย์บอร์ดหุบ
    private String warning = "";   // คำเตือนที่ต้องค้างไว้จนกว่าจะพูดครั้งถัดไป

    private final Runnable restart = this::beginRound;
    private final Runnable unmute = this::unmuteNow;

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        unmuteNow();   // รอบก่อนถูกปิดกลางคัน คืนเสียงให้
        if (BuildConfig.DEBUG) registerTestHook();
    }

    // ---------- หน้าตาคีย์บอร์ด ----------

    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;   // แนวนอนก็ไม่บังจอคอมทั้งจอ
    }

    @Override
    public View onCreateInputView() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);
        root.setPadding(dp(6), dp(6), dp(6), dp(10));

        tvStatus = new TextView(this);
        tvStatus.setTextColor(Color.WHITE);
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tvStatus.setGravity(Gravity.CENTER);
        tvStatus.setMaxLines(2);
        tvStatus.setEllipsize(TextUtils.TruncateAt.START);
        tvStatus.setMinHeight(dp(44));
        tvStatus.setPadding(dp(8), dp(2), dp(8), dp(2));
        root.addView(tvStatus);

        btnAuto = new TextView(this);
        btnAuto.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btnAuto.setGravity(Gravity.CENTER);
        btnAuto.setTextColor(Color.WHITE);
        btnAuto.setMinHeight(dp(40));
        btnAuto.setOnClickListener(v -> {
            prefs.edit().putBoolean(KEY_AUTO_SEND, !prefs.getBoolean(KEY_AUTO_SEND, true)).apply();
            refresh();
        });
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ap.setMargins(dp(3), dp(3), dp(3), dp(3));
        root.addView(btnAuto, ap);

        LinearLayout row1 = row(root);
        key(row1, "⌨", 1f, "สลับคีย์บอร์ด").setOnClickListener(v -> switchKeyboard());
        btnLang = key(row1, "", 1.2f, "สลับภาษาที่พูด");
        btnLang.setOnClickListener(v -> toggleLang());
        btnMic = key(row1, "", 3.2f, null);
        btnMic.setOnClickListener(v -> toggleMic());
        repeatOnHold(key(row1, "⌫", 1.2f, "ลบทีละตัว"), this::backspaceOnce);

        LinearLayout row2 = row(root);
        key(row2, "ลบคำ", 1.2f, null).setOnClickListener(v -> press(typed.deleteWord()));
        key(row2, "ลบหมด", 1.2f, null).setOnClickListener(v -> press(typed.deleteAll()));
        key(row2, "เว้นวรรค", 1.8f, null).setOnClickListener(v -> {
            typed.appendRaw(" ");
            deliver(" ");
        });
        TextView enter = key(row2, "Enter ↵", 1.8f, null);
        enter.setBackground(round(C_ACCENT));
        enter.setOnClickListener(v -> pressEnter(1));

        refresh();
        status("แตะไมค์แล้วพูดได้เลย");
        return root;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        parent.addView(r);
        return r;
    }

    private TextView key(LinearLayout row, String label, float weight, String description) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setBackground(round(C_KEY));
        t.setClickable(true);
        if (description != null) t.setContentDescription(description);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(52), weight);
        p.setMargins(dp(3), dp(3), dp(3), dp(3));
        row.addView(t, p);
        return t;
    }

    @SuppressLint("ClickableViewAccessibility")
    private void repeatOnHold(View v, Runnable action) {
        final Runnable[] loop = new Runnable[1];
        loop[0] = () -> {
            action.run();
            main.postDelayed(loop[0], 70);
        };
        v.setOnTouchListener((view, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                action.run();
                main.postDelayed(loop[0], 400);
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP
                    || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                main.removeCallbacks(loop[0]);
            }
            return true;
        });
    }

    private GradientDrawable round(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(10));
        return g;
    }

    private void refresh() {
        if (btnMic == null) return;
        btnMic.setText(listening ? "■ หยุดฟัง" : "🎤 พูด");
        btnMic.setBackground(round(listening ? C_REC : C_ACCENT));
        btnMic.setKeepScreenOn(listening);
        boolean auto = prefs.getBoolean(KEY_AUTO_SEND, true);
        btnAuto.setVisibility(remoteApp ? View.VISIBLE : View.GONE);
        btnAuto.setText(auto ? "✓ พูดจบแล้วส่งเข้าคอมเอง" : "ไม่ส่งเอง (ข้อความรอในกล่อง)");
        btnAuto.setBackground(round(auto ? C_ACCENT : C_KEY));
        btnLang.setText(prefs.getBoolean(KEY_LANG_EN, false) ? "EN" : "ไทย");
    }

    private void status(String s) {
        if (tvStatus != null) tvStatus.setText(s);
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    private void switchKeyboard() {
        if (Build.VERSION.SDK_INT >= 28 && switchToPreviousInputMethod()) return;
        ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE)).showInputMethodPicker();
    }

    /** เฉพาะรุ่นทดสอบ: ป้อนข้อความแทนเสียงพูดผ่าน adb */
    @SuppressLint({"UnspecifiedRegisterReceiverFlag", "WrongConstant"})
    private void registerTestHook() {
        android.content.BroadcastReceiver r = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                String say = i.getStringExtra("say");
                if (say != null) handleSpeech(say);
                if (i.hasExtra("mic")) toggleMic();
            }
        };
        android.content.IntentFilter f = new android.content.IntentFilter("com.bas.voicekey.TEST");
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(r, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(r, f);
    }

    // ---------- วงจรของคีย์บอร์ด ----------

    @Override
    public void onStartInput(EditorInfo info, boolean restarting) {
        super.onStartInput(info, restarting);
        if (busy()) return;   // โฟกัสแวบไปที่ปุ่มแล้วกำลังกลับ ยังเป็นช่องเดิม
        if (!restarting) typed.clear();
        remoteApp = false;
        if (info != null && info.packageName != null) {
            for (String a : REMOTE_APPS) if (info.packageName.startsWith(a)) remoteApp = true;
        }
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        refresh();
        // คลิกเมาส์ในจอรีโมทแล้วคีย์บอร์ดหุบ พอเปิดกลับมาให้ฟังต่อเลย ไม่ต้องกดไมค์ใหม่
        boolean resume = remoteApp && !listening && pausedAt > 0
                && SystemClock.elapsedRealtime() - pausedAt < RESUME_MS;
        pausedAt = 0;
        if (resume) toggleMic();
    }

    @Override
    public void onFinishInput() {
        // ออกจากช่องเดิมแล้ว ห้ามส่งปุ่มที่ค้างไปลงช่องอื่น
        if (!busy()) ops.clear();
        super.onFinishInput();
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        if (listening && busy()) {
            // หุบเพราะเราเลื่อนโฟกัสเอง รอดูก่อน ถ้าไม่กลับมาค่อยปิดไมค์
            main.postDelayed(() -> {
                if (listening && !isInputViewShown()) {
                    pausedAt = SystemClock.elapsedRealtime();
                    stopMic(true);
                }
            }, 1500);
        } else {
            if (listening) pausedAt = SystemClock.elapsedRealtime();
            stopMic(true);
        }
        super.onFinishInputView(finishingInput);
    }

    @Override
    public void onDestroy() {
        stopMic(true);
        unmuteNow();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---------- ส่งข้อความและปุ่ม ----------

    private void enqueue(Runnable r, int gap) {
        enqueue(r, () -> gap);
    }

    /** แทรกหน้าคิว ใช้ตอนต้องลองส่งใหม่ก่อนทำงานถัดไป */
    private void enqueueFirst(Runnable r, int gap) {
        ops.addFirst(new Op(r, () -> gap));
    }

    private void enqueue(Runnable r, IntSupplier gap) {
        ops.add(new Op(r, gap));
        if (!pumping) {
            pumping = true;
            pump();
        }
    }

    private void pump() {
        Op op = ops.poll();
        if (op == null) {
            pumping = false;
            return;
        }
        int gap = op.gapAfter.getAsInt();   // ถามก่อนทำ เพราะทำแล้วกล่องข้อความจะเปลี่ยน
        op.run.run();
        main.postDelayed(this::pump, gap);
    }

    private void commit(String text) {
        if (text.isEmpty()) return;
        enqueue(() -> {
            InputConnection ic = getCurrentInputConnection();
            if (autoSend()) clearNewlines();
            if (ic != null) ic.commitText(text, 1);
        }, BOX_GAP_MS);
    }

    /** ลบบรรทัดใหม่ที่ค้างท้ายกล่อง ไม่งั้นจะกลายเป็น Enter ในคอม */
    private void clearNewlines() {
        InputConnection ic = getCurrentInputConnection();
        CharSequence t = ic == null ? null : ic.getTextBeforeCursor(50, 0);
        if (t == null) return;
        int n = 0;
        while (n < t.length() && t.charAt(t.length() - 1 - n) == '\n') n++;
        if (n > 0) ic.deleteSurroundingText(n, 0);
    }

    private boolean autoSend() {
        return remoteApp && prefs.getBoolean(KEY_AUTO_SEND, true);
    }

    /** ในกล่องข้อความของแอปรีโมทยังมีข้อความค้างอยู่ไหม */
    private boolean boxHasText() {
        InputConnection ic = getCurrentInputConnection();
        CharSequence before = ic == null ? null : ic.getTextBeforeCursor(1, 0);
        return before != null && before.length() > 0;
    }

    private boolean busy() {
        return SystemClock.elapsedRealtime() < busyUntil;
    }

    /** ตอนนี้โฟกัสอยู่ในช่องพิมพ์จริงไหม */
    private boolean inBox() {
        EditorInfo ei = getCurrentInputEditorInfo();
        return getCurrentInputConnection() != null && ei != null && ei.inputType != 0;
    }

    private void keys(InputConnection ic, int code, int meta) {
        long t = SystemClock.uptimeMillis();
        ic.sendKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0, meta));
        ic.sendKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0, meta));
    }

    /** Tab ไปปุ่มที่ n กด times ครั้ง แล้วถอยกลับ back ช่อง ส่งรวดเดียวให้โฟกัสกลับทันก่อนคีย์บอร์ดหุบ */
    private void pressButton(int n, int times, int back) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        busyUntil = SystemClock.elapsedRealtime() + CHECK_MS * 2 + 400;
        for (int i = 0; i < n; i++) keys(ic, KeyEvent.KEYCODE_TAB, 0);
        for (int i = 0; i < times; i++) keys(ic, KeyEvent.KEYCODE_ENTER, 0);
        for (int i = 0; i < back; i++) {
            keys(ic, KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON);
        }
    }

    /** โฟกัสกลับมาที่ช่องพิมพ์ไหม ถ้ากลับมาแต่คีย์บอร์ดหุบ เปิดคืนให้ */
    private boolean backInBox() {
        if (inBox()) {
            if (!isInputViewShown() && Build.VERSION.SDK_INT >= 28) requestShowSelf(0);
            return true;
        }
        warning = "แตะช่อง \"ส่งข้อความ\" 1 ครั้ง แล้วพูดต่อได้เลย";
        status(warning);
        return false;
    }

    /** ส่งข้อความในกล่องเข้าคอม แล้วตรวจว่าไปจริงไหม ถ้าไม่ไปลองวิธีถัดไป */
    private void sendBox() {
        enqueue(() -> trySend(BACK_TABS.length), 0);
    }

    private void trySend(int left) {
        if (!inBox() || !boxHasText()) return;
        int mode = prefs.getInt(KEY_SEND_MODE, MODE_CTRL_ENTER);
        enqueueFirst(() -> checkBack(() -> {
            if (!boxHasText()) {
                sendLost = 0;
                prefs.edit().putBoolean(KEY_SEND_OK, true).apply();
                return;
            }
            clearNewlines();   // วิธีที่ไม่ได้ผลอาจทิ้งบรรทัดใหม่ไว้
            if (!prefs.getBoolean(KEY_SEND_OK, false)) {
                prefs.edit().putInt(KEY_SEND_MODE, (mode + 1) % BACK_TABS.length).apply();
            }
            if (left > 1) {
                enqueueFirst(() -> trySend(left - 1), 0);
            } else {
                prefs.edit().putBoolean(KEY_SEND_OK, false).apply();
                warning = "ข้อความยังค้างในกล่อง แตะรูปเครื่องบินกระดาษ";
                status(warning);
            }
        }, () -> {
            // ข้อความน่าจะไปแล้ว แต่โฟกัสไม่กลับ ครั้งหน้าใช้จำนวนถอยแบบอื่น
            if (prefs.getBoolean(KEY_SEND_OK, false) && ++sendLost < 2) return;
            sendLost = 0;
            prefs.edit().putBoolean(KEY_SEND_OK, false)
                    .putInt(KEY_SEND_MODE, mode % (BACK_TABS.length - 1) + 1).apply();
        }), 0);
        enqueueFirst(() -> {
            if (mode == MODE_CTRL_ENTER) {
                InputConnection ic = getCurrentInputConnection();
                if (ic != null) keys(ic, KeyEvent.KEYCODE_ENTER, KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON);
            } else {
                pressButton(1, 1, BACK_TABS[mode]);
            }
        }, CHECK_MS);
    }

    /**
     * กล่องว่าง ปุ่มถัดจากช่องพิมพ์คือ [⌫] แล้ว [↵]
     * กดทีละน้อยแล้วตรวจทุกครั้ง ถ้าโฟกัสหลุดให้หยุดทันที จะได้ไม่พลาดไปกด Enter ในคอม
     */
    private void barKey(int n, int times) {
        if (times <= 0) return;
        enqueue(() -> barStep(n, times), 0);
    }

    private void barStep(int n, int left) {
        if (!inBox() || boxHasText()) return;
        boolean self = prefs.getBoolean(KEY_BAR_SELF, prefs.getInt(KEY_SEND_MODE, MODE_CTRL_ENTER) == 3);
        boolean sure = prefs.getBoolean(KEY_BAR_OK, false);
        int now = self || !sure ? 1 : Math.min(left, 3);
        enqueueFirst(() -> checkBack(() -> {
            prefs.edit().putBoolean(KEY_BAR_OK, true).putBoolean(KEY_BAR_SELF, self).apply();
            barLost = 0;
            if (left > now) enqueueFirst(() -> barStep(n, left - now), 0);
        }, () -> {
            if (sure && ++barLost < 2) return;   // หลุดครั้งเดียวอาจแค่เครื่องช้า ยังไม่เปลี่ยนวิธี
            barLost = 0;
            prefs.edit().putBoolean(KEY_BAR_OK, false).putBoolean(KEY_BAR_SELF, !self).apply();
        }), 0);
        enqueueFirst(() -> pressButton(n, now, self ? 0 : n), self ? CHECK_MS : 350);
    }

    /** ตรวจว่าโฟกัสกลับมาที่ช่องพิมพ์ ถ้ายัง รออีกหน่อยแล้วตรวจซ้ำก่อนตัดสิน */
    private void checkBack(Runnable ok, Runnable lost) {
        if (inBox()) {
            backInBox();
            ok.run();
            return;
        }
        enqueueFirst(() -> {
            if (backInBox()) ok.run();
            else lost.run();
        }, 0);
        enqueueFirst(() -> { }, CHECK_MS);
    }

    private void enterKey() {
        if (autoSend()) barKey(2, 1);
        else enqueue(() -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER), ENTER_GAP_MS);
    }

    /** พิมพ์ข้อความ แล้วส่งเข้าคอมให้เลยถ้าเปิดโหมดส่งเอง */
    private void deliver(String text) {
        if (text.isEmpty()) return;
        commit(text);
        if (autoSend()) sendBox();
    }

    private void press(int backspaces) {
        if (backspaces <= 0) return;
        if (autoSend()) clearNewlines();
        if (autoSend() && !boxHasText()) {
            barKey(1, backspaces);   // ข้อความอยู่ในคอมแล้ว ต้องใช้ปุ่มลบของรีโมท
            return;
        }
        for (int i = 0; i < backspaces; i++) {
            enqueue(() -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL), KEY_GAP_MS);
        }
    }

    private void backspaceOnce() {
        typed.deleteChar();
        press(1);
    }

    /** กด Enter ตามจำนวนที่สั่ง ถ้ายังมีข้อความค้างในกล่องรีโมท จะส่งเข้าคอมให้ก่อน */
    private void pressEnter(int times) {
        if (autoSend()) sendBox();
        for (int i = 0; i < times; i++) enterKey();
        typed.clear();
    }

    // ---------- ปิดเสียงตึ๊ดของตัวฟังเสียง ----------

    /** ตัวฟังเสียงของ Google ร้องตึ๊ดทุกครั้งที่เริ่ม/จบรอบ ปิดเองไม่ได้ จึงปิดเสียงสื่อระหว่างฟัง */
    private void muteBeep() {
        main.removeCallbacks(unmute);
        if (!prefs.getBoolean(KEY_MUTE_BEEP, true) || prefs.getBoolean(KEY_MUTED, false)) return;
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am.isStreamMute(AudioManager.STREAM_MUSIC)) return;   // ผู้ใช้ปิดเสียงไว้เอง อย่าไปยุ่ง
        // จำลงเครื่องก่อน เผื่อแอปถูกปิดกลางคัน จะได้เปิดเสียงคืนให้รอบหน้า
        prefs.edit().putBoolean(KEY_MUTED, true).commit();
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0);
    }

    private void unmuteNow() {
        main.removeCallbacks(unmute);
        if (!prefs.getBoolean(KEY_MUTED, false)) return;
        ((AudioManager) getSystemService(AUDIO_SERVICE))
                .adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
        prefs.edit().putBoolean(KEY_MUTED, false).apply();
    }

    private void handleSpeech(String spoken) {
        warning = "";
        Commands.Parsed p = Commands.parse(spoken);
        switch (p.kind) {
            case DELETE_ALL:
                press(typed.deleteAll());
                status("ลบทั้งหมดแล้ว");
                break;
            case DELETE_WORD:
                for (int i = 0; i < p.times; i++) press(typed.deleteWord());
                status("ลบคำแล้ว");
                break;
            case SEND:
                if (autoSend() && boxHasText()) sendBox();
                else enterKey();
                typed.clear();
                status("ส่งแล้ว");
                break;
            default:
                if (!p.text.isEmpty()) deliver(typed.append(p.text));
                if (p.enters > 0) pressEnter(p.enters);
                status(p.text + (p.enters > 0 ? " ↵" : ""));
        }
    }

    // ---------- ไมค์ ----------

    private void toggleLang() {
        prefs.edit().putBoolean(KEY_LANG_EN, !prefs.getBoolean(KEY_LANG_EN, false)).apply();
        refresh();
        if (listening) {
            destroyRecognizer();
            scheduleRestart(200);
        }
    }

    private void toggleMic() {
        if (listening) {
            stopMic(false);
            status("หยุดฟังแล้ว");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status("เครื่องนี้ไม่มีตัวฟังเสียง ให้ติดตั้งแอป Google ก่อน");
            return;
        }
        destroyRecognizer();
        listening = true;
        silentRounds = 0;
        refresh();
        muteBeep();
        scheduleRestart(120);   // รอให้ระบบปิดเสียงทันก่อนตัวฟังเริ่ม
    }

    /** cancel = true ทิ้งเสียงที่ค้าง, false รอให้ถอดประโยคสุดท้ายจนจบ */
    private void stopMic(boolean cancel) {
        listening = false;
        main.removeCallbacks(restart);
        main.removeCallbacks(unmute);
        main.postDelayed(unmute, cancel ? 600 : 2500);   // รอให้เสียงตึ๊ดตอนจบผ่านไปก่อน
        if (cancel) {
            destroyRecognizer();
        } else if (recognizer != null) {
            recognizer.stopListening();
        }
        refresh();
    }

    private void destroyRecognizer() {
        if (recognizer == null) return;
        recognizer.destroy();
        recognizer = null;
    }

    private void scheduleRestart(long delay) {
        main.removeCallbacks(restart);
        main.postDelayed(restart, delay);
    }

    private void beginRound() {
        if (!listening) return;
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new Listener(recognizer));
        }
        String lang = prefs.getBoolean(KEY_LANG_EN, false) ? "en-US" : "th-TH";
        recognizer.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName()));
    }

    private void fail(String msg) {
        stopMic(true);
        status(msg);
    }

    private static String first(Bundle b) {
        ArrayList<String> l = b == null ? null
                : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return l == null || l.isEmpty() || l.get(0) == null ? "" : l.get(0).trim();
    }

    private final class Listener implements RecognitionListener {
        private final SpeechRecognizer owner;

        Listener(SpeechRecognizer owner) {
            this.owner = owner;
        }

        /** ผลจากตัวฟังที่เลิกใช้ไปแล้ว ไม่ต้องสนใจ */
        private boolean stale() {
            return owner != recognizer;
        }

        @Override
        public void onReadyForSpeech(Bundle params) {
            if (!stale() && listening) status(warning.isEmpty() ? "กำลังฟัง… พูดได้เลย" : warning);
        }

        @Override
        public void onPartialResults(Bundle b) {
            String t = first(b);
            if (!stale() && !t.isEmpty()) status(t);
        }

        @Override
        public void onResults(Bundle b) {
            if (stale()) return;
            String t = first(b);
            if (!t.isEmpty()) {
                silentRounds = 0;
                handleSpeech(t);
            }
            if (listening) scheduleRestart(100);
        }

        @Override
        public void onError(int error) {
            if (stale() || !listening) return;
            switch (error) {
                case SpeechRecognizer.ERROR_NO_MATCH:
                case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                    if (++silentRounds >= MAX_SILENT_ROUNDS) {
                        fail("ไม่ได้ยินเสียงนานแล้ว ปิดไมค์ให้ แตะไมค์เพื่อพูดต่อ");
                    } else {
                        scheduleRestart(150);
                    }
                    break;
                case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                    fail("ยังไม่ได้อนุญาตไมค์ เปิดแอป พูดพิมพ์ แล้วกดข้อ 1");
                    break;
                case SpeechRecognizer.ERROR_NETWORK:
                case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                    fail("เน็ตมีปัญหา ตัวฟังเสียงใช้ไม่ได้");
                    break;
                case 12:   // ERROR_LANGUAGE_NOT_SUPPORTED
                case 13:   // ERROR_LANGUAGE_UNAVAILABLE
                    fail("ตัวฟังเสียงของเครื่องยังไม่มีภาษานี้");
                    break;
                default:   // ไม่ว่าง / หลุดชั่วคราว: สร้างใหม่แล้วลองอีก
                    destroyRecognizer();
                    if (++silentRounds >= MAX_SILENT_ROUNDS) {
                        fail("ตัวฟังเสียงมีปัญหา (รหัส " + error + ")");
                    } else {
                        scheduleRestart(600);
                    }
            }
        }

        @Override
        public void onBeginningOfSpeech() {
        }

        @Override
        public void onRmsChanged(float rmsdB) {
        }

        @Override
        public void onBufferReceived(byte[] buffer) {
        }

        @Override
        public void onEndOfSpeech() {
        }

        @Override
        public void onEvent(int eventType, Bundle params) {
        }
    }
}
