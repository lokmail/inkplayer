package com.eric.inkplayer;

/** 一条字幕：开始/结束时间（毫秒）与文字。 */
public final class SubCue {
    public long s;
    public long e;
    public final String t;

    public SubCue(long s, long e, String t) {
        this.s = s;
        this.e = e;
        this.t = t;
    }
}
