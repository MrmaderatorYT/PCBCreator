package com.ccs.pcbcreator.core;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

/** Embedded definitions are portable design data with the same connectivity and manufacturing behavior as built-ins. */
public final class CustomLibraryTest {
    @Test public void standaloneAndProjectFormatsRoundTripWithoutExternalLibraryFiles() {
        Part part = part(); String encoded = PartCodec.encode(part);
        assertEquals(encoded, PartCodec.encode(PartCodec.decode(encoded)));
        Project p = customProject(); Connectivity.rebuild(p);
        String projectJson = ProjectCodec.encode(p); Project restored = ProjectCodec.decode(projectJson);
        assertEquals(projectJson, ProjectCodec.encode(restored));
        assertEquals(1, restored.customParts.size()); assertEquals("GPIO prototype", restored.part(part.id).name);
        assertEquals("A1", restored.part(part.id).pad("A1").number);
        assertEquals("CUSTOM_SIGNAL", restored.components.get(0).pinNets.get("A2"));
        assertEquals(part.pins.size(), restored.part(part.id).pins.size());
        // Legacy v1 documents omit customParts and remain readable without a version migration.
        String legacy = ProjectCodec.encode(Project.demo()); assertFalse(legacy.contains("customParts"));
        assertEquals(3, ProjectCodec.decode(legacy).components.size());
    }

    @Test public void immutableDefinitionsAreSharedButProjectListsAndLookupResultsAreIsolated() {
        Part part = part(); Project p = Project.blank("Library"); p.customParts.add(part);
        Project copy = p.copy(); assertSame(part, copy.part(part.id)); copy.customParts.clear(); assertEquals(1, p.customParts.size());
        assertEquals(Library.all().size() + 1, p.allParts().size());
        assertEquals(Collections.singletonList(part), p.searchParts("gPiO prototype"));
        assertEquals(Collections.singletonList(part), p.searchParts("CUSTOM_gpio"));
        assertSame(Library.get("resistor_axial"), p.part("resistor_axial")); assertNull(p.part("absent"));
        expectUnsupported(() -> p.allParts().clear()); expectUnsupported(() -> p.searchParts("").clear());
        expectUnsupported(() -> part.pins.clear()); expectUnsupported(() -> part.pads.clear());
        expectUnsupported(() -> PartValidator.electricalTypes().clear());
    }

    @Test public void invalidDefinitionsAndImportedNumbersNeverReachTheWorkspace() {
        String encoded = PartCodec.encode(part());
        expectInvalid(() -> PartCodec.decode(encoded.replace("\"version\":1", "\"version\":2")));
        expectInvalid(() -> PartCodec.decode(encoded.replace("\"width\":0.8", "\"width\":1e999")));
        expectInvalid(() -> PartCodec.decode(encoded.replace("\"round\":false", "\"round\":\"false\"")));
        expectInvalid(() -> PartCodec.decode(encoded.replace("\"id\":\"custom_gpio\"", "\"id\":\"resistor_axial\"")));
        expectInvalid(() -> PartCodec.decode(encoded.replace("\"type\":\"passive\"", "\"type\":\"unknown\"")));
        expectInvalid(() -> PartCodec.decode(encoded.replace("\"version\":1", "\"version\":1,\"version\":1")));
        expectInvalid(() -> PartCodec.decode(encoded + " trailing"));
        expectInvalid(() -> PartValidator.validate(new Part("custom_bad", "Bad", "Connector", "J", "", 6, 8,
                Arrays.asList(new Pin("1", "A", "passive", 0, 0), new Pin("1", "B", "passive", 0, 2)),
                Arrays.asList(new Pad("1", 0, 0, 1, 1, 0, true), new Pad("2", 2, 0, 1, 1, 0, true)))));
        expectInvalid(() -> PartValidator.validate(new Part("custom_bad", "Bad", "Connector", "J", "", 6, 8,
                Collections.singletonList(new Pin("1", "A", "passive", Double.NaN, 0)),
                Collections.singletonList(new Pad("1", 0, 0, 1, 1, 0, true)))));
        expectInvalid(() -> PartValidator.validate(new Part("custom_bad", "Bad", "Connector", "J", "", 6, 8,
                Collections.singletonList(new Pin("1", "A", "passive", 0, 0)),
                Collections.singletonList(new Pad("1", 0, 0, 1, 1, 1, true)))));
        List<Pin> manyPins = new ArrayList<>(); List<Pad> manyPads = new ArrayList<>();
        for (int i = 0; i <= PartValidator.MAX_PINS; i++) {
            manyPins.add(new Pin("" + i, "", "passive", -6, i)); manyPads.add(new Pad("" + i, 0, i, 1, 1, 0, true));
        }
        expectInvalid(() -> PartValidator.validate(new Part("custom_huge", "Huge", "Connector", "J", "", 6, 8, manyPins, manyPads)));
        String untrusted = ProjectCodec.encode(customProject()).replace("\"customParts\":", "\"unrecognizedParts\":");
        expectInvalid(() -> ProjectCodec.decode(untrusted));
        Project duplicate = customProject(); duplicate.customParts.add(part()); expectInvalid(() -> ProjectValidator.validate(duplicate));
    }

    @Test public void actualEmbeddedGeometryDrivesConnectivityDrcAndBothExporters() {
        Project p = customProject(); Connectivity.rebuild(p); Component c = p.components.get(0); Part part = p.part(c.libraryId);
        Track routed = new Track(); routed.layer = 1; routed.net = "CUSTOM_SIGNAL"; routed.width = .3;
        routed.points.add(Geometry.padPosition(c, part.pad("A1"))); routed.points.add(Geometry.padPosition(c, part.pad("A2"))); p.tracks.add(routed);
        assertTrue(Connectivity.ratsnest(p).isEmpty());
        for (Issue issue : RulesChecker.check(p)) assertFalse(issue.toString(), "ERROR".equals(issue.severity));
        Map<String, String> packageFiles = ManufacturingExporter.export(p);
        assertTrue(packageFiles.get("BOM.csv").contains("GPIO prototype"));
        assertTrue(packageFiles.get("bottom-copper.gbl").contains("G36*"));
        assertTrue(packageFiles.get("plated-drill.drl").contains("C0.800000"));
        assertTrue(KiCadExporter.pcb(p).contains("PCBCreator:custom_gpio"));
        assertTrue(KiCadExporter.pcb(p).contains("(pinfunction \"PWR\")"));
        assertTrue(KiCadExporter.schematic(p).contains("(symbol \"custom_gpio_1_1\""));
        assertTrue(ManufacturingExporter.svg(p, true).contains("CUSTOM_SIGNAL"));
        // An unrelated copper segment through the embedded pad must produce the same short as on a built-in.
        Track foreign = new Track(); foreign.layer = 1; foreign.net = "FOREIGN";
        Point at = Geometry.padPosition(c, part.pad("A1")); foreign.points.add(new Point(at.x - 1, at.y)); foreign.points.add(new Point(at.x + 1, at.y)); p.tracks.add(foreign);
        assertTrue(RulesChecker.check(p).stream().anyMatch(issue -> issue.code.equals("COPPER_SHORT")));
    }

    @Test public void danglingCustomDefinitionRemovalRollsBackAsOneTransaction() {
        EditorSession session = new EditorSession(customProject());
        expectInvalid(() -> session.edit("Remove used definition", p -> p.customParts.clear()));
        assertEquals(1, session.project().customParts.size()); assertFalse(session.canUndo()); assertFalse(session.isDirty());
        session.edit("Change geometry", p -> {
            Part before = p.customParts.get(0);
            List<Pad> pads = new ArrayList<>(before.pads); Pad changed = pads.get(0);
            pads.set(0, new Pad(changed.number, changed.x, changed.y, 1.1, changed.height, changed.drill, changed.round));
            p.customParts.set(0, new Part(before.id, before.name, before.category, before.prefix, before.defaultValue,
                    before.width, before.height, before.pins, pads));
        });
        assertEquals(1.1, session.project().part("custom_gpio").pad("A1").width, 0);
        assertTrue(session.undo()); assertEquals(.8, session.project().part("custom_gpio").pad("A1").width, 0);
    }

    static Part part() {
        return new Part("custom_gpio", "GPIO prototype", "Connector", "J", "Prototype", 6, 8,
                Arrays.asList(new Pin("A1", "PWR", "passive", -6, 0), new Pin("A2", "RETURN", "passive", 6, 0), new Pin("G", "RESERVED", "no_connect", -6, 2.54)),
                Arrays.asList(new Pad("A1", -2, 0, .8, 1.6, 0, false), new Pad("A2", 2, 0, 1.6, 2.4, .8, true), new Pad("G", 0, 3, 1.2, 1.2, 0, true)));
    }
    static Project customProject() {
        Project p = Project.blank("Embedded library board"); p.customParts.add(part());
        Component c = new Component(); c.libraryId = "custom_gpio"; c.reference = "J1"; c.x = 25; c.y = 25;
        c.rotation = 37; c.bottom = true; c.sx = 25; c.sy = 25; c.schematicRotation = 90; p.components.add(c);
        Wire wire = new Wire(); wire.fromComponent = c.id; wire.fromPin = "A1"; wire.toComponent = c.id; wire.toPin = "A2";
        wire.net = "CUSTOM_SIGNAL"; p.wires.add(wire); return p;
    }
    private static void expectInvalid(Runnable operation) {
        try { operation.run(); fail("Invalid library accepted"); } catch (IllegalArgumentException expected) { }
    }
    private static void expectUnsupported(Runnable operation) {
        try { operation.run(); fail("Mutable library exposed"); } catch (UnsupportedOperationException expected) { }
    }
}
