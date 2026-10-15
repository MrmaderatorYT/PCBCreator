package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.Test;

/**
 * Explicit bus topology, scope, bounded persistence, command history and native export fixtures.
 */
public final class SchematicBusTest {
  @Test
  public void descendingAndAscendingRangesHaveCanonicalOrderedStableMembers() {
    SchematicBus a = BusTopology.range("DATA[7..0]", "", NetPort.LOCAL),
        b = BusTopology.range("DATA[0..7]", "", NetPort.GLOBAL);
    assertEquals(8, a.members.size());
    assertEquals("DATA7", a.members.get(0).name);
    assertEquals("DATA0", a.members.get(7).name);
    assertEquals("DATA0", b.members.get(0).name);
    assertEquals(
        8,
        new HashSet<String>() {
          {
            for (BusMember m : a.members) add(m.id);
          }
        }.size());
    for (String range :
        Arrays.asList(
            "DATA[-1..3]",
            "DATA[01..3]",
            "DATA[0..256]",
            "DATA[65536..65535]",
            "DATA[999999999999..0]",
            "DATA[1:2]")) rejects(() -> BusTopology.range(range, "", NetPort.LOCAL), "Bus range");
  }

  @Test
  public void aliasesRejectRepeatedNamesAndRetainExplicitOrder() {
    SchematicBus b =
        BusTopology.alias("SPI", "", NetPort.LOCAL, Arrays.asList("SCK", "MOSI", "MISO"));
    assertEquals("MOSI", b.members.get(1).name);
    rejects(
        () -> BusTopology.alias("BAD", "", NetPort.LOCAL, Arrays.asList("SCK", "SCK")), "Repeated");
    rejects(() -> BusTopology.alias("BAD", "", NetPort.LOCAL, Collections.emptyList()), "width");
  }

  @Test
  public void localMembersOnSeparatePagesRemainDistinctAndGlobalMembersConnect() {
    Project p = fixture(false);
    BusTopology.Index index = new BusTopology.Index(p);
    Component root = p.components.get(0), child = p.components.get(1);
    assertNotEquals(root.pinNets.get("1"), child.pinNets.get("1"));
    assertEquals(root.pinNets.get("2"), child.pinNets.get("2"));
    assertEquals("VCC", root.pinNets.get("2"));
    assertEquals(index.members.get("root-data").net, root.pinNets.get("1"));
  }

  @Test
  public void busCrossingAndSharedGraphicAnchorsNeverJoinDistinctMembers() {
    Project p = fixture(false);
    SchematicBus b = BusTopology.alias("OTHER", "", NetPort.LOCAL, Arrays.asList("OTHER_DATA"));
    b.id = "other";
    b.members.get(0).id = "other-data";
    b.points.add(new Point(80, 5));
    b.points.add(new Point(80, 55));
    p.buses.add(b);
    BusTap t = tap(b, b.members.get(0), p.components.get(0), "1", 80, 25);
    p.busTaps.add(t);
    Connectivity.rebuild(p);
    assertEquals(1, p.netConflicts.size());
    p.busTaps.remove(t);
    Connectivity.rebuild(p);
    assertTrue(p.netConflicts.isEmpty());
    assertNotEquals(p.buses.get(0).members.get(0).net, b.members.get(0).net);
    assertNotEquals(p.buses.get(0).members.get(0).net, p.buses.get(0).members.get(1).net);
  }

  @Test
  public void explicitBindingCanReorderAndRenameMembersWithoutPositionalGuessing() {
    Project p = fixture(true);
    Component root = p.components.get(0), child = p.components.get(1);
    assertEquals(root.pinNets.get("1"), child.pinNets.get("1"));
    assertEquals(root.pinNets.get("2"), child.pinNets.get("2"));
    assertNotEquals(root.pinNets.get("1"), child.pinNets.get("2"));
    Collections.reverse(p.buses.get(1).members);
    ProjectValidator.validate(p);
    Connectivity.rebuild(p);
    assertEquals(root.pinNets.get("1"), child.pinNets.get("1"));
  }

  @Test
  public void bindingWidthRepeatedPairsAndMissingDirectParentAreRejected() {
    Project p = fixture(true);
    BusBinding binding = p.busBindings.get(0);
    BusBinding.MemberPair saved = binding.pairs.remove(0);
    rejects(() -> ProjectValidator.validate(p), "width");
    binding.pairs.add(0, saved);
    binding.pairs.get(1).childMemberId = saved.childMemberId;
    rejects(() -> ProjectValidator.validate(p), "bijection");
    binding.pairs.get(1).childMemberId = "child-vcc";
    p.buses.get(0).sheetId = "child";
    rejects(() -> ProjectValidator.validate(p), "bundle's sheet");
  }

  @Test
  public void staleTapMembersAndCrossPageTerminalsAndOffDrawingAnchorsFail() {
    Project p = fixture(false);
    BusTap t = p.busTaps.get(0);
    t.memberId = "child-data";
    rejects(() -> ProjectValidator.validate(p), "foreign member");
    t.memberId = "root-data";
    t.componentId = "child-component";
    rejects(() -> ProjectValidator.validate(p), "bundle's sheet");
    t.componentId = "root-component";
    t.x = 200;
    rejects(() -> ProjectValidator.validate(p), "outside its bus");
  }

  @Test
  public void duplicateMemberIdsAndNamesAndWidthsCountTowardLimits() {
    Project p = fixture(false);
    BusMember m = p.buses.get(0).members.get(1);
    m.id = "root-data";
    rejects(() -> ProjectValidator.validate(p), "Duplicate");
    m.id = "root-vcc";
    m.name = "DATA1";
    rejects(() -> ProjectValidator.validate(p), "Repeated");
    m.name = "VCC";
    for (int i = 2; i < 257; i++) {
      BusMember next = new BusMember();
      next.name = "X" + i;
      p.buses.get(0).members.add(next);
    }
    rejects(() -> ProjectValidator.validate(p), "width");
    Project huge = new Project();
    for (int i = 0; i < 40; i++) {
      SchematicBus b = BusTopology.range("D[0..255]", "", NetPort.LOCAL);
      b.points.add(new Point(0, 0));
      b.points.add(new Point(1, 0));
      huge.buses.add(b);
    }
    rejects(() -> ProjectValidator.validate(huge), "Too many bus objects");
  }

  @Test
  public void codecStrictTypesAndUnknownFieldsAreRejectedAndOldDocumentsStayValid() {
    Project p = fixture(true);
    String encoded = ProjectCodec.encode(p);
    Project decoded = ProjectCodec.decode(encoded);
    assertEquals(encoded, ProjectCodec.encode(decoded));
    assertTrue(ProjectContent.same(p, decoded));
    rejects(
        () -> ProjectCodec.decode(encoded.replace("\"scope\":\"LOCAL\"", "\"scope\":false")),
        "Expected string");
    rejects(
        () -> ProjectCodec.decode(encoded.replace("\"members\":[", "\"mystery\":1,\"members\":[")),
        "Unknown bus field");
    rejects(
        () ->
            ProjectCodec.decode(
                encoded.replace("\"memberId\":\"root-data\"", "\"memberId\":\"stale\"")),
        "foreign member");
    assertTrue(ProjectCodec.decode(ProjectCodec.encode(new Project())).buses.isEmpty());
  }

  @Test
  public void copyAndHistoryRetainMemberOrderScopePairsAndNetAssignments() {
    Project p = fixture(true);
    Project copy = p.copy();
    copy.buses.get(0).members.get(0).name = "CHANGED";
    copy.busTaps.get(0).x = 81;
    copy.busBindings.get(0).pairs.get(0).childMemberId = "broken";
    assertEquals("DATA1", p.buses.get(0).members.get(0).name);
    assertEquals(80, p.busTaps.get(0).x, 0);
    assertEquals("child-data", p.busBindings.get(0).pairs.get(0).childMemberId);
    EditorSession session = new EditorSession(p);
    String before = ProjectCodec.encode(session.project());
    session.edit("Reorder bus", q -> Collections.reverse(q.buses.get(0).members));
    String after = ProjectCodec.encode(session.project());
    assertNotEquals(before, after);
    assertEquals(1, session.historySize());
    assertTrue(session.undo());
    assertEquals(before, ProjectCodec.encode(session.project()));
    assertTrue(session.redo());
    assertEquals(after, ProjectCodec.encode(session.project()));
    session.edit("No change", q -> {});
    assertEquals(1, session.historySize());
    assertTrue(
        ProjectContent.serializedUpperBoundBytes(p)
            >= ProjectCodec.encode(p).getBytes(StandardCharsets.UTF_8).length);
    assertTrue(
        ProjectContent.estimatedHeapBytes(p) > ProjectContent.estimatedHeapBytes(new Project()));
  }

  @Test
  public void scopedRenamesIncludeBusOwnersAndRetainCopperAndOtherSheets() {
    Project p = fixture(false);
    String old = p.components.get(0).pinNets.get("1");
    Track track = new Track();
    track.net = old;
    track.points.add(new Point(1, 1));
    track.points.add(new Point(2, 1));
    p.tracks.add(track);
    BusTopology.renameMember(p, "root-data", "DATA2");
    assertEquals("DATA2", p.buses.get(0).members.get(0).name);
    assertEquals("DATA1", p.buses.get(1).members.get(0).name);
    assertNotEquals(old, track.net);
    assertEquals(p.components.get(0).pinNets.get("1"), track.net);
    BusTopology.renameMember(p, "root-vcc", "SUPPLY");
    assertEquals("SUPPLY", p.buses.get(1).members.get(1).name);
    assertEquals("SUPPLY", p.components.get(1).pinNets.get("2"));
  }

  @Test
  public void renameCollisionsFailBeforeChangingAnyContent() {
    Project p = fixture(false);
    String before = ProjectCodec.encode(p);
    rejects(() -> BusTopology.renameMember(p, "root-data", "VCC"), "repeat a member");
    assertEquals(before, ProjectCodec.encode(p));
    rejects(() -> Connectivity.renameNet(p, "VCC", "DATA1"), "repeat a member");
    assertEquals(before, ProjectCodec.encode(p));
  }

  @Test
  public void selectedWireRenameUsesBusMemberOwnerScope() {
    Project p = fixture(false);
    Component c = p.components.get(0), other = component("other-component", "R3", "", 40, 50);
    p.components.add(other);
    Wire w = new Wire();
    w.id = "selected";
    w.fromComponent = c.id;
    w.fromPin = "1";
    w.toComponent = other.id;
    w.toPin = "1";
    p.wires.add(w);
    Connectivity.rebuild(p);
    Connectivity.renameWireNet(p, w.id, "RENAMED");
    assertEquals("RENAMED", p.buses.get(0).members.get(0).name);
    assertEquals("DATA1", p.buses.get(1).members.get(0).name);
    assertTrue(p.ports.isEmpty());
  }

  @Test
  public void unusedMembersWarnAndTappedJunctionHasCorrectAttachmentDegree() {
    Project p = fixture(false);
    BusMember unused = new BusMember();
    unused.name = "SPARE";
    p.buses.get(0).members.add(unused);
    Connectivity.rebuild(p);
    assertEquals(1, BusTopology.diagnostics(p).size());
    assertEquals("UNUSED_BUS_MEMBER", BusTopology.diagnostics(p).get(0).code);
    Junction j = new Junction();
    j.id = "tap-j";
    j.x = 65;
    j.y = 65;
    p.junctions.add(j);
    BusTap t = new BusTap();
    t.busId = "root-bus";
    t.memberId = "root-data";
    t.junctionId = j.id;
    t.x = 80;
    t.y = 35;
    p.busTaps.add(t);
    NetPort port = new NetPort();
    port.junctionId = j.id;
    port.name = "DATA1";
    port.scope = NetPort.LOCAL;
    p.ports.add(port);
    Connectivity.rebuild(p);
    assertTrue(
        SchematicTopology.diagnostics(p).stream()
            .noneMatch(i -> i.code.equals("DANGLING_JUNCTION") && i.objectId.equals(j.id)));
  }

  @Test
  public void nativeExportContainsActualAliasesEntriesAndExactScalarHierarchy() {
    Project p = fixture(true);
    String before = ProjectCodec.encode(p);
    Map<String, String> documents = KiCadExporter.schematicDocuments(p);
    assertEquals(2, documents.size());
    int aliases = 0, entries = 0, pins = 0;
    for (String text : documents.values()) {
      SExpression.Node doc = SExpression.read(text);
      aliases += doc.children("bus_alias").size();
      entries += doc.children("bus_entry").size();
      for (SExpression.Node sheet : doc.children("sheet")) pins += sheet.children("pin").size();
      assertTrue(doc.children("bus").size() > 0);
    }
    assertEquals(2, aliases);
    assertEquals(4, entries);
    assertEquals(2, pins);
    assertEquals(before, ProjectCodec.encode(p));
  }

  @Test
  public void nativeExportRefusesMemberBusSyntaxAndGeometryAliasesAtomically() {
    Project p = fixture(false);
    p.buses.get(0).members.get(0).name = "D[0..1]";
    Connectivity.rebuild(p);
    String before = ProjectCodec.encode(p);
    final Project syntax = p;
    rejects(() -> KiCadExporter.schematicDocuments(syntax), "Unsupported KiCad bus export");
    assertEquals(before, ProjectCodec.encode(p));
    p = fixture(false);
    SchematicBus b = p.buses.get(0);
    Point at =
        Geometry.pinPosition(p.components.get(0), p.part(p.components.get(0).libraryId).pin("1"));
    b.points.set(0, at);
    p.busTaps.removeIf(t -> t.busId.equals(b.id));
    final Project overlap = p;
    Connectivity.rebuild(overlap);
    rejects(() -> KiCadExporter.schematicDocuments(overlap), "overlaps a scalar pin");
  }

  @Test
  public void directParentBindingsNeverSkipAnAncestorOrBindASibling() {
    Project p = fixture(true);
    SchematicSheet grand = new SchematicSheet();
    grand.id = "grand";
    grand.name = "Grand";
    grand.parentId = "child";
    p.sheets.add(grand);
    p.buses.get(1).sheetId = "grand";
    p.components.get(1).sheetId = "grand";
    rejects(() -> ProjectValidator.validate(p), "direct parent");
    p.buses.get(1).sheetId = "child";
    p.components.get(1).sheetId = "child";
    BusBinding duplicate = p.busBindings.get(0).copy();
    duplicate.id = "duplicate-binding";
    p.busBindings.add(duplicate);
    rejects(() -> ProjectValidator.validate(p), "Repeated binding");
  }

  @Test
  public void junctionMergeRemapsBusTapAndOneUndoRestoresOriginalIds() {
    Project p = fixture(false);
    p.busTaps.clear();
    Junction a = new Junction();
    a.id = "junction-a";
    a.x = 65;
    a.y = 50;
    Junction b = new Junction();
    b.id = "junction-b";
    b.x = 65;
    b.y = 50;
    p.junctions.add(a);
    p.junctions.add(b);
    Wire w = new Wire();
    w.id = "wire-a";
    w.fromComponent = "root-component";
    w.fromPin = "1";
    w.toJunction = a.id;
    Wire v = w.copy();
    v.id = "wire-b";
    v.toJunction = b.id;
    p.wires.add(w);
    p.wires.add(v);
    BusTap tap = new BusTap();
    tap.id = "junction-tap";
    tap.busId = "root-bus";
    tap.memberId = "root-data";
    tap.junctionId = b.id;
    tap.x = 80;
    tap.y = 50;
    p.busTaps.add(tap);
    Connectivity.rebuild(p);
    EditorSession session = new EditorSession(p);
    String before = ProjectCodec.encode(session.project());
    session.edit(
        "Join tapped nodes",
        q ->
            SchematicTopology.joinWires(
                q, Arrays.asList("wire-a", "wire-b"), new Point(65, 50), 0));
    Project joined = session.project();
    assertEquals(1, joined.junctions.size());
    assertEquals(joined.junctions.get(0).id, joined.busTaps.get(0).junctionId);
    assertEquals(1, session.historySize());
    assertTrue(session.undo());
    assertEquals(before, ProjectCodec.encode(session.project()));
  }

  @Test
  public void repeatedTapAndNullModelItemsFailAtomically() {
    Project p = fixture(false);
    BusTap duplicate = p.busTaps.get(0).copy();
    duplicate.id = "duplicate-tap";
    p.busTaps.add(duplicate);
    rejects(() -> ProjectValidator.validate(p), "Repeated bus member tap");
    p.busTaps.remove(duplicate);
    p.buses.get(0).members.add(null);
    rejects(() -> ProjectValidator.validate(p), "Null bus member");
  }

  @Test
  public void scopedBusSvgIncludesBoundedSeparatePagesAndExplicitTapMarkers() {
    Project p = fixture(true);
    String svg = ManufacturingExporter.svg(p, true);
    assertTrue(svg.contains("data-bus-id=\"root-bus\""));
    assertTrue(svg.contains("data-member-id=\"child-data\""));
    assertTrue(svg.contains("DATA_LINK"));
    assertTrue(svg.contains("[LOCAL]"));
    assertEquals(2, count(svg, "data-bus-id="));
  }

  @Test
  public void exportRefusesTouchingBusDrawingsAndProjectionOverflowAndRootOnlyTruncation() {
    Project p = fixture(false);
    SchematicBus other = BusTopology.alias("OTHER", "", NetPort.LOCAL, Arrays.asList("OTHER"));
    other.points.add(new Point(80, 60));
    other.points.add(new Point(100, 60));
    p.buses.add(other);
    Connectivity.rebuild(p);
    rejects(() -> KiCadExporter.schematicDocuments(p), "touch at an endpoint");
    Project big = new Project();
    for (int i = 0; i < 20; i++) {
      SchematicBus b = BusTopology.range("D" + i + "[0..255]", "", NetPort.LOCAL);
      b.points.add(new Point(i * 10, 0));
      b.points.add(new Point(i * 10, 5));
      big.buses.add(b);
    }
    ProjectValidator.validate(big);
    Connectivity.rebuild(big);
    rejects(() -> KiCadExporter.schematicDocuments(big), "scalar projection cannot fit");
    Project tree = fixture(true);
    rejects(() -> KiCadExporter.schematic(tree), "multi-file");
  }

  @Test
  public void untappedBoundMembersKeepSeparatePhysicalIdsAndExactHierarchyOutput() {
    Project p = fixture(true);
    p.busTaps.clear();
    Connectivity.rebuild(p);
    assertTrue(p.components.get(0).pinNets.isEmpty());
    assertEquals(p.buses.get(0).members.get(0).net, p.buses.get(1).members.get(0).net);
    assertNotEquals(p.buses.get(0).members.get(0).net, p.buses.get(0).members.get(1).net);
    assertEquals(2, KiCadExporter.schematicDocuments(p).size());
  }

  private static int count(String text, String needle) {
    int total = 0;
    for (int at = 0; (at = text.indexOf(needle, at)) >= 0; at += needle.length()) total++;
    return total;
  }

  static Project fixture(boolean binding) {
    Project p = Project.blank("Bus semantics");
    p.id = "bus-fixture";
    SchematicSheet sheet = new SchematicSheet();
    sheet.id = "child";
    sheet.name = "Child";
    p.sheets.add(sheet);
    Component root = component("root-component", "R1", "", 30, 30),
        child = component("child-component", "R2", "child", 30, 30);
    p.components.add(root);
    p.components.add(child);
    SchematicBus a =
        BusTopology.alias("DATA[1..0]", "", NetPort.LOCAL, Arrays.asList("DATA1", "VCC"));
    a.id = "root-bus";
    a.members.get(0).id = "root-data";
    a.members.get(1).id = "root-vcc";
    a.members.get(1).scope = NetPort.GLOBAL;
    SchematicBus b =
        BusTopology.alias(
            "SECOND",
            "child",
            NetPort.LOCAL,
            Arrays.asList(binding ? "CHILD_DATA" : "DATA1", "VCC"));
    b.id = "child-bus";
    b.members.get(0).id = "child-data";
    b.members.get(1).id = "child-vcc";
    b.members.get(1).scope = NetPort.GLOBAL;
    for (SchematicBus bus : Arrays.asList(a, b)) {
      bus.points.add(new Point(80, 15));
      bus.points.add(new Point(80, 60));
      p.buses.add(bus);
    }
    p.busTaps.add(tap(a, a.members.get(0), root, "1", 80, 25));
    p.busTaps.add(tap(a, a.members.get(1), root, "2", 80, 40));
    p.busTaps.add(tap(b, b.members.get(0), child, "1", 80, 25));
    p.busTaps.add(tap(b, b.members.get(1), child, "2", 80, 40));
    if (binding) {
      BusBinding h = new BusBinding();
      h.id = "bus-binding";
      h.name = "DATA_LINK";
      h.parentBusId = a.id;
      h.childBusId = b.id;
      h.pairs.add(new BusBinding.MemberPair("root-data", "child-data"));
      h.pairs.add(new BusBinding.MemberPair("root-vcc", "child-vcc"));
      p.busBindings.add(h);
    }
    ProjectValidator.validate(p);
    Connectivity.rebuild(p);
    return p;
  }

  static Component component(String id, String reference, String sheet, double x, double y) {
    Component c = new Component();
    c.id = id;
    c.reference = reference;
    c.libraryId = "resistor_axial";
    c.sheetId = sheet;
    c.sx = x;
    c.sy = y;
    c.x = x;
    c.y = y;
    return c;
  }

  static BusTap tap(
      SchematicBus bus, BusMember member, Component c, String pin, double x, double y) {
    BusTap t = new BusTap();
    t.busId = bus.id;
    t.memberId = member.id;
    t.componentId = c.id;
    t.pin = pin;
    t.x = x;
    t.y = y;
    return t;
  }

  static void rejects(Runnable action, String message) {
    try {
      action.run();
      fail("Accepted invalid bus");
    } catch (IllegalArgumentException expected) {
      assertTrue(expected.getMessage(), expected.getMessage().contains(message));
    }
  }

  /** Persistent fixtures consumed by the independent parser and official KiCad CLI verifier. */
  public static void main(String[] args) throws Exception {
    Path root = Paths.get(args[0]);
    write(root.resolve("bus-local-global"), fixture(false));
    write(root.resolve("bus-explicit-hierarchy"), fixture(true));
    Project ranges = fixture(false);
    for (SchematicBus b : ranges.buses) {
      b.name = "DATA[1..0]";
      b.members.get(0).name = "DATA1";
      b.members.get(1).name = "DATA0";
      b.members.get(1).scope = NetPort.LOCAL;
    }
    Connectivity.rebuild(ranges);
    write(root.resolve("bus-descending-ranges"), ranges);
    Project mixed = fixture(true);
    Collections.reverse(mixed.buses.get(1).members);
    Connectivity.rebuild(mixed);
    write(root.resolve("bus-reordered-mapping"), mixed);
    Project untapped = fixture(true);
    untapped.busTaps.clear();
    Connectivity.rebuild(untapped);
    write(root.resolve("bus-untapped-binding"), untapped);
    Project crossing = fixture(false);
    SchematicBus extra =
        BusTopology.alias("CROSSING", "", NetPort.LOCAL, Arrays.asList("AUX1", "AUX2"));
    extra.points.add(new Point(65, 50));
    extra.points.add(new Point(95, 50));
    Component aux = component("crossing-component", "R3", "", 120, 30);
    crossing.components.add(aux);
    crossing.buses.add(extra);
    crossing.busTaps.add(tap(extra, extra.members.get(0), aux, "1", 70, 50));
    crossing.busTaps.add(tap(extra, extra.members.get(1), aux, "2", 90, 50));
    Connectivity.rebuild(crossing);
    write(root.resolve("bus-graphic-crossing"), crossing);
  }

  static void write(Path path, Project p) throws Exception {
    Files.createDirectories(path);
    Files.writeString(path.resolve("source.pcbcreator"), ProjectCodec.encode(p));
    for (Map.Entry<String, String> doc : KiCadExporter.schematicDocuments(p).entrySet())
      Files.writeString(path.resolve(doc.getKey()), doc.getValue());
    Files.writeString(path.resolve("board.kicad_pcb"), KiCadExporter.pcb(p));
    StringBuilder csv = new StringBuilder("reference,pin,sheet,net,x,y\n");
    for (Component c : p.components)
      for (Pin pin : p.part(c.libraryId).pins) {
        Point at = Geometry.pinPosition(c, pin);
        csv.append(c.reference)
            .append(',')
            .append(pin.number)
            .append(',')
            .append(c.sheetId)
            .append(',')
            .append(c.pinNets.getOrDefault(pin.number, "@unused:" + c.reference + ":" + pin.number))
            .append(',')
            .append(at.x)
            .append(',')
            .append(at.y)
            .append('\n');
      }
    Files.writeString(path.resolve("expected-pins.csv"), csv.toString());
  }
}
