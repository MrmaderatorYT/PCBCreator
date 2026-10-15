package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.junit.Test;

/** Native assembly records and exact authored-bundle provenance regression fixtures. */
public final class KiCadAssemblyTest {
  @Test
  public void baseDnpProcurementRetainsNativePinsAndCopper() {
    Project p = fixture(false);
    p.variants.clear();
    Map<String, String> files = KiCadProjectDocuments.write(p);
    String sch = files.get("project.kicad_sch"), pcb = files.get("project.kicad_pcb");
    assertTrue(sch.contains("(dnp yes)"));
    assertTrue(sch.contains("(property \"Manufacturer\""));
    assertTrue(pcb.contains(" dnp)"));
    assertEquals(3, SExpression.read(pcb).children("footprint").size());
    Project imported = KiCadImporter.readPcbDocuments(files).project;
    assertEquals(3, imported.components.size());
    assertEquals(1, imported.tracks.size());
    assertEquals(1, imported.vias.size());
    assertFalse(component(imported, "R2").fitted);
    assertEquals("Acme Ω", component(imported, "R1").manufacturer);
    assertEquals(p.components.get(0).assemblyNotes, component(imported, "R1").assemblyNotes);
  }

  @Test
  public void nativeVariantsUseOfficialHeadersRosterAndExactInstancePaths() {
    Project p = fixture(true);
    Map<String, String> f = KiCadProjectDocuments.write(p);
    SExpression.Node pcb = SExpression.read(f.get("project.kicad_pcb"));
    assertEquals(KiCadAssemblyNative.PCB_VERSION, pcb.required("version").integer(1));
    assertEquals(3, pcb.required("variants").children("variant").size());
    int rows = 0;
    for (Map.Entry<String, String> e : f.entrySet())
      if (e.getKey().endsWith(".kicad_sch")) {
        SExpression.Node sch = SExpression.read(e.getValue());
        assertEquals(KiCadAssemblyNative.SCH_VERSION, sch.required("version").integer(1));
        for (SExpression.Node symbol : sch.children("symbol")) {
          SExpression.Node path = symbol.required("instances").required("project").required("path");
          rows += path.children("variant").size();
          assertTrue(path.atom(1).startsWith("/"));
        }
      }
    assertEquals(4, rows);
    assertTrue(f.get("project.kicad_pro").contains("Inherited"));
    assertTrue(f.get("project.kicad_pro").contains("No differential overrides"));
  }

  @Test
  public void modernNativeLayerCodesAreCanonicalForInnerAndOuterCopper() {
    Project p = fixture(false);
    p.copperLayers = 4;
    p.stackup = LayerStack.nominal(4, 1.6);
    String pcb = KiCadExporter.pcb(p);
    Map<String, Integer> codes = new HashMap<>();
    for (Object raw : SExpression.read(pcb).required("layers").items)
      if (raw instanceof SExpression.Node) {
        SExpression.Node layer = (SExpression.Node) raw;
        codes.put(layer.atom(1), layer.integer(0));
      }
    assertEquals(Integer.valueOf(2), codes.get("B.Cu"));
    assertEquals(Integer.valueOf(4), codes.get("In1.Cu"));
    assertEquals(Integer.valueOf(6), codes.get("In2.Cu"));
    assertEquals(
        4, KiCadImporter.readPcbDocuments(KiCadExporter.pcbDocuments(p)).project.copperLayers);
  }

  @Test
  public void exactBundlePreservesIdentitiesNullEmptyAndExplicitEqualOverrides() {
    Project p = fixture(true);
    String before = ProjectCodec.encode(p);
    Map<String, String> f = KiCadProjectDocuments.write(p);
    assertEquals(before, ProjectCodec.encode(p));
    assertThrows(UnsupportedOperationException.class, () -> f.clear());
    Project r = KiCadProjectDocuments.read(f);
    assertEquals(f, KiCadProjectDocuments.write(r));
    assertEquals(p.id, r.id);
    assertEquals(p.components.get(0).id, r.components.get(0).id);
    assertEquals(p.variants.get(1).id, r.variants.get(1).id);
    AssemblyOverride clear = r.variants.get(0).overrides.get("c2"),
        same = r.variants.get(1).overrides.get("c1");
    assertEquals("", clear.value);
    assertEquals("", clear.supplierPartNumber);
    assertNull(clear.manufacturer);
    assertEquals("Acme Ω", same.manufacturer);
    assertNull(same.fitted);
    assertEquals(1, r.sheets.size());
    assertEquals(1, r.hierarchicalPorts.size());
    assertEquals("member0", r.buses.get(0).members.get(0).id);
    assertEquals(2, r.busTaps.size());
  }

  @Test
  public void editedNativeNeverRestoresStaleSource() {
    Map<String, String> f = mutable();
    f.put("project.kicad_pcb", f.get("project.kicad_pcb") + "\n");
    reject(() -> KiCadProjectDocuments.read(f), "changed");
  }

  @Test
  public void missingOrExtraCompanionsNeverProducePartialRestore() {
    Map<String, String> f = mutable();
    f.remove("project.kicad_dru");
    final Map<String, String> missing = f;
    reject(() -> KiCadProjectDocuments.read(missing), "every unchanged");
    f = mutable();
    f.put("extra.txt", "x");
    final Map<String, String> extra = f;
    reject(() -> KiCadProjectDocuments.read(extra), "extra");
  }

  @Test
  public void recomputedDigestsCannotMaskContradictoryNativeGeometry() throws Exception {
    Map<String, String> f = mutable();
    f.put(
        "project.kicad_pcb",
        f.get("project.kicad_pcb").replace("(thickness 1.6)", "(thickness 1.7)"));
    reSign(f);
    reject(() -> KiCadProjectDocuments.read(f), "contradictory");
  }

  @Test
  public void forgedAuthoredOverrideCannotMaskUnchangedNativeData() throws Exception {
    Map<String, String> f = mutable();
    Project changed = ProjectCodec.decode(f.get(KiCadProjectDocuments.SOURCE));
    changed.variants.get(0).overrides.get("c1").mpn = "STALE";
    f.put(KiCadProjectDocuments.SOURCE, ProjectCodec.encode(changed));
    reSign(f);
    reject(() -> KiCadProjectDocuments.read(f), "contradictory");
  }

  @Test
  public void manifestUnknownFieldsAndUnsupportedFormatsAreExplicit() {
    Map<String, String> f = mutable();
    f.put(
        KiCadProjectDocuments.MANIFEST,
        f.get(KiCadProjectDocuments.MANIFEST).replace("{", "{\"trust\":true,"));
    final Map<String, String> unknown = f;
    reject(() -> KiCadProjectDocuments.read(unknown), "manifest fields");
    f = mutable();
    f.put(
        KiCadProjectDocuments.MANIFEST,
        f.get(KiCadProjectDocuments.MANIFEST).replace("pcbcreator-kicad-project-v1", "unknown"));
    final Map<String, String> bad = f;
    reject(() -> KiCadProjectDocuments.read(bad), "format");
  }

  @Test
  public void hostileNamesUnicodeAndFileCountFailBeforeParsing() {
    Map<String, String> f = mutable();
    f.put("../source", "x");
    reject(() -> KiCadProjectDocuments.read(f), "flat");
    f.clear();
    f.put("bad.txt", "\ud800");
    reject(() -> KiCadProjectDocuments.read(f), "Unicode");
    f.clear();
    for (int i = 0; i < 129; i++) f.put("f" + i, "x");
    reject(() -> KiCadProjectDocuments.read(f), "128");
  }

  @Test
  public void utf8ByteBudgetCannotBeBypassedWithShortUtf16Text() {
    char[] chars = new char[TextArchive.MAX_FILE_BYTES / 3 + 1];
    Arrays.fill(chars, 'Ω');
    Arrays.fill(chars, '\u4e00');
    Map<String, String> f = new HashMap<>();
    f.put("large.txt", new String(chars));
    reject(() -> KiCadProjectDocuments.read(f), "byte budget");
  }

  @Test
  public void namedVariantsRequireCompanionAwareSchematicApi() {
    Project p = fixture(false);
    reject(() -> KiCadExporter.schematic(p), "variant");
    assertTrue(KiCadExporter.schematicDocuments(p).containsKey("project.kicad_pro"));
  }

  @Test
  public void nativeImportRetainsEffectiveValuesAndFitWithoutMovingCopper() {
    Project p = fixture(true);
    Project r = KiCadImporter.readPcbDocuments(KiCadExporter.pcbDocuments(p)).project;
    assertEquals(3, r.variants.size());
    for (int i = 0; i < p.variants.size(); i++) {
      Assembly.Snapshot expected = Assembly.resolve(p, p.variants.get(i).id),
          actual = Assembly.resolve(r, r.variants.get(i).id);
      for (int j = 0; j < 3; j++) compare(expected.items.get(j), actual.items.get(j));
    }
    assertEquals(1, r.tracks.size());
    assertEquals(p.tracks.get(0).net, r.tracks.get(0).net);
    assertEquals(p.vias.get(0).x, r.vias.get(0).x, 1e-9);
  }

  @Test
  public void nativeUnsupportedAlternateFootprintsDoNotSilentlyDisappear() {
    String pcb = KiCadExporter.pcb(fixture(false));
    reject(
        () ->
            KiCadImporter.readPcb(
                pcb.replace(
                    "(name \"Budget\") (dnp",
                    "(name \"Budget\") (field (name \"Footprint\") (value \"other\")) (dnp")),
        "override property");
  }

  @Test
  public void excludedOrBoardOnlyAssemblyFlagsRequireExplicitSupport() {
    String pcb = KiCadExporter.pcb(fixture(false));
    reject(
        () ->
            KiCadImporter.readPcb(
                pcb.replace("(attr through_hole", "(attr through_hole exclude_from_bom")),
        "assembly attribute");
  }

  @Test
  public void duplicateNativeVariantFieldsAndInvalidBooleansAreRejected() {
    String pcb = KiCadExporter.pcb(fixture(false));
    reject(() -> KiCadImporter.readPcb(pcb.replace("(dnp yes)", "(dnp perhaps)")), "yes or no");
    reject(
        () ->
            KiCadImporter.readPcb(
                pcb.replace(
                    "(field (name \"Value\") (value \"5k\"))",
                    "(field (name \"Value\") (value \"5k\")) (field (name \"Value\") (value"
                        + " \"bad\"))")),
        "Duplicate assembly");
  }

  @Test
  public void projectAndBoardVariantRostersMustAgree() {
    Map<String, String> f = new LinkedHashMap<>(KiCadExporter.pcbDocuments(fixture(false)));
    f.put(
        "project.kicad_pro",
        f.get("project.kicad_pro").replace("No differential overrides", "Contradictory"));
    reject(() -> KiCadImporter.readPcbDocuments(f), "rosters disagree");
  }

  @Test
  public void staleNativeRosterReferencesCannotInventMissingVariants() {
    String pcb = KiCadExporter.pcb(fixture(false));
    reject(
        () ->
            KiCadImporter.readPcb(
                pcb.replace("(name \"Budget\") (dnp", "(name \"undeclared\") (dnp")),
        "undeclared");
  }

  @Test
  public void aggregateTextBudgetFailsBeforeManifestPublication() {
    char[] chars = new char[12 * 1024 * 1024];
    Arrays.fill(chars, 'x');
    String text = new String(chars);
    Map<String, String> f = new HashMap<>();
    f.put("a", text);
    f.put("b", text);
    f.put("c", text);
    reject(() -> KiCadProjectDocuments.read(f), "32 MiB");
  }

  @Test
  public void allOutputsAreDetachedAndAssemblyDnpKeepsPinPartitions() {
    Project p = fixture(true);
    String before = ProjectCodec.encode(p);
    Map<String, String> f = KiCadProjectDocuments.write(p);
    for (AssemblyVariant v : p.variants) {
      Project effective = Assembly.simulationProject(p, v.id);
      for (int i = 0; i < p.components.size(); i++)
        assertEquals(p.components.get(i).pinNets, effective.components.get(i).pinNets);
    }
    assertEquals(before, ProjectCodec.encode(p));
    assertNotNull(f.get("project.kicad_pcb"));
  }

  static Project fixture(boolean hierarchy) {
    Project p = Project.blank("Native assembly Ω");
    p.id = hierarchy ? "native-assembly-tree" : "native-assembly-flat";
    p.modified = 123456789;
    for (int i = 1; i <= 3; i++) {
      Component c = new Component();
      c.id = "c" + i;
      c.reference = "R" + i;
      c.value = "10k";
      c.x = 20 * i;
      c.y = 20;
      c.sx = i == 3 && hierarchy ? 20 : 20 * i;
      c.sy = 20;
      c.sheetId = i == 3 && hierarchy ? "child" : "";
      c.bottom = i == 2;
      c.rotation = i == 2 ? 90 : 0;
      c.manufacturer = "Acme Ω";
      c.mpn = "BASE-" + i;
      c.supplier = "Supplier";
      c.supplierPartNumber = "SKU-" + i;
      c.assemblyNotes = i == 1 ? "Quoted \"part\"\tΩ\nУкраїна" : "Notes " + i;
      c.fitted = i != 2;
      p.components.add(c);
    }
    Wire w = new Wire();
    w.id = "scalar";
    w.fromComponent = "c1";
    w.fromPin = "2";
    w.toComponent = "c2";
    w.toPin = "1";
    p.wires.add(w);
    if (hierarchy) {
      SchematicSheet s = new SchematicSheet();
      s.id = "child";
      s.name = "Child";
      p.sheets.add(s);
      HierarchicalPort h = new HierarchicalPort();
      h.id = "tree-link";
      h.name = "LINK";
      h.childSheetId = "child";
      h.parentComponent = "c2";
      h.parentPin = "2";
      h.childComponent = "c3";
      h.childPin = "2";
      p.hierarchicalPorts.add(h);
    }
    if (hierarchy) {
      SchematicBus bus = new SchematicBus();
      bus.id = "bundle";
      bus.name = "DATA";
      bus.points.add(new Point(90, 50));
      bus.points.add(new Point(90, 70));
      for (int i = 0; i < 2; i++) {
        BusMember member = new BusMember();
        member.id = "member" + i;
        member.name = "DATA" + i;
        member.scope = NetPort.LOCAL;
        bus.members.add(member);
        BusTap tap = new BusTap();
        tap.id = "tap" + i;
        tap.busId = bus.id;
        tap.memberId = member.id;
        tap.componentId = "c1";
        tap.pin = i == 0 ? "2" : "1";
        tap.x = 90;
        tap.y = 50 + 10 * i;
        p.busTaps.add(tap);
      }
      p.buses.add(bus);
    }
    NetPort a = new NetPort();
    a.id = "global1";
    a.componentId = "c1";
    a.pin = "1";
    a.name = "POWER";
    p.ports.add(a);
    a = a.copy();
    a.id = "global3";
    a.componentId = "c3";
    a.sheetId = hierarchy ? "child" : "";
    p.ports.add(a);
    Connectivity.rebuild(p);
    Track track = new Track();
    track.id = "copper";
    track.net = w.net;
    track.points.add(new Point(20, 20));
    track.points.add(new Point(40, 20));
    p.tracks.add(track);
    Via via = new Via();
    via.id = "via";
    via.net = w.net;
    via.x = 30;
    via.y = 20;
    p.vias.add(via);
    AssemblyVariant v = new AssemblyVariant();
    v.id = "budget";
    v.name = "Budget";
    v.description = "Procurement and fit changes";
    AssemblyOverride o = new AssemblyOverride();
    o.fitted = false;
    o.value = "5k";
    o.mpn = "LOW-Ω";
    v.overrides.put("c1", o);
    o = new AssemblyOverride();
    o.fitted = true;
    o.value = "";
    o.supplierPartNumber = "";
    o.notes = "Alternate\nline\tΩ";
    v.overrides.put("c2", o);
    p.variants.add(v);
    v = new AssemblyVariant();
    v.id = "same";
    v.name = "Premium";
    v.description = "Explicit equal choices";
    o = new AssemblyOverride();
    o.manufacturer = "Acme Ω";
    v.overrides.put("c1", o);
    o = new AssemblyOverride();
    o.value = "22k";
    o.supplier = "Δ supplier";
    v.overrides.put("c3", o);
    p.variants.add(v);
    v = new AssemblyVariant();
    v.id = "inherited";
    v.name = "Inherited";
    v.description = "No differential overrides";
    p.variants.add(v);
    ProjectValidator.validate(p);
    return p;
  }

  private static Component component(Project p, String ref) {
    return p.components.stream().filter(c -> c.reference.equals(ref)).findFirst().get();
  }

  private static Map<String, String> mutable() {
    return new LinkedHashMap<>(KiCadProjectDocuments.write(fixture(false)));
  }

  private static void reject(Runnable action, String reason) {
    try {
      action.run();
      fail("Accepted unsupported data");
    } catch (IllegalArgumentException e) {
      assertTrue(
          e.getMessage(),
          e.getMessage().toLowerCase(Locale.ROOT).contains(reason.toLowerCase(Locale.ROOT)));
    }
  }

  private static void compare(Assembly.Item a, Assembly.Item b) {
    assertEquals(a.reference, b.reference);
    assertEquals(a.value, b.value);
    assertEquals(a.fitted, b.fitted);
    assertEquals(a.manufacturer, b.manufacturer);
    assertEquals(a.mpn, b.mpn);
    assertEquals(a.supplier, b.supplier);
    assertEquals(a.supplierPartNumber, b.supplierPartNumber);
    assertEquals(a.notes, b.notes);
    assertEquals(a.x, b.x, 1e-9);
    assertEquals(a.y, b.y, 1e-9);
    assertEquals(a.rotation, b.rotation, 1e-9);
    assertEquals(a.bottom, b.bottom);
  }

  @SuppressWarnings("unchecked")
  private static void reSign(Map<String, String> files) throws Exception {
    Map<String, Object> manifest =
        (Map<String, Object>) Json.parse(files.get(KiCadProjectDocuments.MANIFEST));
    Map<String, Object> digests = (Map<String, Object>) manifest.get("sha256");
    for (String name : digests.keySet()) {
      byte[] hash =
          MessageDigest.getInstance("SHA-256")
              .digest(files.get(name).getBytes(StandardCharsets.UTF_8));
      StringBuilder hex = new StringBuilder();
      for (byte b : hash) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
      digests.put(name, hex.toString());
    }
    files.put(KiCadProjectDocuments.MANIFEST, Json.write(manifest));
  }

  /**
   * Emits original native documents and expected effective fields/physical pin groups for
   * independent CLI proof.
   */
  public static void main(String[] args) throws Exception {
    Path root = Paths.get(args[0]);
    for (boolean tree : new boolean[] {false, true}) {
      Project p = fixture(tree);
      Path dir = root.resolve(tree ? "tree" : "flat");
      Files.createDirectories(dir);
      for (Map.Entry<String, String> e : KiCadProjectDocuments.write(p).entrySet())
        Files.writeString(dir.resolve(e.getKey()), e.getValue());
      List<Object> selections = new ArrayList<>();
      List<String> ids = new ArrayList<>();
      ids.add("");
      for (AssemblyVariant v : p.variants) ids.add(v.id);
      for (String id : ids) {
        Assembly.Snapshot s = Assembly.resolve(p, id);
        List<Object> items = new ArrayList<>();
        for (Assembly.Item a : s.items)
          items.add(
              ProjectCodec.map(
                  "ref",
                  a.reference,
                  "value",
                  a.value,
                  "manufacturer",
                  a.manufacturer,
                  "mpn",
                  a.mpn,
                  "supplier",
                  a.supplier,
                  "supplierPart",
                  a.supplierPartNumber,
                  "notes",
                  a.notes,
                  "fitted",
                  a.fitted,
                  "bottom",
                  a.bottom,
                  "x",
                  a.x,
                  "y",
                  a.y,
                  "rotation",
                  a.rotation));
        selections.add(
            ProjectCodec.map("id", id, "name", id.isEmpty() ? "" : s.variantName, "items", items));
      }
      List<Object> pins = new ArrayList<>();
      for (Component c : p.components)
        for (Pin pin : p.part(c.libraryId).pins)
          pins.add(
              ProjectCodec.map(
                  "ref",
                  c.reference,
                  "pin",
                  pin.number,
                  "net",
                  c.pinNets.getOrDefault(pin.number, "")));
      Files.writeString(
          dir.resolve("expected.json"),
          Json.write(ProjectCodec.map("selections", selections, "pins", pins)));
      System.out.println("Generated " + dir);
    }
  }
}
