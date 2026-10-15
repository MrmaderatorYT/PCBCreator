package com.ccs.pcbcreator.core;

import java.util.List;
import java.util.Objects;

/**
 * Exact document-content comparison and conservative retained-heap estimation. Comparison does not
 * serialize, allocate a second object graph, or trust hash equality. Modification time is metadata;
 * list order is significant, map order is not. This helper must be extended whenever the model adds
 * a content field.
 */
public final class ProjectContent {
    static final long MAX_SERIALIZED_BYTES = 8L * 1024 * 1024;

    private ProjectContent() {}

    /** Exact semantic equality for revision-bound UI proposals; modification time is metadata. */
    public static boolean matches(Project first, Project second) {
        return same(first, second);
    }

    static boolean same(Project a, Project b) {
        if (a == b) return true;
        if (a == null
                || b == null
                || !s(a.id, b.id)
                || !s(a.name, b.name)
                || !d(a.boardWidth, b.boardWidth)
                || !d(a.boardHeight, b.boardHeight)
                || a.copperLayers != b.copperLayers
                || !rules(a.rules, b.rules)
                || !a.netConflicts.equals(b.netConflicts)
                || !BusContent.same(a,b)||!PairContent.same(a, b)) return false;
        if (!stack(a.stackup, b.stackup)
                || a.netClasses.size() != b.netClasses.size()
                || !a.netClassAssignments.equals(b.netClassAssignments)) return false;
        for (int i = 0; i < a.netClasses.size(); i++) {
            NetClass x = a.netClasses.get(i), y = b.netClasses.get(i);
            if (!s(x.id, y.id) || !s(x.name, y.name) || !rules(x.rules, y.rules)) return false;
        }
        if (!points(a.outline, b.outline) || a.cutouts.size() != b.cutouts.size()) return false;
        for (int i = 0; i < a.cutouts.size(); i++) {
            BoardCutout x = a.cutouts.get(i), y = b.cutouts.get(i);
            if (!s(x.id, y.id) || !points(x.points, y.points)) return false;
        }
        if (a.sheets.size() != b.sheets.size()
                || a.junctions.size() != b.junctions.size()
                || a.hierarchicalPorts.size() != b.hierarchicalPorts.size()
                || a.customParts.size() != b.customParts.size()
                || a.components.size() != b.components.size()
                || a.ports.size() != b.ports.size()
                || a.wires.size() != b.wires.size()
                || a.tracks.size() != b.tracks.size()
                || a.vias.size() != b.vias.size()
                || a.holes.size() != b.holes.size()
                || a.labels.size() != b.labels.size()
                || a.zones.size() != b.zones.size()) return false;
        for (int i = 0; i < a.sheets.size(); i++) {
            SchematicSheet x = a.sheets.get(i), y = b.sheets.get(i);
            if (!s(x.id, y.id) || !s(x.name, y.name) || !s(x.parentId, y.parentId)) return false;
        }
        for (int i = 0; i < a.junctions.size(); i++) {
            Junction x = a.junctions.get(i), y = b.junctions.get(i);
            if (!s(x.id, y.id)
                    || !s(x.sheetId, y.sheetId)
                    || !s(x.net, y.net)
                    || !d(x.x, y.x)
                    || !d(x.y, y.y)) return false;
        }
        for (int i = 0; i < a.hierarchicalPorts.size(); i++) {
            HierarchicalPort x = a.hierarchicalPorts.get(i), y = b.hierarchicalPorts.get(i);
            if (!s(x.id, y.id)
                    || !s(x.name, y.name)
                    || !s(x.parentSheetId, y.parentSheetId)
                    || !s(x.childSheetId, y.childSheetId)
                    || !s(x.parentComponent, y.parentComponent)
                    || !s(x.parentPin, y.parentPin)
                    || !s(x.parentJunction, y.parentJunction)
                    || !s(x.childComponent, y.childComponent)
                    || !s(x.childPin, y.childPin)
                    || !s(x.childJunction, y.childJunction)
                    || !s(x.direction, y.direction)) return false;
        }
        for (int i = 0; i < a.customParts.size(); i++)
            if (!part(a.customParts.get(i), b.customParts.get(i))) return false;
        for (int i = 0; i < a.components.size(); i++) {
            Component x = a.components.get(i), y = b.components.get(i);
            if (!s(x.id, y.id)
                    || !s(x.sheetId, y.sheetId)
                    || !s(x.libraryId, y.libraryId)
                    || !s(x.reference, y.reference)
                    || !s(x.value, y.value)
                    || !d(x.sx, y.sx)
                    || !d(x.sy, y.sy)
                    || !d(x.x, y.x)
                    || !d(x.y, y.y)
                    || !d(x.rotation, y.rotation)
                    || !d(x.schematicRotation, y.schematicRotation)
                    || x.bottom != y.bottom
                    || x.locked != y.locked
                    || !x.pinNets.equals(y.pinNets)) return false;
        }
        for (int i = 0; i < a.wires.size(); i++) {
            Wire x = a.wires.get(i), y = b.wires.get(i);
            if (!s(x.id, y.id)
                    || !s(x.sheetId, y.sheetId)
                    || !s(x.fromJunction, y.fromJunction)
                    || !s(x.toJunction, y.toJunction)
                    || !s(x.fromComponent, y.fromComponent)
                    || !s(x.fromPin, y.fromPin)
                    || !s(x.toComponent, y.toComponent)
                    || !s(x.toPin, y.toPin)
                    || !s(x.net, y.net)
                    || !points(x.points, y.points)) return false;
        }
        for (int i = 0; i < a.tracks.size(); i++) {
            Track x = a.tracks.get(i), y = b.tracks.get(i);
            if (!s(x.id, y.id)
                    || !s(x.net, y.net)
                    || x.layer != y.layer
                    || !d(x.width, y.width)
                    || !points(x.points, y.points)) return false;
        }
        for (int i = 0; i < a.vias.size(); i++) {
            Via x = a.vias.get(i), y = b.vias.get(i);
            if (!s(x.id, y.id)
                    || !s(x.net, y.net)
                    || !d(x.x, y.x)
                    || !d(x.y, y.y)
                    || !d(x.diameter, y.diameter)
                    || !d(x.drill, y.drill)) return false;
        }
        for (int i = 0; i < a.labels.size(); i++) {
            Label x = a.labels.get(i), y = b.labels.get(i);
            if (!s(x.id, y.id)
                    || !s(x.text, y.text)
                    || !d(x.x, y.x)
                    || !d(x.y, y.y)
                    || !d(x.size, y.size)
                    || x.layer != y.layer) return false;
        }
        for (int i = 0; i < a.holes.size(); i++) {
            Hole x = a.holes.get(i), y = b.holes.get(i);
            if (!s(x.id, y.id) || !d(x.x, y.x) || !d(x.y, y.y) || !d(x.diameter, y.diameter))
                return false;
        }
        for (int i = 0; i < a.ports.size(); i++) {
            NetPort x = a.ports.get(i), y = b.ports.get(i);
            if (!s(x.id, y.id)
                    || !s(x.sheetId, y.sheetId)
                    || !s(x.scope, y.scope)
                    || !s(x.junctionId, y.junctionId)
                    || !s(x.componentId, y.componentId)
                    || !s(x.pin, y.pin)
                    || !s(x.name, y.name)) return false;
        }
        for (int i = 0; i < a.zones.size(); i++) {
            Zone x = a.zones.get(i), y = b.zones.get(i);
            if (!s(x.id, y.id)
                    || !s(x.net, y.net)
                    || x.layer != y.layer
                    || x.connectionMode != y.connectionMode
                    || !d(x.thermalGap, y.thermalGap)
                    || !d(x.thermalSpokeWidth, y.thermalSpokeWidth)
                    || !d(x.thermalAngle, y.thermalAngle)
                    || x.thermalMinSpokes != y.thermalMinSpokes
                    || !points(x.points, y.points)) return false;
        }
        return AssemblyContent.same(a, b);
    }

    private static boolean stack(LayerStack a, LayerStack b) {
        if (a == b) return true;
        if (a == null
                || b == null
                || a.copper.size() != b.copper.size()
                || a.dielectric.size() != b.dielectric.size()) return false;
        for (int i = 0; i < a.copper.size(); i++) {
            CopperLayer x = a.copper.get(i), y = b.copper.get(i);
            if (x.id != y.id || !s(x.name, y.name) || !d(x.thickness, y.thickness)) return false;
        }
        for (int i = 0; i < a.dielectric.size(); i++) {
            DielectricLayer x = a.dielectric.get(i), y = b.dielectric.get(i);
            if (x.type != y.type
                    || !s(x.material, y.material)
                    || !d(x.thickness, y.thickness)
                    || !d(x.epsilonR, y.epsilonR)
                    || !d(x.lossTangent, y.lossTangent)) return false;
        }
        return true;
    }

    private static boolean rules(Rules a, Rules b) {
        return a == b
                || a != null
                        && b != null
                        && d(a.clearance, b.clearance)
                        && d(a.minTrack, b.minTrack)
                        && d(a.minDrill, b.minDrill)
                        && d(a.edgeClearance, b.edgeClearance);
    }

    private static boolean part(Part a, Part b) {
        if (a == b) return true;
        if (a == null
                || b == null
                || !s(a.id, b.id)
                || !s(a.name, b.name)
                || !s(a.category, b.category)
                || !s(a.prefix, b.prefix)
                || !s(a.defaultValue, b.defaultValue)
                || !d(a.width, b.width)
                || !d(a.height, b.height)
                || a.pins.size() != b.pins.size()
                || a.pads.size() != b.pads.size()) return false;
        for (int i = 0; i < a.pins.size(); i++) {
            Pin x = a.pins.get(i), y = b.pins.get(i);
            if (x != y
                    && (!s(x.number, y.number)
                            || !s(x.name, y.name)
                            || !s(x.type, y.type)
                            || !d(x.x, y.x)
                            || !d(x.y, y.y))) return false;
        }
        for (int i = 0; i < a.pads.size(); i++) {
            Pad x = a.pads.get(i), y = b.pads.get(i);
            if (x != y
                    && (!s(x.number, y.number)
                            || !d(x.x, y.x)
                            || !d(x.y, y.y)
                            || !d(x.width, y.width)
                            || !d(x.height, y.height)
                            || !d(x.drill, y.drill)
                            || x.round != y.round)) return false;
        }
        return true;
    }

    private static boolean points(List<Point> a, List<Point> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Point x = a.get(i), y = b.get(i);
            if (x != y && (!d(x.x, y.x) || !d(x.y, y.y))) return false;
        }
        return true;
    }

    private static boolean s(String a, String b) {
        return Objects.equals(a, b);
    }

    private static boolean d(double a, double b) {
        return Double.doubleToLongBits(a) == Double.doubleToLongBits(b);
    }

    /**
     * Deliberately overcounts shared immutable strings/points and allows generous 64-bit object
     * headers, references, ArrayList capacity and hash-map entries. It is a deterministic budget
     * estimate, not a VM instrumentation claim.
     */
    public static long estimatedHeapBytes(Project p) {
        long bytes =
                288
                        + 80
                        + stringBytes(p.id)
                        + stringBytes(p.name)
                        + pointBytes(p.outline)
                        + listBytes(p.cutouts.size());
        bytes += layerRulesHeap(p);
        for (BoardCutout cutout : p.cutouts)
            bytes += 80 + stringBytes(cutout.id) + pointBytes(cutout.points);
        bytes +=
                listBytes(p.sheets.size())
                        + listBytes(p.junctions.size())
                        + listBytes(p.hierarchicalPorts.size())
                        + listBytes(p.customParts.size())
                        + listBytes(p.components.size())
                        + listBytes(p.ports.size())
                        + listBytes(p.wires.size())
                        + listBytes(p.tracks.size())
                        + listBytes(p.vias.size())
                        + listBytes(p.holes.size())
                        + listBytes(p.labels.size())
                        + listBytes(p.zones.size())
                        + listBytes(p.netConflicts.size());
        for (SchematicSheet sheet : p.sheets)
            bytes +=
                    112
                            + stringBytes(sheet.id)
                            + stringBytes(sheet.name)
                            + stringBytes(sheet.parentId);
        for (Junction junction : p.junctions)
            bytes +=
                    112
                            + stringBytes(junction.id)
                            + stringBytes(junction.sheetId)
                            + stringBytes(junction.net);
        for (HierarchicalPort port : p.hierarchicalPorts) bytes += 160 + hierarchicalHeap(port);
        for (Part part : p.customParts) {
            bytes +=
                    112
                            + stringBytes(part.id)
                            + stringBytes(part.name)
                            + stringBytes(part.category)
                            + stringBytes(part.prefix)
                            + stringBytes(part.defaultValue)
                            + listBytes(part.pins.size())
                            + listBytes(part.pads.size());
            for (Pin pin : part.pins)
                bytes +=
                        96
                                + stringBytes(pin.number)
                                + stringBytes(pin.name)
                                + stringBytes(pin.type);
            for (Pad pad : part.pads) bytes += 112 + stringBytes(pad.number);
        }
        for (Component c : p.components) {
            bytes +=
                    192
                            + 80
                            + stringBytes(c.sheetId)
                            + stringBytes(c.id)
                            + stringBytes(c.libraryId)
                            + stringBytes(c.reference)
                            + stringBytes(c.value);
            for (java.util.Map.Entry<String, String> net : c.pinNets.entrySet())
                bytes += 112 + stringBytes(net.getKey()) + stringBytes(net.getValue());
        }
        for (Wire w : p.wires)
            bytes +=
                    160
                            + stringBytes(w.sheetId)
                            + stringBytes(w.fromJunction)
                            + stringBytes(w.toJunction)
                            + stringBytes(w.id)
                            + stringBytes(w.fromComponent)
                            + stringBytes(w.fromPin)
                            + stringBytes(w.toComponent)
                            + stringBytes(w.toPin)
                            + stringBytes(w.net)
                            + pointBytes(w.points);
        for (Track t : p.tracks)
            bytes += 112 + stringBytes(t.id) + stringBytes(t.net) + pointBytes(t.points);
        for (Via v : p.vias) bytes += 112 + stringBytes(v.id) + stringBytes(v.net);
        for (Hole h : p.holes) bytes += 96 + stringBytes(h.id);
        for (NetPort port : p.ports)
            bytes +=
                    112
                            + stringBytes(port.sheetId)
                            + stringBytes(port.junctionId)
                            + stringBytes(port.scope)
                            + stringBytes(port.id)
                            + stringBytes(port.componentId)
                            + stringBytes(port.pin)
                            + stringBytes(port.name);
        for (Label l : p.labels) bytes += 96 + stringBytes(l.id) + stringBytes(l.text);
        for (Zone z : p.zones)
            bytes += 144 + stringBytes(z.id) + stringBytes(z.net) + pointBytes(z.points);
        for (String conflict : p.netConflicts) bytes += stringBytes(conflict);
        return bytes + PairContent.heap(p)+BusContent.heap(p) + AssemblyContent.heapBytes(p);
    }

    static long stringBytes(String text) {
        return text == null ? 0 : align(48 + 2L * text.length());
    }

    /**
     * Allocation-free upper bound for this codec: an escaped UTF-16 code unit costs at most six
     * ASCII/UTF-8 bytes, finite double pairs at most sixty, and 512 bytes cover the keys,
     * delimiters and non-string scalars per object. A high bound only requests exact serialization;
     * it never rejects content.
     */
    static long serializedUpperBoundBytes(Project p) {
        long bytes = 640 + escaped(p.id) + escaped(p.name) + 60L * p.outline.size();
        bytes += layerRulesSerialized(p);
        for (BoardCutout cutout : p.cutouts)
            bytes += 512 + escaped(cutout.id) + 60L * cutout.points.size();
        for (SchematicSheet sheet : p.sheets)
            bytes += 512 + escaped(sheet.id) + escaped(sheet.name) + escaped(sheet.parentId);
        for (Junction junction : p.junctions)
            bytes += 512 + escaped(junction.id) + escaped(junction.sheetId) + escaped(junction.net);
        for (HierarchicalPort port : p.hierarchicalPorts) bytes += 512 + hierarchicalEscaped(port);
        for (Part part : p.customParts) {
            bytes +=
                    512
                            + escaped(part.id)
                            + escaped(part.name)
                            + escaped(part.category)
                            + escaped(part.prefix)
                            + escaped(part.defaultValue);
            for (Pin pin : part.pins)
                bytes += 512 + escaped(pin.number) + escaped(pin.name) + escaped(pin.type);
            for (Pad pad : part.pads) bytes += 512 + escaped(pad.number);
        }
        for (Component c : p.components) {
            bytes +=
                    512
                            + escaped(c.sheetId)
                            + escaped(c.id)
                            + escaped(c.libraryId)
                            + escaped(c.reference)
                            + escaped(c.value);
            for (java.util.Map.Entry<String, String> net : c.pinNets.entrySet())
                bytes += 32 + escaped(net.getKey()) + escaped(net.getValue());
        }
        for (Wire w : p.wires)
            bytes +=
                    512
                            + escaped(w.sheetId)
                            + escaped(w.fromJunction)
                            + escaped(w.toJunction)
                            + escaped(w.id)
                            + escaped(w.fromComponent)
                            + escaped(w.fromPin)
                            + escaped(w.toComponent)
                            + escaped(w.toPin)
                            + escaped(w.net)
                            + 60L * w.points.size();
        for (Track t : p.tracks)
            bytes += 512 + escaped(t.id) + escaped(t.net) + 60L * t.points.size();
        for (Via v : p.vias) bytes += 512 + escaped(v.id) + escaped(v.net);
        for (Hole h : p.holes) bytes += 512 + escaped(h.id);
        for (NetPort port : p.ports)
            bytes +=
                    512
                            + escaped(port.sheetId)
                            + escaped(port.junctionId)
                            + escaped(port.scope)
                            + escaped(port.id)
                            + escaped(port.componentId)
                            + escaped(port.pin)
                            + escaped(port.name);
        for (Label l : p.labels) bytes += 512 + escaped(l.id) + escaped(l.text);
        for (Zone z : p.zones)
            bytes += 768 + escaped(z.id) + escaped(z.net) + 60L * z.points.size();
        return bytes + PairContent.serialized(p)+BusContent.serialized(p) + AssemblyContent.serializedBytes(p);
    }

    private static long layerRulesHeap(Project p) {
        long bytes = 160 + listBytes(p.netClasses.size());
        if (p.stackup != null) {
            bytes +=
                    80
                            + listBytes(p.stackup.copper.size())
                            + listBytes(p.stackup.dielectric.size());
            for (CopperLayer c : p.stackup.copper) bytes += 80 + stringBytes(c.name);
            for (DielectricLayer d : p.stackup.dielectric) bytes += 112 + stringBytes(d.material);
        }
        for (NetClass n : p.netClasses) bytes += 144 + stringBytes(n.id) + stringBytes(n.name);
        for (java.util.Map.Entry<String, String> a : p.netClassAssignments.entrySet())
            bytes += 112 + stringBytes(a.getKey()) + stringBytes(a.getValue());
        return bytes;
    }

    private static long layerRulesSerialized(Project p) {
        long bytes = 128;
        if (p.stackup != null) {
            for (CopperLayer c : p.stackup.copper) bytes += 256 + escaped(c.name);
            for (DielectricLayer d : p.stackup.dielectric) bytes += 512 + escaped(d.material);
        }
        for (NetClass n : p.netClasses) bytes += 512 + escaped(n.id) + escaped(n.name);
        for (java.util.Map.Entry<String, String> a : p.netClassAssignments.entrySet())
            bytes += 32 + escaped(a.getKey()) + escaped(a.getValue());
        return bytes;
    }

    private static long hierarchicalHeap(HierarchicalPort p) {
        return stringBytes(p.id)
                + stringBytes(p.name)
                + stringBytes(p.parentSheetId)
                + stringBytes(p.childSheetId)
                + stringBytes(p.parentComponent)
                + stringBytes(p.parentPin)
                + stringBytes(p.parentJunction)
                + stringBytes(p.childComponent)
                + stringBytes(p.childPin)
                + stringBytes(p.childJunction)
                + stringBytes(p.direction);
    }

    private static long hierarchicalEscaped(HierarchicalPort p) {
        return escaped(p.id)
                + escaped(p.name)
                + escaped(p.parentSheetId)
                + escaped(p.childSheetId)
                + escaped(p.parentComponent)
                + escaped(p.parentPin)
                + escaped(p.parentJunction)
                + escaped(p.childComponent)
                + escaped(p.childPin)
                + escaped(p.childJunction)
                + escaped(p.direction);
    }

    private static long escaped(String text) {
        return text == null ? 0 : 6L * text.length();
    }

    private static long listBytes(int count) {
        return 80 + 16L * count;
    }

    private static long pointBytes(List<Point> points) {
        return listBytes(points.size()) + 32L * points.size();
    }

    private static long align(long bytes) {
        return (bytes + 7) & ~7L;
    }
}
