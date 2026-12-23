package com.eric.inkplayer;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** 外挂字幕的编码识别（UTF-8 / UTF-16 / GBK / Big5 / Shift-JIS）与解码。 */
public final class TextEncoding {
    private TextEncoding() {}

    private static final String SIMP = "这个们来说时为学国会过对还点发开么没后种见与关电动门问间现经机长东书车风马鸟鱼";
    private static final String TRAD = "這個們來說時為學國會過對還點發開麼沒後種見與關電動門問間現經機長東書車風馬鳥魚";

    private static int cnt(String s, String set) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (set.indexOf(s.charAt(i)) >= 0) {
                n++;
            }
        }
        return n;
    }

    private static int fffd(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '\uFFFD') {
                n++;
            }
        }
        return n;
    }

    private static boolean validUtf8(byte[] b) {
        try {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(b));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    public static String detect(byte[] u8) {
        int n = u8.length;
        if (n >= 3 && (u8[0] & 0xFF) == 0xEF && (u8[1] & 0xFF) == 0xBB && (u8[2] & 0xFF) == 0xBF) {
            return "UTF-8";
        }
        if (n >= 2 && (u8[0] & 0xFF) == 0xFF && (u8[1] & 0xFF) == 0xFE) {
            return "UTF-16LE";
        }
        if (n >= 2 && (u8[0] & 0xFF) == 0xFE && (u8[1] & 0xFF) == 0xFF) {
            return "UTF-16BE";
        }
        if (validUtf8(u8)) {
            return "UTF-8";
        }
        int m = Math.min(n, 2000), ze = 0, zo = 0;
        for (int i = 0; i < m; i++) {
            if (u8[i] == 0) {
                if ((i & 1) == 1) {
                    zo++;
                } else {
                    ze++;
                }
            }
        }
        if (ze + zo > m * 0.3) {
            return zo >= ze ? "UTF-16LE" : "UTF-16BE";
        }
        byte[] sample = Arrays.copyOf(u8, Math.min(n, 200000));
        String best = "GB18030";
        double bestScore = -1e18;
        for (String enc : new String[]{"GB18030", "Big5", "Shift_JIS"}) {
            String txt;
            try {
                txt = new String(sample, Charset.forName(enc));
            } catch (Exception e) {
                continue;
            }
            double score = -5.0 * fffd(txt);
            if (enc.equals("GB18030")) {
                score += cnt(txt, SIMP);
            } else if (enc.equals("Big5")) {
                score += cnt(txt, TRAD);
            } else {
                int k = 0;
                for (int i = 0; i < txt.length(); i++) {
                    char c = txt.charAt(i);
                    if (c >= 0x3040 && c <= 0x30FF) {
                        k++;
                    }
                }
                score += k;
            }
            if (score > bestScore) {
                bestScore = score;
                best = enc;
            }
        }
        return best;
    }

    public static String decode(byte[] u8, String enc) {
        String t;
        try {
            t = new String(u8, Charset.forName(enc));
        } catch (Exception e) {
            t = new String(u8, StandardCharsets.UTF_8);
        }
        if (!t.isEmpty() && t.charAt(0) == '\uFEFF') {
            t = t.substring(1);
        }
        return t;
    }
}
