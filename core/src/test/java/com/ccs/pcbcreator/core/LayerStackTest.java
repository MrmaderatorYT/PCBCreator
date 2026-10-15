package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.*;

/** Policy/identity regressions exercise independent analysis and file boundaries. */
public class LayerStackTest {
    static Project board(int count) {
        Project p = Project.demo();
        if (count != 2) Layers.setStack(p, LayerStack.nominal(count, 1.6));
        return p;
    }

    static NetClass policy(
            Project p,
            String name,
            String net,
            double width,
            double clearance,
            double drill,
            double edge) {
        NetClass c = new NetClass();
        c.name = name;
        c.rules.minTrack = width;
        c.rules.clearance = clearance;
        c.rules.minDrill = drill;
        c.rules.edgeClearance = edge;
        p.netClasses.add(c);
        p.netClassAssignments.put(net, c.id);
        return c;
    }

    static boolean has(List<Issue> issues, String code) {
        return issues.stream().anyMatch(i -> i.code.equals(code));
    }

    static void reject(Runnable operation, String message) {
        try {
            operation.run();
            fail("Expected rejection: " + message);
        } catch (IllegalArgumentException error) {
            assertTrue(error.getMessage(), error.getMessage().contains(message));
        }
    }

    @Test
    public void stableBottomIdentitySurvivesGrowth() {
        Project p = board(2);
        p.tracks.get(0).layer = 1;
        Layers.setStack(p, LayerStack.nominal(8, 1.6));
        assertEquals(1, p.tracks.get(0).layer);
        assertEquals(Arrays.asList(0, 2, 3, 4, 5, 6, 7, 1), Layers.of(p).physicalOrder);
        assertEquals(8, Layers.of(p).physicalOrdinal(1));
    }

    @Test
    public void supportedPresetsAnd32HaveExplicitTotalThickness() {
        for (int count : new int[] {2, 4, 6, 8, 32}) {
            Project p = board(count);
            Layers.setStack(p, LayerStack.nominal(count, 1.6));
            assertEquals(count, Layers.of(p).physicalOrder.size());
            assertEquals(1.6, Layers.of(p).thickness, 1e-10);
        }
    }

    @Test
    public void oddAndUnboundedCountsReject() {
        for (int count : new int[] {1, 3, 5, 33, 34}) {
            Project p = board(2);
            p.copperLayers = count;
            reject(() -> ProjectValidator.validate(p), "Copper layer");
        }
    }

    @Test
    public void multilayerCannotSilentlyInventPhysicalData() {
        Project p = board(2);
        p.copperLayers = 4;
        reject(() -> ProjectValidator.validate(p), "explicit physical stack");
    }

    @Test
    public void shrinkWithDanglingInnerTrackIsAtomic() {
        Project p = board(6);
        p.tracks.get(0).layer = 5;
        String before = ProjectCodec.encode(p);
        reject(() -> Layers.setStack(p, LayerStack.nominal(4, 1.6)), "Invalid copper layer");
        assertEquals(before, ProjectCodec.encode(p));
    }

    @Test
    public void reorderedPhysicalCopperAndNonfiniteMaterialsReject() {
        Project p = board(4);
        Collections.swap(p.stackup.copper, 1, 2);
        final Project reordered = p;
        reject(() -> ProjectValidator.validate(reordered), "stable physical");
        p = board(4);
        p.stackup.dielectric.get(0).epsilonR = Double.NaN;
        final Project invalid = p;
        reject(() -> ProjectValidator.validate(invalid), "permittivity");
    }

    @Test
    public void physicalCopyIsIndependent() {
        Project p = board(6);
        policy(p, "Power", "VCC", .5, .6, .4, .7);
        Project copy = p.copy();
        copy.stackup.copper.get(1).name = "Plane";
        copy.stackup.dielectric.get(0).material = "Other";
        copy.netClasses.get(0).rules.minTrack = 2;
        copy.netClassAssignments.clear();
        assertFalse(ProjectContent.same(p, copy));
        assertEquals(.5, p.netClasses.get(0).rules.minTrack, 0);
    }

    @Test
    public void legacyV1IsGeometricallyUnchanged() {
        Project p = board(2);
        String encoded = ProjectCodec.encode(p);
        assertFalse(encoded.contains("stackup"));
        Project decoded = ProjectCodec.decode(encoded);
        assertNull(decoded.stackup);
        assertTrue(ProjectContent.same(p, decoded));
        assertEquals(1, Layers.of(decoded).physicalOrder.get(1).intValue());
    }

    @Test
    public void stackAndClassJsonRoundtripIsLossless() {
        Project p = board(8);
        p.stackup.copper.get(1).name = "Ground plane";
        p.stackup.dielectric.get(2).material = "Low loss laminate";
        policy(p, "Sensitive", "GND", .4, .45, .35, .55);
        assertTrue(ProjectContent.same(p, ProjectCodec.decode(ProjectCodec.encode(p))));
    }

    @Test
    public void classEditsUndoAndRedoWithHeapAccounting() {
        Project p = board(2);
        long before = ProjectContent.estimatedHeapBytes(p),
                text = ProjectContent.serializedUpperBoundBytes(p);
        EditorSession e = new EditorSession(p);
        e.edit(
                "Physical stack",
                x -> {
                    Layers.setStack(x, LayerStack.nominal(6, 1.6));
                    policy(x, "Wide", "VCC", .6, .6, .4, .5);
                });
        assertTrue(ProjectContent.estimatedHeapBytes(e.project()) > before);
        assertTrue(ProjectContent.serializedUpperBoundBytes(e.project()) > text);
        assertTrue(e.undo());
        assertNull(e.project().stackup);
        assertTrue(e.redo());
        assertEquals(6, e.project().copperLayers);
    }

    @Test
    public void missingClassNeverFallsBack() {
        Project p = board(4);
        p.netClassAssignments.put("VCC", "missing");
        reject(() -> ProjectValidator.validate(p), "missing net class");
        assertFalse(RoutingGuard.validateTrack(p, p.tracks.get(0)).isEmpty());
        assertFalse(ZoneFiller.fill(withZone(p)).valid());
    }

    @Test
    public void duplicateAndReservedClassNamesReject() {
        Project p = board(2);
        policy(p, "Default", "VCC", .3, .3, .3, .3);
        reject(() -> ProjectValidator.validate(p), "Duplicate/reserved");
    }

    @Test
    public void nonfiniteOrIncompleteClassRuleRejects() {
        Project p = board(2);
        NetClass c = policy(p, "Power", "VCC", .4, .4, .4, .4);
        c.rules.minTrack = Double.NaN;
        reject(() -> ProjectValidator.validate(p), "Net rule value");
        c.rules = null;
        reject(() -> ProjectValidator.validate(p), "complete net policy");
    }

    @Test
    public void lowerThanDefaultClassIsAllowedAndOwnMinimumEnforced() {
        Project p = board(4);
        p.rules.minTrack = .8;
        for (Track t : p.tracks) t.width = .8;
        policy(p, "Low width", "VCC", .3, .2, .3, .3);
        p.tracks.get(0).width = .35;
        assertFalse(has(RulesChecker.check(p), "TRACK_WIDTH"));
        p.tracks.get(0).width = .29;
        assertTrue(has(RulesChecker.check(p), "TRACK_WIDTH"));
        assertTrue(has(RoutingGuard.validateTrack(p, p.tracks.get(0)), "TRACK_WIDTH"));
    }

    @Test
    public void pairClearanceIsSymmetricMaximum() {
        Project p = board(4);
        policy(p, "High", "VCC", .2, .9, .3, .3);
        policy(p, "Low", "GND", .2, .1, .3, .3);
        NetRules.Snapshot rules = NetRules.of(p);
        assertEquals(.9, rules.clearance("VCC", "GND"), 0);
        assertEquals(.9, rules.clearance("GND", "VCC"), 0);
        assertEquals(.2, rules.clearance("GND", "LED"), 0);
    }

    @Test
    public void classDrillAndEdgeAreLocal() {
        Project p = board(4);
        policy(p, "Fine", "VCC", .2, .2, .2, .1);
        Via via = new Via();
        via.net = "VCC";
        via.x = .45;
        via.y = 5;
        via.drill = .2;
        via.diameter = .6;
        assertFalse(has(RoutingGuard.validateVia(p, via), "DRILL_SIZE"));
        assertFalse(has(RoutingGuard.validateVia(p, via), "BOARD_EDGE"));
        via.net = "GND";
        assertTrue(has(RoutingGuard.validateVia(p, via), "DRILL_SIZE"));
        via.drill = .3;
        via.diameter = .6;
        assertTrue(has(RoutingGuard.validateVia(p, via), "BOARD_EDGE"));
    }

    @Test
    public void throughViaSeesForeignInnerCopper() {
        Project p = board(4);
        Track t = new Track();
        t.net = "LED";
        t.layer = 2;
        t.width = .5;
        t.points.add(new Point(20, 5));
        t.points.add(new Point(30, 5));
        p.tracks.add(t);
        Via via = new Via();
        via.net = "VCC";
        via.x = 25;
        via.y = 5;
        assertTrue(has(RoutingGuard.validateVia(p, via), "COPPER_SHORT"));
    }

    @Test
    public void outerSmdCannotMagicallyConnectInnerTrack() {
        Project p = Project.blank("SMD");
        Layers.setStack(p, LayerStack.nominal(4, 1.6));
        Component a = new Component();
        a.libraryId = "resistor_0805";
        a.reference = "R1";
        a.x = 10;
        a.y = 10;
        Component b = a.copy();
        b.id = Ids.newId();
        b.reference = "R2";
        b.x = 30;
        p.components.add(a);
        p.components.add(b);
        NetPort pa = new NetPort();
        pa.componentId = a.id;
        pa.pin = "1";
        pa.name = "A";
        p.ports.add(pa);
        NetPort pb = pa.copy();
        pb.id = Ids.newId();
        pb.componentId = b.id;
        p.ports.add(pb);
        Connectivity.rebuild(p);
        Track t = new Track();
        t.net = "A";
        t.layer = 2;
        t.width = .3;
        t.points.add(Geometry.padPosition(a, p.part(a.libraryId).pad("1")));
        t.points.add(Geometry.padPosition(b, p.part(b.libraryId).pad("1")));
        p.tracks.add(t);
        assertEquals(1, Connectivity.ratsnest(p).size());
        assertEquals(0, AutoRouter.route(p, 2, .3, .5).routed);
    }

    @Test
    public void throughPadsConductAllActiveLayers() {
        Project p = board(8);
        for (Track t : p.tracks) t.layer = 7;
        assertTrue(Connectivity.ratsnest(p).isEmpty());
        assertFalse(has(RulesChecker.check(p), "UNROUTED"));
    }

    @Test
    public void npthBlocksEveryInnerLayer() {
        Project p = board(6);
        Hole h = new Hole();
        h.x = 25;
        h.y = 5;
        h.diameter = 2;
        p.holes.add(h);
        Track t = new Track();
        t.net = "VCC";
        t.layer = 5;
        t.width = .3;
        t.points.add(new Point(20, 5));
        t.points.add(new Point(30, 5));
        assertTrue(has(RoutingGuard.validateTrack(p, t), "HOLE_COPPER_CLEARANCE"));
    }

    @Test
    public void classWidthDrivesThermalAndFingerprint() {
        Project p = withZone(board(4));
        Zone z = p.zones.get(0);
        z.connectionMode = Zone.ConnectionMode.THERMAL;
        String before = ZoneFiller.fingerprint(p);
        policy(p, "Wide", "VCC", .6, .5, .3, .7);
        assertNotEquals(before, ZoneFiller.fingerprint(p));
        assertTrue(has(ZoneFiller.fill(p).issues, "THERMAL_WIDTH"));
    }

    @Test
    public void globalRenameCarriesClassWithoutRenumberingCopper() {
        Project p = board(6);
        NetClass c = policy(p, "Power", "VCC", .5, .5, .4, .6);
        Connectivity.renameNet(p, "VCC", "POWER");
        assertFalse(p.netClassAssignments.containsKey("VCC"));
        assertEquals(c.id, p.netClassAssignments.get("POWER"));
        assertEquals("POWER", p.tracks.get(0).net);
    }

    @Test
    public void incompatibleClassMergeRejectsBeforeRename() {
        Project p = board(4);
        policy(p, "High", "VCC", .4, .8, .4, .7);
        policy(p, "Low", "GND", .2, .2, .3, .3);
        String before = ProjectCodec.encode(p);
        reject(() -> Connectivity.renameNet(p, "VCC", "GND"), "different net classes");
        assertEquals(before, ProjectCodec.encode(p));
        Project defaultTarget = board(4);
        policy(defaultTarget, "Power", "VCC", .4, .4, .4, .4);
        reject(() -> Connectivity.renameNet(defaultTarget, "VCC", "GND"), "different net classes");
    }

    @Test
    public void sameClassMergeIsPermitted() {
        Project p = board(4);
        NetClass c = policy(p, "Shared", "VCC", .3, .3, .3, .3);
        p.netClassAssignments.put("GND", c.id);
        Connectivity.renameNet(p, "VCC", "GND");
        assertEquals(c.id, p.netClassAssignments.get("GND"));
        assertFalse(p.netClassAssignments.containsKey("VCC"));
    }

    @Test
    public void manufacturingUsesPhysicalOrdinalAndOuterMasksOnly() {
        Project p = board(6);
        Map<String, String> files = ManufacturingExporter.export(p);
        assertTrue(files.get("bottom-copper.gbl").contains("Copper,L6,Bot"));
        assertTrue(files.get("inner-1-copper.g1").contains("Copper,L2,Inr"));
        assertEquals(2, files.keySet().stream().filter(x -> x.contains("-mask.")).count());
        assertTrue(files.get("stackup.json").contains("relative_permittivity"));
    }

    @Test
    public void pcbMultilayerStackRoundtripPreservesPhysicalGeometry() {
        Project p = board(8);
        p.tracks.get(0).layer = 6;
        Project imported = KiCadImporter.readPcb(KiCadExporter.pcb(p)).project;
        assertEquals(8, imported.copperLayers);
        assertEquals(6, imported.tracks.get(0).layer);
        assertEquals(Layers.of(p).thickness, Layers.of(imported).thickness, .00001);
        assertEquals(p.stackup.copper.get(1).name, imported.stackup.copper.get(1).name);
    }

    @Test
    public void nativeRuleBundleIsLosslessAndStandaloneRejectsAuthoredRules() {
        Project p = board(6);
        NetClass c = policy(p, "Fine signal", "VCC", .12, .15, .2, .1);
        Map<String, String> files = KiCadExporter.pcbDocuments(p);
        reject(() -> KiCadExporter.pcb(p), "pcbDocuments");
        reject(() -> KiCadImporter.readPcb(files.get("project.kicad_pcb")), "companion");
        Project imported = KiCadImporter.readPcbDocuments(files).project;
        assertEquals(c.id, imported.netClassAssignments.get("VCC"));
        assertEquals(.12, NetRules.of(imported).forNet("VCC").minTrack, 0);
        Map<String, String> changed = new LinkedHashMap<>(files);
        changed.put(
                "project.kicad_dru", files.get("project.kicad_dru").replace("0.12mm", "0.05mm"));
        reject(() -> KiCadImporter.readPcbDocuments(changed), "unsupported KiCad custom rules");
    }

    @Test
    public void layer32IsExactInNativeNamesAndBoundedClassCounts() {
        Project p = board(32);
        p.tracks.get(0).layer = 31;
        String pcb = KiCadExporter.pcb(p);
        assertTrue(pcb.contains("\"In30.Cu\""));
        assertEquals(31, KiCadImporter.readPcb(pcb).project.tracks.get(0).layer);
        for (int i = 0; i <= NetRules.MAX_CLASSES; i++) {
            NetClass c = new NetClass();
            c.name = "C" + i;
            p.netClasses.add(c);
        }
        reject(() -> ProjectValidator.validate(p), "resource limit");
    }

    @Test
    public void orphanAssignmentIsRejected() {
        Project p = board(4);
        NetClass c = policy(p, "Power", "VCC", .3, .3, .3, .3);
        p.netClassAssignments.put("MISSING", c.id);
        reject(() -> ProjectValidator.validate(p), "orphan logical net");
    }

    @Test
    public void authoredInnerZoneConnectionPolicyRoundtrip() {
        Project p = withZone(board(6));
        Zone z = p.zones.get(0);
        z.connectionMode = Zone.ConnectionMode.THERMAL;
        z.thermalAngle = 30;
        z.thermalMinSpokes = 3;
        z.thermalGap = .35;
        z.thermalSpokeWidth = .4;
        Map<String, String> files = KiCadExporter.pcbDocuments(p);
        Project imported = KiCadImporter.readPcbDocuments(files).project;
        Zone actual = imported.zones.get(0);
        assertEquals(2, actual.layer);
        assertEquals(z.connectionMode, actual.connectionMode);
        assertEquals(30, actual.thermalAngle, 0);
        assertEquals(3, actual.thermalMinSpokes);
        assertEquals(.35, actual.thermalGap, 0);
        assertTrue(ZoneFiller.fill(imported).valid());
    }

    static Project withZone(Project p) {
        Zone z = new Zone();
        z.net = "VCC";
        z.layer = p.copperLayers > 2 ? 2 : 0;
        z.points.add(new Point(2, 2));
        z.points.add(new Point(58, 2));
        z.points.add(new Point(58, 38));
        z.points.add(new Point(2, 38));
        p.zones.add(z);
        return p;
    }
}
