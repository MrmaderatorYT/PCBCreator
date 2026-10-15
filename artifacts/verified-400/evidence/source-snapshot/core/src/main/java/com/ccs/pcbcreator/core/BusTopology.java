package com.ccs.pcbcreator.core;

import java.util.*;
import java.util.regex.*;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.index.strtree.STRtree;

/**
 * Bounded explicit bus model, separate from scalar drawing intersections and implicit positions.
 */
public final class BusTopology {
  public static final int MAX_WIDTH = 256, MAX_RANGE_INDEX = 65535;
  private static final Pattern RANGE =
      Pattern.compile(
          "([A-Za-z_][A-Za-z0-9_]*?)\\[(0|[1-9][0-9]{0,4})\\.\\.(0|[1-9][0-9]{0,4})\\]");

  private BusTopology() {}

  /** Per-operation lookups; never retain this index across an editor revision. */
  public static final class Index {
    public final Map<String, SchematicBus> buses;
    public final Map<String, BusMember> members;
    public final Map<String, SchematicBus> owners;

    public Index(Project p) {
      Map<String, SchematicBus> bs = new LinkedHashMap<>(), os = new HashMap<>();
      Map<String, BusMember> ms = new LinkedHashMap<>();
      for (SchematicBus b : p.buses) {
        if (b == null) bad("Null bus");
        bs.put(b.id, b);
        for (BusMember m : b.members) {
          if (m == null) bad("Null bus member");
          ms.put(m.id, m);
          os.put(m.id, b);
        }
      }
      buses = Collections.unmodifiableMap(bs);
      members = Collections.unmodifiableMap(ms);
      owners = Collections.unmodifiableMap(os);
    }

    public BusMember member(String bus, String member) {
      SchematicBus b = buses.get(bus);
      BusMember m = members.get(member);
      if (b == null || m == null || owners.get(member) != b)
        bad("Bus refers to a stale or foreign member: " + member);
      return m;
    }
  }

  /** Canonical bounded vector factory, preserving ascending or descending order and fresh IDs. */
  public static SchematicBus range(String expression, String sheetId, String scope) {
    if (expression == null) bad("Missing bus range");
    ProjectValidator.netName(expression, false);
    Matcher match = RANGE.matcher(expression);
    if (!match.matches())
      bad("Bus range must be PREFIX[first..last] with canonical non-negative indices");
    int first = Integer.parseInt(match.group(2)), last = Integer.parseInt(match.group(3));
    if (first > MAX_RANGE_INDEX || last > MAX_RANGE_INDEX || Math.abs(first - last) + 1 > MAX_WIDTH)
      bad("Bus range exceeds the index or 256-member width budget");
    requireScope(scope);
    SchematicBus b = new SchematicBus();
    b.name = expression;
    b.sheetId = sheetId;
    int step = first <= last ? 1 : -1;
    for (int i = first; ; i += step) {
      BusMember m = new BusMember();
      m.name = match.group(1) + i;
      m.scope = scope;
      ProjectValidator.netName(m.name, false);
      b.members.add(m);
      if (i == last) break;
    }
    return b;
  }

  /**
   * Explicit alias factory; scalar names are expanded values, never recursive alias expressions.
   */
  public static SchematicBus alias(String name, String sheetId, String scope, List<String> names) {
    if (names == null || names.isEmpty() || names.size() > MAX_WIDTH)
      bad("Bus width must be 1..256");
    requireScope(scope);
    ProjectValidator.netName(name, false);
    SchematicBus b = new SchematicBus();
    b.name = name;
    b.sheetId = sheetId;
    Set<String> seen = new HashSet<>();
    for (String n : names) {
      ProjectValidator.netName(n, false);
      if (!seen.add(n)) bad("Repeated bus member name: " + n);
      BusMember m = new BusMember();
      m.name = n;
      m.scope = scope;
      b.members.add(m);
    }
    return b;
  }

  public static String key(BusMember m) {
    return "@B:" + m.id;
  }

  public static SchematicTopology.Endpoint terminal(BusTap t) {
    return t.junctionId.isEmpty()
        ? SchematicTopology.Endpoint.pin(t.componentId, t.pin)
        : SchematicTopology.Endpoint.junction(t.junctionId);
  }

  static int objectCount(Project p) {
    long count = (long) p.buses.size() + p.busTaps.size() + p.busBindings.size();
    for (SchematicBus b : p.buses) {
      if (b == null) bad("Null bus");
      count += b.members.size();
    }
    for (BusBinding b : p.busBindings) {
      if (b == null) bad("Null bus binding");
      count += b.pairs.size();
    }
    if (count > ProjectValidator.MAX_OBJECTS)
      bad("Too many bus objects (maximum 10000 including members and pairs)");
    return (int) count;
  }

  /**
   * Called after schematic validation; returns bus drawing vertices for the aggregate point budget.
   */
  static int validate(Project p, Set<String> ids) {
    Index index = new Index(p);
    SchematicTopology.Index topology = new SchematicTopology.Index(p);
    Map<String, SchematicSheet> sheets = new HashMap<>();
    for (SchematicSheet s : p.sheets) sheets.put(s.id, s);
    int points = 0;
    for (SchematicBus b : p.buses) {
      unique(b.id, ids);
      sheet(b.sheetId, sheets);
      ProjectValidator.netName(b.name, false);
      if (b.members.isEmpty() || b.members.size() > MAX_WIDTH) bad("Bus width must be 1..256");
      if (b.points.size() < 2) bad("Bus drawing needs at least two points");
      if (b.points.size() > ProjectValidator.MAX_POINTS) bad("Too many bus points");
      points += b.points.size();
      if (points > ProjectValidator.MAX_POINTS) bad("Too many bus polyline points");
      Set<String> names = new HashSet<>();
      for (Point point : b.points) {
        if (point == null) bad("Null bus point");
        coordinate(point.x);
        coordinate(point.y);
      }
      for (BusMember m : b.members) {
        unique(m.id, ids);
        ProjectValidator.netName(m.name, false);
        ProjectValidator.netName(m.net, true);
        requireScope(m.scope);
        if (!names.add(m.name)) bad("Repeated bus member name in " + b.name + ": " + m.name);
      }
    }
    Set<String> tappedBuses = new HashSet<>();
    for (BusTap tap : p.busTaps) {
      if (tap == null) bad("Null bus tap");
      tappedBuses.add(tap.busId);
    }
    Map<String, STRtree> drawings = new HashMap<>();
    for (SchematicBus bus : p.buses) {
      if (!tappedBuses.contains(bus.id)) continue;
      STRtree tree = new STRtree();
      for (int i = 1; i < bus.points.size(); i++) {
        Point a = bus.points.get(i - 1), b = bus.points.get(i);
        tree.insert(new Envelope(a.x, b.x, a.y, b.y), new Point[] {a, b});
      }
      tree.build();
      drawings.put(bus.id, tree);
    }
    long work = 0;
    Set<String> taps = new HashSet<>();
    for (BusTap t : p.busTaps) {
      if (t == null) bad("Null bus tap");
      unique(t.id, ids);
      index.member(t.busId, t.memberId);
      SchematicBus b = index.buses.get(t.busId);
      coordinate(t.x);
      coordinate(t.y);
      if (t.componentId == null || t.pin == null || t.junctionId == null)
        bad("Null bus tap terminal");
      if (t.junctionId.isEmpty()) {
        if (t.componentId.isEmpty() || t.pin.isEmpty())
          bad("Bus tap needs a numbered component pin");
      } else if (!t.componentId.isEmpty() || !t.pin.isEmpty())
        bad("Bus tap cannot contain both a pin and a junction");
      topology.position(terminal(t));
      if (!b.sheetId.equals(topology.sheet(terminal(t))))
        bad("Bus tap terminal must be on its bundle's sheet");
      boolean on = false;
      Point anchor = new Point(t.x, t.y);
      for (Object segment :
          drawings.get(b.id).query(new Envelope(t.x - 1e-7, t.x + 1e-7, t.y - 1e-7, t.y + 1e-7))) {
        if (++work > 2_000_000) bad("Bus tap anchor validation exceeds its operation budget");
        Point[] pair = (Point[]) segment;
        if (Geometry.pointSegmentDistance(anchor, pair[0], pair[1]) <= 1e-7) {
          on = true;
          break;
        }
      }
      if (!on) bad("Bus tap drawing anchor is outside its bus");
      if (!taps.add(t.memberId + "|" + terminal(t).key()))
        bad("Repeated bus member tap to the same terminal");
    }
    Set<String> links = new HashSet<>(), interfaceNames = new HashSet<>();
    for (BusBinding b : p.busBindings) {
      unique(b.id, ids);
      if (b.name == null || b.name.length() > 64) bad("Bus binding name must be 1..64 characters");
      ProjectValidator.netName(b.name, false);
      if (!Arrays.asList("input", "output", "bidirectional", "passive").contains(b.direction))
        bad("Invalid bus binding direction");
      SchematicBus parent = index.buses.get(b.parentBusId), child = index.buses.get(b.childBusId);
      if (parent == null || child == null) bad("Bus binding refers to a missing bundle");
      SchematicSheet childSheet = sheets.get(child.sheetId);
      if (childSheet == null || !childSheet.parentId.equals(parent.sheetId))
        bad("Bus binding needs direct parent and child sheets");
      if (parent.members.size() != child.members.size() || b.pairs.size() != parent.members.size())
        bad("Bus binding width mismatch; every member requires an explicit pair");
      if (!links.add(parent.id + "|" + child.id)) bad("Repeated binding between the same bundles");
      if (!interfaceNames.add(child.sheetId.length() + ":" + child.sheetId + ":" + b.name))
        bad("Repeated bus binding name on the same child page");
      Set<String> from = new HashSet<>(), to = new HashSet<>();
      for (BusBinding.MemberPair pair : b.pairs) {
        if (pair == null) bad("Null bus member pair");
        index.member(parent.id, pair.parentMemberId);
        index.member(child.id, pair.childMemberId);
        if (!from.add(pair.parentMemberId) || !to.add(pair.childMemberId))
          bad("Bus binding must be a complete member bijection");
      }
    }
    return points;
  }

  private static void requireScope(String scope) {
    if (!NetPort.LOCAL.equals(scope) && !NetPort.GLOBAL.equals(scope))
      bad("Bus member scope must be LOCAL or GLOBAL");
  }

  private static void unique(String id, Set<String> ids) {
    if (id == null || !id.matches("[A-Za-z0-9_.:-]{1,128}")) bad("Invalid bus object ID");
    if (!ids.add(id)) bad("Duplicate object ID: " + id);
  }

  private static void sheet(String id, Map<String, SchematicSheet> sheets) {
    if (id == null || !id.isEmpty() && !sheets.containsKey(id)) bad("Unknown bus sheet: " + id);
  }

  private static void coordinate(double n) {
    if (!Double.isFinite(n) || Math.abs(n) > 1_000_000) bad("Invalid bus coordinate");
  }

  private static void bad(String text) {
    throw new IllegalArgumentException(text);
  }

  /** Buses contribute terminal attachment degree, with unused members reported separately. */
  public static List<Issue> diagnostics(Project p) {
    List<Issue> out = new ArrayList<>();
    Set<String> used = new HashSet<>();
    for (BusTap t : p.busTaps) used.add(t.memberId);
    for (BusBinding b : p.busBindings)
      for (BusBinding.MemberPair pair : b.pairs) {
        used.add(pair.parentMemberId);
        used.add(pair.childMemberId);
      }
    for (SchematicBus b : p.buses)
      for (BusMember m : b.members)
        if (!used.contains(m.id)) {
          Point at = b.points.get(0);
          out.add(
              new Issue(
                  "WARNING",
                  "UNUSED_BUS_MEMBER",
                  "Bus member " + m.name + " has no tap or hierarchical binding.",
                  m.id,
                  at.x,
                  at.y));
        }
    return Collections.unmodifiableList(out);
  }

  /** Preflight repeated member names before a scoped alias rename can mutate caller content. */
  static void validateRename(Project p, String sheet, String old, String name, boolean global) {
    for (SchematicBus b : p.buses) {
      Set<String> names = new HashSet<>();
      for (BusMember m : b.members) {
        String next =
            ((global && NetPort.GLOBAL.equals(m.scope)
                        || !global && NetPort.LOCAL.equals(m.scope) && b.sheetId.equals(sheet))
                    && m.name.equals(old))
                ? name
                : m.name;
        if (!names.add(next)) bad("Rename would repeat a member name in bus " + b.name);
      }
    }
  }

  /** Rename through the selected member's actual scope; use inside one EditorSession edit. */
  public static void renameMember(Project p, String memberId, String name) {
    Index i = new Index(p);
    BusMember m = i.members.get(memberId);
    if (m == null) bad("Missing bus member");
    if (NetPort.GLOBAL.equals(m.scope)) Connectivity.renameNet(p, m.name, name);
    else Connectivity.renameLocalNet(p, i.owners.get(memberId).sheetId, m.name, name);
  }
}
