package com.bas.voicekey;

import java.text.BreakIterator;
import java.util.Locale;

/**
 * จำข้อความที่พิมพ์ไปตั้งแต่ Enter ครั้งล่าสุด เพื่อรู้ว่าต้องกด Backspace กี่ครั้ง
 * (มองไม่เห็นข้อความในคอม จึงต้องจำเอง และจะไม่ลบเกินที่แอปนี้พิมพ์)
 */
public final class TypedBuffer {
    private final StringBuilder sb = new StringBuilder();

    /** คืนข้อความที่ต้องพิมพ์จริง โดยเว้นวรรคให้เมื่อต่อกับคำภาษาอังกฤษ/ตัวเลข */
    public String append(String text) {
        if (text.isEmpty()) return "";
        String out = text;
        if (sb.length() > 0 && (isLatin(sb.charAt(sb.length() - 1)) || isLatin(text.charAt(0)))) {
            out = " " + text;
        }
        sb.append(out);
        return out;
    }

    public void appendRaw(String text) {
        sb.append(text);
    }

    /** ลบคำท้ายสุด คืนจำนวน Backspace ที่ต้องกด */
    public int deleteWord() {
        int end = sb.length();
        while (end > 0 && Character.isWhitespace(sb.charAt(end - 1))) end--;
        int start = 0;
        if (end > 0) {
            BreakIterator bi = BreakIterator.getWordInstance(new Locale("th", "TH"));
            bi.setText(sb.substring(0, end));
            start = Math.max(0, bi.preceding(end));
            // ชื่อเฉพาะมักถูกหั่นเหลือตัวเดียว เช่น บา|ส ให้ลบต่อจนครบคำ
            while (end - start < 2 && start > 0 && !Character.isWhitespace(sb.charAt(start - 1))) {
                start = Math.max(0, bi.preceding(start));
            }
            // ลบวรรคหน้าคำไปด้วย
            while (start > 0 && Character.isWhitespace(sb.charAt(start - 1))) start--;
        }
        return cut(start);
    }

    public int deleteAll() {
        return cut(0);
    }

    public void deleteChar() {
        if (sb.length() > 0) cut(sb.offsetByCodePoints(sb.length(), -1));
    }

    public void clear() {
        sb.setLength(0);
    }

    public boolean isEmpty() {
        return sb.length() == 0;
    }

    @Override
    public String toString() {
        return sb.toString();
    }

    private int cut(int from) {
        int n = sb.codePointCount(from, sb.length());
        sb.setLength(from);
        return n;
    }

    private static boolean isLatin(char c) {
        return c < 0x80 && !Character.isWhitespace(c);
    }
}
