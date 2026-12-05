package com.bas.livesub;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;

import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** ตัวแปลข้อความ: Google แปลภาษา (ออนไลน์) และ ML Kit ของ Google (ออฟไลน์) */
public final class Translators {

    private static final Map<String, Translator> CACHE = new HashMap<>();

    private Translators() {
    }

    /** แปลด้วย Google แปลภาษาแบบออนไลน์ (ไม่ต้องใช้คีย์) */
    public static String googleWeb(String text, String sl, String tl) throws Exception {
        String url = "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t"
                + "&sl=" + sl + "&tl=" + tl + "&q=" + URLEncoder.encode(text, "UTF-8");
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(8000);
        con.setReadTimeout(10000);
        try {
            int code = con.getResponseCode();
            if (code != 200) throw new Exception("Google แปลภาษาตอบกลับ " + code);
            InputStream is = con.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            JSONArray root = new JSONArray(bos.toString("UTF-8"));
            JSONArray parts = root.getJSONArray(0);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                JSONArray p = parts.optJSONArray(i);
                if (p != null && !p.isNull(0)) sb.append(p.optString(0, ""));
            }
            return sb.toString().trim();
        } finally {
            con.disconnect();
        }
    }

    private static synchronized Translator get(String sl, String tl) {
        String k = sl + ">" + tl;
        Translator t = CACHE.get(k);
        if (t == null) {
            t = Translation.getClient(new TranslatorOptions.Builder()
                    .setSourceLanguage(sl)
                    .setTargetLanguage(tl)
                    .build());
            CACHE.put(k, t);
        }
        return t;
    }

    /** โหลดโมเดลแปลออฟไลน์ไว้ก่อน (เรียกจากเธรดพื้นหลังเท่านั้น) */
    public static void prepareMlkit(String sl, String tl) throws Exception {
        Tasks.await(get(sl, tl).downloadModelIfNeeded(new DownloadConditions.Builder().build()),
                10, TimeUnit.MINUTES);
    }

    /** แปลแบบออฟไลน์ในเครื่อง (เรียกจากเธรดพื้นหลังเท่านั้น) */
    public static String mlkit(String text, String sl, String tl) throws Exception {
        Translator t = get(sl, tl);
        Tasks.await(t.downloadModelIfNeeded(new DownloadConditions.Builder().build()), 10, TimeUnit.MINUTES);
        return Tasks.await(t.translate(text), 20, TimeUnit.SECONDS).trim();
    }

    public static synchronized void closeAll() {
        for (Translator t : CACHE.values()) {
            try {
                t.close();
            } catch (Exception ignored) {
            }
        }
        CACHE.clear();
    }
}
