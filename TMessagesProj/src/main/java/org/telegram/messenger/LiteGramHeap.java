package org.telegram.messenger;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;

/**
 * LiteGram memory analysis: takes a heap dump, reads it on the phone and keeps only a short
 * table of which kinds of objects fill the memory (count and size per class). The big dump file
 * is deleted right after. The table goes into the freeze report, so the real leak can be fixed.
 */
public class LiteGramHeap {

    public static volatile String lastResult;
    private static volatile boolean busy;

    public interface Callback {
        void done(String text);
    }

    public static boolean isBusy() {
        return busy;
    }

    public static void run(Callback cb) {
        if (busy) return;
        busy = true;
        Thread t = new Thread(() -> {
            String res;
            File f = new File(ApplicationLoader.applicationContext.getCacheDir(), "litegram-heap.hprof");
            try {
                Runtime rt = Runtime.getRuntime();
                long used = rt.totalMemory() - rt.freeMemory();
                long free = f.getParentFile().getUsableSpace();
                if (free < used * 3 / 2 + 50L * 1024 * 1024) {
                    res = "ماكو مساحة كافية بالتلفون للتحليل (يحتاج تقريباً " + (used * 3 / 2 / (1024 * 1024)) + " ميغا فاضية)";
                } else {
                    f.delete();
                    System.gc();
                    android.os.Debug.dumpHprofData(f.getAbsolutePath());
                    res = analyze(f, used);
                }
            } catch (Throwable e) {
                res = "فشل التحليل: " + e;
            } finally {
                f.delete();
            }
            lastResult = res;
            busy = false;
            final String r = res;
            AndroidUtilities.runOnUIThread(() -> cb.done(r));
        }, "LiteGramHeap");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static final class Stat {
        String name;
        long count;
        long bytes;
    }

    /** Reads an HPROF file twice: first the class list, then names and object sizes. */
    static String analyze(File f, long usedBefore) throws IOException {
        // pass 1: which string ids are class names
        HashMap<Long, Long> classNameId = new HashMap<>(); // class object id -> name string id
        HashSet<Long> neededNames = new HashSet<>();
        try (Reader r = new Reader(f)) {
            r.header();
            while (true) {
                int tag;
                try {
                    tag = r.u1();
                } catch (EOFException e) {
                    break;
                }
                r.u4();
                long len = r.u4() & 0xffffffffL;
                if (tag == 0x02) {
                    r.u4();
                    long cls = r.id();
                    r.u4();
                    long name = r.id();
                    classNameId.put(cls, name);
                    neededNames.add(name);
                    r.skip(len - 8 - 2L * r.idSize);
                } else {
                    r.skip(len);
                }
            }
        }

        HashMap<Long, String> names = new HashMap<>();
        HashMap<Long, Stat> byClass = new HashMap<>();
        HashMap<String, Stat> prim = new HashMap<>();
        long total = 0;
        try (Reader r = new Reader(f)) {
            r.header();
            boolean appHeap = true;
            long appNameId = -1;
            HashMap<Long, String> heapNames = new HashMap<>();
            while (true) {
                int tag;
                try {
                    tag = r.u1();
                } catch (EOFException e) {
                    break;
                }
                r.u4();
                long len = r.u4() & 0xffffffffL;
                if (tag == 0x01) {
                    long id = r.id();
                    int n = (int) (len - r.idSize);
                    if (neededNames.contains(id)) {
                        byte[] b = new byte[n];
                        r.readFully(b);
                        names.put(id, new String(b, StandardCharsets.UTF_8));
                    } else if (n < 16) {
                        // heap names ("app", "image", "zygote") are short
                        byte[] b = new byte[n];
                        r.readFully(b);
                        heapNames.put(id, new String(b, StandardCharsets.UTF_8));
                    } else {
                        r.skip(n);
                    }
                } else if (tag == 0x0C || tag == 0x1C) {
                    long end = r.pos + len;
                    while (r.pos < end) {
                        int sub = r.u1();
                        switch (sub) {
                            case 0xFF: case 0x05: case 0x07: case 0x89: case 0x8A: case 0x8B: case 0x8C: case 0x8D: case 0x90:
                                r.skip(r.idSize);
                                break;
                            case 0x01:
                                r.skip(2L * r.idSize);
                                break;
                            case 0x02: case 0x03: case 0x08: case 0x8E:
                                r.skip(r.idSize + 8);
                                break;
                            case 0x04: case 0x06:
                                r.skip(r.idSize + 4);
                                break;
                            case 0xFE: {
                                r.u4();
                                long nameId = r.id();
                                String hn = heapNames.get(nameId);
                                appHeap = hn == null || "app".equals(hn);
                                break;
                            }
                            case 0x20: {
                                r.skip(r.idSize + 4 + 6L * r.idSize + 4);
                                int cp = r.u2();
                                for (int i = 0; i < cp; i++) {
                                    r.u2();
                                    r.skip(typeSize(r.u1(), r.idSize));
                                }
                                int st = r.u2();
                                for (int i = 0; i < st; i++) {
                                    r.skip(r.idSize);
                                    r.skip(typeSize(r.u1(), r.idSize));
                                }
                                int fc = r.u2();
                                r.skip(fc * (long) (r.idSize + 1));
                                break;
                            }
                            case 0x21: {
                                r.skip(r.idSize + 4);
                                long cls = r.id();
                                long n = r.u4() & 0xffffffffL;
                                r.skip(n);
                                if (appHeap) {
                                    Stat s = byClass.get(cls);
                                    if (s == null) byClass.put(cls, s = new Stat());
                                    s.count++;
                                    s.bytes += n + 8;
                                    total += n + 8;
                                }
                                break;
                            }
                            case 0x22: {
                                r.skip(r.idSize + 4);
                                long n = r.u4() & 0xffffffffL;
                                long cls = r.id();
                                r.skip(n * r.idSize);
                                if (appHeap) {
                                    Stat s = byClass.get(cls);
                                    if (s == null) byClass.put(cls, s = new Stat());
                                    s.count++;
                                    s.bytes += n * 4 + 16;
                                    total += n * 4 + 16;
                                }
                                break;
                            }
                            case 0x23: case 0xC3: {
                                r.skip(r.idSize + 4);
                                long n = r.u4() & 0xffffffffL;
                                int type = r.u1();
                                long size = n * typeSize(type, r.idSize);
                                if (sub == 0x23) r.skip(size);
                                if (appHeap) {
                                    String pn = primName(type);
                                    Stat s = prim.get(pn);
                                    if (s == null) {
                                        prim.put(pn, s = new Stat());
                                        s.name = pn;
                                    }
                                    s.count++;
                                    s.bytes += size + 16;
                                    total += size + 16;
                                }
                                break;
                            }
                            default:
                                throw new IOException("unknown heap record 0x" + Integer.toHexString(sub));
                        }
                    }
                } else {
                    r.skip(len);
                }
            }
        }

        ArrayList<Stat> all = new ArrayList<>(prim.values());
        for (java.util.Map.Entry<Long, Stat> e : byClass.entrySet()) {
            Long nameId = classNameId.get(e.getKey());
            String n = nameId != null ? names.get(nameId) : null;
            e.getValue().name = n != null ? n : "?" + Long.toHexString(e.getKey());
            all.add(e.getValue());
        }
        java.util.Collections.sort(all, (a, b) -> Long.compare(b.bytes, a.bytes));
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US, "heap: used %d MB, objects %d MB\n", usedBefore / (1024 * 1024), total / (1024 * 1024)));
        for (int i = 0; i < all.size() && i < 40; i++) {
            Stat s = all.get(i);
            sb.append(String.format(Locale.US, "%6.1f MB %8d  %s\n", s.bytes / 1048576.0, s.count, s.name));
        }
        // also the classes with the most objects (small but many)
        java.util.Collections.sort(all, (a, b) -> Long.compare(b.count, a.count));
        sb.append("most objects:\n");
        for (int i = 0; i < all.size() && i < 15; i++) {
            Stat s = all.get(i);
            sb.append(String.format(Locale.US, "%9d %6.1f MB  %s\n", s.count, s.bytes / 1048576.0, s.name));
        }
        return sb.toString();
    }

    private static String primName(int type) {
        switch (type) {
            case 4: return "boolean[]";
            case 5: return "char[]";
            case 6: return "float[]";
            case 7: return "double[]";
            case 8: return "byte[]";
            case 9: return "short[]";
            case 10: return "int[]";
            case 11: return "long[]";
            default: return "prim" + type + "[]";
        }
    }

    private static int typeSize(int type, int idSize) {
        switch (type) {
            case 2: return idSize;
            case 4: case 8: return 1;
            case 5: case 9: return 2;
            case 6: case 10: return 4;
            case 7: case 11: return 8;
            default: return 0;
        }
    }

    private static final class Reader implements AutoCloseable {
        final DataInputStream in;
        long pos;
        int idSize = 4;

        Reader(File f) throws IOException {
            in = new DataInputStream(new BufferedInputStream(new FileInputStream(f), 1 << 16));
        }

        void header() throws IOException {
            while (in.readByte() != 0) pos++;
            pos++;
            idSize = u4();
            in.readLong();
            pos += 8;
        }

        int u1() throws IOException {
            int v = in.read();
            if (v < 0) throw new EOFException();
            pos++;
            return v;
        }

        int u2() throws IOException {
            pos += 2;
            return in.readUnsignedShort();
        }

        int u4() throws IOException {
            pos += 4;
            return in.readInt();
        }

        long id() throws IOException {
            if (idSize == 8) {
                pos += 8;
                return in.readLong();
            }
            pos += 4;
            return in.readInt() & 0xffffffffL;
        }

        void readFully(byte[] b) throws IOException {
            in.readFully(b);
            pos += b.length;
        }

        void skip(long n) throws IOException {
            long left = n;
            while (left > 0) {
                long s = in.skip(left);
                if (s <= 0) {
                    if (in.read() < 0) throw new EOFException();
                    s = 1;
                }
                left -= s;
            }
            pos += n;
        }

        @Override
        public void close() throws IOException {
            in.close();
        }
    }
}
