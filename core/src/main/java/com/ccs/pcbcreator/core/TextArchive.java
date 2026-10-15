package com.ccs.pcbcreator.core;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Bounded, deterministic archive of generated text documents. Flat controlled filenames avoid
 * extraction-path ambiguity; UTF-8 validation and size preflight happen before any ZIP is returned.
 * This transport does not qualify the electrical or mechanical content of the supplied documents.
 */
public final class TextArchive {
    public static final int MAX_FILE_BYTES = 16 * 1024 * 1024;
    public static final int MAX_TOTAL_BYTES = 32 * 1024 * 1024;
    public static final int MAX_FILES = 128;

    private TextArchive() {}

    public static byte[] zip(Map<String, String> files) throws IOException {
        return zip(files, MAX_FILE_BYTES, MAX_TOTAL_BYTES);
    }

    /**
     * Read text entries into memory without extracting filesystem paths. Both compressed input and
     * expanded bytes are bounded; duplicate/path entries, malformed UTF-8 and CRC failures reject
     * the entire proposal. The supplied stream is closed. Content provenance belongs to its format
     * reader.
     */
    public static Map<String, String> read(InputStream input) throws IOException {
        return read(input, MAX_FILE_BYTES, MAX_TOTAL_BYTES);
    }

    static Map<String, String> read(InputStream input, int fileLimit, int totalLimit)
            throws IOException {
        if (input == null || fileLimit < 1 || totalLimit < fileLimit)
            throw new IllegalArgumentException("Invalid text archive input or byte limits");
        Map<String, String> files = new LinkedHashMap<>();
        long total = 0;
        try (ZipInputStream zip =
                new ZipInputStream(
                        new BoundedInput(input, totalLimit + 65536L), StandardCharsets.UTF_8)) {
            ZipEntry item;
            byte[] buffer = new byte[8192];
            while ((item = zip.getNextEntry()) != null) {
                if (Thread.currentThread().isInterrupted())
                    throw new IOException("Archive import cancelled");
                String name = item.getName();
                if (item.isDirectory()
                        || name == null
                        || !name.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,159}"))
                    throw new IOException("Archive filenames must be flat and controlled");
                if (files.containsKey(name))
                    throw new IOException("Duplicate archive entry: " + name);
                if (files.size() == MAX_FILES) throw new IOException("Archive exceeds 128 files");
                if (item.getSize() > fileLimit)
                    throw new IOException("Archive entry exceeds byte budget");
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                int count;
                while ((count = zip.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted())
                        throw new IOException("Archive import cancelled");
                    if ((long) bytes.size() + count > fileLimit || total + count > totalLimit)
                        throw new IOException("Expanded archive exceeds its UTF-8 byte budget");
                    bytes.write(buffer, 0, count);
                    total += count;
                }
                zip.closeEntry();
                String text =
                        StandardCharsets.UTF_8
                                .newDecoder()
                                .onMalformedInput(CodingErrorAction.REPORT)
                                .onUnmappableCharacter(CodingErrorAction.REPORT)
                                .decode(ByteBuffer.wrap(bytes.toByteArray()))
                                .toString();
                files.put(name, text);
            }
        }
        if (files.isEmpty()) throw new IOException("Archive contains no text documents");
        return Collections.unmodifiableMap(files);
    }

    static byte[] zip(Map<String, String> files, int fileLimit, int totalLimit) throws IOException {
        if (files == null || files.isEmpty() || files.size() > MAX_FILES)
            throw new IllegalArgumentException("Archive requires 1..128 generated files");
        if (fileLimit < 1 || totalLimit < fileLimit)
            throw new IllegalArgumentException("Invalid archive byte limits");
        Map<String, String> checked = new LinkedHashMap<>();
        long total = 0;
        for (Map.Entry<String, String> entry : files.entrySet()) {
            String name = entry.getKey();
            if (name == null || !name.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,159}"))
                throw new IllegalArgumentException(
                        "Generated archive filename must be flat and controlled");
            total += utf8Bytes(entry.getValue(), fileLimit);
            if (total > totalLimit)
                throw new IllegalArgumentException(
                        "Generated archive exceeds its total UTF-8 byte budget");
            checked.put(name, entry.getValue());
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip =
                new ZipOutputStream(new BoundedOutput(bytes, totalLimit + 65536L))) {
            OutputStreamWriter text = new OutputStreamWriter(zip, StandardCharsets.UTF_8);
            for (Map.Entry<String, String> entry : checked.entrySet()) {
                if (Thread.currentThread().isInterrupted())
                    throw new IOException("Archive export cancelled");
                ZipEntry item = new ZipEntry(entry.getKey());
                item.setTime(0);
                zip.putNextEntry(item);
                text.write(entry.getValue());
                text.flush();
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static long utf8Bytes(String text, int limit) {
        if (text == null) throw new IllegalArgumentException("Missing generated text document");
        long bytes = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 128) bytes++;
            else if (c < 2048) bytes += 2;
            else if (Character.isHighSurrogate(c)) {
                if (++i >= text.length() || !Character.isLowSurrogate(text.charAt(i)))
                    throw new IllegalArgumentException("Invalid Unicode in generated document");
                bytes += 4;
            } else if (Character.isLowSurrogate(c))
                throw new IllegalArgumentException("Invalid Unicode in generated document");
            else bytes += 3;
            if (bytes > limit)
                throw new IllegalArgumentException(
                        "Generated document exceeds its UTF-8 byte budget");
        }
        return bytes;
    }

    private static final class BoundedOutput extends OutputStream {
        private final OutputStream delegate;
        private final long limit;
        private long written;

        BoundedOutput(OutputStream delegate, long limit) {
            this.delegate = delegate;
            this.limit = limit;
        }

        private void reserve(int count) throws IOException {
            if (count < 0 || written + count > limit)
                throw new IOException("Compressed archive exceeds its output byte budget");
            written += count;
        }

        @Override
        public void write(int value) throws IOException {
            reserve(1);
            delegate.write(value);
        }

        @Override
        public void write(byte[] data, int offset, int count) throws IOException {
            reserve(count);
            delegate.write(data, offset, count);
        }

        @Override
        public void flush() throws IOException {
            delegate.flush();
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }

    private static final class BoundedInput extends FilterInputStream {
        private final long limit;
        private long consumed;

        BoundedInput(InputStream input, long limit) {
            super(input);
            this.limit = limit;
        }

        private void counted(int count) throws IOException {
            if (count > 0 && (consumed += count) > limit)
                throw new IOException("Compressed archive exceeds its input byte budget");
        }

        @Override
        public int read() throws IOException {
            int result = in.read();
            counted(result == -1 ? 0 : 1);
            return result;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int count = in.read(buffer, offset, (int) Math.min(length, limit - consumed + 1));
            counted(count);
            return count;
        }
    }
}
