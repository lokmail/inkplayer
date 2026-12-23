package com.eric.inkplayer;

import android.content.ContentResolver;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.Closeable;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

/** 用文件通道随机读取视频文件，供 MKV 字幕扫描使用。 */
final class ChannelSource implements MkvScanner.ByteSource, Closeable {
    private final ParcelFileDescriptor pfd;
    private final FileInputStream in;
    private final FileChannel ch;
    private final long size;

    ChannelSource(ContentResolver cr, Uri uri) throws IOException {
        ParcelFileDescriptor p = cr.openFileDescriptor(uri, "r");
        if (p == null) {
            throw new FileNotFoundException(String.valueOf(uri));
        }
        pfd = p;
        in = new FileInputStream(p.getFileDescriptor());
        ch = in.getChannel();
        long sz;
        try {
            sz = ch.size();
        } catch (IOException e) {
            sz = 0;
        }
        if (sz <= 0) {
            close();
            throw new IOException("该文件无法随机读取");
        }
        size = sz;
    }

    @Override
    public long size() {
        return size;
    }

    @Override
    public int read(long pos, byte[] dst, int off, int len) throws IOException {
        return ch.read(ByteBuffer.wrap(dst, off, len), pos);
    }

    @Override
    public void close() {
        try {
            in.close();
        } catch (IOException ignored) {
            // 忽略
        }
        try {
            pfd.close();
        } catch (IOException ignored) {
            // 忽略
        }
    }
}
