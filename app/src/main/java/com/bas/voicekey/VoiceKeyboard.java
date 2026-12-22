package com.bas.voicekey;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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

/** คีย์บอร์ดไมค์: พูดแล้วพิมพ์ให้ พูดว่า Enter แล้วกด Enter ให้ */
public class VoiceKeyboard extends InputMethodService {

    static final String PREFS = "voicekey";
    static final String KEY_LANG_EN = "lang_en";
    static final String KEY_DOUBLE_ENTER = "double_enter";

    private static final int MAX_SILENT_ROUNDS = 12;   // เงียบราว 1 นาทีแล้วปิดไมค์เอง
    private static final int KEY_GAP_MS = 12;          // เว้นจังหวะปุ่ม กันคอมปลายทางรับไม่ทัน
    private static final int ENTER_GAP_MS = 500;

    private static final int C_BG = Color.rgb(17, 24, 39);
    private static final int C_KEY = Color.rgb(55, 65, 81);
    private static final int C_ACCENT = Color.rgb(15, 118, 110);
    private static final int C_REC = Color.rgb(200, 30, 30);

    private final Handler main = new Handler(Looper.getMainLooper());
    private final TypedBuffer typed = new TypedBuffer();

    // คิวการพิมพ์: ทุกอย่างส่งเรียงลำดับ ข้อความจะไม่แซง Backspace
    private static final class Op {
        final Runnable run;
        final int gapAfter;

        Op(Runnable run, int gapAfter) {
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

    private final Runnable restart = this::beginRound;

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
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
            commit(" ");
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

    // ---------- วงจรของคีย์บอร์ด ----------

    @Override
    public void onStartInput(EditorInfo info, boolean restarting) {
        super.onStartInput(info, restarting);
        if (!restarting) typed.clear();
    }

    @Override
    public void onFinishInput() {
        // ออกจากช่องเดิมแล้ว ห้ามส่งปุ่มที่ค้างไปลงช่องอื่น
        ops.clear();
        super.onFinishInput();
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        stopMic(true);
        super.onFinishInputView(finishingInput);
    }

    @Override
    public void onDestroy() {
        stopMic(true);
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---------- ส่งข้อความและปุ่ม ----------

    private void enqueue(Runnable r, int gap) {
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
        op.run.run();
        main.postDelayed(this::pump, op.gapAfter);
    }

    private void commit(String text) {
        if (text.isEmpty()) return;
        enqueue(() -> {
            InputConnection ic = getCurrentInputConnection();
            if (ic != null) ic.commitText(text, 1);
        }, 40);
    }

    private void press(int backspaces) {
        for (int i = 0; i < backspaces; i++) {
            enqueue(() -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL), KEY_GAP_MS);
        }
    }

    private void backspaceOnce() {
        typed.deleteChar();
        press(1);
    }

    /** กด Enter ตามจำนวนที่สั่ง (โหมดกล่องข้อความ: ครั้งแรกส่งข้อความ ครั้งที่สองกด Enter จริง) */
    private void pressEnter(int times) {
        int n = times;
        if (prefs.getBoolean(KEY_DOUBLE_ENTER, false) && !typed.isEmpty()) n++;
        for (int i = 0; i < n; i++) {
            enqueue(() -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER), ENTER_GAP_MS);
        }
        typed.clear();
    }

    private void handleSpeech(String spoken) {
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
                enqueue(() -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER), ENTER_GAP_MS);
                typed.clear();
                status("ส่งแล้ว");
                break;
            default:
                if (!p.text.isEmpty()) commit(typed.append(p.text));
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
        beginRound();
    }

    /** cancel = true ทิ้งเสียงที่ค้าง, false รอให้ถอดประโยคสุดท้ายจนจบ */
    private void stopMic(boolean cancel) {
        listening = false;
        main.removeCallbacks(restart);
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
            if (!stale() && listening) status("กำลังฟัง… พูดได้เลย");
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
