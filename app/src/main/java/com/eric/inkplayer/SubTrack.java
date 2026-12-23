package com.eric.inkplayer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** 一条字幕轨（外挂文件或 MKV 内嵌）。扫描线程写入、界面线程读取，所以关键方法加锁。 */
public final class SubTrack {
    public static final int EXT = 0;
    public static final int EMB = 1;

    public final int source;
    // 内嵌轨信息
    public int num;
    public String codec = "";
    public String lang = "";
    public String name = "";
    /** 文字字幕为 true；图片字幕为 false。 */
    public boolean text = true;
    public boolean supported = true;
    public byte[] strip;
    public boolean zlib;
    public double defDurMs;
    // 外挂信息
    public byte[] raw;
    public String rawFile = "";
    public String enc = "auto";
    public String encUsed = "";
    public boolean zh;

    private final ArrayList<SubCue> cues = new ArrayList<>();
    private boolean dirty;
    private long lastSort;
    private long maxDur;

    public SubTrack(int source) {
        this.source = source;
    }

    public synchronized void add(SubCue c) {
        cues.add(c);
        dirty = true;
    }

    public synchronized void setCues(List<SubCue> list) {
        cues.clear();
        cues.addAll(list);
        dirty = true;
        finalizeCues();
    }

    public synchronized int size() {
        return cues.size();
    }

    public synchronized SubCue first() {
        return cues.isEmpty() ? null : cues.get(0);
    }

    public synchronized List<SubCue> snapshot() {
        return new ArrayList<>(cues);
    }

    /** 按开始时间排序，并补齐缺失或异常的结束时间。 */
    public synchronized void finalizeCues() {
        Collections.sort(cues, new Comparator<SubCue>() {
            @Override
            public int compare(SubCue a, SubCue b) {
                return Long.compare(a.s, b.s);
            }
        });
        long md = 0;
        int n = cues.size();
        for (int i = 0; i < n; i++) {
            SubCue c = cues.get(i);
            if (!(c.e > c.s)) {
                long nx = i + 1 < n ? cues.get(i + 1).s : Long.MAX_VALUE;
                long lim = c.s + 4000;
                if (nx > c.s && nx < lim) {
                    c.e = nx;
                } else if (nx == Long.MAX_VALUE) {
                    c.e = c.s + 3000;
                } else {
                    c.e = lim;
                }
            }
            md = Math.max(md, c.e - c.s);
        }
        maxDur = Math.min(md, 120000);
        dirty = false;
        lastSort = System.currentTimeMillis();
    }

    /** 返回在 tMs 时刻应显示的文字（最多 3 条同时显示）。 */
    public synchronized String activeText(long tMs) {
        int n = cues.size();
        if (n == 0) {
            return "";
        }
        if (dirty && System.currentTimeMillis() - lastSort > 300) {
            finalizeCues();
        }
        int lo = 0, hi = n - 1, idx = -1;
        while (lo <= hi) {
            int m = (lo + hi) >>> 1;
            if (cues.get(m).s <= tMs) {
                idx = m;
                lo = m + 1;
            } else {
                hi = m - 1;
            }
        }
        long lim = maxDur > 0 ? maxDur : 10000;
        ArrayList<String> out = new ArrayList<>();
        int seen = 0;
        for (int i = idx; i >= 0 && seen < 200 && cues.get(i).s >= tMs - lim && out.size() < 3; i--, seen++) {
            SubCue c = cues.get(i);
            if (c.e > tMs && !out.contains(c.t)) {
                out.add(0, c.t);
            }
        }
        if (out.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < out.size(); i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(out.get(i));
        }
        return sb.toString();
    }
}
