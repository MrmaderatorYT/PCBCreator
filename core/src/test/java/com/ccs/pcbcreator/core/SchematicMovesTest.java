package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.Arrays;

/** Page transfers preserve numbered graph identity, physical copper and one undo boundary. */
public final class SchematicMovesTest {
    @Test
    public void aComponentMovesWithBothPinBranchesJunctionsAndAttachedPorts() {
        Project p = fixture();
        Component a = component(p, "a", ""), b = component(p, "b", ""), c = component(p, "c", "");
        Junction node = junction(p, "node", "");
        Wire one = wire(p, "one", a, "1", b, "1");
        Wire two = wire(p, "two", a, "2", c, "1");
        Wire three = new Wire();
        three.id = "three";
        three.fromComponent = b.id;
        three.fromPin = "2";
        three.toJunction = node.id;
        p.wires.add(three);
        NetPort port = local(p, node, "DATA");
        Connectivity.rebuild(p);
        String encoded = ProjectCodec.encode(p);
        SchematicMoves.Plan plan = SchematicMoves.plan(p, one.id, "dest");
        assertEquals(encoded, ProjectCodec.encode(p));
        assertEquals(3, plan.componentCount);
        assertEquals(1, plan.junctionCount);
        assertEquals(3, plan.wireCount);
        assertEquals(1, plan.portCount);
        assertEquals(8, plan.totalCount);
        assertTrue(plan.targetLocalNames.isEmpty());
        SchematicMoves.move(p, plan);
        assertEquals("dest", a.sheetId);
        assertEquals("dest", b.sheetId);
        assertEquals("dest", c.sheetId);
        assertEquals("dest", node.sheetId);
        assertEquals("dest", port.sheetId);
        assertEquals("dest", one.sheetId);
        assertEquals("dest", two.sheetId);
        assertEquals("dest", three.sheetId);
        assertEquals(12, a.x, 0);
        assertEquals(14, a.y, 0);
        assertEquals(31, a.rotation, 0);
        assertTrue(a.bottom);
        assertEquals(20, a.sx, 0);
        assertEquals(20, a.sy, 0);
        assertEquals("2", two.fromPin);
        assertEquals(node.id, three.toJunction);
        ProjectValidator.validate(p);
    }

    @Test
    public void sourceLocalAliasesExpandRecursivelyWithoutSplittingCopperAssignments() {
        Project p = fixture();
        Component a = component(p, "a", ""), b = component(p, "b", ""), c = component(p, "c", "");
        local(p, a, "1", "DATA");
        local(p, b, "1", "DATA");
        local(p, b, "2", "CONTROL");
        local(p, c, "1", "CONTROL");
        Connectivity.rebuild(p);
        Track data = track(p, a.pinNets.get("1"));
        Track control = track(p, b.pinNets.get("2"));
        Point copperPoint = data.points.get(0);
        String dataBefore = data.net, controlBefore = control.net;
        SchematicMoves.Plan plan = SchematicMoves.plan(p, a.id, "dest");
        assertEquals(Arrays.asList("a", "b", "c"), plan.componentIds);
        assertEquals(4, plan.portCount);
        SchematicMoves.move(p, plan);
        assertNotEquals(dataBefore, data.net);
        assertNotEquals(controlBefore, control.net);
        assertEquals(a.pinNets.get("1"), data.net);
        assertEquals(b.pinNets.get("1"), data.net);
        assertEquals(b.pinNets.get("2"), control.net);
        assertEquals(c.pinNets.get("1"), control.net);
        assertNotEquals(data.net, control.net);
        assertSame(copperPoint, data.points.get(0));
        assertSame(data, p.tracks.get(0));
        assertEquals(NetPort.LOCAL, p.ports.get(0).scope);
        assertTrue(p.ports.stream().allMatch(port -> port.sheetId.equals("dest")));
    }

    @Test
    public void independentGlobalAliasesStayOnTheirPagesAndRetainTheGlobalPhysicalNet() {
        Project p = fixture();
        Component a = component(p, "a", ""),
                samePage = component(p, "b", ""),
                other = component(p, "c", "other");
        NetPort selected = global(p, a, "GND");
        global(p, samePage, "GND");
        global(p, other, "GND");
        Connectivity.rebuild(p);
        Track copper = track(p, "GND");
        SchematicMoves.Plan plan = SchematicMoves.plan(p, selected.id, "dest");
        assertEquals(Arrays.asList("a"), plan.componentIds);
        assertEquals(1, plan.portCount);
        SchematicMoves.move(p, plan);
        assertEquals("dest", a.sheetId);
        assertEquals("", samePage.sheetId);
        assertEquals("other", other.sheetId);
        assertEquals("GND", copper.net);
        assertEquals("GND", a.pinNets.get("1"));
        assertEquals(a.pinNets.get("1"), other.pinNets.get("1"));
        assertEquals(NetPort.GLOBAL, selected.scope);
    }

    @Test
    public void reviewedDestinationLocalJoinRemapsBothCopperGroupsAndKeepsOtherPagesSeparate() {
        Project p = fixture();
        Component source = component(p, "a", ""),
                destination = component(p, "b", "dest"),
                other = component(p, "c", "other");
        local(p, source, "1", "DATA");
        local(p, destination, "1", "DATA");
        local(p, other, "1", "DATA");
        Connectivity.rebuild(p);
        String sourceNet = source.pinNets.get("1"),
                destinationNet = destination.pinNets.get("1"),
                otherNet = other.pinNets.get("1");
        Track sourceTrack = track(p, sourceNet),
                targetTrack = track(p, destinationNet),
                unrelated = track(p, otherNet);
        Via via = new Via();
        via.net = sourceNet;
        p.vias.add(via);
        Zone zone = new Zone();
        zone.net = sourceNet;
        zone.points.addAll(
                Arrays.asList(
                        new Point(1, 1), new Point(59, 1), new Point(59, 39), new Point(1, 39)));
        p.zones.add(zone);
        SchematicMoves.Plan plan = SchematicMoves.plan(p, source.id, "dest");
        assertEquals(Arrays.asList("DATA"), plan.targetLocalNames);
        try {
            plan.componentIds.add("intruder");
            fail("Plan IDs must be immutable");
        } catch (UnsupportedOperationException expected) {
        }
        try {
            plan.targetLocalNames.clear();
            fail("Plan joins must be immutable");
        } catch (UnsupportedOperationException expected) {
        }
        SchematicMoves.move(p, plan);
        assertEquals(destinationNet, source.pinNets.get("1"));
        assertEquals(destinationNet, sourceTrack.net);
        assertEquals(destinationNet, targetTrack.net);
        assertEquals(destinationNet, via.net);
        assertEquals(destinationNet, zone.net);
        assertEquals(otherNet, unrelated.net);
        assertEquals(otherNet, other.pinNets.get("1"));
        assertSame(via, p.vias.get(0));
        assertSame(zone, p.zones.get(0));
        assertEquals("DATA", p.ports.get(0).name);
        assertEquals(NetPort.LOCAL, p.ports.get(0).scope);
    }

    @Test
    public void parentChildAttachmentOnAnyPinOrJunctionRejectsTheWholeMoveAtomically() {
        Project p = fixture();
        Component parent = component(p, "a", ""), child = component(p, "b", "dest");
        HierarchicalPort binding = new HierarchicalPort();
        binding.name = "POWER";
        binding.parentComponent = parent.id;
        binding.parentPin = "2";
        binding.childSheetId = "dest";
        binding.childComponent = child.id;
        binding.childPin = "1";
        p.hierarchicalPorts.add(binding);
        Connectivity.rebuild(p);
        String encoded = ProjectCodec.encode(p);
        invalid(() -> SchematicMoves.plan(p, parent.id, "other"), "parent/child interface POWER");
        invalid(() -> SchematicMoves.plan(p, child.id, "other"), "parent/child interface POWER");
        assertEquals(encoded, ProjectCodec.encode(p));
        p.hierarchicalPorts.clear();
        Junction node = junction(p, "node", "");
        binding.parentComponent = binding.parentPin = "";
        binding.parentJunction = node.id;
        p.hierarchicalPorts.add(binding);
        Connectivity.rebuild(p);
        encoded = ProjectCodec.encode(p);
        invalid(() -> SchematicMoves.plan(p, node.id, "other"), "parent/child interface POWER");
        assertEquals(encoded, ProjectCodec.encode(p));
    }

    @Test
    public void missingTargetsInvalidSelectionAndStaleReviewNeverPartiallyPublish() {
        Project p = fixture();
        Component a = component(p, "a", "");
        local(p, a, "1", "DATA");
        Connectivity.rebuild(p);
        String encoded = ProjectCodec.encode(p);
        invalid(() -> SchematicMoves.plan(p, a.id, "missing"), "does not exist");
        invalid(() -> SchematicMoves.plan(p, "missing", "dest"), "Select a schematic");
        invalid(() -> SchematicMoves.plan(p, a.id, ""), "different");
        assertEquals(encoded, ProjectCodec.encode(p));
        SchematicMoves.Plan reviewed = SchematicMoves.plan(p, a.id, "dest");
        Component extra = component(p, "b", "");
        local(p, extra, "1", "DATA");
        Connectivity.rebuild(p);
        encoded = ProjectCodec.encode(p);
        invalid(() -> SchematicMoves.move(p, reviewed), "review the move again");
        assertEquals(encoded, ProjectCodec.encode(p));
        SchematicMoves.Plan renamed = SchematicMoves.plan(p, a.id, "dest");
        p.ports.get(0).name = p.ports.get(1).name = "RENAMED";
        Connectivity.rebuild(p);
        encoded = ProjectCodec.encode(p);
        SchematicMoves.Plan priorNames = renamed;
        invalid(() -> SchematicMoves.move(p, priorNames), "review the move again");
        assertEquals(encoded, ProjectCodec.encode(p));
    }

    @Test
    public void oneEditorTransactionUndoAndRedoRestoreSheetsScopeAndPhysicalCopper() {
        Project p = fixture();
        Component a = component(p, "a", "");
        local(p, a, "1", "DATA");
        Connectivity.rebuild(p);
        track(p, a.pinNets.get("1"));
        EditorSession session = new EditorSession(p);
        String before = ProjectCodec.encode(session.project());
        SchematicMoves.Plan plan = SchematicMoves.plan(session.project(), a.id, "dest");
        session.edit("Move schematic group", candidate -> SchematicMoves.move(candidate, plan));
        assertEquals(1, session.historySize());
        assertEquals("dest", session.project().components.get(0).sheetId);
        assertEquals(NetPort.LOCAL, session.project().ports.get(0).scope);
        String afterNet = session.project().tracks.get(0).net;
        assertTrue(session.undo());
        assertEquals(before, ProjectCodec.encode(session.project()));
        assertTrue(session.redo());
        assertEquals("dest", session.project().components.get(0).sheetId);
        assertEquals(afterNet, session.project().tracks.get(0).net);
        assertEquals(12, session.project().components.get(0).x, 0);
    }

    @Test
    public void localJoinThatWouldMergeDifferentGlobalOwnersFailsBeforeMutation() {
        Project p = fixture();
        Component source = component(p, "a", ""), target = component(p, "b", "dest");
        local(p, source, "1", "DATA");
        global(p, source, "SOURCE_POWER");
        local(p, target, "1", "DATA");
        global(p, target, "TARGET_POWER");
        Connectivity.rebuild(p);
        assertTrue(p.netConflicts.isEmpty());
        String encoded = ProjectCodec.encode(p);
        invalid(() -> SchematicMoves.plan(p, source.id, "dest"), "named-net conflict");
        assertEquals(encoded, ProjectCodec.encode(p));
    }

    private static Project fixture() {
        Project p = Project.blank("Transfers");
        for (String id : Arrays.asList("dest", "other")) {
            SchematicSheet sheet = new SchematicSheet();
            sheet.id = id;
            sheet.name = id;
            p.sheets.add(sheet);
        }
        return p;
    }

    private static Component component(Project p, String id, String sheet) {
        Component c = new Component();
        c.id = id;
        c.reference = "R" + (p.components.size() + 1);
        c.sheetId = sheet;
        c.sx = c.sy = 20;
        c.x = 12;
        c.y = 14;
        c.rotation = 31;
        c.bottom = true;
        p.components.add(c);
        return c;
    }

    private static Junction junction(Project p, String id, String sheet) {
        Junction j = new Junction();
        j.id = id;
        j.sheetId = sheet;
        j.x = 40;
        j.y = 30;
        p.junctions.add(j);
        return j;
    }

    private static Wire wire(
            Project p, String id, Component a, String pin, Component b, String otherPin) {
        Wire w = new Wire();
        w.id = id;
        w.sheetId = a.sheetId;
        w.fromComponent = a.id;
        w.fromPin = pin;
        w.toComponent = b.id;
        w.toPin = otherPin;
        p.wires.add(w);
        return w;
    }

    private static NetPort local(Project p, Component c, String pin, String name) {
        NetPort n = new NetPort();
        n.componentId = c.id;
        n.pin = pin;
        n.sheetId = c.sheetId;
        n.scope = NetPort.LOCAL;
        n.name = name;
        p.ports.add(n);
        return n;
    }

    private static NetPort local(Project p, Junction j, String name) {
        NetPort n = new NetPort();
        n.junctionId = j.id;
        n.sheetId = j.sheetId;
        n.scope = NetPort.LOCAL;
        n.name = name;
        p.ports.add(n);
        return n;
    }

    private static NetPort global(Project p, Component c, String name) {
        NetPort n = local(p, c, "1", name);
        n.scope = NetPort.GLOBAL;
        return n;
    }

    private static Track track(Project p, String net) {
        Track t = new Track();
        t.net = net;
        t.points.add(new Point(12, 14));
        t.points.add(new Point(18, 14));
        p.tracks.add(t);
        return t;
    }

    private static void invalid(Runnable action, String message) {
        try {
            action.run();
            fail("Expected rejection: " + message);
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains(message));
        }
    }
}
