package com.ccs.pcbcreator.core;

import java.util.*;

/** An ordered scalar bundle and its sheet-local drawing; crossing bus strokes never join nets. */
public final class SchematicBus {
  public String id = Ids.newId(), sheetId = "", name = "BUS";
  public final List<BusMember> members = new ArrayList<>();
  public final List<Point> points = new ArrayList<>();

  public SchematicBus copy() {
    SchematicBus b = new SchematicBus();
    b.id = id;
    b.sheetId = sheetId;
    b.name = name;
    for (BusMember m : members) b.members.add(m.copy());
    for (Point p : points) b.points.add(new Point(p.x, p.y));
    return b;
  }
}
