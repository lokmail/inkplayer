package com.eric.inkplayer;

import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * MKV / WebM 内嵌文字字幕扫描器。只读文件结构与字幕块，视频数据尽量跳过。
 * 不依赖 Android，可在普通 JVM 上测试。
 */
public final class MkvScanner {
    private MkvScanner() {}

    public interface ByteSource {
        long size();

        /** 从 pos 起最多读取 len 字节，返回实际读到的字节数；到达末尾返回 -1。 */
        int read(long pos, byte[] dst, int off, int len) throws IOException;
    }

    public interface Callback {
        void onTracks(List<SubTrack> tracks);

        void onProgress(float pct, int count);

        boolean cancelled();
    }

    public static final class Result {
        public boolean ok;
        public boolean cancelled;
        public String err = "";
    }

    private static final int ID_SEGMENT = 0x18538067;
    private static final int ID_INFO = 0x1549A966;
    private static final int ID_TRACKS = 0x1654AE6B;
    private static final int ID_CLUSTER = 0x1F43B675;
    private static final int ID_TIMECODE = 0xE7;
    private static final int ID_SIMPLEBLOCK = 0xA3;
    private static final int ID_BLOCKGROUP = 0xA0;
    private static final int ID_BLOCK = 0xA1;
    private static final int ID_BLOCKDUR = 0x9B;
    private static final int MAX_BLOCK = 4 * 1024 * 1024;

    private static final class Elem {
        int id;
        int o;
        long size;
    }

    private static final class Header {
        int id;
        long size;
        int hdr;
    }

    // ---------------- EBML 工具 ----------------

    private static int vlen(int b) {
        if (b == 0) {
            return 0;
        }
        int l = 1;
        while ((b & (0x80 >> (l - 1))) == 0) {
            l++;
        }
        return l;
    }

    private static long uintOf(byte[] b, int o, int n) {
        long x = 0;
        for (int i = 0; i < n; i++) {
            x = x * 256 + (b[o + i] & 0xFF);
        }
        return x;
    }

    private static String strOf(byte[] b, int o, int n) {
        String s = new String(b, o, n, StandardCharsets.UTF_8);
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == 0) {
            end--;
        }
        return s.substring(0, end);
    }

    private static List<Elem> children(byte[] b, int start, int end) {
        List<Elem> out = new ArrayList<>();
        int o = start;
        while (o < end) {
            int il = vlen(b[o] & 0xFF);
            if (il == 0 || il > 4 || o + il >= end) {
                break;
            }
            int id = 0;
            for (int i = 0; i < il; i++) {
                id = (id << 8) | (b[o + i] & 0xFF);
            }
            o += il;
            int sl = vlen(b[o] & 0xFF);
            if (sl == 0 || sl > 8 || o + sl > end) {
                break;
            }
            long val = (b[o] & 0xFF) & ((0x80 >> (sl - 1)) - 1);
            for (int i = 1; i < sl; i++) {
                val = val * 256 + (b[o + i] & 0xFF);
            }
            o += sl;
            if (o + val > end) {
                val = end - o;
            }
            Elem e = new Elem();
            e.id = id;
            e.o = o;
            e.size = val;
            out.add(e);
            o += (int) val;
        }
        return out;
    }

    static boolean isTextCodec(String c) {
        return c.startsWith("S_TEXT/") || c.equals("S_ASS") || c.equals("S_SSA");
    }

    private static List<SubTrack> parseTracks(byte[] b, int start, int end) {
        List<SubTrack> out = new ArrayList<>();
        for (Elem e : children(b, start, end)) {
            if (e.id != 0xAE) {
                continue;
            }
            int num = 0, type = 0;
            String codec = "", lang = "", bcp = "", name = "";
            double defDur = 0;
            byte[] strip = null;
            boolean zlib = false, enc = false;
            for (Elem c : children(b, e.o, e.o + (int) e.size)) {
                switch (c.id) {
                    case 0xD7:
                        num = (int) uintOf(b, c.o, (int) c.size);
                        break;
                    case 0x83:
                        type = (int) uintOf(b, c.o, (int) c.size);
                        break;
                    case 0x86:
                        codec = strOf(b, c.o, (int) c.size);
                        break;
                    case 0x22B59C:
                        lang = strOf(b, c.o, (int) c.size);
                        break;
                    case 0x22B59D:
                        bcp = strOf(b, c.o, (int) c.size);
                        break;
                    case 0x536E:
                        name = strOf(b, c.o, (int) c.size);
                        break;
                    case 0x23E383:
                        defDur = uintOf(b, c.o, (int) c.size) / 1e6;
                        break;
                    case 0x6D80:
                        for (Elem ce : children(b, c.o, c.o + (int) c.size)) {
                            if (ce.id != 0x6240) {
                                continue;
                            }
                            for (Elem x : children(b, ce.o, ce.o + (int) ce.size)) {
                                if (x.id == 0x5034) {
                                    long algo = 0;
                                    byte[] settings = null;
                                    for (Elem y : children(b, x.o, x.o + (int) x.size)) {
                                        if (y.id == 0x4254) {
                                            algo = uintOf(b, y.o, (int) y.size);
                                        } else if (y.id == 0x4255) {
                                            settings = Arrays.copyOfRange(b, y.o, y.o + (int) y.size);
                                        }
                                    }
                                    if (algo == 0) {
                                        zlib = true;
                                    } else if (algo == 3) {
                                        strip = settings != null ? settings : new byte[0];
                                    }
                                } else if (x.id == 0x5035) {
                                    enc = true;
                                }
                            }
                        }
                        break;
                    default:
                        break;
                }
            }
            if (type == 17 || codec.startsWith("S_")) {
                SubTrack t = new SubTrack(SubTrack.EMB);
                t.num = num;
                t.codec = codec;
                t.lang = !bcp.isEmpty() ? bcp : lang;
                t.name = name;
                t.defDurMs = defDur;
                t.strip = strip;
                t.zlib = zlib;
                t.text = isTextCodec(codec) && !enc;
                t.supported = t.text;
                out.add(t);
            }
        }
        return out;
    }

    private static byte[] inflate(byte[] data) throws DataFormatException {
        Inflater inf = new Inflater();
        try {
            inf.setInput(data);
            ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.max(64, data.length * 3));
            byte[] tmp = new byte[4096];
            while (!inf.finished()) {
                int n = inf.inflate(tmp);
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) {
                    break;
                }
                bos.write(tmp, 0, n);
            }
            return bos.toByteArray();
        } finally {
            inf.end();
        }
    }

    private static String assTextFromBlock(String s) {
        int i = -1;
        for (int k = 0; k < 8; k++) {
            i = s.indexOf(',', i + 1);
            if (i < 0) {
                return s;
            }
        }
        return s.substring(i + 1);
    }

    private static String decodeCue(SubTrack tr, byte[] data) {
        try {
            if (tr.strip != null && tr.strip.length > 0) {
                byte[] d = new byte[tr.strip.length + data.length];
                System.arraycopy(tr.strip, 0, d, 0, tr.strip.length);
                System.arraycopy(data, 0, d, tr.strip.length, data.length);
                data = d;
            }
            if (tr.zlib) {
                data = inflate(data);
            }
            String s = new String(data, StandardCharsets.UTF_8);
            if (tr.codec.contains("ASS") || tr.codec.contains("SSA")) {
                return SubParsers.cleanAss(assTextFromBlock(s));
            }
            return SubParsers.cleanText(s);
        } catch (Exception e) {
            return "";
        }
    }

    // ---------------- 扫描 ----------------

    private static final class Scan {
        final ByteSource src;
        final long size;
        final int chunk;
        byte[] buf = new byte[0];
        long bufStart = 0;
        int bufLen = 0;

        Scan(ByteSource src, int chunk) {
            this.src = src;
            this.size = src.size();
            this.chunk = Math.max(32, Math.min(chunk, 4096));
        }

        int readFully(long pos, byte[] dst, int want) throws IOException {
            int got = 0;
            while (got < want) {
                int n = src.read(pos + got, dst, got, want - got);
                if (n <= 0) {
                    break;
                }
                got += n;
            }
            return got;
        }

        /**
         * 保证 [pos, pos+len) 在缓冲区里；返回实际可用长度。
         * minRead：缓冲区里没有时至少读这么多（读表头用小块，这样大视频帧能被直接跳过，不用真的读出来）。
         */
        int ensure(long pos, long len, int minRead) throws IOException {
            len = Math.min(len, size - pos);
            if (len <= 0) {
                return 0;
            }
            if (pos >= bufStart && pos + len <= bufStart + bufLen) {
                return (int) len;
            }
            int want = (int) Math.min(Math.max(len, (long) minRead), size - pos);
            if (buf.length < want) {
                buf = new byte[want];
            }
            int got = readFully(pos, buf, want);
            bufStart = pos;
            bufLen = got;
            return (int) Math.min(len, got);
        }

        int ensure(long pos, long len) throws IOException {
            return ensure(pos, len, 0);
        }

        Header readHeader(long pos) throws IOException {
            int got = ensure(pos, 16, chunk);
            if (got < 2) {
                return null;
            }
            int o = (int) (pos - bufStart);
            int il = vlen(buf[o] & 0xFF);
            if (il == 0 || il > 4 || got < il + 1) {
                return null;
            }
            int id = 0;
            for (int i = 0; i < il; i++) {
                id = (id << 8) | (buf[o + i] & 0xFF);
            }
            int s0 = buf[o + il] & 0xFF;
            int sl = vlen(s0);
            if (sl == 0 || sl > 8 || got < il + sl) {
                return null;
            }
            int mask = (0x80 >> (sl - 1)) - 1;
            long val = s0 & mask;
            boolean ones = (s0 & mask) == mask;
            for (int i = 1; i < sl; i++) {
                int b = buf[o + il + i] & 0xFF;
                val = val * 256 + b;
                if (b != 0xFF) {
                    ones = false;
                }
            }
            Header h = new Header();
            h.id = id;
            h.size = ones ? -1 : val;
            h.hdr = il + sl;
            return h;
        }

        /** 找到下一个 Cluster 的起点，用于从损坏处恢复。 */
        long resync(long from) throws IOException {
            long p = from;
            long limit = Math.min(size, from + 256L * 1024 * 1024);
            while (p < limit - 4) {
                int got = ensure(p, Math.min(1 << 20, size - p), 1 << 20);
                if (got < 4) {
                    break;
                }
                int o = (int) (p - bufStart);
                for (int i = o; i < o + got - 3; i++) {
                    if ((buf[i] & 0xFF) == 0x1F && (buf[i + 1] & 0xFF) == 0x43
                            && (buf[i + 2] & 0xFF) == 0xB6 && (buf[i + 3] & 0xFF) == 0x75) {
                        return bufStart + i;
                    }
                }
                p += Math.max(1, got - 3);
            }
            return -1;
        }
    }

    public static Result scan(ByteSource src, int chunk, Callback cb) {
        Result res = new Result();
        List<SubTrack> list = new ArrayList<>();
        Map<Integer, SubTrack> trMap = new HashMap<>();
        try {
            Scan sc = new Scan(src, chunk);
            long size = sc.size;
            long pos = 0;
            long clusterTc = 0;
            double scale = 1e6;
            int count = 0;
            SubCue lastCue = null;
            double pendingDur = -1;
            long lastRep = 0;
            while (pos < size) {
                if (cb.cancelled()) {
                    res.cancelled = true;
                    return res;
                }
                Header h = sc.readHeader(pos);
                if (h == null) {
                    long np = sc.resync(pos + 1);
                    if (np < 0) {
                        break;
                    }
                    pos = np;
                    continue;
                }
                long dp = pos + h.hdr;
                boolean descended = false;
                switch (h.id) {
                    case ID_SEGMENT:
                        pos = dp;
                        descended = true;
                        break;
                    case ID_CLUSTER:
                        clusterTc = 0;
                        lastCue = null;
                        pendingDur = -1;
                        pos = dp;
                        descended = true;
                        break;
                    case ID_BLOCKGROUP:
                        lastCue = null;
                        pendingDur = -1;
                        pos = dp;
                        descended = true;
                        break;
                    case ID_INFO:
                    case ID_TRACKS: {
                        if (h.size < 0 || h.size > 32L * 1024 * 1024) {
                            pos = dp + Math.max(0, h.size);
                            break;
                        }
                        int got = sc.ensure(dp, h.size);
                        if (got < h.size) {
                            pos = size;
                            break;
                        }
                        int o = (int) (dp - sc.bufStart);
                        if (h.id == ID_INFO) {
                            for (Elem c : children(sc.buf, o, o + (int) h.size)) {
                                if (c.id == 0x2AD7B1) {
                                    long v = uintOf(sc.buf, c.o, (int) c.size);
                                    scale = v > 0 ? v : 1e6;
                                }
                            }
                        } else {
                            for (SubTrack t : parseTracks(sc.buf, o, o + (int) h.size)) {
                                list.add(t);
                                trMap.put(t.num, t);
                            }
                            cb.onTracks(list);
                        }
                        pos = dp + h.size;
                        break;
                    }
                    case ID_TIMECODE: {
                        if (h.size < 1 || h.size > 8) {
                            pos = dp + Math.max(0, h.size);
                            break;
                        }
                        sc.ensure(dp, h.size);
                        clusterTc = uintOf(sc.buf, (int) (dp - sc.bufStart), (int) h.size);
                        pos = dp + h.size;
                        break;
                    }
                    case ID_BLOCKDUR: {
                        if (h.size < 1 || h.size > 8) {
                            pos = dp + Math.max(0, h.size);
                            break;
                        }
                        sc.ensure(dp, h.size);
                        long d = uintOf(sc.buf, (int) (dp - sc.bufStart), (int) h.size);
                        double dur = d * scale / 1e6;
                        if (lastCue != null) {
                            lastCue.e = lastCue.s + Math.round(dur);
                        } else {
                            pendingDur = dur;
                        }
                        pos = dp + h.size;
                        break;
                    }
                    case ID_SIMPLEBLOCK:
                    case ID_BLOCK: {
                        lastCue = null;
                        if (h.id == ID_SIMPLEBLOCK) {
                            pendingDur = -1;
                        }
                        if (h.size < 4) {
                            pos = dp + Math.max(0, h.size);
                            break;
                        }
                        int g = sc.ensure(dp, Math.min(h.size, 16));
                        int o = (int) (dp - sc.bufStart);
                        int tl = vlen(sc.buf[o] & 0xFF);
                        if (tl == 0 || tl > 8 || g < tl + 3) {
                            pos = dp + h.size;
                            break;
                        }
                        long num = ((sc.buf[o] & 0xFF) & ((0x80 >> (tl - 1)) - 1)) * (long) Math.pow(256, tl - 1)
                                + (tl > 1 ? uintOf(sc.buf, o + 1, tl - 1) : 0);
                        SubTrack tr = trMap.get((int) num);
                        if (tr == null || !tr.supported || h.size > MAX_BLOCK) {
                            pos = dp + h.size;
                            break;
                        }
                        int g2 = sc.ensure(dp, h.size);
                        if (g2 < h.size) {
                            pos = size;
                            break;
                        }
                        o = (int) (dp - sc.bufStart);
                        int rel = (short) (((sc.buf[o + tl] & 0xFF) << 8) | (sc.buf[o + tl + 1] & 0xFF));
                        int flags = sc.buf[o + tl + 2] & 0xFF;
                        if ((flags & 0x06) != 0) {
                            pos = dp + h.size;
                            break;
                        }
                        byte[] data = Arrays.copyOfRange(sc.buf, o + tl + 3, o + (int) h.size);
                        pos = dp + h.size;
                        String text = decodeCue(tr, data);
                        if (!text.isEmpty()) {
                            long s = Math.round((clusterTc + rel) * scale / 1e6);
                            long e = s + Math.round(tr.defDurMs);
                            if (pendingDur >= 0) {
                                e = s + Math.round(pendingDur);
                                pendingDur = -1;
                            }
                            SubCue cue = new SubCue(s, e, text);
                            tr.add(cue);
                            count++;
                            lastCue = cue;
                        }
                        break;
                    }
                    default:
                        pos = h.size < 0 ? dp : dp + h.size;
                        break;
                }
                if (!descended) {
                    long now = System.nanoTime() / 1000000L;
                    if (now - lastRep > 200) {
                        lastRep = now;
                        cb.onProgress(Math.min(1f, pos / (float) size), count);
                    }
                }
            }
            for (SubTrack t : list) {
                if (t.supported) {
                    t.finalizeCues();
                }
            }
            cb.onProgress(1f, count);
            res.ok = true;
            return res;
        } catch (Throwable ex) {
            for (SubTrack t : list) {
                if (t.supported) {
                    t.finalizeCues();
                }
            }
            res.ok = false;
            res.err = String.valueOf(ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
            return res;
        }
    }
}
