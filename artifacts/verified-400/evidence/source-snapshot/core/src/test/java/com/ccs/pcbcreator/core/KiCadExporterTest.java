package com.ccs.pcbcreator.core;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

/** Checks the exported design contract through a separate s-expression reader. */
public final class KiCadExporterTest {
    @Test public void allFootprintsPreservePadPositionsShapesAndLayersAtBothSides() {
        Project p = Project.blank("All nominal footprints");
        p.boardWidth = 3000; p.boardHeight = 3000;
        int number = 0;
        for (Part part : Library.all()) {
            for (boolean bottom : new boolean[]{false, true}) {
                for (double rotation : new double[]{0, 37.5, 90, 180, 270}) {
                    Component c = new Component();
                    c.libraryId = part.id; c.reference = "P" + (++number);
                    c.x = 50 + number % 20 * 100; c.y = 50 + number / 20 * 100;
                    c.bottom = bottom; c.rotation = rotation;
                    p.components.add(c);
                }
            }
        }
        Node board = parse(KiCadExporter.pcb(p));
        List<Node> footprints = board.children("footprint");
        assertEquals(p.components.size(), footprints.size());
        for (int i = 0; i < footprints.size(); i++) {
            Node fp = footprints.get(i); Component c = p.components.get(i);
            Part part = Library.get(c.libraryId);
            assertEquals("PCBCreator:" + part.id, fp.atom(1));
            assertEquals(c.bottom ? "B.Cu" : "F.Cu", fp.child("layer").atom(1));
            assertEquals(part.pads.size(), fp.children("pad").size());
            double radians = Math.toRadians(fp.child("at").number(3));
            for (Node padNode : fp.children("pad")) {
                Pad pad = part.pad(padNode.atom(1)); assertNotNull(pad);
                Node at = padNode.child("at");
                // KiCad rotations are positive counterclockwise, while board Y points down.
                double x = c.x + at.number(1) * Math.cos(radians) + at.number(2) * Math.sin(radians);
                double y = c.y - at.number(1) * Math.sin(radians) + at.number(2) * Math.cos(radians);
                Point expected = Geometry.padPosition(c, pad);
                assertEquals(c.reference + "." + pad.number + " x", expected.x, x, 0.000002);
                assertEquals(c.reference + "." + pad.number + " y", expected.y, y, 0.000002);
                assertEquals(fp.child("at").number(3), at.number(3), 0);
                assertEquals(pad.width, padNode.child("size").number(1), 0.000001);
                assertEquals(pad.height, padNode.child("size").number(2), 0.000001);
                assertEquals(pad.drill > 0 ? "thru_hole" : "smd", padNode.atom(2));
                assertEquals(pad.round ? (pad.width == pad.height ? "circle" : "oval") : "rect", padNode.atom(3));
                if (pad.drill > 0) {
                    assertEquals(pad.drill, padNode.child("drill").number(1), 0.000001);
                    assertEquals(Arrays.asList("layers", "*.Cu", "*.Mask"), padNode.child("layers").items);
                } else {
                    assertNull(padNode.optional("drill"));
                    String side = c.bottom ? "B" : "F";
                    assertEquals(Arrays.asList("layers", side + ".Cu", side + ".Paste", side + ".Mask"), padNode.child("layers").items);
                }
                assertEquals(0, padNode.child("net").number(1), 0);
                assertEquals("", padNode.child("net").atom(2));
                assertEquals(part.pin(pad.number).name, padNode.child("pinfunction").atom(1));
            }
        }
    }

    @Test public void pairedDemoFilesKeepCanonicalNetNamesAndStableComponentIdentities() {
        Project p = Project.demo();
        Node board = parse(KiCadExporter.pcb(p)), sch = parse(KiCadExporter.schematic(p));
        Map<Integer, String> nets = new HashMap<>();
        for (Node net : board.children("net")) nets.put((int) net.number(1), net.atom(2));
        assertEquals(new HashSet<>(Arrays.asList("", "VCC", "LED", "GND")), new HashSet<>(nets.values()));
        List<Node> symbols = sch.children("symbol");
        assertEquals(3, symbols.size()); assertEquals(3, sch.child("lib_symbols").children("symbol").size());
        Map<String, String> pinLabels = new HashMap<>();
        for (Node label : sch.children("global_label")) {
            Node at = label.child("at"); pinLabels.put(at.atom(1) + "," + at.atom(2), label.atom(1));
        }
        for (int i = 0; i < p.components.size(); i++) {
            Component c = p.components.get(i); Node fp = board.children("footprint").get(i), symbol = symbols.get(i);
            assertEquals(fp.child("tstamp").atom(1), symbol.child("uuid").atom(1));
            assertTrue(fp.child("path").atom(1).endsWith("/" + symbol.child("uuid").atom(1)));
            for (Node pad : fp.children("pad")) {
                String name = c.pinNets.get(pad.atom(1));
                assertEquals(name, pad.child("net").atom(2));
                assertEquals(name, nets.get((int) pad.child("net").number(1)));
                Point at = Geometry.pinPosition(c, Library.get(c.libraryId).pin(pad.atom(1)));
                String matching = null;
                for (Node label : sch.children("global_label"))
                    if (Math.abs(label.child("at").number(1) - at.x) < .0001 && Math.abs(label.child("at").number(2) - at.y) < .0001)
                        matching = label.atom(1);
                assertEquals(c.reference + "." + pad.atom(1), name, matching);
            }
        }
        for (Node wire : sch.children("wire")) {
            List<Node> points = wire.child("pts").children("xy");
            assertEquals(2, points.size());
            assertTrue("Demo schematic wires must remain orthogonal", points.get(0).number(1) == points.get(1).number(1)
                    || points.get(0).number(2) == points.get(1).number(2));
        }
        assertEquals(6, pinLabels.size());
        assertEquals(KiCadExporter.pcb(p), KiCadExporter.pcb(p));
        assertEquals(KiCadExporter.schematic(p), KiCadExporter.schematic(p));
    }

    @Test public void tracksViasLabelsZonesAndOutlineHaveActualNativeMeaning() {
        Project p = Project.demo();
        Track track = new Track(); track.layer = 1; track.net = "GND"; track.width = .37;
        track.points.addAll(Arrays.asList(new Point(2, 3), new Point(4, 5), new Point(8, 6))); p.tracks.add(track);
        Via via = new Via(); via.x = 8; via.y = 6; via.net = "GND"; via.diameter = .8; via.drill = .4; p.vias.add(via);
        Label label = new Label(); label.text = "Плата \"A\" \\rev\n2"; label.x = 20; label.y = 22; label.layer = 3; p.labels.add(label);
        Zone zone = new Zone(); zone.layer = 1; zone.net = "GND";
        zone.points.addAll(Arrays.asList(new Point(1, 1), new Point(58, 1), new Point(58, 38), new Point(1, 38))); p.zones.add(zone);
        Node board = parse(KiCadExporter.pcb(p));
        List<Node> segments = board.children("segment");
        assertEquals(9, segments.size());
        for (Node segment : segments.subList(7, 9)) {
            assertEquals("B.Cu", segment.child("layer").atom(1)); assertEquals(.37, segment.child("width").number(1), 0);
        }
        Node emittedVia = board.child("via");
        assertEquals(Arrays.asList("layers", "F.Cu", "B.Cu"), emittedVia.child("layers").items);
        assertEquals(.8, emittedVia.child("size").number(1), 0); assertEquals(.4, emittedVia.child("drill").number(1), 0);
        Node text = board.child("gr_text");
        assertEquals(label.text, text.atom(1)); assertEquals("B.SilkS", text.child("layer").atom(1));
        assertEquals("mirror", text.child("effects").child("justify").atom(1));
        Node emittedZone = board.child("zone");
        assertEquals("GND", emittedZone.child("net_name").atom(1)); assertEquals("B.Cu", emittedZone.child("layer").atom(1));
        assertEquals(4, emittedZone.child("polygon").child("pts").children("xy").size());
        assertNull("Zones intentionally require KiCad refill before fabrication", emittedZone.optional("filled_polygon"));
        assertEquals(p.rules.clearance, emittedZone.child("connect_pads").child("clearance").number(1), 0);
        Node outline = board.child("gr_rect"); assertEquals("Edge.Cuts", outline.child("layer").atom(1));
        assertEquals(60, outline.child("end").number(1), 0); assertEquals(40, outline.child("end").number(2), 0);
    }

    @Test public void mechanicalHolesAreNativeNonPlatedPadsWithoutElectricalNets() {
        Project p = Project.blank("Mechanical fixture"); Hole hole = new Hole();
        hole.x = 12.345678; hole.y = 30; hole.diameter = 3.2; p.holes.add(hole);
        Node board = parse(KiCadExporter.pcb(p)), footprint = board.child("footprint"), pad = footprint.child("pad");
        assertEquals("PCBCreator:NPTH", footprint.atom(1)); assertNull(footprint.optional("path"));
        assertEquals(hole.x, footprint.child("at").number(1), 0);
        assertEquals(hole.y, footprint.child("at").number(2), 0);
        assertEquals("np_thru_hole", pad.atom(2)); assertEquals("", pad.atom(1));
        assertEquals(3.2, pad.child("drill").number(1), 0);
        assertEquals(3.2, pad.child("size").number(1), 0);
        assertNull(pad.optional("net")); assertEquals(0, parse(KiCadExporter.schematic(p)).children("symbol").size());
    }

    @Test public void allSchematicLibrariesAreEmbeddedWithRealPinNamesAndNumbers() {
        Project p = Project.blank("Self-contained symbols"); int i = 0;
        for (Part part : Library.all()) {
            Component c = new Component(); c.libraryId = part.id; c.reference = "U" + (++i);
            c.sx = 60 + i % 10 * 80; c.sy = 60 + i / 10 * 80; c.schematicRotation = i % 4 * 90;
            p.components.add(c);
        }
        Node sch = parse(KiCadExporter.schematic(p));
        assertEquals(Library.all().size(), sch.child("lib_symbols").children("symbol").size());
        for (Node lib : sch.child("lib_symbols").children("symbol")) {
            Part part = Library.get(lib.atom(1).substring("PCBCreator:".length()));
            Node pins = lib.children("symbol").get(1); assertEquals(part.pins.size(), pins.children("pin").size());
            for (Node pin : pins.children("pin")) {
                Pin expected = part.pin(pin.child("number").atom(1)); assertNotNull(expected);
                assertEquals(expected.name, pin.child("name").atom(1)); assertEquals(expected.type, pin.atom(1));
                assertEquals(expected.x, pin.child("at").number(1), .00005); assertEquals(-expected.y, pin.child("at").number(2), .00005);
                assertEquals(expected.x < 0 ? 0 : 180, pin.child("at").number(3), 0);
            }
        }
    }

    @Test public void schematicRefusesGeometricForeignNetContactsAndAmbiguousOverlaps() {
        Project p = Project.demo(); Wire ground = p.wires.get(2);
        ground.points.add(1, Geometry.pinPosition(p.components.get(1), Library.get("resistor_axial").pin("1")));
        expectRejected(() -> KiCadExporter.schematic(p), "different net");
        Project overlapped = Project.blank("Ambiguous symbols");
        Component a = new Component(); Component b = new Component(); b.reference = "R2";
        overlapped.components.add(a); overlapped.components.add(b);
        expectRejected(() -> KiCadExporter.schematic(overlapped), "same KiCad schematic position");
    }

    @Test public void exportersRejectUnsupportedSemanticsAndNeverMutateTheirSource() {
        Project p = Project.demo(); String before = ProjectCodec.encode(p);
        p.wires.get(0).points.clear();
        KiCadExporter.schematic(p); assertTrue(p.wires.get(0).points.isEmpty());
        p = ProjectCodec.decode(before); p.copperLayers = 4;
        final Project multilayer = p; expectRejected(() -> KiCadExporter.pcb(multilayer), "explicit physical stack");
        p = Project.demo(); p.components.get(0).schematicRotation = 45;
        final Project rotated = p; expectRejected(() -> KiCadExporter.schematic(rotated), "quarter-turn");
        p = Project.demo(); p.wires.get(0).net = "DATA[0]";
        final Project bus = p; expectRejected(() -> KiCadExporter.schematic(bus), "bus syntax");
        p = Project.demo(); Wire shortWire = new Wire();
        shortWire.fromComponent = p.components.get(0).id; shortWire.fromPin = "1";
        shortWire.toComponent = p.components.get(0).id; shortWire.toPin = "2"; p.wires.add(shortWire);
        final Project conflicting = p; expectRejected(() -> KiCadExporter.pcb(conflicting), "conflicting net names");
    }

    private static void expectRejected(Runnable operation, String message) {
        try { operation.run(); fail("Unsupported export accepted"); }
        catch (IllegalArgumentException expected) { assertTrue(expected.getMessage(), expected.getMessage().contains(message)); }
    }

    private static final class Node {
        final List<Object> items = new ArrayList<>();
        String atom(int index) { return (String) items.get(index); }
        double number(int index) { return Double.parseDouble(atom(index)); }
        List<Node> children(String name) {
            List<Node> result = new ArrayList<>();
            for (Object value : items) if (value instanceof Node && ((Node) value).atom(0).equals(name)) result.add((Node) value);
            return result;
        }
        Node optional(String name) { List<Node> values = children(name); return values.isEmpty() ? null : values.get(0); }
        Node child(String name) { Node node = optional(name); assertNotNull("Missing s-expression " + name, node); return node; }
    }

    private static Node parse(String source) {
        Reader reader = new Reader(source); Node node = reader.node(); reader.space();
        assertEquals("Trailing s-expression tokens", source.length(), reader.position); return node;
    }

    /** Deliberately independent from the exporter; quotes and nested lists have separate code paths. */
    private static final class Reader {
        final String source; int position;
        Reader(String source) { this.source = source; }
        void space() { while (position < source.length() && Character.isWhitespace(source.charAt(position))) position++; }
        Node node() {
            space(); assertEquals('(', source.charAt(position++)); Node out = new Node();
            while (true) {
                space(); char c = source.charAt(position);
                if (c == ')') { position++; return out; }
                if (c == '(') out.items.add(node()); else out.items.add(atom());
            }
        }
        String atom() {
            if (source.charAt(position) != '"') {
                int start = position;
                while (position < source.length() && !Character.isWhitespace(source.charAt(position)) && source.charAt(position) != ')') position++;
                return source.substring(start, position);
            }
            position++; StringBuilder out = new StringBuilder();
            while (source.charAt(position) != '"') {
                char c = source.charAt(position++);
                if (c == '\\') {
                    c = source.charAt(position++);
                    if (c == 'n') c = '\n'; else if (c == 'r') c = '\r'; else if (c == 't') c = '\t';
                }
                out.append(c);
            }
            position++; return out.toString();
        }
    }
}
