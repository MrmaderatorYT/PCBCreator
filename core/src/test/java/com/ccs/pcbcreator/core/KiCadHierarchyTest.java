package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.Test;

/**
 * Native sheet structure, scope, stable identities and fail-closed geometry regression fixtures.
 */
public final class KiCadHierarchyTest {
  @Test
  public void documentsContainSelfContainedTreeAndScopedLabels() {
    Project p = hierarchy();
    String before = ProjectCodec.encode(p);
    Map<String, String> docs = KiCadExporter.schematicDocuments(p);
    assertEquals(4, docs.size());
    assertEquals(before, ProjectCodec.encode(p));
    Set<String> uuids = new HashSet<>();
    int symbols = 0, blocks = 0, hierarchical = 0;
    for (String text : docs.values()) {
      SExpression.Node page = SExpression.read(text);
      assertEquals("kicad_sch", page.name());
      assertTrue(uuids.add(page.required("uuid").atom(1)));
      assertEquals(1, page.required("lib_symbols").children("symbol").size());
      symbols += page.children("symbol").size();
      blocks += page.children("sheet").size();
      hierarchical += page.children("hierarchical_label").size();
      assertTrue(page.children("label").stream().anyMatch(n -> n.atom(1).equals("SIGNAL")));
      for (SExpression.Node global : page.children("global_label"))
        assertEquals("VCC", global.atom(1));
      for (SExpression.Node block : page.children("sheet")) {
        String file =
            block.children("property").stream()
                .filter(n -> n.atom(1).equals("Sheetfile"))
                .findFirst()
                .get()
                .atom(2);
        assertTrue(docs.containsKey(file));
        assertFalse(file.contains("/"));
        SExpression.Node child = SExpression.read(docs.get(file));
        for (SExpression.Node pin : block.children("pin"))
          assertTrue(
              child.children("hierarchical_label").stream()
                  .anyMatch(n -> n.atom(1).equals(pin.atom(1))));
      }
    }
    assertEquals(4, symbols);
    assertEquals(3, blocks);
    assertEquals(2, hierarchical);
    assertTrue(docs.get("project.kicad_sch").contains("(junction"));
    try {
      docs.clear();
      fail("Mutable export result");
    } catch (UnsupportedOperationException expected) {
    }
  }

  @Test
  public void instancePathsUseSheetObjectUuidsAndBoardLinksUseSamePaths() {
    Project p = hierarchy();
    Map<String, String> docs = KiCadExporter.schematicDocuments(p);
    for (Component c : p.components) {
      String path = KiCadSchematicDocuments.instancePath(p, c.sheetId);
      String file =
          docs.values().stream()
              .filter(s -> s.contains("(reference \"" + c.reference + "\")"))
              .findFirst()
              .get();
      SExpression.Node symbol = SExpression.read(file).children("symbol").get(0);
      SExpression.Node instance = symbol.required("instances").required("project");
      assertEquals("project", instance.atom(1));
      assertEquals(path, instance.required("path").atom(1));
      assertTrue(
          KiCadExporter.pcb(p)
              .contains("(path \"" + path + "/" + KiCadExporter.uuid("component:" + c.id) + "\")"));
    }
    String nested = KiCadSchematicDocuments.instancePath(p, "grandchild");
    assertEquals(4, nested.split("/").length); // leading empty + root + two sheet objects
    assertFalse(nested.contains(KiCadExporter.uuid("page:" + p.id + ":child")));
  }

  @Test
  public void localLabelsAndAnonymousNetsNeverBecomeGlobalLabels() {
    Project p = hierarchy();
    p.ports.removeIf(n -> n.scope.equals(NetPort.GLOBAL));
    Connectivity.rebuild(p);
    for (String text : KiCadExporter.schematicDocuments(p).values()) {
      assertTrue(SExpression.read(text).children("global_label").isEmpty());
      assertFalse(text.contains("(global_label \"N$"));
    }
  }

  @Test
  public void hierarchyAliasThatWouldShortAnotherChildNetIsRejectedAtomically() {
    Project p = hierarchy();
    NetPort label =
        p.ports.stream()
            .filter(n -> n.sheetId.equals("child") && n.scope.equals(NetPort.LOCAL))
            .findFirst()
            .get();
    label.name = "LINK";
    Connectivity.rebuild(p);
    String before = ProjectCodec.encode(p);
    rejects(() -> KiCadExporter.schematicDocuments(p), "alias different nets");
    assertEquals(before, ProjectCodec.encode(p));
  }

  @Test
  public void rotatedEmbeddedSymbolsPreserveNativePinCoordinates() {
    Project p = hierarchy();
    for (Component c : p.components) c.schematicRotation = 90;
    Connectivity.rebuild(p);
    Map<String, String> docs = KiCadExporter.schematicDocuments(p);
    assertEquals(4, docs.size());
    for (String text : docs.values()) assertTrue(text.contains("(at 30 30 270)"));
  }

  @Test
  public void scalarInterfaceNamesAreCheckedBeforeReturningDocuments() {
    Project p = hierarchy();
    p.hierarchicalPorts.get(0).name = "Bus[2..0]";
    rejects(() -> KiCadExporter.schematicDocuments(p), "scalar labels");
  }

  @Test
  public void flatExistingApiRemainsAvailableWhileTreeApiHandlesRootOnly() {
    Project p = Project.blank("Single");
    Component c = component("a", "R1", "", 30, 30);
    p.components.add(c);
    port(p, c, "1", "LOCAL", NetPort.LOCAL);
    Connectivity.rebuild(p);
    assertTrue(KiCadExporter.schematic(p).contains("(kicad_sch"));
    Map<String, String> map = KiCadExporter.schematicDocuments(p);
    assertEquals(Collections.singleton("project.kicad_sch"), map.keySet());
    assertTrue(map.values().iterator().next().contains("(label \"LOCAL\""));
  }

  @Test
  public void unusedPinAndIndependentJunctionCannotCollapseToOneNativeTerminal() {
    Project p = Project.blank("Contact");
    Component c = component("a", "R1", "", 30, 30);
    p.components.add(c);
    Junction j = new Junction();
    j.id = "floating";
    j.x = 24;
    j.y = 30;
    p.junctions.add(j);
    Connectivity.rebuild(p);
    rejects(() -> KiCadExporter.schematicDocuments(p), "pin/junction terminals");
  }

  @Test
  public void identicalLocalAndGlobalTextIsAllowedAcrossPagesButNotOnOnePage() {
    Project p = scoped();
    assertEquals(2, KiCadExporter.schematicDocuments(p).size());
    p.ports.get(1).componentId = "a";
    p.ports.get(1).pin = "2";
    p.ports.get(1).sheetId = "";
    Connectivity.rebuild(p);
    rejects(() -> KiCadExporter.schematicDocuments(p), "alias different nets");
  }

  @Test
  public void literalGlobalPathCannotAliasAnotherLocalPhysicalNetName() {
    Project p = scoped();
    p.ports.get(1).name = "/SAME";
    Connectivity.rebuild(p);
    rejects(() -> KiCadExporter.schematicDocuments(p), "ambiguous KiCad physical path");
  }

  @Test
  public void nativeIntegerCoordinatesFailBeforeOverflowOrPartialEmission() {
    Project p = hierarchy();
    p.components.get(0).sx = 80000;
    Connectivity.rebuild(p);
    rejects(() -> KiCadExporter.schematicDocuments(p), "safe 32-bit");
  }

  @Test
  public void privateConnectorsChooseUnusedAliasesWithoutChangingUserLabels() {
    Project p = hierarchy();
    String alias =
        "__HP_"
            + KiCadExporter.uuid("connector:" + p.id + ":" + p.hierarchicalPorts.get(0).id)
                .replace("-", "")
                .substring(0, 16);
    port(p, p.components.get(2), "2", alias, NetPort.LOCAL);
    Connectivity.rebuild(p);
    Map<String, String> documents = KiCadExporter.schematicDocuments(p);
    assertTrue(documents.get("project.kicad_sch").contains("(label \"" + alias + "_1\""));
    assertEquals(alias, p.ports.get(p.ports.size() - 1).name);
  }

  static Project scoped() {
    Project p = Project.blank("Scope collision");
    p.id = "scope-collision";
    sheet(p, "child", "Child", "");
    Component ca = component("a", "R1", "", 30, 30), cb = component("b", "R2", "child", 30, 30);
    Collections.addAll(p.components, ca, cb);
    port(p, ca, "1", "SAME", NetPort.LOCAL);
    port(p, cb, "1", "SAME", NetPort.GLOBAL);
    Connectivity.rebuild(p);
    return p;
  }

  static Project hierarchy() {
    Project p = Project.blank("Hierarchy fixture");
    p.id = "hierarchy-fixture";
    sheet(p, "child", "Child", "");
    sheet(p, "sibling", "Sibling", "");
    sheet(p, "grandchild", "Nested", "child");
    Component a = component("a", "R1", "", 30, 30),
        b = component("b", "R2", "child", 30, 30),
        c = component("c", "R3", "sibling", 30, 30),
        d = component("d", "R4", "grandchild", 30, 30);
    Collections.addAll(p.components, a, b, c, d);
    port(p, a, "1", "SIGNAL", NetPort.LOCAL);
    port(p, b, "2", "SIGNAL", NetPort.LOCAL);
    port(p, c, "1", "SIGNAL", NetPort.LOCAL);
    port(p, d, "2", "SIGNAL", NetPort.LOCAL);
    port(p, a, "2", "VCC", NetPort.GLOBAL);
    port(p, b, "2", "VCC", NetPort.GLOBAL);
    Junction j = new Junction();
    j.id = "root-node";
    j.x = 10;
    j.y = 30;
    p.junctions.add(j);
    Wire w = new Wire();
    w.id = "root-wire";
    w.fromComponent = a.id;
    w.fromPin = "1";
    w.toJunction = j.id;
    p.wires.add(w);
    HierarchicalPort h = new HierarchicalPort();
    h.id = "up-down";
    h.name = "LINK";
    h.childSheetId = "child";
    h.parentJunction = j.id;
    h.childComponent = b.id;
    h.childPin = "1";
    h.direction = "input";
    p.hierarchicalPorts.add(h);
    h = new HierarchicalPort();
    h.id = "nested-link";
    h.name = "NESTED";
    h.parentSheetId = "child";
    h.childSheetId = "grandchild";
    h.parentComponent = b.id;
    h.parentPin = "1";
    h.childComponent = d.id;
    h.childPin = "1";
    p.hierarchicalPorts.add(h);
    Connectivity.rebuild(p);
    ProjectValidator.validate(p);
    return p;
  }

  static Project crossing() {
    Project p = Project.blank("Crossing");
    Component a = component("a", "R1", "", -6, 20),
        b = component("b", "R2", "", 66, 20),
        c = component("c", "R3", "", 30, -6),
        d = component("d", "R4", "", 30, 46);
    a.schematicRotation = 180;
    c.schematicRotation = 270;
    d.schematicRotation = 90;
    Collections.addAll(p.components, a, b, c, d);
    Wire horizontal = new Wire();
    horizontal.id = "horizontal";
    horizontal.fromComponent = a.id;
    horizontal.fromPin = "1";
    horizontal.toComponent = b.id;
    horizontal.toPin = "1";
    p.wires.add(horizontal);
    Wire vertical = new Wire();
    vertical.id = "vertical";
    vertical.fromComponent = c.id;
    vertical.fromPin = "1";
    vertical.toComponent = d.id;
    vertical.toPin = "1";
    p.wires.add(vertical);
    Connectivity.rebuild(p);
    return p;
  }

  static Component component(String id, String reference, String sheet, double x, double y) {
    Component c = new Component();
    c.id = id;
    c.reference = reference;
    c.libraryId = "resistor_0805";
    c.value = "10k";
    c.sheetId = sheet;
    c.sx = x;
    c.sy = y;
    c.x = x;
    c.y = y;
    return c;
  }

  static void sheet(Project p, String id, String name, String parent) {
    SchematicSheet s = new SchematicSheet();
    s.id = id;
    s.name = name;
    s.parentId = parent;
    p.sheets.add(s);
  }

  static void port(Project p, Component c, String pin, String name, String scope) {
    NetPort n = new NetPort();
    n.id = "port-" + p.ports.size();
    n.componentId = c.id;
    n.pin = pin;
    n.name = name;
    n.scope = scope;
    n.sheetId = c.sheetId;
    p.ports.add(n);
  }

  static void rejects(Runnable action, String text) {
    try {
      action.run();
      fail("Expected rejection");
    } catch (IllegalArgumentException expected) {
      assertTrue(expected.getMessage(), expected.getMessage().contains(text));
    }
  }

  /**
   * Persistent, deterministic fixtures for an independent parser or real kicad-cli netlist export.
   */
  public static void main(String[] args) throws Exception {
    Path root = Paths.get(args[0]);
    List<Project> fixtures = new ArrayList<>();
    fixtures.add(hierarchy());
    Project rotated = hierarchy();
    rotated.id = "rotated-hierarchy";
    for (Component c : rotated.components) c.schematicRotation = 90;
    Connectivity.rebuild(rotated);
    fixtures.add(rotated);
    Project local = hierarchy();
    local.id = "local-hierarchy";
    local.ports.removeIf(n -> n.scope.equals(NetPort.GLOBAL));
    Connectivity.rebuild(local);
    fixtures.add(local);
    Project cross = crossing();
    cross.id = "unselected-crossing";
    fixtures.add(cross);
    Project selected = crossing();
    selected.id = "selected-crossing";
    SchematicTopology.joinWires(
        selected, Arrays.asList("horizontal", "vertical"), new Point(30, 20), 0);
    fixtures.add(selected);
    fixtures.add(scoped());
    Project mixed = hierarchy();
    mixed.id = "mixed-library-hierarchy";
    mixed.customParts.add(
        new Part(
            "custom_mixed",
            "Custom mixed pins",
            "User",
            "U",
            "Mixed",
            10,
            6,
            Arrays.asList(
                new Pin("A", "IN", "input", -8, -2),
                new Pin("B", "OUT", "output", 8, -2),
                new Pin("C", "VCC", "power_in", -8, 2),
                new Pin("D", "GND", "power_in", 8, 2)),
            Arrays.asList(
                new Pad("A", -4, -2, 1, 1, 0, false),
                new Pad("B", 4, -2, 1, 1, 0, false),
                new Pad("C", -4, 2, 1, 1, 0, false),
                new Pad("D", 4, 2, 1, 1, 0, false))));
    Component nano = component("nano", "A1", "", 120, 80);
    nano.libraryId = "arduino_nano";
    nano.value = "Nano";
    Component custom = component("custom", "U1", "grandchild", 120, 80);
    custom.libraryId = "custom_mixed";
    custom.schematicRotation = 270;
    Collections.addAll(mixed.components, nano, custom);
    port(mixed, nano, "2", "N$EXPLICIT", NetPort.GLOBAL);
    port(mixed, custom, "B", "N$EXPLICIT", NetPort.GLOBAL);
    Connectivity.rebuild(mixed);
    ProjectValidator.validate(mixed);
    fixtures.add(mixed);
    for (Project p : fixtures) {
      Path dir = root.resolve(p.id);
      Files.createDirectories(dir);
      for (Map.Entry<String, String> doc : KiCadExporter.schematicDocuments(p).entrySet())
        Files.writeString(dir.resolve(doc.getKey()), doc.getValue(), StandardCharsets.UTF_8);
      Files.writeString(
          dir.resolve("source.pcbcreator"), ProjectCodec.encode(p), StandardCharsets.UTF_8);
      StringBuilder expected = new StringBuilder("reference,pin,x,y,sheet,net\n");
      for (Component c : p.components)
        for (Pin pin : p.part(c.libraryId).pins) {
          Point at = Geometry.pinPosition(c, pin);
          expected
              .append(c.reference)
              .append(',')
              .append(pin.number)
              .append(',')
              .append(at.x)
              .append(',')
              .append(at.y)
              .append(',')
              .append(c.sheetId)
              .append(',')
              .append(
                  c.pinNets.getOrDefault(pin.number, "@unused:" + c.reference + ":" + pin.number))
              .append('\n');
        }
      Files.writeString(
          dir.resolve("expected-pins.csv"), expected.toString(), StandardCharsets.UTF_8);
      Files.writeString(
          dir.resolve("board.kicad_pcb"), KiCadExporter.pcb(p), StandardCharsets.UTF_8);
    }
  }
}
