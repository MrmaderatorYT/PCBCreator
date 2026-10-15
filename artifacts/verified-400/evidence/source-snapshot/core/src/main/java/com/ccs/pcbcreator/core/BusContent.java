package com.ccs.pcbcreator.core;

import java.util.*;

/** Exact bus state comparison and conservative bounded-history accounting. */
final class BusContent {
  private BusContent() {}

  static boolean same(Project a, Project b) {
    if (a.buses.size() != b.buses.size()
        || a.busTaps.size() != b.busTaps.size()
        || a.busBindings.size() != b.busBindings.size()) return false;
    for (int i = 0; i < a.buses.size(); i++) {
      SchematicBus x = a.buses.get(i), y = b.buses.get(i);
      if (!eq(x.id, y.id)
          || !eq(x.sheetId, y.sheetId)
          || !eq(x.name, y.name)
          || x.members.size() != y.members.size()
          || x.points.size() != y.points.size()) return false;
      for (int j = 0; j < x.members.size(); j++) {
        BusMember m = x.members.get(j), n = y.members.get(j);
        if (!eq(m.id, n.id) || !eq(m.name, n.name) || !eq(m.scope, n.scope) || !eq(m.net, n.net))
          return false;
      }
      for (int j = 0; j < x.points.size(); j++)
        if (!d(x.points.get(j).x, y.points.get(j).x) || !d(x.points.get(j).y, y.points.get(j).y))
          return false;
    }
    for (int i = 0; i < a.busTaps.size(); i++) {
      BusTap x = a.busTaps.get(i), y = b.busTaps.get(i);
      if (!eq(x.id, y.id)
          || !eq(x.busId, y.busId)
          || !eq(x.memberId, y.memberId)
          || !eq(x.componentId, y.componentId)
          || !eq(x.pin, y.pin)
          || !eq(x.junctionId, y.junctionId)
          || !d(x.x, y.x)
          || !d(x.y, y.y)) return false;
    }
    for (int i = 0; i < a.busBindings.size(); i++) {
      BusBinding x = a.busBindings.get(i), y = b.busBindings.get(i);
      if (!eq(x.id, y.id)
          || !eq(x.name, y.name)
          || !eq(x.parentBusId, y.parentBusId)
          || !eq(x.childBusId, y.childBusId)
          || !eq(x.direction, y.direction)
          || x.pairs.size() != y.pairs.size()) return false;
      for (int j = 0; j < x.pairs.size(); j++) {
        BusBinding.MemberPair m = x.pairs.get(j), n = y.pairs.get(j);
        if (!eq(m.parentMemberId, n.parentMemberId) || !eq(m.childMemberId, n.childMemberId))
          return false;
      }
    }
    return true;
  }

  static long heap(Project p) {
    long bytes = 240 + 16L * (p.buses.size() + p.busTaps.size() + p.busBindings.size());
    for (SchematicBus b : p.buses) {
      bytes +=
          160
              + s(b.id)
              + s(b.sheetId)
              + s(b.name)
              + 160
              + 16L * b.members.size()
              + 48L * b.points.size();
      for (BusMember m : b.members) bytes += 112 + s(m.id) + s(m.name) + s(m.scope) + s(m.net);
    }
    for (BusTap t : p.busTaps)
      bytes +=
          144
              + s(t.id)
              + s(t.busId)
              + s(t.memberId)
              + s(t.componentId)
              + s(t.pin)
              + s(t.junctionId);
    for (BusBinding b : p.busBindings) {
      bytes +=
          144
              + s(b.id)
              + s(b.name)
              + s(b.parentBusId)
              + s(b.childBusId)
              + s(b.direction)
              + 80
              + 16L * b.pairs.size();
      for (BusBinding.MemberPair pair : b.pairs)
        bytes += 80 + s(pair.parentMemberId) + s(pair.childMemberId);
    }
    return bytes;
  }

  static long serialized(Project p) {
    long bytes = 128;
    for (SchematicBus b : p.buses) {
      bytes += 512 + e(b.id) + e(b.sheetId) + e(b.name) + 60L * b.points.size();
      for (BusMember m : b.members) bytes += 512 + e(m.id) + e(m.name) + e(m.scope) + e(m.net);
    }
    for (BusTap t : p.busTaps)
      bytes +=
          512
              + e(t.id)
              + e(t.busId)
              + e(t.memberId)
              + e(t.componentId)
              + e(t.pin)
              + e(t.junctionId);
    for (BusBinding b : p.busBindings) {
      bytes += 512 + e(b.id) + e(b.name) + e(b.parentBusId) + e(b.childBusId) + e(b.direction);
      for (BusBinding.MemberPair pair : b.pairs)
        bytes += 512 + e(pair.parentMemberId) + e(pair.childMemberId);
    }
    return bytes;
  }

  private static boolean eq(Object a, Object b) {
    return Objects.equals(a, b);
  }

  private static boolean d(double a, double b) {
    return Double.doubleToLongBits(a) == Double.doubleToLongBits(b);
  }

  private static long s(String text) {
    return ProjectContent.stringBytes(text);
  }

  private static long e(String text) {
    return text == null ? 0 : 6L * text.length();
  }
}
