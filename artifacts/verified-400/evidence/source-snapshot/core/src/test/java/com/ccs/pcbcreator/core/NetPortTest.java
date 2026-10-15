package com.ccs.pcbcreator.core;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

/** Named pin ports survive persistence and form real logical nets even without connecting wires. */
public final class NetPortTest {
    @Test public void singleTerminalNetSurvivesRebuildCodecAndSchematicExport() {
        Project p = Project.blank("Named terminal"); Component c = addComponent(p, "J1", 20); addPort(p, c, "1", "GND");
        Connectivity.rebuild(p); assertEquals("GND", c.pinNets.get("1")); assertNull(c.pinNets.get("2"));
        Project restored = ProjectCodec.decode(ProjectCodec.encode(p)); Connectivity.rebuild(restored);
        assertEquals("GND", restored.components.get(0).pinNets.get("1")); assertEquals(1, restored.ports.size());
        assertTrue(restored.wires.isEmpty()); assertTrue(KiCadExporter.schematic(restored).contains("(global_label \"GND\""));
        assertTrue(KiCadExporter.pcb(restored).contains("(net 1 \"GND\")"));
        assertTrue(ManufacturingExporter.export(restored).get("netlist.json").contains("\"1\":\"GND\""));
    }

    @Test public void globallyNamedPortsJoinRemotePinsAndRespectPhysicalRouting() {
        Project p = Project.blank("Global GND"); Component a = addComponent(p, "J1", 20), b = addComponent(p, "J2", 50);
        addPort(p, a, "1", "N$EXPLICIT"); addPort(p, b, "1", "N$EXPLICIT"); Connectivity.rebuild(p);
        assertEquals("N$EXPLICIT", a.pinNets.get("1")); assertEquals(a.pinNets.get("1"), b.pinNets.get("1"));
        assertEquals(1, Connectivity.ratsnest(p).size());
        Track track = new Track(); track.net = "N$EXPLICIT";
        track.points.add(Geometry.padPosition(a, p.part(a.libraryId).pad("1"))); track.points.add(Geometry.padPosition(b, p.part(b.libraryId).pad("1"))); p.tracks.add(track);
        assertTrue(Connectivity.ratsnest(p).isEmpty());
    }

    @Test public void contradictoryExplicitPortsRemainVisibleAcrossRepeatedRebuildsAndReload() {
        Project p = Project.blank("Port conflict"); Component a = addComponent(p, "J1", 20), b = addComponent(p, "J2", 50);
        addPort(p, a, "1", "VCC"); addPort(p, a, "1", "GND"); addPort(p, b, "1", "VCC");
        for (int i = 0; i < 3; i++) { Connectivity.rebuild(p); assertEquals(1, p.netConflicts.size()); }
        assertTrue(p.netConflicts.get(0).contains("GND, VCC"));
        Project restored = ProjectCodec.decode(ProjectCodec.encode(p)); assertEquals(1, restored.netConflicts.size());
        assertTrue(RulesChecker.check(p).stream().anyMatch(issue -> issue.code.equals("NET_NAME_CONFLICT")));
        try { KiCadExporter.schematic(p); fail(); } catch (IllegalArgumentException expected) { }
    }

    @Test public void wholeNetRenameMovesEveryLogicalAndCopperNameTogether() {
        Project p = Project.blank("Rename"); Component a = addComponent(p, "J1", 20), b = addComponent(p, "J2", 50);
        addPort(p, a, "1", "A"); addPort(p, b, "1", "A");
        Wire wire = new Wire(); wire.fromComponent = a.id; wire.fromPin = "1"; wire.toComponent = b.id; wire.toPin = "1"; p.wires.add(wire);
        Track track = new Track(); track.net = "A"; track.points.add(new Point(20, 20)); track.points.add(new Point(50, 20)); p.tracks.add(track);
        Via via = new Via(); via.net = "A"; p.vias.add(via);
        Zone zone = new Zone(); zone.net = "A"; zone.points.addAll(Arrays.asList(new Point(1, 1), new Point(2, 1), new Point(2, 2))); p.zones.add(zone);
        Connectivity.rebuild(p); Connectivity.renameNet(p, "A", "B");
        for (NetPort port : p.ports) assertEquals("B", port.name);
        assertEquals("B", wire.net); assertEquals("B", track.net); assertEquals("B", via.net); assertEquals("B", zone.net);
        assertEquals("B", a.pinNets.get("1")); assertEquals("B", b.pinNets.get("1")); assertTrue(p.netConflicts.isEmpty());
        Project single = Project.blank("Rename isolated terminal"); Component c = addComponent(single, "J1", 20);
        NetPort port = addPort(single, c, "1", "OLD"); Connectivity.rebuild(single);
        Track copper = new Track(); copper.net = "OLD"; copper.points.add(new Point(20, 20)); copper.points.add(new Point(22, 20)); single.tracks.add(copper);
        port.name = "NEW"; Connectivity.rebuild(single); assertEquals("NEW", copper.net);
    }

    @Test public void portsAreValidatedAndTheirTransactionsHaveIndependentUndoSnapshots() {
        Project p = Project.blank("Port edits"); Component c = addComponent(p, "J1", 20);
        EditorSession session = new EditorSession(p);
        session.edit("Place GND", project -> addPort(project, project.components.get(0), "1", "GND"));
        assertTrue(session.isDirty()); assertTrue(session.canUndo()); assertEquals("GND", session.project().components.get(0).pinNets.get("1"));
        Project external = session.project(); external.ports.get(0).name = "Outside";
        assertEquals("GND", session.project().ports.get(0).name); assertTrue(session.undo()); assertTrue(session.project().ports.isEmpty());
        assertTrue(session.redo()); assertEquals(1, session.project().ports.size());
        Project invalid = session.project(); invalid.ports.get(0).pin = "999"; final Project badPin = invalid; expectInvalid(() -> ProjectValidator.validate(badPin));
        invalid = session.project(); invalid.ports.get(0).name = " "; final Project blank = invalid; expectInvalid(() -> ProjectValidator.validate(blank));
        invalid = session.project(); invalid.ports.get(0).id = c.id; final Project duplicate = invalid; expectInvalid(() -> ProjectValidator.validate(duplicate));
        String encoded = ProjectCodec.encode(session.project());
        expectInvalid(() -> ProjectCodec.decode(encoded.replace("\"componentId\":\"" + c.id + "\"", "\"componentId\":\"absent\"")));
        assertFalse(ProjectCodec.encode(Project.demo()).contains("\"ports\""));
    }

    private static Component addComponent(Project p, String reference, double x) {
        Component c = new Component(); c.libraryId = "header_1x02"; c.reference = reference; c.x = c.sx = x; c.y = c.sy = 20; p.components.add(c); return c;
    }
    private static NetPort addPort(Project p, Component component, String pin, String name) {
        NetPort port = new NetPort(); port.componentId = component.id; port.pin = pin; port.name = name; p.ports.add(port); return port;
    }
    private static void expectInvalid(Runnable operation) { try { operation.run(); fail("Invalid port accepted"); } catch (IllegalArgumentException expected) { } }
}
