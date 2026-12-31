package com.bas.voicekey;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** หน้าตั้งค่า 4 ขั้น + ช่องทดลองพูด */
public class MainActivity extends Activity {

    private static final int INK = Color.rgb(30, 41, 59);
    private static final int ACCENT = Color.rgb(15, 118, 110);

    private Button btnMic;
    private Button btnEnable;
    private Button btnChoose;
    private Button btnTap;
    private boolean askedMic = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        SharedPreferences prefs = getSharedPreferences(VoiceKeyboard.PREFS, MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(241, 245, 249));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(28), dp(18), dp(28));
        scroll.addView(root);

        TextView title = text(root, "พูดพิมพ์", 26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ACCENT);
        text(root, "คีย์บอร์ดไมค์ พูดแล้วพิมพ์ลงคอมที่รีโมทอยู่", 15);

        heading(root, "ตั้งค่าครั้งแรก 4 ขั้น");
        btnMic = button(root);
        btnMic.setOnClickListener(v -> askMic());
        btnEnable = button(root);
        btnEnable.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        btnChoose = button(root);
        btnChoose.setOnClickListener(v -> imm().showInputMethodPicker());
        btnTap = button(root);
        btnTap.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        text(root, "ข้อ 4: ในหน้าที่เปิดขึ้นมา เลือก \"แอปที่ติดตั้ง\" > \"พูดพิมพ์ ตัวช่วยกดส่ง\" > เปิด\n"
                + "ตัวช่วยนี้ทำได้แค่แตะปุ่มแทนนิ้ว อ่านหน้าจอไม่ได้\n\n"
                + "ถ้าขึ้นว่า \"การตั้งค่าที่จำกัด\" ให้กดปุ่มข้างล่าง แล้วกด ⋮ มุมขวาบน "
                + "> \"อนุญาตการตั้งค่าที่จำกัด\" จากนั้นกลับมากดข้อ 4 ใหม่", 14);
        Button info = button(root);
        info.setText("เปิดหน้าข้อมูลแอป (ใช้เมื่อเปิดข้อ 4 ไม่ได้)");
        info.setOnClickListener(v -> startActivity(new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));

        heading(root, "ลองพูดที่นี่ก่อน");
        EditText test = new EditText(this);
        test.setHint("แตะตรงนี้ แล้วกด 🎤 พูด");
        test.setTextColor(INK);
        test.setHintTextColor(Color.rgb(100, 116, 139));
        test.setMinLines(3);
        test.setGravity(Gravity.TOP);
        test.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), Color.rgb(148, 163, 184));
        test.setBackground(bg);
        root.addView(test);

        heading(root, "คำสั่งเสียง");
        text(root, "• \"Enter\" = กด Enter (พูดต่อท้ายประโยคก็ได้ เช่น \"สวัสดีครับ Enter\")\n"
                + "• \"ลบ\" = ลบคำล่าสุด (พูด \"ลบ ลบ\" = ลบ 2 คำ)\n"
                + "• \"ลบทั้งหมด\" = ลบทุกอย่างที่พูดไปตั้งแต่ Enter ครั้งก่อน\n"
                + "• \"ส่ง\" = ส่งข้อความที่ค้างในกล่อง ถ้าไม่มีจะกด Enter", 15);

        heading(root, "Chrome Remote Desktop");
        text(root, "1. คลิกเมาส์ตรงที่อยากพิมพ์ในจอคอม\n"
                + "2. เปิดคีย์บอร์ด แตะ 🎤 พูด\n"
                + "3. พูดจบ ข้อความเข้าคอมเอง ไม่ต้องกดเครื่องบินกระดาษ\n"
                + "4. พูด \"Enter\" เมื่ออยากกด Enter", 15);
        Switch sw = new Switch(this);
        sw.setText("พูดจบแล้วส่งเข้าคอมเอง");
        sw.setTextColor(INK);
        sw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        sw.setMinHeight(dp(48));
        sw.setChecked(prefs.getBoolean(VoiceKeyboard.KEY_AUTO_SEND, true));
        sw.setOnCheckedChangeListener((v, on) ->
                prefs.edit().putBoolean(VoiceKeyboard.KEY_AUTO_SEND, on).apply());
        root.addView(sw);
        text(root, "มีผลเฉพาะในแอปรีโมทและเบราว์เซอร์ ไม่มีผลกับ LINE หรือแอปอื่น "
                + "ถ้าใช้พิมพ์ในเว็บทั่วไป ให้ปิดก่อน ไม่งั้นจะไปแตะปุ่มที่อยู่เหนือคีย์บอร์ดด้านขวา", 13);

        Switch mute = new Switch(this);
        mute.setText("ปิดเสียงตึ๊ดตอนฟัง");
        mute.setTextColor(INK);
        mute.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        mute.setMinHeight(dp(48));
        mute.setChecked(prefs.getBoolean(VoiceKeyboard.KEY_MUTE_BEEP, true));
        mute.setOnCheckedChangeListener((v, on) ->
                prefs.edit().putBoolean(VoiceKeyboard.KEY_MUTE_BEEP, on).apply());
        root.addView(mute);
        text(root, "ระหว่างเปิดไมค์ เสียงเพลง/วิดีโอในมือถือจะเงียบไปด้วย ปิดไมค์แล้วเสียงกลับมาเอง", 13);

        setContentView(scroll);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) refresh();   // กลับจากหน้าตั้งค่าหรือหน้าต่างเลือกคีย์บอร์ด
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        refresh();
    }

    private void askMic() {
        if (micOk()) return;
        if (askedMic && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            // เคยปฏิเสธถาวร ระบบจะไม่ถามอีก ต้องไปเปิดเอง
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        askedMic = true;
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
    }

    private boolean micOk() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void refresh() {
        boolean enabled = false;
        for (InputMethodInfo i : imm().getEnabledInputMethodList()) {
            if (i.getPackageName().equals(getPackageName())) enabled = true;
        }
        String cur = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        boolean chosen = cur != null && cur.startsWith(getPackageName() + "/");
        step(btnMic, "1. อนุญาตไมโครโฟน", micOk());
        step(btnEnable, "2. เปิดใช้คีย์บอร์ด \"พูดพิมพ์\"", enabled);
        step(btnChoose, "3. เลือกคีย์บอร์ด \"พูดพิมพ์\"", chosen);
        String acc = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        step(btnTap, "4. เปิดตัวช่วยกดส่ง", acc != null && acc.contains(getPackageName() + "/"));
    }

    private void step(Button b, String label, boolean done) {
        b.setText(done ? "✓  " + label : label);
        b.setTextColor(done ? ACCENT : Color.WHITE);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(10));
        g.setColor(done ? Color.rgb(204, 251, 241) : ACCENT);
        b.setBackground(g);
    }

    private InputMethodManager imm() {
        return (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
    }

    private TextView text(LinearLayout parent, String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(INK);
        t.setLineSpacing(0, 1.15f);
        parent.addView(t);
        return t;
    }

    private void heading(LinearLayout parent, String s) {
        TextView t = text(parent, s, 18);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(22), 0, dp(6));
    }

    private Button button(LinearLayout parent) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52));
        p.bottomMargin = dp(8);
        parent.addView(b, p);
        return b;
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }
}
