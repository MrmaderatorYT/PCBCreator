package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/** The import transport never publishes a partially read or silently repaired project bundle. */
public final class TextArchiveImportTest {
    @Test
    public void unicodeAndCompleteAuthoredBundleRetainEveryExplicitAssemblyChoice()
            throws Exception {
        Project p = Project.demo();
        Component c = p.components.get(0);
        c.fitted = false;
        c.mpn = "Ω\n\"part\" 😀";
        AssemblyVariant variant = new AssemblyVariant();
        variant.id = "option";
        variant.name = "Економний";
        AssemblyOverride o = new AssemblyOverride();
        o.fitted = true;
        o.mpn = "";
        variant.overrides.put(c.id, o);
        p.variants.add(variant);
        Map<String, String> files = KiCadProjectDocuments.write(p);
        Map<String, String> imported =
                TextArchive.read(new ByteArrayInputStream(TextArchive.zip(files)));
        assertEquals(files, imported);
        assertTrue(ProjectContent.matches(p, KiCadProjectDocuments.read(imported)));
        try {
            imported.put("evil.txt", "x");
            fail();
        } catch (UnsupportedOperationException expected) {
        }
    }

    @Test
    public void emptyAndNonZipStreamsDoNotBecomeEmptyProjects() throws Exception {
        for (byte[] data :
                new byte[][] {
                    new byte[0],
                    "not a ZIP".getBytes(StandardCharsets.UTF_8),
                    raw(Collections.emptyMap())
                }) rejected(data, 100, 100, "no text");
    }

    @Test
    public void traversalNestedAbsoluteAndDirectoryEntriesRejectBeforeExtraction()
            throws Exception {
        for (String name :
                new String[] {"../x.txt", "/x.txt", "a/x.txt", "a\\x.txt", "..", "directory/"})
            rejected(raw(Collections.singletonMap(name, new byte[] {1})), 100, 100, "flat");
    }

    @Test
    public void duplicateLocalEntriesCannotShadowTheVerifiedSource() throws Exception {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("a.txt", new byte[] {65});
        files.put("b.txt", new byte[] {66});
        byte[] data = raw(files);
        byte[] old = "b.txt".getBytes(StandardCharsets.US_ASCII),
                replacement = "a.txt".getBytes(StandardCharsets.US_ASCII);
        int found = 0;
        for (int i = 0; i <= data.length - old.length; i++) {
            boolean match = true;
            for (int j = 0; j < old.length; j++) if (data[i + j] != old[j]) match = false;
            if (match) {
                System.arraycopy(replacement, 0, data, i, old.length);
                found++;
            }
        }
        assertEquals(2, found);
        rejected(data, 100, 100, "Duplicate");
    }

    @Test
    public void malformedUtf8IsRejectedInsteadOfReplacementCharacters() throws Exception {
        for (byte[] invalid :
                new byte[][] {
                    {(byte) 0xc0, (byte) 0xaf},
                    {(byte) 0xed, (byte) 0xa0, (byte) 0x80},
                    {(byte) 0xe2, (byte) 0x82}
                }) {
            try {
                TextArchive.read(
                        new ByteArrayInputStream(raw(Collections.singletonMap("a.txt", invalid))));
                fail();
            } catch (java.nio.charset.CharacterCodingException expected) {
            }
        }
    }

    @Test
    public void highlyCompressedEntryCannotExceedExpandedBudget() throws Exception {
        byte[] expanded = new byte[20000];
        Arrays.fill(expanded, (byte) 'A');
        byte[] data = raw(Collections.singletonMap("a.txt", expanded));
        assertTrue(data.length < 1000);
        rejected(data, 100, 200, "Expanded");
    }

    @Test
    public void aggregateBudgetCountsMultibyteUtf8AcrossEntries() throws Exception {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("a.txt", "ΩΩ".getBytes(StandardCharsets.UTF_8));
        files.put("b.txt", "ΩΩ".getBytes(StandardCharsets.UTF_8));
        rejected(raw(files), 4, 7, "Expanded");
        assertEquals(2, TextArchive.read(new ByteArrayInputStream(raw(files)), 4, 8).size());
    }

    @Test
    public void corruptStoredPayloadFailsItsCrcBeforePublication() throws Exception {
        byte[] data;
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                ZipOutputStream zip = new ZipOutputStream(bytes)) {
            byte[] content = "ABCDEF".getBytes(StandardCharsets.UTF_8);
            CRC32 crc = new CRC32();
            crc.update(content);
            ZipEntry e = new ZipEntry("a.txt");
            e.setMethod(ZipEntry.STORED);
            e.setSize(content.length);
            e.setCompressedSize(content.length);
            e.setCrc(crc.getValue());
            zip.putNextEntry(e);
            zip.write(content);
            zip.closeEntry();
            zip.finish();
            data = bytes.toByteArray();
        }
        data[35] ^= 1;
        rejected(data, 100, 100, "CRC");
    }

    @Test
    public void entriesAreCountedEvenWhenTheirContentsAreEmpty() throws Exception {
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (int i = 0; i < 129; i++) files.put("entry_" + i + ".txt", new byte[0]);
        rejected(raw(files), 100, 100, "128");
    }

    @Test
    public void interruptedReadDoesNotPublishAndClosesInput() throws Exception {
        boolean[] closed = {false};
        ByteArrayInputStream input =
                new ByteArrayInputStream(raw(Collections.singletonMap("a.txt", new byte[] {65}))) {
                    public void close() {
                        closed[0] = true;
                    }
                };
        Thread.currentThread().interrupt();
        try {
            TextArchive.read(input);
            fail();
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("cancelled"));
        } finally {
            Thread.interrupted();
        }
        assertTrue(closed[0]);
    }

    @Test
    public void localMetadataCannotEvadeTheCompressedInputBudget() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            byte[] extra = new byte[40000];
            extra[0] = (byte) 0xfe;
            extra[1] = (byte) 0xca;
            int len = extra.length - 4;
            extra[2] = (byte) len;
            extra[3] = (byte) (len >> 8);
            for (int i = 0; i < 2; i++) {
                ZipEntry e = new ZipEntry("e" + i + ".txt");
                e.setExtra(extra);
                zip.putNextEntry(e);
                zip.write('A');
                zip.closeEntry();
            }
        }
        rejected(bytes.toByteArray(), 4, 8, "Compressed");
    }

    private static byte[] raw(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(f.getKey()));
                zip.write(f.getValue());
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static void rejected(byte[] data, int file, int total, String message)
            throws Exception {
        try {
            TextArchive.read(new ByteArrayInputStream(data), file, total);
            fail("Expected " + message);
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains(message));
        }
    }
}
