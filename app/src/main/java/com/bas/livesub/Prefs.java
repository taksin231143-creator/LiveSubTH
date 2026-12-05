package com.bas.livesub;

import android.content.Context;
import android.content.SharedPreferences;

/** เก็บค่าตั้งค่าของแอป */
public final class Prefs {
    // ภาษาปลายทาง (แปลเป็น)
    public static final String[] LANG_NAMES = {"ไทย", "English", "日本語", "中文", "한국어"};
    public static final String[] LANG_PROMPT = {"Thai", "English", "Japanese", "Simplified Chinese", "Korean"};
    public static final String[] LANG_CODES = {"th", "en", "ja", "zh", "ko"};

    // ภาษาในคลิป (ใช้กับโหมดฟังในเครื่อง)
    public static final String[] SRC_NAMES = {"อังกฤษ (English)", "จีน (中文)", "ญี่ปุ่น (日本語)", "เกาหลี (한국어)"};
    public static final String[] SRC_CODES = {"en", "zh", "ja", "ko"};
    public static final String[] VOSK_MODELS = {
            "vosk-model-small-en-us-0.15",
            "vosk-model-small-cn-0.22",
            "vosk-model-small-ja-0.22",
            "vosk-model-small-ko-0.22"};

    // โหมดการทำงาน
    public static final int MODE_GEMINI = 0;
    public static final int MODE_GOOGLE = 1;
    public static final int MODE_OFFLINE = 2;
    public static final String[] MODE_NAMES = {
            "Gemini AI — แม่นสุด (ต้องมีเน็ต ใช้โควตา)",
            "Google แปลภาษา — ไม่ใช้โควตา (ต้องมีเน็ต)",
            "ออฟไลน์ทั้งหมด — ไม่ต้องใช้เน็ตเลย"};

    public static final String[] MODELS = {"gemini-flash-lite-latest", "gemini-flash-latest"};

    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getSharedPreferences("livesub", Context.MODE_PRIVATE);
    }

    public String apiKey() { return sp.getString("key", ""); }
    public String model() { return sp.getString("model", MODELS[0]); }
    public int langIndex() { return sp.getInt("lang", 0); }
    public int chunkSec() { return sp.getInt("chunk", 6); }
    public int textSize() { return sp.getInt("size", 18); }
    public boolean showOriginal() { return sp.getBoolean("orig", false); }
    public int historyLines() { return sp.getInt("lines", 3); }
    public int mode() { return sp.getInt("mode", MODE_GEMINI); }
    public int srcIndex() { return sp.getInt("src", 0); }

    public String targetCode() { return LANG_CODES[langIndex()]; }
    public String srcCode() { return SRC_CODES[srcIndex()]; }

    public SharedPreferences.Editor edit() { return sp.edit(); }
}
