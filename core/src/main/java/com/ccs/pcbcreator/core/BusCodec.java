package com.ccs.pcbcreator.core;

import java.util.*;

/** Strict optional v1 extensions; older documents have no bus arrays and remain valid. */
final class BusCodec {
  private BusCodec() {}

  static void write(Map<String, Object> root, Project p) {
    List<Object> buses = new ArrayList<>(), taps = new ArrayList<>(), bindings = new ArrayList<>();
    for (SchematicBus b : p.buses) {
      List<Object> members = new ArrayList<>(), points = new ArrayList<>();
      for (BusMember m : b.members)
        members.add(ProjectCodec.map("id", m.id, "name", m.name, "scope", m.scope, "net", m.net));
      for (Point point : b.points) points.add(Arrays.asList(point.x, point.y));
      buses.add(
          ProjectCodec.map(
              "id", b.id, "sheetId", b.sheetId, "name", b.name, "members", members, "points",
              points));
    }
    for (BusTap t : p.busTaps)
      taps.add(
          ProjectCodec.map(
              "id",
              t.id,
              "busId",
              t.busId,
              "memberId",
              t.memberId,
              "componentId",
              t.componentId,
              "pin",
              t.pin,
              "junctionId",
              t.junctionId,
              "x",
              t.x,
              "y",
              t.y));
    for (BusBinding b : p.busBindings) {
      List<Object> pairs = new ArrayList<>();
      for (BusBinding.MemberPair pair : b.pairs)
        pairs.add(
            ProjectCodec.map(
                "parentMemberId", pair.parentMemberId, "childMemberId", pair.childMemberId));
      bindings.add(
          ProjectCodec.map(
              "id",
              b.id,
              "name",
              b.name,
              "parentBusId",
              b.parentBusId,
              "childBusId",
              b.childBusId,
              "direction",
              b.direction,
              "pairs",
              pairs));
    }
    if (!buses.isEmpty()) root.put("buses", buses);
    if (!taps.isEmpty()) root.put("busTaps", taps);
    if (!bindings.isEmpty()) root.put("busBindings", bindings);
  }

  static void read(Map<String, Object> root, Project p) {
    for (Object value : optional(root, "buses", ProjectValidator.MAX_OBJECTS)) {
      Map<String, Object> m = obj(value, "bus", "id", "sheetId", "name", "members", "points");
      SchematicBus b = new SchematicBus();
      b.id = str(m, "id");
      b.sheetId = str(m, "sheetId");
      b.name = str(m, "name");
      for (Object item : ProjectCodec.list(m, "members", BusTopology.MAX_WIDTH)) {
        Map<String, Object> member = obj(item, "bus member", "id", "name", "scope", "net");
        BusMember next = new BusMember();
        next.id = str(member, "id");
        next.name = str(member, "name");
        next.scope = str(member, "scope");
        next.net = str(member, "net");
        b.members.add(next);
      }
      for (Object item : ProjectCodec.list(m, "points", ProjectValidator.MAX_POINTS)) {
        if (!(item instanceof List) || ((List<?>) item).size() != 2) bad("Bus point needs x and y");
        List<?> pair = (List<?>) item;
        if (!(pair.get(0) instanceof Number) || !(pair.get(1) instanceof Number))
          bad("Bus point must be numeric");
        b.points.add(
            new Point(((Number) pair.get(0)).doubleValue(), ((Number) pair.get(1)).doubleValue()));
      }
      p.buses.add(b);
    }
    for (Object value : optional(root, "busTaps", ProjectValidator.MAX_OBJECTS)) {
      Map<String, Object> m =
          obj(
              value,
              "bus tap",
              "id",
              "busId",
              "memberId",
              "componentId",
              "pin",
              "junctionId",
              "x",
              "y");
      BusTap t = new BusTap();
      t.id = str(m, "id");
      t.busId = str(m, "busId");
      t.memberId = str(m, "memberId");
      t.componentId = str(m, "componentId");
      t.pin = str(m, "pin");
      t.junctionId = str(m, "junctionId");
      t.x = ProjectCodec.num(m, "x");
      t.y = ProjectCodec.num(m, "y");
      p.busTaps.add(t);
    }
    for (Object value : optional(root, "busBindings", ProjectValidator.MAX_OBJECTS)) {
      Map<String, Object> m =
          obj(
              value,
              "bus binding",
              "id",
              "name",
              "parentBusId",
              "childBusId",
              "direction",
              "pairs");
      BusBinding b = new BusBinding();
      b.id = str(m, "id");
      b.name = str(m, "name");
      b.parentBusId = str(m, "parentBusId");
      b.childBusId = str(m, "childBusId");
      b.direction = str(m, "direction");
      for (Object item : ProjectCodec.list(m, "pairs", BusTopology.MAX_WIDTH)) {
        Map<String, Object> pair = obj(item, "bus member pair", "parentMemberId", "childMemberId");
        b.pairs.add(
            new BusBinding.MemberPair(str(pair, "parentMemberId"), str(pair, "childMemberId")));
      }
      p.busBindings.add(b);
    }
  }

  private static List<?> optional(Map<String, Object> m, String key, int max) {
    return m.containsKey(key) ? ProjectCodec.list(m, key, max) : Collections.emptyList();
  }

  private static Map<String, Object> obj(Object value, String type, String... keys) {
    Map<String, Object> m = ProjectCodec.object(value, type);
    Set<String> allowed = new HashSet<>(Arrays.asList(keys));
    for (String key : m.keySet())
      if (!allowed.contains(key)) bad("Unknown " + type + " field: " + key);
    return m;
  }

  private static String str(Map<String, Object> m, String key) {
    return ProjectCodec.str(m, key);
  }

  private static void bad(String text) {
    throw new IllegalArgumentException(text);
  }
}
