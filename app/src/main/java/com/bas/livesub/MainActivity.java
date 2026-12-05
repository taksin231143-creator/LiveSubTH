package com.bas.livesub;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ_PROJECTION = 11;
    private static final int REQ_PERMS = 12;

    private Prefs prefs;
    private EditText etKey;
    private EditText etModel;
    private Spinner spLang;
    private Spinner spMode;
    private Spinner spSrc;
    private LinearLayout geminiBox;
    private LinearLayout srcBox;
    private SeekBar sbChunk;
    private SeekBar sbSize;
    private SeekBar sbLines;
    private TextView tvLines;
    private TextView tvChunk;
    private TextView tvSize;
    private Switch swOrig;
    private Button btnStart;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        setContentView(buildUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshButton();
    }

    // ---------- หน้าจอ ----------

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(245, 247, 250));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(18);
        root.setPadding(p, dp(28), p, p);
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("ซับแปลสด");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.rgb(30, 58, 138));
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("ฟังเสียงจากคลิปหรือเกม แล้วขึ้นคำแปลลอยทับจอ");
        sub.setTextColor(Color.DKGRAY);
        root.addView(sub);

        // ปุ่มเริ่ม/หยุด
        btnStart = new Button(this);
        btnStart.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        btnStart.setTextColor(Color.WHITE);
        btnStart.setAllCaps(false);
        btnStart.setOnClickListener(v -> onStartStop());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(60));
        blp.topMargin = dp(18);
        root.addView(btnStart, blp);

        LinearLayout card = card(root);

        label(card, "โหมดการแปล");
        spMode = new Spinner(this);
        spMode.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, Prefs.MODE_NAMES));
        spMode.setSelection(prefs.mode());
        card.addView(spMode);
        TextView modeHint = new TextView(this);
        modeHint.setText("• Gemini: ฟังและแปลด้วย AI แม่นสุด แต่ใช้โควตาฟรีวันละ ~500 ครั้ง\n"
                + "• Google แปลภาษา: ฟังเสียงในเครื่อง แล้วแปลด้วย Google ไม่จำกัด\n"
                + "• ออฟไลน์: ไม่ใช้เน็ตเลย แต่แปลไม่แม่นเท่า (ครั้งแรกต้องโหลดโมเดล ~70–110MB)");
        modeHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        modeHint.setTextColor(Color.GRAY);
        card.addView(modeHint);

        // ภาษาในคลิป (เฉพาะโหมดฟังในเครื่อง)
        srcBox = new LinearLayout(this);
        srcBox.setOrientation(LinearLayout.VERTICAL);
        label(srcBox, "ภาษาที่พูดในคลิป");
        spSrc = new Spinner(this);
        spSrc.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, Prefs.SRC_NAMES));
        spSrc.setSelection(prefs.srcIndex());
        srcBox.addView(spSrc);
        card.addView(srcBox);

        geminiBox = new LinearLayout(this);
        geminiBox.setOrientation(LinearLayout.VERTICAL);
        card.addView(geminiBox);

        spMode.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                updateModeUi();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        label(geminiBox, "1. Gemini API Key (ฟรี)");
        etKey = new EditText(this);
        etKey.setHint("วางคีย์ที่ขึ้นต้นด้วย AIza…");
        etKey.setSingleLine(true);
        etKey.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        etKey.setText(prefs.apiKey());
        geminiBox.addView(etKey);
        Button getKey = new Button(this);
        getKey.setAllCaps(false);
        getKey.setText("ขอคีย์ฟรีที่ Google AI Studio");
        getKey.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://aistudio.google.com/apikey"))));
        geminiBox.addView(getKey);

        label(card, "2. แปลเป็นภาษา");
        spLang = new Spinner(this);
        spLang.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, Prefs.LANG_NAMES));
        spLang.setSelection(prefs.langIndex());
        card.addView(spLang);

        label(card, "3. แสดงประโยคต้นฉบับด้วย");
        swOrig = new Switch(this);
        swOrig.setText("โชว์ภาษาเดิมบรรทัดเล็กด้านบน");
        swOrig.setChecked(prefs.showOriginal());
        card.addView(swOrig);

        tvSize = label(card, "");
        sbSize = new SeekBar(this);
        sbSize.setMax(20);                       // 12..32 sp
        sbSize.setProgress(prefs.textSize() - 12);
        sbSize.setOnSeekBarChangeListener(simpleListener(() ->
                tvSize.setText("4. ขนาดตัวอักษร: " + (sbSize.getProgress() + 12))));
        card.addView(sbSize);
        tvSize.setText("4. ขนาดตัวอักษร: " + prefs.textSize());

        tvLines = label(card, "");
        sbLines = new SeekBar(this);
        sbLines.setMax(7);                       // 1..8 บรรทัด
        sbLines.setProgress(prefs.historyLines() - 1);
        sbLines.setOnSeekBarChangeListener(simpleListener(this::updateLinesLabel));
        card.addView(sbLines);
        updateLinesLabel();

        tvChunk = label(card, "");
        sbChunk = new SeekBar(this);
        sbChunk.setMax(6);                       // 2..8 วินาที
        sbChunk.setProgress(prefs.chunkSec() - 2);
        sbChunk.setOnSeekBarChangeListener(simpleListener(this::updateChunkLabel));
        card.addView(sbChunk);
        updateChunkLabel();

        label(card, "ชื่อโมเดล Gemini (ไม่ต้องแก้ ถ้าใช้ได้อยู่)");
        etModel = new EditText(this);
        etModel.setSingleLine(true);
        etModel.setText(prefs.model());
        card.addView(etModel);
        TextView modelHint = new TextView(this);
        modelHint.setText("เร็ว: " + Prefs.MODELS[0] + "\nแม่นกว่า: " + Prefs.MODELS[1]);
        modelHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        modelHint.setTextColor(Color.GRAY);
        card.addView(modelHint);

        LinearLayout help = card(root);
        TextView tips = new TextView(this);
        tips.setText("วิธีใช้\n"
                + "1) ใส่คีย์ แล้วกด \"เริ่มแปล\"\n"
                + "2) อนุญาตสิทธิ์ที่ระบบถาม (แสดงทับแอปอื่น, ไมค์, บันทึกหน้าจอ)\n"
                + "3) เปิด YouTube / TikTok / เกม ได้เลย ซับจะลอยขึ้นมา\n"
                + "4) ลากแถบบนของกรอบซับเพื่อย้าย กด ✕ เพื่อปิด\n"
                + "5) ประโยคเก่าจะเก็บไว้ เลื่อนขึ้นในกรอบเพื่ออ่านย้อนหลัง กด \"ล้าง\" เมื่อเปลี่ยนคลิป\n"
                + "6) แตะที่ประโยคซับ จะเปิดประโยคนั้นในแอป Google แปลภาษา (ดูคำแปลละเอียด/ฟังเสียง)\n\n"
                + "หมายเหตุ\n"
                + "• ซับจะช้ากว่าเสียงประมาณ 3–6 วินาที\n"
                + "• บางแอป (เช่น Netflix) ห้ามดักเสียง จะไม่มีซับขึ้น\n"
                + "• ถ้าขึ้นว่าโควตาเต็ม ให้เลื่อน \"ส่งเสียงไปแปลทุก\" ให้นานขึ้น");
        tips.setTextColor(Color.DKGRAY);
        tips.setLineSpacing(0, 1.2f);
        help.addView(tips);

        updateModeUi();
        return scroll;
    }

    private void updateLinesLabel() {
        tvLines.setText("5. ความสูงกรอบซับ: เห็นย้อนหลัง " + (sbLines.getProgress() + 1)
                + " ประโยค (เลื่อนขึ้นอ่านของเก่าได้)");
    }

    private void updateChunkLabel() {
        tvChunk.setText("6. ตัดประโยคทุก: " + (sbChunk.getProgress() + 2)
                + " วินาที (น้อย = เร็ว แต่ใช้โควตาเยอะ)");
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        int p = dp(14);
        c.setPadding(p, dp(4), p, p);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(14));
        c.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        parent.addView(c, lp);
        return c;
    }

    private TextView label(LinearLayout parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.rgb(30, 41, 59));
        t.setPadding(0, dp(14), 0, dp(2));
        parent.addView(t);
        return t;
    }

    private SeekBar.OnSeekBarChangeListener simpleListener(Runnable r) {
        return new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int v, boolean user) {
                r.run();
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
            }
        };
    }

    private void refreshButton() {
        if (btnStart == null) return;
        boolean on = CaptureService.running;
        btnStart.setText(on ? "■  หยุดแปล" : "▶  เริ่มแปล");
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(on ? Color.rgb(220, 38, 38) : Color.rgb(30, 58, 138));
        btnStart.setBackground(bg);
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    // ---------- การทำงาน ----------

    private void updateModeUi() {
        boolean gemini = spMode.getSelectedItemPosition() == Prefs.MODE_GEMINI;
        geminiBox.setVisibility(gemini ? View.VISIBLE : View.GONE);
        srcBox.setVisibility(gemini ? View.GONE : View.VISIBLE);
    }

    private void saveSettings() {
        String model = etModel.getText().toString().trim();
        prefs.edit()
                .putString("key", etKey.getText().toString().trim())
                .putString("model", model.isEmpty() ? Prefs.MODELS[0] : model)
                .putInt("lang", spLang.getSelectedItemPosition())
                .putInt("chunk", sbChunk.getProgress() + 2)
                .putInt("size", sbSize.getProgress() + 12)
                .putBoolean("orig", swOrig.isChecked())
                .putInt("lines", sbLines.getProgress() + 1)
                .putInt("mode", spMode.getSelectedItemPosition())
                .putInt("src", spSrc.getSelectedItemPosition())
                .apply();
    }

    /** โหลดโมเดลที่โหมดฟังในเครื่องต้องใช้ แล้วค่อยทำขั้นต่อไป */
    private void ensureModels(Runnable next) {
        final int mode = prefs.mode();
        if (mode == Prefs.MODE_GEMINI) {
            next.run();
            return;
        }
        final int src = prefs.srcIndex();
        final String sl = prefs.srcCode();
        final String tl = prefs.targetCode();
        final boolean needVosk = !ModelManager.hasModel(this, src);

        final android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(this)
                .setTitle("กำลังเตรียมโหมดฟังในเครื่อง")
                .setMessage("กำลังตรวจสอบโมเดล…")
                .setCancelable(false)
                .create();
        dlg.show();

        new Thread(() -> {
            try {
                if (needVosk) {
                    ModelManager.download(this, src, msg -> runOnUiThread(() -> dlg.setMessage(msg)));
                }
                if (!sl.equals(tl)) {
                    runOnUiThread(() -> dlg.setMessage("กำลังโหลดตัวแปลออฟไลน์ของ Google\n(ครั้งแรกประมาณ 30MB)…"));
                    try {
                        Translators.prepareMlkit(sl, tl);
                    } catch (Exception e) {
                        // โหมด Google ใช้ตัวแปลออนไลน์ได้อยู่ ไม่ต้องหยุด
                        if (mode == Prefs.MODE_OFFLINE) throw e;
                    }
                }
                runOnUiThread(() -> {
                    dlg.dismiss();
                    next.run();
                });
            } catch (Exception e) {
                if (needVosk) ModelManager.delete(this, src);
                runOnUiThread(() -> {
                    dlg.dismiss();
                    Toast.makeText(this, "โหลดโมเดลไม่สำเร็จ ตรวจเน็ตแล้วลองใหม่\n(" + e.getMessage() + ")",
                            Toast.LENGTH_LONG).show();
                });
            }
        }, "models").start();
    }

    private void onStartStop() {
        saveSettings();
        if (CaptureService.running) {
            startService(new Intent(this, CaptureService.class).setAction(CaptureService.ACTION_STOP));
            btnStart.postDelayed(this::refreshButton, 400);
            return;
        }
        if (prefs.mode() == Prefs.MODE_GEMINI && prefs.apiKey().isEmpty()) {
            Toast.makeText(this, "ใส่ Gemini API Key ก่อนนะ", Toast.LENGTH_LONG).show();
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "เปิดสิทธิ์ \"แสดงทับแอปอื่น\" ให้ ซับแปลสด แล้วกลับมากดเริ่มอีกครั้ง",
                    Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        List<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_PERMS);
            return;
        }
        ensureModels(this::askProjection);
    }

    private void askProjection() {
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQ_PERMS) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "ต้องอนุญาต \"ไมโครโฟน\" แอปถึงจะฟังเสียงคลิปได้", Toast.LENGTH_LONG).show();
            return;
        }
        ensureModels(this::askProjection);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PROJECTION) return;
        if (resultCode != RESULT_OK || data == null) {
            Toast.makeText(this, "ยกเลิกแล้ว", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent svc = new Intent(this, CaptureService.class)
                .putExtra(CaptureService.EXTRA_CODE, resultCode)
                .putExtra(CaptureService.EXTRA_DATA, data);
        startForegroundService(svc);
        btnStart.postDelayed(this::refreshButton, 600);
        Toast.makeText(this, "เริ่มแล้ว! เปิดคลิปหรือเกมได้เลย", Toast.LENGTH_LONG).show();
        moveTaskToBack(true);
    }
}
