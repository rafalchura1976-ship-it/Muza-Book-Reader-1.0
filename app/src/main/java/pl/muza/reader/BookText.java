package pl.muza.reader;

import java.io.*;
import java.nio.*;

/** Fixed-width UTF-16 code units on disk. A small read window replaces the whole-book String. */
final class BookText implements Closeable {
    private static final int WINDOW = 16384;
    final File file;
    private final RandomAccessFile input;
    private final int length;
    private final char[] chars = new char[WINDOW];
    private final byte[] bytes = new byte[WINDOW * 2];
    private int start = -1, count;
    BookText() { file = null; input = null; length = 0; }
    BookText(File f) throws IOException {
        long n = f.length();
        if (!f.isFile() || n == 0 || (n & 1) != 0 || n / 2 > Integer.MAX_VALUE) throw new IOException("Nieprawidłowy zapis książki");
        file = f; input = new RandomAccessFile(f, "r"); length = (int)(n / 2);
    }
    int length() { return length; }
    boolean isEmpty() { return length == 0; }
    char charAt(int index) {
        if (index < 0 || index >= length) throw new IndexOutOfBoundsException();
        if (index < start || index >= start + count) {
            int next = (index / WINDOW) * WINDOW;
            int n = Math.min(WINDOW, length - next);
            try {
                input.seek(2L * next); input.readFully(bytes, 0, n * 2);
                ByteBuffer.wrap(bytes, 0, n * 2).asCharBuffer().get(chars, 0, n);
                start = next; count = n;
            } catch (IOException e) { throw new UncheckedIOException(e); }
        }
        return chars[index - start];
    }
    String substring(int a, int b) {
        if (a < 0 || b < a || b > length) throw new IndexOutOfBoundsException();
        StringBuilder s = new StringBuilder(b - a);
        for (int i = a; i < b; i++) s.append(charAt(i));
        return s.toString();
    }
    public void close() { if (input != null) try { input.close(); } catch (IOException ignored) {} }
}
