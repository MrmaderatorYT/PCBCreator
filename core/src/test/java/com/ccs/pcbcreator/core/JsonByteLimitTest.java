package com.ccs.pcbcreator.core;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

/** The Android stream read limit and core persistence writer must count the same UTF-8 bytes. */
public final class JsonByteLimitTest {
    @Test public void utf8LimitAcceptsExactBoundaryAndRejectsOneMoreByteBothDirections() {
        String unicode = "А".repeat(32766);
        List<Object> content = new ArrayList<>(Collections.nCopies(128, unicode));
        content.set(0, unicode + "x".repeat(127));
        String exact = Json.write(content);
        assertEquals(8 * 1024 * 1024, exact.getBytes(StandardCharsets.UTF_8).length);
        assertEquals(content, Json.parse(exact));
        content.set(0, unicode + "x".repeat(128));
        try { Json.write(content); fail("Writer exceeded byte cap"); }
        catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("UTF-8")); }
        String oversized = exact.substring(0, exact.length() - 2) + "x\"]";
        try { Json.parse(oversized); fail("Reader exceeded byte cap"); }
        catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("UTF-8")); }
    }

    @Test public void rawBrokenUtf16IsNeverSilentlyReplacedDuringPersistence() {
        for (String broken : new String[]{"\ud800", "\udc00", "\ud800A"}) {
            try { Json.write(broken); fail("Broken UTF-16 accepted by writer"); }
            catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("surrogate")); }
            try { Json.parse("\"" + broken + "\""); fail("Broken UTF-16 accepted by reader"); }
            catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("surrogate")); }
        }
        String supplementary = "✅🧑‍🔧";
        assertEquals(supplementary, Json.parse(Json.write(supplementary)));
    }
}
