package com.eric.inkplayer;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 选择哪条字幕：默认选中文；同时选中多个外挂字幕时，优先与视频同名、文件名含“简/chs/zh”的。 */
public final class SubSelect {
    private SubSelect() {}

    private static final Pattern ZH_FILE =
            Pattern.compile("chs|简|zh|chi|中|sc\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /**
     * 返回选择键："e<序号>" 为外挂，"m<轨道号>" 为内嵌，"off" 为关闭。
     * 规则：有中文字幕就选（简体优先）；没有中文但有外挂就选第一个外挂；否则关闭。
     */
    public static String decide(List<SubTrack> ext, List<SubTrack> emb) {
        SubTrack bestZh = null;
        String bestKey = null;
        for (int i = 0; i < ext.size(); i++) {
            SubTrack t = ext.get(i);
            if (SubInfo.isZh(t) && (bestZh == null || SubInfo.zhPref(t) > SubInfo.zhPref(bestZh))) {
                bestZh = t;
                bestKey = "e" + i;
            }
        }
        for (SubTrack t : emb) {
            if (t.supported && SubInfo.isZh(t) && (bestZh == null || SubInfo.zhPref(t) > SubInfo.zhPref(bestZh))) {
                bestZh = t;
                bestKey = "m" + t.num;
            }
        }
        if (bestKey != null) {
            return bestKey;
        }
        return ext.isEmpty() ? "off" : "e0";
    }

    /** 在一批新加载的外挂字幕里选出最合适的（必须有内容）；都没有内容时返回 null。 */
    public static SubTrack pickBest(List<SubTrack> batch, String videoName) {
        String base = videoName == null ? "" : videoName;
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        base = base.toLowerCase(Locale.US);
        SubTrack best = null;
        int bestScore = -1;
        for (SubTrack t : batch) {
            if (t.size() == 0) {
                continue;
            }
            String n = t.name.toLowerCase(Locale.US);
            int s = 0;
            if (!base.isEmpty() && n.startsWith(base)) {
                s += 2;
            }
            if (ZH_FILE.matcher(n).find()) {
                s += 3;
            }
            if (s > bestScore) {
                bestScore = s;
                best = t;
            }
        }
        return best;
    }
}
