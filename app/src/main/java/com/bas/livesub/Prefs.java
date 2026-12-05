package com.bas.livesub;

import android.content.Context;
import android.content.SharedPreferences;

/** เก็บค่าตั้งค่าของแอป */
public final class Prefs {
    public static final String[] LANG_NAMES = {"ไทย", "English", "日本語", "中文", "한국어"};
    public static final String[] LANG_PROMPT = {"Thai", "English", "Japanese", "Simplified Chinese", "Korean"};
    public static final String[] MODELS = {"gemini-flash-lite-latest", "gemini-flash-latest"};

    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getSharedPreferences("livesub", Context.MODE_PRIVATE);
    }

    public String apiKey() { return sp.getString("key", ""); }
    public String model() { return sp.getString("model", MODELS[0]); }
    public int langIndex() { return sp.getInt("lang", 0); }
    public int chunkSec() { return sp.getInt("chunk", 4); }
    public int textSize() { return sp.getInt("size", 18); }
    public boolean showOriginal() { return sp.getBoolean("orig", false); }
    public int historyLines() { return sp.getInt("lines", 3); }

    public void save(String key, String model, int lang, int chunk, int size, boolean orig, int lines) {
        sp.edit()
                .putString("key", key.trim())
                .putString("model", model.trim().isEmpty() ? MODELS[0] : model.trim())
                .putInt("lang", lang)
                .putInt("chunk", chunk)
                .putInt("size", size)
                .putBoolean("orig", orig)
                .putInt("lines", lines)
                .apply();
    }
}
