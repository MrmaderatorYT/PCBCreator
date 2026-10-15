package com.ccs.pcbcreator.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

/** Wire inspector renaming preserves label scope, hierarchical ownership and physical copper. */
public final class WireNetRenameTest {
    @Test
    public void automaticNetUsesExistingGlobalRenameAndKeepsARequestedReservedPrefix() {
        Project p = Project.blank("Auto net");
        Component a = component(p, ""), b = component(p, "");
        Wire wire = wire(p, a, b, "");
        Connectivity.rebuild(p);
        String automatic = wire.net;
        assertTrue(automatic.startsWith("N$"));
        copper(p, automatic);
        Project legacy = p.copy();
        Connectivity.renameNet(legacy, automatic, "OUTPUT");
        assertEquals(
                "The established API already renames an automatic net",
                "OUTPUT",
                legacy.wires.get(0).net);
        Connectivity.renameWireNet(p, wire.id, "OUTPUT");
        assertEquals("OUTPUT", wire.net);
        copperNames(p, "OUTPUT");
        Connectivity.renameWireNet(p, wire.id, "N$USER_SIGNAL");
        assertEquals(
                "A typed N$ prefix needs an explicit owner rather than a derived wire name",
                "N$USER_SIGNAL",
                wire.net);
        assertEquals(1, p.ports.size());
        assertEquals(NetPort.GLOBAL, p.ports.get(0).scope);
        Connectivity.rebuild(p);
        assertEquals("N$USER_SIGNAL", wire.net);
        copperNames(p, "N$USER_SIGNAL");
    }

    @Test
    public void globalRenameUpdatesAllDisconnectedNamedBranchesAndRetainsGeometryIdentity() {
        Project p = Project.blank("Global branches");
        Component a = component(p, ""),
                b = component(p, ""),
                c = component(p, ""),
                d = component(p, "");
        Wire first = wire(p, a, b, ""), second = wire(p, c, d, "");
        first.net = second.net = "GND";
        NetPort owner = port(p, a, "2", NetPort.GLOBAL, "GND"),
                other = port(p, d, "2", NetPort.GLOBAL, "OTHER");
        Connectivity.rebuild(p);
        copper(p, "GND");
        Track track = p.tracks.get(0);
        Via via = p.vias.get(0);
        Zone zone = p.zones.get(0);
        Point corner = track.points.get(0);
        Connectivity.renameWireNet(p, first.id, "RETURN");
        assertEquals("RETURN", first.net);
        assertEquals("RETURN", second.net);
        assertEquals("RETURN", owner.name);
        assertEquals("OTHER", other.name);
        assertEquals("RETURN", c.pinNets.get("2"));
        copperNames(p, "RETURN");
        assertSame(track, p.tracks.get(0));
        assertSame(via, p.vias.get(0));
        assertSame(zone, p.zones.get(0));
        assertSame(corner, track.points.get(0));
        assertEquals(.35, track.width, 0);
        assertEquals(4, via.x, 0);
        assertEquals(4, zone.points.size());
    }

    @Test
    public void hierarchicalLocalRenameChangesOnlyTheCurrentPageLabels() {
        Project p = hierarchical(true);
        Wire selected = p.wires.get(1);
        NetPort root = p.ports.get(0), child = p.ports.get(1);
        String physical = selected.net;
        assertTrue(physical.startsWith("N$L"));
        copper(p, physical);
        Component spare = p.components.get(3);
        NetPort samePageAlias = port(p, spare, "2", NetPort.LOCAL, child.name);
        Connectivity.rebuild(p);
        Connectivity.renameWireNet(p, selected.id, "CHILD_RENAMED");
        assertEquals("ROOT_OWNER", root.name);
        assertEquals("CHILD_RENAMED", child.name);
        assertEquals("CHILD_RENAMED", samePageAlias.name);
        for (NetPort port : p.ports) assertEquals(NetPort.LOCAL, port.scope);
        assertEquals(
                "The unchanged parent owner still assigns the physical net identity",
                physical,
                selected.net);
        assertNotEquals("CHILD_RENAMED", selected.net);
        copperNames(p, physical);
        assertTrue(p.netConflicts.isEmpty());
    }

    @Test
    public void invalidNamesMissingWireAndInheritedOwnerFailuresLeaveTheProjectUnchanged() {
        Project p = hierarchical(false);
        Wire inherited = p.wires.get(1);
        copper(p, inherited.net);
        String before = ProjectCodec.encode(p);
        rejects(() -> Connectivity.renameWireNet(p, "missing", "NEW"), "Missing wire");
        assertEquals(before, ProjectCodec.encode(p));
        rejects(() -> Connectivity.renameWireNet(p, inherited.id, "BAD\nNAME"), "net");
        assertEquals(before, ProjectCodec.encode(p));
        rejects(() -> Connectivity.renameWireNet(p, inherited.id, ""), "net");
        assertEquals(before, ProjectCodec.encode(p));
        rejects(() -> Connectivity.renameWireNet(p, inherited.id, "NEW"), "owner label");
        assertEquals(before, ProjectCodec.encode(p));
        assertFalse(p.ports.stream().anyMatch(port -> NetPort.GLOBAL.equals(port.scope)));
    }

    private static Project hierarchical(boolean labelOnChild) {
        Project p = Project.blank("Hierarchy local owner");
        SchematicSheet child = new SchematicSheet();
        child.name = "Child";
        p.sheets.add(child);
        Component a = component(p, ""),
                b = component(p, ""),
                c = component(p, child.id),
                d = component(p, child.id);
        wire(p, a, b, "");
        wire(p, c, d, child.id);
        port(p, a, "2", NetPort.LOCAL, "ROOT_OWNER");
        if (labelOnChild) port(p, c, "2", NetPort.LOCAL, "CHILD_OWNER");
        HierarchicalPort link = new HierarchicalPort();
        link.name = "DATA";
        link.childSheetId = child.id;
        link.parentComponent = a.id;
        link.parentPin = "2";
        link.childComponent = c.id;
        link.childPin = "2";
        p.hierarchicalPorts.add(link);
        ProjectValidator.validate(p);
        Connectivity.rebuild(p);
        return p;
    }

    private static Component component(Project p, String sheet) {
        Component c = new Component();
        c.reference = p.nextReference("R");
        c.sheetId = sheet;
        c.x = c.sx = 20 + p.components.size() * 12;
        c.y = c.sy = 20;
        p.components.add(c);
        return c;
    }

    private static Wire wire(Project p, Component a, Component b, String sheet) {
        Wire wire = new Wire();
        wire.sheetId = sheet;
        wire.fromComponent = a.id;
        wire.fromPin = "2";
        wire.toComponent = b.id;
        wire.toPin = "1";
        p.wires.add(wire);
        return wire;
    }

    private static NetPort port(Project p, Component c, String pin, String scope, String name) {
        NetPort port = new NetPort();
        port.componentId = c.id;
        port.pin = pin;
        port.sheetId = c.sheetId;
        port.scope = scope;
        port.name = name;
        p.ports.add(port);
        return port;
    }

    private static void copper(Project p, String net) {
        Track track = new Track();
        track.net = net;
        track.width = .35;
        track.points.add(new Point(1, 1));
        track.points.add(new Point(3, 1));
        p.tracks.add(track);
        Via via = new Via();
        via.net = net;
        via.x = via.y = 4;
        p.vias.add(via);
        Zone zone = new Zone();
        zone.net = net;
        zone.points.add(new Point(1, 1));
        zone.points.add(new Point(8, 1));
        zone.points.add(new Point(8, 8));
        zone.points.add(new Point(1, 8));
        p.zones.add(zone);
    }

    private static void copperNames(Project p, String name) {
        assertEquals(name, p.tracks.get(0).net);
        assertEquals(name, p.vias.get(0).net);
        assertEquals(name, p.zones.get(0).net);
    }

    private static void rejects(Runnable edit, String message) {
        try {
            edit.run();
            fail("Expected a rejected wire rename");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains(message));
        }
    }
}
