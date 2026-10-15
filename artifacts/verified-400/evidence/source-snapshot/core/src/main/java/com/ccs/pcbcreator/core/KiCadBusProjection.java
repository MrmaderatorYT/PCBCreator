package com.ccs.pcbcreator.core;

import java.util.*;

/**
 * Detached scalar projection of explicit bus associations. Native entries are graphical only. Each
 * member owns its original LOCAL/GLOBAL alias; every explicit hierarchical mapping becomes one
 * native scalar interface, so differing member orders or names never require positional guesses.
 */
final class KiCadBusProjection {
  final Project project;
  final Map<String, StringBuilder> extra = new LinkedHashMap<>();
  private final Map<String, Junction> seeds = new HashMap<>();
  private long operations;

  private void charge() {
    if (Thread.currentThread().isInterrupted()) throw unsupported("export cancelled");
    if (++operations > 2_000_000)
      throw unsupported("graphical entry proof exceeds its operation budget");
  }

  private final Set<String> ids = new HashSet<>(), names = new HashSet<>();

  private KiCadBusProjection(Project source) {
    project = source.copy();
    for (Component c : source.components) ids.add(c.id);
    for (SchematicSheet s : source.sheets) ids.add(s.id);
    for (Junction j : source.junctions) ids.add(j.id);
    for (Wire w : source.wires) ids.add(w.id);
    for (NetPort p : source.ports) {
      ids.add(p.id);
      names.add(p.name);
    }
    for (HierarchicalPort p : source.hierarchicalPorts) {
      ids.add(p.id);
      names.add(p.name);
    }
    for (Track t : source.tracks) ids.add(t.id);
    for (Via v : source.vias) ids.add(v.id);
    for (Hole h : source.holes) ids.add(h.id);
    for (Label l : source.labels) ids.add(l.id);
    for (Zone z : source.zones) ids.add(z.id);
    for (SchematicBus b : source.buses) {
      ids.add(b.id);
      names.add(b.name);
      for (BusMember m : b.members) {
        ids.add(m.id);
        names.add(m.name);
      }
    }
    for (BusTap t : source.busTaps) ids.add(t.id);
    for (BusBinding b : source.busBindings) {
      ids.add(b.id);
      names.add(b.name);
    }
  }

  static KiCadBusProjection prepare(Project source) {
    KiCadBusProjection result = new KiCadBusProjection(source);
    if (source.buses.isEmpty()) return result;
    result.project.buses.clear();
    result.project.busTaps.clear();
    result.project.busBindings.clear();
    SchematicTopology.Index topology = new SchematicTopology.Index(source);
    BusTopology.Index buses = new BusTopology.Index(source);
    Map<String, double[]> boxes = new HashMap<>();
    boxes.put("", new double[] {10, 10});
    for (SchematicSheet sheet : source.sheets) boxes.put(sheet.id, new double[] {10, 10});
    for (Component c : source.components) {
      for (Pin pin : source.part(c.libraryId).pins)
        include(boxes.get(c.sheetId), Geometry.pinPosition(c, pin));
    }
    for (Junction j : source.junctions) include(boxes.get(j.sheetId), new Point(j.x, j.y));
    for (Wire w : source.wires)
      for (Point at : topology.points(w)) include(boxes.get(w.sheetId), at);
    for (SchematicBus b : source.buses) for (Point at : b.points) include(boxes.get(b.sheetId), at);
    Map<String, Integer> ordinals = new HashMap<>();
    for (SchematicBus b : source.buses) {
      String alias = result.privateName("BUS_", b.id);
      StringBuilder text = result.extra.computeIfAbsent(b.sheetId, unused -> new StringBuilder());
      text.append("  (bus_alias ").append(q(alias)).append(" (members");
      for (BusMember m : b.members) {
        scalar(m.name);
        text.append(' ').append(q(m.name));
      }
      text.append("))\n");
      for (int i = 1; i < b.points.size(); i++)
        bus(text, b.points.get(i - 1), b.points.get(i), "bus:" + b.id + ":" + i);
      label(text, "{" + alias + "}", b.points.get(0), "bus-alias-label:" + b.id);
      Point title = b.points.get(0);
      text.append("  (text ")
          .append(q(b.name))
          .append(" (at ")
          .append(s(title.x))
          .append(' ')
          .append(s(title.y - 3))
          .append(" 0) (effects (font (size 1 1)) (justify left)) (uuid ")
          .append(KiCadExporter.uuid("bus-title:" + b.id))
          .append("))\n");
      for (BusMember m : b.members) {
        double[] box = boxes.get(b.sheetId);
        int ordinal = ordinals.merge(b.sheetId, 1, Integer::sum);
        Junction seed =
            result.junction(
                b.sheetId,
                new Point(box[0] + 20, box[1] + 20 + ordinal * 5.08),
                "member-seed:" + m.id);
        result.seeds.put(m.id, seed);
        result.port(b.sheetId, m, seed, "seed-label:" + m.id);
      }
    }
    // Native group buses must not accidentally acquire another bundle label via endpoint contact.
    checkBusContacts(source, topology);
    for (BusTap tap : source.busTaps) {
      SchematicBus bus = buses.buses.get(tap.busId);
      BusMember member = buses.member(tap.busId, tap.memberId);
      NetPort port = new NetPort();
      port.id = result.id("terminal-label:" + tap.id);
      port.sheetId = bus.sheetId;
      port.name = member.name;
      port.scope = member.scope;
      port.componentId = tap.componentId;
      port.pin = tap.pin;
      port.junctionId = tap.junctionId;
      result.project.ports.add(port);
      Point end = result.entryEnd(source, topology, bus, tap, member.net);
      Junction scalar = result.junction(bus.sheetId, end, "entry-terminal:" + tap.id);
      result.port(bus.sheetId, member, scalar, "entry-label:" + tap.id);
      StringBuilder text = result.extra.get(bus.sheetId);
      text.append("  (bus_entry (at ")
          .append(s(tap.x))
          .append(' ')
          .append(s(tap.y))
          .append(") (size ")
          .append(s(end.x - tap.x))
          .append(' ')
          .append(s(end.y - tap.y))
          .append(") (stroke (width 0) (type default)) (uuid ")
          .append(KiCadExporter.uuid("bus-entry:" + tap.id))
          .append("))\n");
    }
    for (BusBinding binding : source.busBindings) {
      SchematicBus parent = buses.buses.get(binding.parentBusId),
          child = buses.buses.get(binding.childBusId);
      for (BusBinding.MemberPair pair : binding.pairs) {
        HierarchicalPort h = new HierarchicalPort();
        h.id = result.id("binding-member:" + binding.id + ":" + pair.parentMemberId);
        h.name = result.privateName("BM_", binding.id + ":" + pair.parentMemberId);
        h.parentSheetId = parent.sheetId;
        h.childSheetId = child.sheetId;
        h.parentJunction = result.seeds.get(pair.parentMemberId).id;
        h.childJunction = result.seeds.get(pair.childMemberId).id;
        h.direction = binding.direction;
        result.project.hierarchicalPorts.add(h);
      }
    }
    try {
      ProjectValidator.validate(result.project);
      Connectivity.rebuild(result.project);
      ProjectValidator.validate(result.project);
    } catch (IllegalArgumentException failure) {
      throw unsupported(
          "scalar projection cannot fit validated project bounds: " + failure.getMessage());
    }
    if (!result.project.netConflicts.isEmpty())
      throw unsupported(
          "scalar projection introduces alias conflicts: " + result.project.netConflicts);
    // Stronger than a partition hash: compare every original pin, junction and member's exact net
    // ID.
    for (int i = 0; i < source.components.size(); i++)
      if (!source.components.get(i).pinNets.equals(result.project.components.get(i).pinNets))
        throw unsupported("scalar projection changes component pin assignments");
    for (int i = 0; i < source.junctions.size(); i++)
      if (!source.junctions.get(i).net.equals(result.project.junctions.get(i).net))
        throw unsupported("scalar projection changes a junction assignment");
    for (SchematicBus b : source.buses)
      for (BusMember m : b.members)
        if (!m.net.equals(result.seeds.get(m.id).net))
          throw unsupported("scalar projection changes member " + m.name);
    return result;
  }

  private Junction junction(String sheet, Point at, String identity) {
    Junction j = new Junction();
    j.id = id(identity);
    j.sheetId = sheet;
    j.x = at.x;
    j.y = at.y;
    project.junctions.add(j);
    return j;
  }

  private void port(String sheet, BusMember m, Junction j, String identity) {
    NetPort port = new NetPort();
    port.id = id(identity);
    port.sheetId = sheet;
    port.junctionId = j.id;
    port.name = m.name;
    port.scope = m.scope;
    project.ports.add(port);
  }

  private String id(String identity) {
    String base = "KB_" + KiCadExporter.uuid(identity).replace("-", "");
    String next = base;
    for (int i = 1; !ids.add(next); i++) next = base + "_" + i;
    return next;
  }

  private String privateName(String prefix, String identity) {
    String base = "__" + prefix + KiCadExporter.uuid(identity).replace("-", "");
    String next = base;
    for (int i = 1; !names.add(next); i++) next = base + "_" + i;
    return next;
  }

  private Point entryEnd(
      Project source, SchematicTopology.Index topology, SchematicBus bus, BusTap tap, String net) {
    Point anchor = new Point(tap.x, tap.y);
    for (double length : new double[] {1.27, .635, .3175})
      for (int dx : new int[] {1, -1})
        for (int dy : new int[] {1, -1}) {
          Point end = new Point(anchor.x + dx * length, anchor.y + dy * length);
          boolean safe = true;
          for (SchematicBus b : source.buses)
            if (b.sheetId.equals(bus.sheetId))
              for (int i = 1; i < b.points.size(); i++) {
                charge();
                if (Geometry.pointSegmentDistance(end, b.points.get(i - 1), b.points.get(i))
                    <= .00015) safe = false;
              }
          for (Component c : source.components)
            if (c.sheetId.equals(bus.sheetId))
              for (Pin pin : source.part(c.libraryId).pins) {
                charge();
                if (Geometry.pinPosition(c, pin).distance(end) <= .00015) safe = false;
              }
          for (Junction j : project.junctions)
            if (j.sheetId.equals(bus.sheetId)) {
              charge();
              if (new Point(j.x, j.y).distance(end) <= .00015) safe = false;
            }
          for (Wire w : source.wires)
            if (w.sheetId.equals(bus.sheetId)) {
              List<Point> points = topology.points(w);
              for (int i = 1; i < points.size(); i++) {
                charge();
                if (Geometry.pointSegmentDistance(end, points.get(i - 1), points.get(i)) <= .00015)
                  safe = false;
              }
            }
          if (safe) return end;
        }
    throw unsupported("no isolated graphical entry position for tap " + tap.id);
  }

  private static void checkBusContacts(Project p, SchematicTopology.Index topology) {
    long work = 0;
    for (SchematicBus a : p.buses)
      for (int i = 1; i < a.points.size(); i++) {
        Point from = a.points.get(i - 1), to = a.points.get(i);
        for (Component c : p.components)
          if (c.sheetId.equals(a.sheetId))
            for (Pin pin : p.part(c.libraryId).pins) {
              if (++work > 2_000_000)
                throw unsupported("bus contact proof exceeds its operation budget");
              if (Geometry.pointSegmentDistance(Geometry.pinPosition(c, pin), from, to) <= .00015)
                throw unsupported(
                    "bus drawing overlaps a scalar pin; move the drawing while retaining its"
                        + " explicit tap");
            }
        for (Junction j : p.junctions)
          if (j.sheetId.equals(a.sheetId)) {
            if (++work > 2_000_000)
              throw unsupported("bus contact proof exceeds its operation budget");
            if (Geometry.pointSegmentDistance(new Point(j.x, j.y), from, to) <= .00015)
              throw unsupported("bus drawing overlaps a scalar junction");
          }
        for (Wire w : p.wires)
          if (w.sheetId.equals(a.sheetId))
            for (Point at : topology.points(w)) {
              if (++work > 2_000_000)
                throw unsupported("bus contact proof exceeds its operation budget");
              if (Geometry.pointSegmentDistance(at, from, to) <= .00015)
                throw unsupported("bus drawing touches a scalar wire vertex");
            }
        for (SchematicBus b : p.buses)
          if (a != b && a.sheetId.equals(b.sheetId))
            for (int k = 1; k < b.points.size(); k++) {
              if (++work > 2_000_000)
                throw unsupported("bus contact proof exceeds its operation budget");
              if (Geometry.pointSegmentDistance(from, b.points.get(k - 1), b.points.get(k))
                      <= .00015
                  || Geometry.pointSegmentDistance(to, b.points.get(k - 1), b.points.get(k))
                      <= .00015)
                throw unsupported(
                    "bus drawings touch at an endpoint; native KiCad would merge their labels");
            }
      }
  }

  String append(String sheet, String document) {
    StringBuilder more = extra.get(sheet);
    if (more == null) return document;
    int end = document.lastIndexOf(')');
    return document.substring(0, end) + more + ")\n";
  }

  private static void include(double[] box, Point p) {
    box[0] = Math.max(box[0], p.x);
    box[1] = Math.max(box[1], p.y);
  }

  private static void scalar(String name) {
    if (name.matches(".*[\\[\\]{}\\s].*"))
      throw unsupported("member name uses native bus syntax or whitespace: " + name);
  }

  private static void bus(StringBuilder text, Point a, Point b, String id) {
    if (a.distance(b) < .00005) throw unsupported("zero-length native bus segment");
    text.append("  (bus (pts (xy ")
        .append(s(a.x))
        .append(' ')
        .append(s(a.y))
        .append(") (xy ")
        .append(s(b.x))
        .append(' ')
        .append(s(b.y))
        .append(")) (stroke (width 0) (type default)) (uuid ")
        .append(KiCadExporter.uuid(id))
        .append("))\n");
  }

  private static void label(StringBuilder text, String name, Point at, String id) {
    text.append("  (label ")
        .append(q(name))
        .append(" (at ")
        .append(s(at.x))
        .append(' ')
        .append(s(at.y))
        .append(" 0) (effects (font (size 1 1)) (justify left)) (uuid ")
        .append(KiCadExporter.uuid(id))
        .append("))\n");
  }

  private static String q(String x) {
    return KiCadExporter.q(x);
  }

  private static String s(double x) {
    return KiCadExporter.s(x);
  }

  private static IllegalArgumentException unsupported(String text) {
    return new IllegalArgumentException("Unsupported KiCad bus export: " + text);
  }
}
