package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.Test;

public final class TextArchiveTest {
    @Test public void completeFilesRoundTripAsUtf8WithoutRenamingAndWithDeterministicBytes() throws Exception {
        Map<String,String> files = new LinkedHashMap<>();
        files.put("project.kicad_sch","Схема Ω µ 😀\n"); files.put("sheet_abc.kicad_sch","(sheet \"Power\")\n");
        byte[] archive = TextArchive.zip(files);
        assertArrayEquals(archive,TextArchive.zip(files));
        Map<String,String> decoded = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            ZipEntry entry; byte[] chunk = new byte[37];
            while ((entry = zip.getNextEntry()) != null) {
                ByteArrayOutputStream text = new ByteArrayOutputStream(); int count;
                while ((count = zip.read(chunk)) != -1) text.write(chunk,0,count);
                decoded.put(entry.getName(),new String(text.toByteArray(),StandardCharsets.UTF_8));
            }
        }
        assertEquals(files, decoded);
    }
    @Test public void namesCannotEscapeAnExtractionDirectoryOrCreatePathAliases() throws Exception {
        for (String name : new String[]{"../secret","/absolute","a/b","a\\b","..","bad\u0000name"}) {
            try { TextArchive.zip(java.util.Collections.singletonMap(name,"x")); fail(name); }
            catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("filename")); }
        }
    }
    @Test public void budgetsCountUtf8BytesAndRejectMalformedSurrogatesBeforeProducingData() throws Exception {
        try { TextArchive.zip(java.util.Collections.singletonMap("a.txt","😀"),3,8); fail(); }
        catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("UTF-8")); }
        Map<String,String> total = new LinkedHashMap<>(); total.put("a.txt","ΩΩ"); total.put("b.txt","ΩΩ");
        try { TextArchive.zip(total,4,7); fail(); }
        catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("total")); }
        for (String invalid : new String[]{"\ud800","\udc00","\ud800A"}) {
            try { TextArchive.zip(java.util.Collections.singletonMap("a.txt",invalid)); fail(); }
            catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("Unicode")); }
        }
    }
}
