package com.eric.inkplayer;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** 字幕轨的显示名称与“是否中文”判断。 */
public final class SubInfo {
    private SubInfo() {}

    private static final Map<String, String> LANG = new HashMap<>();

    static {
        String[][] kv = {
                {"chi", "中文"}, {"zho", "中文"}, {"zh", "中文"}, {"cmn", "中文"}, {"yue", "粤语"},
                {"eng", "英文"}, {"en", "英文"}, {"jpn", "日文"}, {"ja", "日文"}, {"kor", "韩文"}, {"ko", "韩文"},
                {"fre", "法文"}, {"fra", "法文"}, {"fr", "法文"}, {"ger", "德文"}, {"deu", "德文"}, {"de", "德文"},
                {"spa", "西班牙文"}, {"es", "西班牙文"}, {"rus", "俄文"}, {"ru", "俄文"}, {"und", "未标注"}};
        for (String[] p : kv) {
            LANG.put(p[0], p[1]);
        }
    }

    private static final int CI = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final Pattern ZH_LANG = Pattern.compile("^(zh|chi|zho|cmn|yue|chs|cht)", CI);
    private static final Pattern ZH_NAME = Pattern.compile("中|chinese|chs|cht|简|繁|粤|[\\W_]zh[\\W_]|^zh", CI);
    private static final Pattern SIMP_NAME = Pattern.compile("简|chs|[\\W_]sc[\\W_]|hans|gb", CI);

    public static String langName(String l) {
        if (l == null || l.isEmpty()) {
            return "未标注";
        }
        String k = l.toLowerCase();
        String v = LANG.get(k);
        if (v != null) {
            return v;
        }
        int i = k.indexOf('-');
        if (i > 0) {
            v = LANG.get(k.substring(0, i));
            if (v != null) {
                return v;
            }
        }
        return l;
    }

    public static String codecName(String c) {
        if (c.contains("UTF8") || c.contains("ASCII")) {
            return "SRT";
        }
        if (c.contains("ASS")) {
            return "ASS";
        }
        if (c.contains("SSA")) {
            return "SSA";
        }
        if (c.contains("WEBVTT")) {
            return "VTT";
        }
        if (c.contains("PGS")) {
            return "PGS 图片字幕";
        }
        if (c.contains("VOBSUB")) {
            return "VobSub 图片字幕";
        }
        if (c.contains("DVBSUB")) {
            return "DVB 图片字幕";
        }
        return c;
    }

    public static boolean isZh(SubTrack t) {
        return ZH_LANG.matcher(t.lang == null ? "" : t.lang).find()
                || ZH_NAME.matcher(t.name == null ? "" : t.name).find()
                || t.zh;
    }

    public static int zhPref(SubTrack t) {
        return SIMP_NAME.matcher(t.name == null ? "" : t.name).find() ? 2 : 1;
    }

    /** 面板里的一行显示文字。 */
    public static String label(SubTrack t) {
        if (t.source == SubTrack.EXT) {
            return "外挂 · " + t.name + (t.size() == 0 ? "（无内容）" : "");
        }
        String nm = "内嵌 · " + langName(t.lang) + (t.name.isEmpty() ? "" : " · " + t.name) + " · " + codecName(t.codec);
        return t.supported ? nm : nm + "（不支持）";
    }

    /** 解析外挂字幕：按 enc（"auto" 为自动识别）解码，并判断是否为中文字幕。 */
    public static void parseExt(SubTrack t) {
        String enc = "auto".equals(t.enc) ? TextEncoding.detect(t.raw) : t.enc;
        t.encUsed = enc;
        t.setCues(SubParsers.parseByContent(TextEncoding.decode(t.raw, enc)));
        int cjk = 0, tot = 0;
        java.util.List<SubCue> snap = t.snapshot();
        for (int i = 0; i < Math.min(60, snap.size()); i++) {
            String s = snap.get(i).t;
            for (int k = 0; k < s.length(); k++) {
                tot++;
                char ch = s.charAt(k);
                if (ch >= 0x4E00 && ch <= 0x9FFF) {
                    cjk++;
                }
            }
        }
        t.zh = tot > 0 && cjk / (double) tot > 0.3;
    }
}
