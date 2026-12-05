package com.bas.livesub;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** ดาวน์โหลดและเก็บโมเดลฟังเสียงออฟไลน์ (Vosk) */
public final class ModelManager {

    public interface Progress {
        void onProgress(String msg);
    }

    private ModelManager() {
    }

    public static File modelDir(Context c, int src) {
        return new File(new File(c.getFilesDir(), "vosk"), Prefs.VOSK_MODELS[src]);
    }

    public static boolean hasModel(Context c, int src) {
        return new File(modelDir(c, src), ".done").exists();
    }

    public static void delete(Context c, int src) {
        deleteRec(modelDir(c, src));
    }

    public static void download(Context c, int src, Progress p) throws IOException {
        String name = Prefs.VOSK_MODELS[src];
        File dest = modelDir(c, src);
        deleteRec(dest);
        if (!dest.mkdirs() && !dest.isDirectory()) throw new IOException("สร้างโฟลเดอร์ไม่ได้");
        String destPath = dest.getCanonicalPath() + File.separator;

        HttpURLConnection con = (HttpURLConnection) new URL(
                "https://alphacephei.com/vosk/models/" + name + ".zip").openConnection();
        con.setConnectTimeout(20000);
        con.setReadTimeout(60000);
        int code = con.getResponseCode();
        if (code != 200) throw new IOException("ดาวน์โหลดไม่ได้ (" + code + ")");
        final long total = con.getContentLengthLong();

        final long[] read = {0};
        final long[] lastReport = {0};
        InputStream counting = new FilterInputStream(con.getInputStream()) {
            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int n = super.read(b, off, len);
                if (n > 0) {
                    read[0] += n;
                    if (read[0] - lastReport[0] > 512 * 1024) {
                        lastReport[0] = read[0];
                        String pct = total > 0 ? (read[0] * 100 / total) + "%" : (read[0] / 1048576) + "MB";
                        p.onProgress("กำลังดาวน์โหลดโมเดลฟังเสียง " + Prefs.SRC_NAMES[src]
                                + "\n" + pct + " (ครั้งแรกครั้งเดียว)");
                    }
                }
                return n;
            }
        };

        try (ZipInputStream zis = new ZipInputStream(counting)) {
            ZipEntry e;
            byte[] buf = new byte[65536];
            while ((e = zis.getNextEntry()) != null) {
                String entry = e.getName();
                int slash = entry.indexOf('/');
                String rel = slash >= 0 ? entry.substring(slash + 1) : entry;   // ตัดโฟลเดอร์บนสุดออก
                if (rel.isEmpty()) continue;
                File out = new File(dest, rel);
                if (!out.getCanonicalPath().startsWith(destPath)) continue;      // กันไฟล์หลุดโฟลเดอร์
                if (e.isDirectory()) {
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null) parent.mkdirs();
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    int n;
                    while ((n = zis.read(buf)) > 0) fos.write(buf, 0, n);
                }
            }
        } finally {
            con.disconnect();
        }
        p.onProgress("กำลังติดตั้งโมเดล…");
        if (!new File(dest, ".done").createNewFile() && !hasModel(c, src)) {
            throw new IOException("ติดตั้งโมเดลไม่สำเร็จ");
        }
    }

    private static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRec(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
