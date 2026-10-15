package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

/** Ensures named virtual bus terminals participate in physical policy merge preflight. */
public final class BusNetClassIntegrationTest {
  @Test
  public void untappedGlobalDefaultTargetRejectsAssignedSourceBeforeAnyPublication() {
    Project p = Project.blank("Untapped policies");
    SchematicBus source = bus("source-bus", "SOURCE", 10), target = bus("target-bus", "TARGET", 20);
    p.buses.add(source);
    p.buses.add(target);
    Connectivity.rebuild(p);
    NetClass cls = new NetClass();
    cls.id = "source-class";
    cls.name = "Source policy";
    cls.rules.clearance = .8;
    p.netClasses.add(cls);
    p.netClassAssignments.put("SOURCE", cls.id);
    Track track = new Track();
    track.id = "source-track";
    track.net = "SOURCE";
    track.points.add(new Point(10, 30));
    track.points.add(new Point(20, 30));
    p.tracks.add(track);
    Via via = new Via();
    via.id = "source-via";
    via.net = "SOURCE";
    via.x = 20;
    via.y = 30;
    p.vias.add(via);
    Zone zone = new Zone();
    zone.id = "source-zone";
    zone.net = "SOURCE";
    zone.points.add(new Point(5, 35));
    zone.points.add(new Point(25, 35));
    zone.points.add(new Point(25, 45));
    zone.points.add(new Point(5, 45));
    p.zones.add(zone);
    ProjectValidator.validate(p);
    String before = ProjectCodec.encode(p);
    try {
      BusTopology.renameMember(p, source.members.get(0).id, "TARGET");
      fail("Assigned SOURCE cannot silently replace untapped Default TARGET policy");
    } catch (IllegalArgumentException expected) {
      assertTrue(expected.getMessage().contains("different net classes"));
    }
    assertEquals(before, ProjectCodec.encode(p));
    assertEquals("SOURCE", source.members.get(0).name);
    assertEquals("TARGET", target.members.get(0).name);
    assertEquals("SOURCE", track.net);
    assertEquals("SOURCE", via.net);
    assertEquals("SOURCE", zone.net);
    assertEquals(Collections.singletonMap("SOURCE", cls.id), p.netClassAssignments);
    EditorSession session = new EditorSession(p);
    String sessionBefore = ProjectCodec.encode(session.project());
    try {
      session.edit(
          "Rejected member policy merge",
          candidate -> BusTopology.renameMember(candidate, source.members.get(0).id, "TARGET"));
      fail("Host transaction must reject");
    } catch (IllegalArgumentException expected) {
      assertTrue(expected.getMessage().contains("different net classes"));
    }
    assertEquals(sessionBefore, ProjectCodec.encode(session.project()));
    assertEquals(0, session.historySize());
    assertFalse(session.canUndo());
  }

  @Test
  public void globalJunctionBusRenameMigratesClassExactlyOnceAndRestoresGraphOnUndo() {
    Project p = Project.blank("Global junction policy rename");
    SchematicBus source = bus("source-bus", "SOURCE", 10);
    p.buses.add(source);
    Junction junction = new Junction();
    junction.id = "source-junction";
    junction.x = 10;
    junction.y = 30;
    p.junctions.add(junction);
    BusTap tap = new BusTap();
    tap.id = "source-tap";
    tap.busId = source.id;
    tap.memberId = source.members.get(0).id;
    tap.junctionId = junction.id;
    tap.x = 10;
    tap.y = 10;
    p.busTaps.add(tap);
    Connectivity.rebuild(p);
    NetClass cls = new NetClass();
    cls.id = "source-class";
    cls.name = "Source policy";
    p.netClasses.add(cls);
    p.netClassAssignments.put("SOURCE", cls.id);
    Track track = new Track();
    track.id = "source-track";
    track.net = "SOURCE";
    track.points.add(new Point(10, 30));
    track.points.add(new Point(20, 30));
    p.tracks.add(track);
    Via via = new Via();
    via.id = "source-via";
    via.net = "SOURCE";
    via.x = 20;
    via.y = 30;
    p.vias.add(via);
    Zone zone = new Zone();
    zone.id = "source-zone";
    zone.net = "SOURCE";
    zone.points.add(new Point(5, 35));
    zone.points.add(new Point(25, 35));
    zone.points.add(new Point(25, 45));
    zone.points.add(new Point(5, 45));
    p.zones.add(zone);
    ProjectValidator.validate(p);
    String before = ProjectCodec.encode(p);
    Project direct = p.copy();
    BusTopology.renameMember(direct, source.members.get(0).id, "SYNC");
    assertGlobalState(direct, "SYNC");
    EditorSession session = new EditorSession(p);
    session.edit(
        "Global junction alias rename",
        candidate -> BusTopology.renameMember(candidate, source.members.get(0).id, "SYNC"));
    assertGlobalState(session.project(), "SYNC");
    assertEquals(1, session.historySize());
    assertTrue(session.undo());
    assertEquals(before, ProjectCodec.encode(session.project()));
  }

  private static void assertGlobalState(Project p, String net) {
    ProjectValidator.validate(p);
    assertEquals(net, p.buses.get(0).members.get(0).name);
    assertEquals(net, p.buses.get(0).members.get(0).net);
    assertEquals(net, p.junctions.get(0).net);
    assertEquals(net, p.tracks.get(0).net);
    assertEquals(net, p.vias.get(0).net);
    assertEquals(net, p.zones.get(0).net);
    assertEquals(Collections.singletonMap(net, "source-class"), p.netClassAssignments);
  }

  private static SchematicBus bus(String id, String name, double y) {
    SchematicBus b = BusTopology.alias(id, "", NetPort.GLOBAL, Collections.singletonList(name));
    b.id = id;
    b.members.get(0).id = id + "-member";
    b.points.add(new Point(10, y));
    b.points.add(new Point(20, y));
    return b;
  }
}
