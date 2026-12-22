package com.bas.voicekey;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** แยกว่าประโยคที่พูดเป็นคำสั่ง หรือเป็นข้อความที่ต้องพิมพ์ */
public final class Commands {

    public enum Kind { TEXT, SEND, DELETE_WORD, DELETE_ALL }

    public static final class Parsed {
        public final Kind kind;
        public final String text;   // ใช้กับ TEXT (ว่างได้ ถ้าพูดแค่ Enter)
        public final int enters;    // จำนวน Enter ที่ต้องกดหลังพิมพ์
        public final int times;     // จำนวนคำที่ลบ

        Parsed(Kind kind, String text, int enters, int times) {
            this.kind = kind;
            this.text = text;
            this.enters = enters;
            this.times = times;
        }
    }

    // ตัวฟังเสียงสะกดคำว่า Enter ได้หลายแบบ ("อินเตอร์" ไม่อยู่ในนี้ เพราะเป็นคำจริง)
    private static final String ENTER = "(?:enter|เอ็?น[ \\-]?[เแ]?[ตท]อร?์?|เอ็นเต้อ)";
    private static final Pattern ENTER_AT_END = Pattern.compile(
            "(?:^|(?<![a-zA-Z]))(?:(?:กด|press)\\s*)?" + ENTER + "$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern DELETE = Pattern.compile("(?:ลบ(?:คำ)?(?:ล่าสุด)?\\s*ๆ?\\s*)+");
    private static final Set<String> DELETE_EN =
            new HashSet<>(Arrays.asList("delete", "backspace", "แบ็คสเปซ", "แบ็กสเปซ"));
    private static final Set<String> DELETE_ALL = new HashSet<>(Arrays.asList(
            "ลบทั้งหมด", "ลบหมด", "ลบให้หมด", "ลบหมดเลย", "ลบทั้งหมดเลย", "delete all", "clear all"));
    private static final Set<String> SEND = new HashSet<>(Arrays.asList("ส่ง", "ส่งเลย", "send"));

    private Commands() {
    }

    public static Parsed parse(String spoken) {
        String s = strip(spoken);
        String low = s.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        String joined = hasThai(low) ? low.replace(" ", "") : low;

        if (DELETE_ALL.contains(joined)) return new Parsed(Kind.DELETE_ALL, "", 0, 0);
        if (SEND.contains(joined)) return new Parsed(Kind.SEND, "", 0, 0);
        if (DELETE_EN.contains(joined)) return new Parsed(Kind.DELETE_WORD, "", 0, 1);
        if (DELETE.matcher(low).matches()) {
            int n = 0;
            for (int i = low.indexOf("ลบ"); i >= 0; i = low.indexOf("ลบ", i + 2)) n++;
            for (int i = low.indexOf('ๆ'); i >= 0; i = low.indexOf('ๆ', i + 1)) n++;
            return new Parsed(Kind.DELETE_WORD, "", 0, n);
        }
        if (joined.equals("อินเตอร์") || joined.equals("กดอินเตอร์")) {
            return new Parsed(Kind.TEXT, "", 1, 0);
        }

        // "สวัสดีครับ enter" = พิมพ์ สวัสดีครับ แล้วกด Enter
        int enters = 0;
        while (true) {
            java.util.regex.Matcher m = ENTER_AT_END.matcher(s);
            if (!m.find()) break;
            s = strip(s.substring(0, m.start()));
            enters++;
        }
        return new Parsed(Kind.TEXT, s, enters, 0);
    }

    /** ตัดช่องว่างหัวท้าย และจุดที่ตัวฟังเสียงชอบใส่ต่อท้ายคำสั่ง */
    private static String strip(String s) {
        String t = s.trim();
        String cut = t.replaceAll("[.,\\s]+$", "");
        // ตัดจุดทิ้งเฉพาะเมื่อเป็นคำสั่ง ข้อความปกติเก็บจุดไว้
        return ENTER_AT_END.matcher(cut).find() || cut.length() <= 12 ? cut : t;
    }

    static boolean hasThai(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x0E00 && c <= 0x0E7F) return true;
        }
        return false;
    }
}
