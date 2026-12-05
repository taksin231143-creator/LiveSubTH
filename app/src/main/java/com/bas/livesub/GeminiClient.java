package com.bas.livesub;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** ส่งเสียงไปให้ Gemini ถอดคำพูดและแปล */
public final class GeminiClient {

    public static final class Result {
        public final String original;
        public final String translation;
        public final String error;

        Result(String o, String t, String e) {
            original = o;
            translation = t;
            error = e;
        }
    }

    private final String apiKey;
    private final String model;
    private final String targetLang;

    public GeminiClient(String apiKey, String model, String targetLang) {
        this.apiKey = apiKey;
        this.model = model;
        this.targetLang = targetLang;
    }

    public Result translate(byte[] wav, String context) {
        HttpURLConnection con = null;
        try {
            String prompt =
                    "This audio is a short clip from a video, live stream or game. "
                    + "1) Transcribe any spoken words in their original language. "
                    + "2) Translate them naturally into " + targetLang + ", like movie subtitles. "
                    + "If there is no speech (only music, noise or silence), return empty strings. "
                    + "Do not explain. Reply only with JSON: {\"original\":\"...\",\"translation\":\"...\"}"
                    + (context.isEmpty() ? "" : "\nPrevious subtitles for context (do not repeat them): " + context);

            JSONObject audioPart = new JSONObject().put("inlineData",
                    new JSONObject()
                            .put("mimeType", "audio/wav")
                            .put("data", Base64.encodeToString(wav, Base64.NO_WRAP)));
            JSONObject textPart = new JSONObject().put("text", prompt);

            JSONObject body = new JSONObject()
                    .put("contents", new JSONArray().put(new JSONObject()
                            .put("role", "user")
                            .put("parts", new JSONArray().put(audioPart).put(textPart))))
                    .put("generationConfig", new JSONObject()
                            .put("temperature", 0.2)
                            .put("responseMimeType", "application/json"));

            URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/"
                    + model + ":generateContent");
            con = (HttpURLConnection) url.openConnection();
            con.setConnectTimeout(15000);
            con.setReadTimeout(30000);
            con.setRequestMethod("POST");
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            con.setRequestProperty("x-goog-api-key", apiKey);
            try (OutputStream os = con.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = con.getResponseCode();
            InputStream is = code >= 400 ? con.getErrorStream() : con.getInputStream();
            String resp = is == null ? "" : readAll(is);

            if (code != 200) {
                return new Result("", "", errorText(code, resp));
            }

            JSONObject json = new JSONObject(resp);
            JSONArray cands = json.optJSONArray("candidates");
            if (cands == null || cands.length() == 0) return new Result("", "", null);
            JSONObject content = cands.getJSONObject(0).optJSONObject("content");
            if (content == null) return new Result("", "", null);
            JSONArray parts = content.optJSONArray("parts");
            StringBuilder sb = new StringBuilder();
            if (parts != null) {
                for (int i = 0; i < parts.length(); i++) {
                    JSONObject p = parts.getJSONObject(i);
                    if (p.optBoolean("thought", false)) continue;
                    sb.append(p.optString("text", ""));
                }
            }
            return parseAnswer(sb.toString().trim());
        } catch (java.net.UnknownHostException e) {
            return new Result("", "", "ไม่มีอินเทอร์เน็ต");
        } catch (java.net.SocketTimeoutException e) {
            return new Result("", "", "เน็ตช้า รอบนี้แปลไม่ทัน");
        } catch (Exception e) {
            return new Result("", "", "ผิดพลาด: " + e.getMessage());
        } finally {
            if (con != null) con.disconnect();
        }
    }

    private static Result parseAnswer(String text) {
        if (text.isEmpty()) return new Result("", "", null);
        String t = text;
        int a = t.indexOf('{');
        int b = t.lastIndexOf('}');
        if (a >= 0 && b > a) {
            try {
                JSONObject o = new JSONObject(t.substring(a, b + 1));
                return new Result(o.optString("original", "").trim(),
                        o.optString("translation", "").trim(), null);
            } catch (Exception ignored) {
                // ตกไปแสดงข้อความดิบ
            }
        }
        return new Result("", t, null);
    }

    private static String errorText(int code, String resp) {
        String msg = "";
        try {
            msg = new JSONObject(resp).getJSONObject("error").optString("message", "");
        } catch (Exception ignored) {
        }
        if (code == 429) return "โควตาฟรีเต็มชั่วคราว รอสักครู่ หรือเพิ่มเวลาต่อรอบในหน้าตั้งค่า";
        if (code == 400 && msg.toLowerCase().contains("api key")) return "API Key ไม่ถูกต้อง ตรวจคีย์ในหน้าตั้งค่า";
        if (code == 403) return "คีย์นี้ใช้ไม่ได้ (403) ลองสร้างคีย์ใหม่";
        if (code == 404) return "ไม่พบโมเดลนี้ ลองเปลี่ยนชื่อโมเดลในหน้าตั้งค่า";
        if (code >= 500) return "เซิร์ฟเวอร์ Gemini มีปัญหา (" + code + ") ลองใหม่";
        return "ผิดพลาด " + code + (msg.isEmpty() ? "" : ": " + msg);
    }

    private static String readAll(InputStream is) throws java.io.IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toString("UTF-8");
    }

    /** ห่อเสียง PCM 16-bit mono เป็นไฟล์ WAV */
    public static byte[] toWav(byte[] pcm, int sampleRate) {
        int byteRate = sampleRate * 2;
        ByteArrayOutputStream out = new ByteArrayOutputStream(pcm.length + 44);
        writeStr(out, "RIFF");
        writeInt(out, 36 + pcm.length);
        writeStr(out, "WAVE");
        writeStr(out, "fmt ");
        writeInt(out, 16);
        writeShort(out, 1);      // PCM
        writeShort(out, 1);      // mono
        writeInt(out, sampleRate);
        writeInt(out, byteRate);
        writeShort(out, 2);      // block align
        writeShort(out, 16);     // bits
        writeStr(out, "data");
        writeInt(out, pcm.length);
        out.write(pcm, 0, pcm.length);
        return out.toByteArray();
    }

    private static void writeStr(ByteArrayOutputStream o, String s) {
        byte[] b = s.getBytes(StandardCharsets.US_ASCII);
        o.write(b, 0, b.length);
    }

    private static void writeInt(ByteArrayOutputStream o, int v) {
        o.write(v & 0xff);
        o.write((v >> 8) & 0xff);
        o.write((v >> 16) & 0xff);
        o.write((v >> 24) & 0xff);
    }

    private static void writeShort(ByteArrayOutputStream o, int v) {
        o.write(v & 0xff);
        o.write((v >> 8) & 0xff);
    }
}
