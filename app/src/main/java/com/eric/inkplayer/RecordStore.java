package com.eric.inkplayer;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * 播放记录、每个视频的字幕设置和内嵌字幕缓存，全部存在应用私有目录里。
 * 不依赖 Android，可在普通 JVM 上测试。
 */
public final class RecordStore {

    public static final class Rec {
        public String id = "";
        public String name = "";
        public String uri = "";
        public long size;
        public long pos;
        public long dur;
        public long ts;
        public boolean finished;

        public Rec copy() {
            Rec r = new Rec();
            r.id = id;
            r.name = name;
            r.uri = uri;
            r.size = size;
            r.pos = pos;
            r.dur = dur;
            r.ts = ts;
            r.finished = finished;
            return r;
        }
    }

    public static final class ExtMeta {
        public String name = "";
        public String enc = "auto";
        public String rawFile = "";
    }

    public static final class SubSet {
        public String sel;
        public long offset;
        public List<ExtMeta> ext = new ArrayList<>();
    }

    private final File dir;
    private final File index;
    private final LinkedHashMap<String, Rec> map = new LinkedHashMap<>();

    public RecordStore(File dir) {
        this.dir = dir;
        this.index = new File(dir, "records.txt");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        load();
    }

    // ---------------- 编码工具 ----------------

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private static String dec(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private static String hash(String id) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest(id.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(String.format("%02x", b & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(id.hashCode());
        }
    }

    private File vdir(String id) {
        return new File(dir, "v_" + hash(id));
    }

    private static void writeText(File f, String text) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            w.write(text);
        }
        if (f.exists() && !f.delete()) {
            throw new IOException("cannot replace " + f);
        }
        if (!tmp.renameTo(f)) {
            throw new IOException("cannot rename " + tmp);
        }
    }

    private static List<String> readLines(File f) {
        List<String> out = new ArrayList<>();
        if (!f.isFile()) {
            return out;
        }
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                out.add(line);
            }
        } catch (IOException e) {
            // 读不出来就当作没有
        }
        return out;
    }

    private static void deleteRec(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    deleteRec(k);
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    // ---------------- 播放记录 ----------------

    private void load() {
        map.clear();
        for (String line : readLines(index)) {
            String[] p = line.split("\t", -1);
            if (p.length < 8) {
                continue;
            }
            try {
                Rec r = new Rec();
                r.id = dec(p[0]);
                r.name = dec(p[1]);
                r.uri = dec(p[2]);
                r.size = Long.parseLong(p[3]);
                r.pos = Long.parseLong(p[4]);
                r.dur = Long.parseLong(p[5]);
                r.ts = Long.parseLong(p[6]);
                r.finished = "1".equals(p[7]);
                if (!r.id.isEmpty()) {
                    map.put(r.id, r);
                }
            } catch (NumberFormatException e) {
                // 跳过损坏的行
            }
        }
    }

    private void saveIndex() {
        StringBuilder sb = new StringBuilder();
        for (Rec r : map.values()) {
            sb.append(enc(r.id)).append('\t').append(enc(r.name)).append('\t').append(enc(r.uri)).append('\t')
                    .append(r.size).append('\t').append(r.pos).append('\t').append(r.dur).append('\t')
                    .append(r.ts).append('\t').append(r.finished ? "1" : "0").append('\n');
        }
        try {
            writeText(index, sb.toString());
        } catch (IOException e) {
            // 写入失败：保留内存里的数据，下次再试
        }
    }

    public synchronized List<Rec> list() {
        List<Rec> out = new ArrayList<>();
        for (Rec r : map.values()) {
            out.add(r.copy());
        }
        Collections.sort(out, new Comparator<Rec>() {
            @Override
            public int compare(Rec a, Rec b) {
                return Long.compare(b.ts, a.ts);
            }
        });
        return out;
    }

    public synchronized Rec get(String id) {
        Rec r = map.get(id);
        return r == null ? null : r.copy();
    }

    public synchronized void put(Rec r) {
        map.put(r.id, r.copy());
        saveIndex();
    }

    /** 只保留最近的 max 条，返回被删掉的记录（用于释放文件访问权限）。 */
    public synchronized List<Rec> trim(int max) {
        List<Rec> all = list();
        List<Rec> removed = new ArrayList<>();
        for (int i = max; i < all.size(); i++) {
            removed.add(all.get(i));
            deleteFiles(all.get(i).id);
            map.remove(all.get(i).id);
        }
        if (!removed.isEmpty()) {
            saveIndex();
        }
        return removed;
    }

    public synchronized void delete(String id) {
        map.remove(id);
        deleteFiles(id);
        saveIndex();
    }

    public synchronized List<Rec> clear() {
        List<Rec> all = list();
        for (Rec r : all) {
            deleteFiles(r.id);
        }
        map.clear();
        saveIndex();
        return all;
    }

    private void deleteFiles(String id) {
        deleteRec(vdir(id));
    }

    // ---------------- 每个视频的字幕设置 ----------------

    public synchronized SubSet getSubs(String id) {
        File f = new File(vdir(id), "subs.txt");
        if (!f.isFile()) {
            return null;
        }
        SubSet s = new SubSet();
        for (String line : readLines(f)) {
            String[] p = line.split("\t", -1);
            if (p.length < 2) {
                continue;
            }
            if (p[0].equals("sel")) {
                String v = dec(p[1]);
                s.sel = v.isEmpty() ? null : v;
            } else if (p[0].equals("offset")) {
                try {
                    s.offset = Long.parseLong(p[1]);
                } catch (NumberFormatException e) {
                    s.offset = 0;
                }
            } else if (p[0].equals("ext") && p.length >= 4) {
                ExtMeta m = new ExtMeta();
                m.name = dec(p[1]);
                m.enc = dec(p[2]);
                m.rawFile = dec(p[3]);
                s.ext.add(m);
            }
        }
        return s;
    }

    public synchronized void putSubs(String id, SubSet s) {
        File d = vdir(id);
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        StringBuilder sb = new StringBuilder();
        sb.append("sel\t").append(enc(s.sel)).append('\n');
        sb.append("offset\t").append(s.offset).append('\n');
        for (ExtMeta m : s.ext) {
            sb.append("ext\t").append(enc(m.name)).append('\t').append(enc(m.enc)).append('\t')
                    .append(enc(m.rawFile)).append('\n');
        }
        try {
            writeText(new File(d, "subs.txt"), sb.toString());
        } catch (IOException e) {
            // 忽略
        }
    }

    public synchronized byte[] readRaw(String id, String rawFile) {
        File f = new File(vdir(id), "raw_" + safe(rawFile));
        if (!f.isFile() || f.length() > 16 * 1024 * 1024) {
            return null;
        }
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int off = 0;
            while (off < b.length) {
                int n = in.read(b, off, b.length - off);
                if (n < 0) {
                    break;
                }
                off += n;
            }
            return off == b.length ? b : null;
        } catch (IOException e) {
            return null;
        }
    }

    public synchronized void writeRaw(String id, String rawFile, byte[] data) {
        File d = vdir(id);
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(d, "raw_" + safe(rawFile)))) {
            o.write(data);
        } catch (IOException e) {
            // 忽略
        }
    }

    public synchronized void deleteRaw(String id, String rawFile) {
        //noinspection ResultOfMethodCallIgnored
        new File(vdir(id), "raw_" + safe(rawFile)).delete();
    }

    private static String safe(String s) {
        return s.replaceAll("[^A-Za-z0-9_.-]", "_");
    }

    // ---------------- 内嵌字幕缓存 ----------------

    public synchronized List<SubTrack> readCache(String id, long fileSize) {
        return SubCache.read(new File(vdir(id), "cache.bin"), fileSize);
    }

    public synchronized void writeCache(String id, long fileSize, List<SubTrack> tracks) {
        File d = vdir(id);
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        try {
            SubCache.write(new File(d, "cache.bin"), fileSize, tracks);
        } catch (IOException e) {
            // 缓存失败不影响使用
        }
    }

    /** 仅供测试：当前内存里的记录数。 */
    synchronized int count() {
        return map.size();
    }
}
