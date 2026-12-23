package com.eric.inkplayer;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 内嵌字幕扫描结果的缓存文件：同一个视频第二次打开时不用重新扫描。 */
public final class SubCache {
    private SubCache() {}

    private static final int MAGIC = 0x494E4B31;

    private static void writeStr(DataOutputStream o, String s) throws IOException {
        byte[] b = (s == null ? "" : s).getBytes(StandardCharsets.UTF_8);
        o.writeInt(b.length);
        o.write(b);
    }

    private static String readStr(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > 16 * 1024 * 1024) {
            throw new IOException("bad string length");
        }
        byte[] b = new byte[n];
        in.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }

    public static void write(File f, long fileSize, List<SubTrack> tracks) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))) {
            o.writeInt(MAGIC);
            o.writeLong(fileSize);
            o.writeInt(tracks.size());
            for (SubTrack t : tracks) {
                o.writeInt(t.num);
                writeStr(o, t.codec);
                writeStr(o, t.lang);
                writeStr(o, t.name);
                o.writeBoolean(t.text);
                o.writeBoolean(t.supported);
                List<SubCue> cues = t.supported ? t.snapshot() : new ArrayList<SubCue>();
                o.writeInt(cues.size());
                for (SubCue c : cues) {
                    o.writeLong(c.s);
                    o.writeLong(c.e);
                    writeStr(o, c.t);
                }
            }
        }
        if (f.exists() && !f.delete()) {
            throw new IOException("cannot replace cache");
        }
        if (!tmp.renameTo(f)) {
            throw new IOException("cannot rename cache");
        }
    }

    /** 文件不存在、损坏或视频大小不一致时返回 null。 */
    public static List<SubTrack> read(File f, long expectedSize) {
        if (!f.isFile()) {
            return null;
        }
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            if (in.readInt() != MAGIC || in.readLong() != expectedSize) {
                return null;
            }
            int n = in.readInt();
            if (n < 0 || n > 256) {
                return null;
            }
            List<SubTrack> out = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                SubTrack t = new SubTrack(SubTrack.EMB);
                t.num = in.readInt();
                t.codec = readStr(in);
                t.lang = readStr(in);
                t.name = readStr(in);
                t.text = in.readBoolean();
                t.supported = in.readBoolean();
                int cn = in.readInt();
                if (cn < 0 || cn > 2_000_000) {
                    return null;
                }
                List<SubCue> cues = new ArrayList<>(cn);
                for (int k = 0; k < cn; k++) {
                    long s = in.readLong();
                    long e = in.readLong();
                    cues.add(new SubCue(s, e, readStr(in)));
                }
                t.setCues(cues);
                out.add(t);
            }
            return out;
        } catch (IOException e) {
            return null;
        }
    }
}
