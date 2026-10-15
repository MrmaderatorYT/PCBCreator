package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.*;

/**
 * Imports preserve electrical identity and physical geometry; unsupported primitives fail
 * explicitly.
 */
public final class KiCadImporterTest {
    @Test
    public void demoImportPreservesEveryNamedPadNetAndRoutedGeometryWithoutInventedWires() {
        Project original = Project.demo();
        KiCadImporter.ImportResult result = KiCadImporter.readPcb(KiCadExporter.pcb(original));
        Project p = result.project;
        assertEquals(60, p.boardWidth, 0);
        assertEquals(40, p.boardHeight, 0);
        assertEquals(3, p.components.size());
        assertEquals(6, p.ports.size());
        assertEquals(3, p.customParts.size());
        assertTrue(p.wires.isEmpty());
        assertFalse(result.notes.isEmpty());
        assertTrue(Connectivity.ratsnest(p).isEmpty());
        for (int i = 0; i < original.components.size(); i++) {
            Component from = original.components.get(i), to = p.components.get(i);
            assertEquals(from.reference, to.reference);
            assertEquals(from.value, to.value);
            assertEquals(from.pinNets, to.pinNets);
            for (Pad pad : original.part(from.libraryId).pads) {
                Point a = Geometry.padPosition(from, pad),
                        b = Geometry.padPosition(to, p.part(to.libraryId).pad(pad.number));
                assertEquals(a.x, b.x, .000001);
                assertEquals(a.y, b.y, .000001);
            }
        }
        assertEquals(7, p.tracks.size());
        String persisted = ProjectCodec.encode(p);
        assertEquals(persisted, ProjectCodec.encode(ProjectCodec.decode(persisted)));
        try {
            result.notes.clear();
            fail();
        } catch (UnsupportedOperationException expected) {
        }
    }

    @Test
    public void arbitraryRotationBottomMirroringMixedPadsAndNpthSurviveReexport() {
        Project original = CustomLibraryTest.customProject();
        Hole hole = new Hole();
        hole.x = 10;
        hole.y = 11;
        hole.diameter = 3.2;
        original.holes.add(hole);
        Via via = new Via();
        via.x = 40;
        via.y = 41;
        via.net = "CUSTOM_SIGNAL";
        original.vias.add(via);
        Connectivity.rebuild(original);
        Project p = KiCadImporter.readPcb(KiCadExporter.pcb(original)).project;
        Component before = original.components.get(0), after = p.components.get(0);
        assertTrue(after.bottom);
        assertEquals(37, after.rotation, 0);
        assertEquals(1, p.holes.size());
        assertEquals(1, p.vias.size());
        assertEquals(10, p.holes.get(0).x, 0);
        assertEquals(11, p.holes.get(0).y, 0);
        assertEquals(3.2, p.holes.get(0).diameter, 0);
        for (Pad pad : original.part(before.libraryId).pads) {
            Pad imported = p.part(after.libraryId).pad(pad.number);
            Point a = Geometry.padPosition(before, pad), b = Geometry.padPosition(after, imported);
            assertEquals(a.x, b.x, 1e-6);
            assertEquals(a.y, b.y, 1e-6);
            assertEquals(pad.width, imported.width, 0);
            assertEquals(pad.height, imported.height, 0);
            assertEquals(pad.drill, imported.drill, 0);
        }
        assertEquals("CUSTOM_SIGNAL", p.vias.get(0).net);
        assertEquals("CUSTOM_SIGNAL", after.pinNets.get("A1"));
        Project twice = KiCadImporter.readPcb(KiCadExporter.pcb(p)).project;
        assertEquals(after.pinNets, twice.components.get(0).pinNets);
        assertEquals(37, twice.components.get(0).rotation, 0);
        assertEquals(3.2, twice.holes.get(0).diameter, 0);
    }

    @Test
    public void nonzeroOutlineOriginTranslatesEveryPhysicalObjectAndReportsIt() {
        String text =
                "(kicad_pcb (version 20221018) (layers (0 \"F.Cu\" signal) (31 \"B.Cu\" signal))"
                    + " (net 0 \"\") (net 1 \"S\") (gr_line (start 100 200) (end 160 200) (layer"
                    + " \"Edge.Cuts\")) (gr_line (start 160 200) (end 160 240) (layer"
                    + " \"Edge.Cuts\")) (gr_line (start 160 240) (end 100 240) (layer"
                    + " \"Edge.Cuts\")) (gr_line (start 100 240) (end 100 200) (layer"
                    + " \"Edge.Cuts\")) (footprint \"Pin\" (layer \"F.Cu\") (at 110 210) (fp_text"
                    + " reference \"J1\" (layer \"F.SilkS\")) (pad \"1\" smd circle (at 0 0) (size"
                    + " 1 1) (layers \"F.Cu\") (net 1 \"S\"))) (segment (start 110 210) (end 130"
                    + " 215) (width 0.3) (layer \"F.Cu\") (net 1)) (via (at 130 215) (size 0.8)"
                    + " (drill 0.4) (layers \"F.Cu\" \"B.Cu\") (net 1)))";
        KiCadImporter.ImportResult result = KiCadImporter.readPcb(text);
        Project p = result.project;
        assertEquals(60, p.boardWidth, 0);
        assertEquals(40, p.boardHeight, 0);
        assertEquals(10, p.components.get(0).x, 0);
        assertEquals(10, p.components.get(0).y, 0);
        assertEquals(new Point(30, 15), p.tracks.get(0).points.get(1));
        assertEquals(30, p.vias.get(0).x, 0);
        assertEquals(15, p.vias.get(0).y, 0);
        assertTrue(result.notes.stream().anyMatch(note -> note.contains("translated")));
    }

    @Test
    public void definitionDeduplicationDoesNotDropDifferentComponentValuesOrSinglePinNets() {
        Project source = Project.blank("Two terminals");
        for (int i = 0; i < 2; i++) {
            Component c = new Component();
            c.libraryId = "resistor_0805";
            c.reference = "R" + (i + 1);
            c.value = i == 0 ? "1k" : "2k";
            c.x = 20 + 20 * i;
            c.y = 20;
            source.components.add(c);
            NetPort port = new NetPort();
            port.componentId = c.id;
            port.pin = "1";
            port.name = i == 0 ? "N$SINGLE" : "B";
            source.ports.add(port);
        }
        Connectivity.rebuild(source);
        Project p = KiCadImporter.readPcb(KiCadExporter.pcb(source)).project;
        assertEquals(1, p.customParts.size());
        assertEquals(2, p.ports.size());
        assertEquals("1k", p.components.get(0).value);
        assertEquals("2k", p.components.get(1).value);
        assertEquals("N$SINGLE", p.components.get(0).pinNets.get("1"));
        assertEquals("B", p.components.get(1).pinNets.get("1"));
    }

    @Test
    public void unsupportedGeometryAndContradictoryNetCodesFailWithUsefulDiagnostics() {
        String text = KiCadExporter.pcb(Project.demo());
        reject(text.replace("thru_hole circle", "thru_hole roundrect"), "shape");
        reject(text.replace("(drill 1)", "(drill oval 1 1.2)"), "Slotted");
        reject(
                text.replace("(31 \"B.Cu\" signal)", "(1 \"In1.Cu\" signal) (31 \"B.Cu\" signal)"),
                "Copper layer count");
        reject(text.replace("(net 0 \"\")", "(net 0 \"\") (net 0 \"\")"), "Duplicate");
        reject(text.replace("(net 1 \"GND\")", "(net 1.0 \"GND\")"), "integer");
        reject(text.replace("(net 1 \"GND\")", "(net 1 \"GND\") (net 4 \"GND\")"), "Duplicate");
        reject(text.replace("(width 0.5)", "(width NaN)"), "finite");
        reject(
                text.replace("(net 3 \"VCC\")", "(net 3 \"VCC\") (zone (net 3) (layer \"F.Cu\"))"),
                "zones");
        reject(
                text.replace(
                        "(paper \"A4\")", "(paper \"A4\") (arc (start 1 1) (mid 2 2) (end 3 1))"),
                "primitive");
        reject(text.replace("(pad \"2\" thru_hole", "(pad \"1\" thru_hole"), "same pin number");
        reject(
                text.replace("(net 3 \"VCC\") (pinfunction", "(net 99 \"VCC\") (pinfunction"),
                "undefined");
        reject(text + " junk", "Trailing");
        reject(text.replace("(paper \"A4\")", "(paper \"A4\") garbage"), "bare");
    }

    @Test
    public void parserDepthStringAndUtf8BudgetsFailBeforeProducingAnyDocument() {
        reject("(".repeat(66) + "x" + ")".repeat(66), "nesting");
        reject("(kicad_pcb \"" + "x".repeat(65537) + "\")", "string too long");
        reject("А".repeat(4 * 1024 * 1024 + 1), "UTF-8");
        reject("(kicad_pcb \"broken\\x\")", "escape");
        reject("(kicad_pcb \"\ud800\")", "Unicode");
    }

    @Test
    public void reconstructedOutlineRejectsDuplicateSidesGapsAndOverlappingContours() {
        String prefix =
                "(kicad_pcb (version 20221018) (layers (0 \"F.Cu\" signal) (31 \"B.Cu\" signal))"
                    + " (net 0 \"\") ";
        String top = "(gr_line (start 0 0) (end 60 0) (layer \"Edge.Cuts\")) ";
        String bottom = "(gr_line (start 60 40) (end 0 40) (layer \"Edge.Cuts\")) ";
        reject(prefix + top + top + bottom + bottom + ")", "Duplicate");
        String rectangle =
                prefix
                        + top
                        + "(gr_line (start 60 0) (end 60 40) (layer \"Edge.Cuts\")) "
                        + bottom
                        + "(gr_line (start 0 40) (end 0 0) (layer \"Edge.Cuts\")))";
        reject(rectangle.replace("(end 0 0)", "(end 0 1)"), "Closed");
        reject(rectangle.replace("(end 60 0)", "(end 60 1)"), "Closed");
        reject(
                rectangle.replace(
                        "(net 0 \"\")",
                        "(net 0 \"\") (gr_rect (start 0 0) (end 60 40) (layer \"Edge.Cuts\"))"),
                "Cutout");
    }

    @Test
    public void reconstructedOutlineTreatsSignedZeroAsTheSameCornerAndAcceptsReversedRectangle() {
        String source =
                "(kicad_pcb (version 20221018) (layers (0 \"F.Cu\" signal) (31 \"B.Cu\" signal))"
                    + " (net 0 \"\") (gr_line (start -0.0 0) (end 60 -0.0) (layer \"Edge.Cuts\"))"
                    + " (gr_line (start 60 0) (end 60 40) (layer \"Edge.Cuts\")) (gr_line (start 60"
                    + " 40) (end 0 40) (layer \"Edge.Cuts\")) (gr_line (start 0 40) (end 0 0)"
                    + " (layer \"Edge.Cuts\")))";
        Project p = KiCadImporter.readPcb(source).project;
        assertEquals(60, p.boardWidth, 0);
        assertEquals(40, p.boardHeight, 0);
        p =
                KiCadImporter.readPcb(
                                "(kicad_pcb (version 20221018) (layers (0 \"F.Cu\" signal) (31"
                                    + " \"B.Cu\" signal)) (net 0 \"\") (gr_rect (start 60 40) (end"
                                    + " -0.0 0) (layer \"Edge.Cuts\")))")
                        .project;
        assertEquals(60, p.boardWidth, 0);
        assertEquals(40, p.boardHeight, 0);
    }

    @Test
    public void kicadNineRenumberedCopperLayersPreserveTheSameBoardGeometryAndNets() {
        Project original = Project.demo();
        String legacy = KiCadExporter.pcb(original);
        // The relevant format-9 copper IDs are F.Cu=0/B.Cu=2; technical layer IDs are disjoint.
        String modern =
                legacy.replace("(version 20221018)", "(version 20241229)")
                        .replace("(31 \"B.Cu\" signal)", "(2 \"B.Cu\" signal)");
        Project oldImport = KiCadImporter.readPcb(legacy).project,
                newImport = KiCadImporter.readPcb(modern).project;
        assertEquals(oldImport.boardWidth, newImport.boardWidth, 0);
        assertEquals(oldImport.boardHeight, newImport.boardHeight, 0);
        assertEquals(oldImport.tracks.size(), newImport.tracks.size());
        for (int i = 0; i < oldImport.components.size(); i++) {
            Component a = oldImport.components.get(i), b = newImport.components.get(i);
            assertEquals(a.pinNets, b.pinNets);
            assertEquals(a.x, b.x, 0);
            assertEquals(a.y, b.y, 0);
        }
        assertTrue(Connectivity.ratsnest(newImport).isEmpty());
        reject(
                modern.replace("(2 \"B.Cu\" signal)", "(4 \"In1.Cu\" signal) (2 \"B.Cu\" signal)"),
                "Copper layer count");
        reject(modern.replace("(2 \"B.Cu\" signal)", "(4 \"B.Cu\" signal)"), "contradicts");
        reject(modern.replace("(2 \"B.Cu\" signal)", "(2 \"B.Cu\" user)"), "user");
        reject(
                modern.replace("(2 \"B.Cu\" signal)", "(2 \"B.Cu\" signal) (31 \"B.Cu\" signal)"),
                "Duplicate");
    }

    private static void reject(String source, String expected) {
        try {
            KiCadImporter.readPcb(source);
            fail("Unsupported input accepted");
        } catch (IllegalArgumentException error) {
            assertTrue(error.getMessage(), error.getMessage().contains(expected));
        }
    }
}
