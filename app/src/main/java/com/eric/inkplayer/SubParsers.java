package com.eric.inkplayer;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** SRT / WebVTT / ASS(SSA) 文本解析。只保留文字，去掉样式、颜色和特效。 */
public final class SubParsers {
    private SubParsers() {}

    private static final Pattern TAG_BRACE = Pattern.compile("\\{\\\\[^}]*\\}");
    private static final Pattern TAG_HTML = Pattern.compile("<[^>\\n]*>");
    private static final Pattern ASS_BRACE = Pattern.compile("\\{[^}]*\\}");
    private static final Pattern ASS_DRAW = Pattern.compile("\\{[^}]*\\\\p[1-9]");
    private static final Pattern MULTI_NL = Pattern.compile("\n{2,}");
    private static final Pattern SRT_TIME = Pattern.compile(
            "(\\d+):(\\d{2}):(\\d{2})[,.](\\d{1,3})\\s*-->\\s*(\\d+):(\\d{2}):(\\d{2})[,.](\\d{1,3})");
    private static final Pattern VTT_TIME = Pattern.compile(
            "(?:(\\d+):)?(\\d{2}):(\\d{2})[.,](\\d{3})\\s*-->\\s*(?:(\\d+):)?(\\d{2}):(\\d{2})[.,](\\d{3})");
    private static final Pattern ASS_TIME = Pattern.compile("(\\d+):(\\d{2}):(\\d{2})[.:](\\d{1,3})");
    private static final Pattern VTT_SKIP = Pattern.compile("^\\s*(WEBVTT|NOTE|STYLE|REGION)");
    private static final Pattern VTT_HEAD = Pattern.compile("^\\s*WEBVTT");
    private static final Pattern ASS_HEAD = Pattern.compile("\\[Script Info\\]|\\[Events\\]", Pattern.CASE_INSENSITIVE);

    static boolean isWs(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\uFEFF';
    }

    static String trimWs(String s) {
        int a = 0, b = s.length();
        while (a < b && isWs(s.charAt(a))) {
            a++;
        }
        while (b > a && isWs(s.charAt(b - 1))) {
            b--;
        }
        return s.substring(a, b);
    }

    static long frac(String s) {
        return Long.parseLong((s + "00").substring(0, 3));
    }

    private static long ms(String h, String m, String s, String f) {
        long hh = h == null ? 0 : Long.parseLong(h);
        return (hh * 3600 + Long.parseLong(m) * 60 + Long.parseLong(s)) * 1000 + frac(f);
    }

    /** 去掉标签并清理空白，保留换行。 */
    public static String cleanText(String t) {
        t = TAG_BRACE.matcher(t).replaceAll("");
        t = TAG_HTML.matcher(t).replaceAll("");
        t = t.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
        StringBuilder sb = new StringBuilder();
        for (String line : t.split("\n", -1)) {
            line = trimWs(line);
            if (!line.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(line);
            }
        }
        return sb.toString();
    }

    /** ASS 文本：矢量绘图行返回空串，\N 转换行。 */
    public static String cleanAss(String t) {
        if (ASS_DRAW.matcher(t).find()) {
            return "";
        }
        t = ASS_BRACE.matcher(t).replaceAll("");
        t = t.replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ");
        return cleanText(t);
    }

    private static String normalizeNl(String s) {
        return s.replace("\r\n", "\n").replace('\r', '\n');
    }

    public static List<SubCue> parseSrt(String text) {
        List<SubCue> out = new ArrayList<>();
        for (String block : MULTI_NL.split(normalizeNl(text))) {
            String[] lines = block.split("\n", -1);
            int ti = -1;
            Matcher m = null;
            for (int k = 0; k < Math.min(3, lines.length); k++) {
                Matcher mm = SRT_TIME.matcher(lines[k]);
                if (mm.find()) {
                    ti = k;
                    m = mm;
                    break;
                }
            }
            if (ti < 0) {
                continue;
            }
            String t = cleanText(join(lines, ti + 1));
            if (!t.isEmpty()) {
                out.add(new SubCue(ms(m.group(1), m.group(2), m.group(3), m.group(4)),
                        ms(m.group(5), m.group(6), m.group(7), m.group(8)), t));
            }
        }
        return out;
    }

    public static List<SubCue> parseVtt(String text) {
        List<SubCue> out = new ArrayList<>();
        for (String block : MULTI_NL.split(normalizeNl(text))) {
            if (VTT_SKIP.matcher(block).find()) {
                continue;
            }
            String[] lines = block.split("\n", -1);
            int ti = -1;
            Matcher m = null;
            for (int k = 0; k < Math.min(2, lines.length); k++) {
                Matcher mm = VTT_TIME.matcher(lines[k]);
                if (mm.find()) {
                    ti = k;
                    m = mm;
                    break;
                }
            }
            if (ti < 0) {
                continue;
            }
            String t = cleanText(join(lines, ti + 1));
            if (!t.isEmpty()) {
                out.add(new SubCue(ms(m.group(1), m.group(2), m.group(3), m.group(4)),
                        ms(m.group(5), m.group(6), m.group(7), m.group(8)), t));
            }
        }
        return out;
    }

    public static List<SubCue> parseAss(String text) {
        List<SubCue> out = new ArrayList<>();
        boolean inEv = false;
        List<String> fmt = new ArrayList<>();
        for (String s : new String[]{"layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text"}) {
            fmt.add(s);
        }
        for (String raw : normalizeNl(text).split("\n", -1)) {
            String line = trimWs(raw);
            String low = line.toLowerCase();
            if (low.startsWith("[events]")) {
                inEv = true;
                continue;
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                inEv = false;
                continue;
            }
            if (!inEv) {
                continue;
            }
            if (low.startsWith("format:")) {
                fmt = new ArrayList<>();
                for (String f : line.substring(7).split(",")) {
                    fmt.add(trimWs(f).toLowerCase());
                }
                continue;
            }
            if (!low.startsWith("dialogue:")) {
                continue;
            }
            String body = line.substring(9);
            int st = 0;
            while (st < body.length() && isWs(body.charAt(st))) {
                st++;
            }
            body = body.substring(st);
            List<String> parts = new ArrayList<>();
            int from = 0;
            for (int k = 0; k < fmt.size() - 1; k++) {
                int i = body.indexOf(',', from);
                if (i < 0) {
                    break;
                }
                parts.add(body.substring(from, i));
                from = i + 1;
            }
            parts.add(body.substring(from));
            int si = fmt.indexOf("start"), ei = fmt.indexOf("end"), ti = fmt.indexOf("text");
            if (si < 0 || ei < 0 || ti < 0 || ti >= parts.size() || parts.get(ti).isEmpty()
                    || si >= parts.size() || ei >= parts.size()) {
                continue;
            }
            Matcher a = ASS_TIME.matcher(parts.get(si));
            Matcher b = ASS_TIME.matcher(parts.get(ei));
            if (!a.find() || !b.find()) {
                continue;
            }
            String t = cleanAss(parts.get(ti));
            if (!t.isEmpty()) {
                out.add(new SubCue(ms(a.group(1), a.group(2), a.group(3), a.group(4)),
                        ms(b.group(1), b.group(2), b.group(3), b.group(4)), t));
            }
        }
        return out;
    }

    public static List<SubCue> parseByContent(String text) {
        if (VTT_HEAD.matcher(text).find()) {
            return parseVtt(text);
        }
        if (ASS_HEAD.matcher(text).find()) {
            return parseAss(text);
        }
        return parseSrt(text);
    }

    private static String join(String[] lines, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < lines.length; i++) {
            if (i > from) {
                sb.append('\n');
            }
            sb.append(lines[i]);
        }
        return sb.toString();
    }
}
