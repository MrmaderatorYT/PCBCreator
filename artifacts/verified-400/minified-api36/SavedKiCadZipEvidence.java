package com.ccs.pcbcreator.releaseqa;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Independent ZIP evidence reader. Only JDK and platform JSON APIs are used; it deliberately has no
 * application serializer, ZIP utility, model or native-writer dependency. A captured provider file
 * remains available when any assertion fails.
 */
final class SavedKiCadZipEvidence {
  private static final int FILE_LIMIT = 16 * 1024 * 1024;
  private static final int TOTAL_LIMIT = 32 * 1024 * 1024;
  private static final String MANIFEST = "pcbcreator-manifest.json";
  private static final String SOURCE = "project.pcbcreator";
  private final Map<String, String> documents;
  final JSONObject source;
  final String zipSha256;

  SavedKiCadZipEvidence(File capturedFile, byte[] bytes) throws Exception {
    zipSha256 = sha256(bytes);
    assertEquals(
        "Captured ZIP byte length is the provider stream length",
        bytes.length,
        capturedFile.length());
    MessageDigest containerDigest = MessageDigest.getInstance("SHA-256");
    try (InputStream input = new FileInputStream(capturedFile)) {
      byte[] buffer = new byte[8192];
      int count;
      long total = 0;
      while ((count = input.read(buffer)) >= 0) {
        if (count == 0) continue;
        total += count;
        assertTrue("Captured ZIP container byte budget", total <= TOTAL_LIMIT);
        containerDigest.update(buffer, 0, count);
      }
    }
    assertEquals(
        "Captured parsed ZIP is exactly the independently read provider container",
        zipSha256,
        hex(containerDigest.digest()));
    documents = new LinkedHashMap<>();
    long total = 0;
    // ZipFile requires a real central directory. Each entry's declared length and CRC are
    // independently compared with its decoded bytes, including entries using a data descriptor.
    try (ZipFile zip = new ZipFile(capturedFile, StandardCharsets.UTF_8)) {
      Enumeration<? extends ZipEntry> entries = zip.entries();
      while (entries.hasMoreElements()) {
        ZipEntry entry = entries.nextElement();
        String name = entry.getName();
        assertFalse("No directory entry in flat project bundle: " + name, entry.isDirectory());
        assertTrue(
            "Controlled flat UTF-8 filename: " + name,
            name.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,159}"));
        assertFalse("Duplicate ZIP filename: " + name, documents.containsKey(name));
        assertTrue("ZIP entry count budget", documents.size() < 128);
        assertTrue(
            "Declared per-entry byte budget: " + name,
            entry.getSize() >= 0 && entry.getSize() <= FILE_LIMIT);
        byte[] value;
        try (InputStream input = zip.getInputStream(entry)) {
          value = readBounded(input, FILE_LIMIT);
        }
        total += value.length;
        assertTrue("Total uncompressed ZIP budget", total <= TOTAL_LIMIT);
        assertEquals("Exact decoded byte count: " + name, entry.getSize(), value.length);
        CRC32 crc = new CRC32();
        crc.update(value);
        assertEquals("Independent ZIP CRC: " + name, entry.getCrc(), crc.getValue());
        String text =
            StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(value))
                .toString();
        assertArrayEquals(
            "Exact UTF-8 bytes: " + name, value, text.getBytes(StandardCharsets.UTF_8));
        documents.put(name, text);
      }
    }
    Set<String> expected =
        new TreeSet<>(
            Arrays.asList(
                "project.kicad_sch",
                "project.kicad_pcb",
                "project.kicad_pro",
                "project.kicad_dru",
                SOURCE,
                MANIFEST,
                "README.txt"));
    assertEquals("Exact self-contained root-only fixture file set", expected, names());
    JSONObject manifest = new JSONObject(documents.get(MANIFEST));
    assertEquals(new TreeSet<>(Arrays.asList("format", "source", "sha256")), keys(manifest));
    assertEquals("pcbcreator-kicad-project-v1", manifest.getString("format"));
    assertEquals(SOURCE, manifest.getString("source"));
    JSONObject digests = manifest.getJSONObject("sha256");
    expected.remove(MANIFEST);
    assertEquals("Manifest covers every file exactly once", expected, keys(digests));
    for (String name : expected) {
      String digest = digests.getString(name);
      assertTrue("Canonical SHA-256 digest", digest.matches("[0-9a-f]{64}"));
      assertEquals(
          "Exact saved UTF-8 SHA-256: " + name,
          digest,
          sha256(documents.get(name).getBytes(StandardCharsets.UTF_8)));
    }
    source = new JSONObject(documents.get(SOURCE));
    assertEquals(1, source.getInt("version"));
  }

  void requireAuthoredDemo(String variantName, String mpn, String className) throws Exception {
    assertEquals("LED current limiter", source.getString("name"));
    assertEquals(60, source.getDouble("boardWidth"), 0);
    assertEquals(40, source.getDouble("boardHeight"), 0);
    assertEquals(4, source.getInt("copperLayers"));
    JSONObject stack = source.getJSONObject("stackup");
    assertEquals(4, stack.getJSONArray("copper").length());
    assertEquals(3, stack.getJSONArray("dielectric").length());
    JSONObject r1 = component("R1");
    assertEquals("1k", r1.getString("value"));
    assertTrue("Base fit must remain fitted", r1.optBoolean("fitted", true));
    assertEquals(3, source.getJSONArray("components").length());
    assertEquals(3, source.getJSONArray("wires").length());
    assertEquals(3, source.getJSONArray("tracks").length());
    JSONArray variants = source.getJSONArray("assemblyVariants");
    assertEquals(1, variants.length());
    JSONObject variant = variants.getJSONObject(0);
    assertFalse(variant.getString("id").isEmpty());
    assertEquals(variantName, variant.getString("name"));
    assertEquals("Україна · µΩ · exact provider round trip", variant.getString("description"));
    JSONObject overrides = variant.getJSONObject("overrides");
    assertEquals(new TreeSet<>(Arrays.asList(r1.getString("id"))), keys(overrides));
    JSONObject row = overrides.getJSONObject(r1.getString("id"));
    assertEquals(new TreeSet<>(Arrays.asList("fitted", "value", "mpn")), keys(row));
    assertFalse(row.getBoolean("fitted"));
    assertEquals("2k", row.getString("value"));
    assertEquals(mpn, row.getString("mpn"));
    JSONArray classes = source.getJSONArray("netClasses");
    assertEquals(1, classes.length());
    JSONObject netClass = classes.getJSONObject(0);
    assertEquals(className, netClass.getString("name"));
    assertEquals(.35, netClass.getJSONObject("rules").getDouble("minTrack"), 0);
    assertEquals(.3, netClass.getJSONObject("rules").getDouble("clearance"), 0);
    JSONObject assignments = source.getJSONObject("netClassAssignments");
    assertEquals(new TreeSet<>(Arrays.asList("GND")), keys(assignments));
    assertEquals(netClass.getString("id"), assignments.getString("GND"));
    for (String name : Arrays.asList("project.kicad_sch", "project.kicad_pcb")) {
      String text = documents.get(name);
      assertTrue("Native variant record: " + name, text.contains("(variant"));
      assertTrue("Native named variant: " + name, text.contains("\"" + variantName + "\""));
      assertTrue("Native UTF-8 procurement field: " + name, text.contains(mpn));
      assertTrue("Native DNP override: " + name, text.contains("(dnp yes)"));
    }
    assertTrue(documents.get("project.kicad_pro").contains(className));
    assertTrue(documents.get("project.kicad_pcb").contains("In1.Cu"));
  }

  void requireSameAuthoredObjectsAfterLocalRestore(SavedKiCadZipEvidence restored)
      throws Exception {
    assertNotEquals(
        "Restored file must create a distinct local project",
        source.getString("id"),
        restored.source.getString("id"));
    JSONObject before = new JSONObject(source.toString());
    JSONObject after = new JSONObject(restored.source.toString());
    before.remove("id");
    after.remove("id");
    before.remove("modified");
    after.remove("modified");
    assertEquals(
        "Every authored identity, nullable override, pin, wire, copper and stack/rule"
            + " field survives actual provider restore; only local project ID/time differ",
        canonical(before),
        canonical(after));
  }

  Set<String> names() {
    return new TreeSet<>(documents.keySet());
  }

  private JSONObject component(String reference) throws Exception {
    JSONArray rows = source.getJSONArray("components");
    JSONObject found = null;
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.getJSONObject(i);
      if (reference.equals(row.getString("reference"))) {
        assertNull("Unique authored component reference", found);
        found = row;
      }
    }
    assertNotNull("Saved component " + reference, found);
    return found;
  }

  private static Set<String> keys(JSONObject object) {
    Set<String> keys = new TreeSet<>();
    Iterator<String> iterator = object.keys();
    while (iterator.hasNext()) keys.add(iterator.next());
    return keys;
  }

  /** Sort object keys while preserving authored array order and exact string/boolean values. */
  private static String canonical(Object value) throws Exception {
    if (value instanceof JSONObject) {
      JSONObject object = (JSONObject) value;
      StringBuilder out = new StringBuilder("{");
      for (String key : keys(object)) {
        if (out.length() > 1) out.append(',');
        out.append(JSONObject.quote(key)).append(':').append(canonical(object.get(key)));
      }
      return out.append('}').toString();
    }
    if (value instanceof JSONArray) {
      JSONArray array = (JSONArray) value;
      StringBuilder out = new StringBuilder("[");
      for (int i = 0; i < array.length(); i++) {
        if (i > 0) out.append(',');
        out.append(canonical(array.get(i)));
      }
      return out.append(']').toString();
    }
    if (value == JSONObject.NULL) return "null";
    if (value instanceof String) return JSONObject.quote((String) value);
    if (value instanceof Number)
      return new java.math.BigDecimal(value.toString()).stripTrailingZeros().toPlainString();
    if (value instanceof Boolean) return value.toString();
    throw new AssertionError("Unexpected platform JSON value");
  }

  static byte[] readBounded(InputStream input, int limit) throws Exception {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    byte[] buffer = new byte[8192];
    int count;
    while ((count = input.read(buffer)) >= 0) {
      if (count == 0) continue;
      if (bytes.size() + (long) count > limit)
        throw new AssertionError("Captured file byte budget");
      bytes.write(buffer, 0, count);
    }
    return bytes.toByteArray();
  }

  static String sha256(byte[] bytes) throws Exception {
    byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
    return hex(digest);
  }

  private static String hex(byte[] digest) {
    StringBuilder hex = new StringBuilder(64);
    for (byte b : digest) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
    return hex.toString();
  }
}
