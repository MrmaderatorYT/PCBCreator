package com.ccs.pcbcreator.core;

import java.util.*;

/**
 * Schematic graph and drawing operations shared by persistence, analysis and UI.
 * The root page is the empty sheet ID. Electrical joins are stable endpoint IDs;
 * drawing intersections are considered only by an explicit joinWires command.
 */
public final class SchematicTopology {
    public static final int MAX_SHEETS = 64, MAX_DEPTH = 16;
    private SchematicTopology() { }

    /** Immutable endpoint descriptor; exactly one of pin or junction is selected. */
    public static final class Endpoint {
        public final String componentId, pin, junctionId;
        private Endpoint(String component, String pin, String junction) {
            componentId = component; this.pin = pin; junctionId = junction;
        }
        public static Endpoint pin(String component, String pin) { return new Endpoint(component, pin, ""); }
        public static Endpoint junction(String id) { return new Endpoint("", "", id); }
        public String key() { return junctionId.isEmpty() ? componentId + ":" + pin : "@J:" + junctionId; }
    }
    /** Read-only per-operation index avoids scanning thousands of components for each endpoint. */
    public static final class Index {
        private final Project project;
        private final Map<String,Component> components = new HashMap<>();
        private final Map<String,Junction> junctions = new HashMap<>();
        private final Map<String,SchematicSheet> sheets = new HashMap<>();
        public Index(Project project) {
            this.project = Objects.requireNonNull(project, "project");
            for (Component c : project.components) { if (c == null) bad("Null component"); components.put(c.id, c); }
            for (Junction j : project.junctions) { if (j == null) bad("Null junction"); junctions.put(j.id, j); }
            for (SchematicSheet s : project.sheets) { if (s == null) bad("Null schematic sheet"); sheets.put(s.id, s); }
        }
        public Point position(Endpoint e) {
            if (!e.junctionId.isEmpty()) { Junction j = junctions.get(e.junctionId); if (j == null) bad("Missing junction: " + e.junctionId); return new Point(j.x, j.y); }
            Component c = components.get(e.componentId); if (c == null) bad("Missing schematic component: " + e.componentId);
            Part part = project.part(c.libraryId); Pin pin = part == null ? null : part.pin(e.pin);
            if (pin == null) bad("Missing schematic terminal: " + e.pin); return Geometry.pinPosition(c, pin);
        }
        public String sheet(Endpoint e) {
            if (!e.junctionId.isEmpty()) { Junction j = junctions.get(e.junctionId); if (j == null) bad("Missing junction: " + e.junctionId); return j.sheetId; }
            Component c = components.get(e.componentId); if (c == null) bad("Missing schematic component: " + e.componentId); return c.sheetId;
        }
        public List<Point> points(Wire wire) {
            List<Point> points = new ArrayList<>(wire.points);
            Point first = position(start(wire)), last = position(end(wire));
            if (points.size() < 2) { points.clear(); points.add(first); points.add(last); }
            else { points.set(0, first); points.set(points.size() - 1, last); }
            return points;
        }
        private void sheetExists(String id) {
            if (id == null || !id.isEmpty() && !sheets.containsKey(id)) bad("Unknown schematic sheet: " + id);
        }
        private void endpoint(Endpoint e, String expectedSheet) {
            if (e.componentId == null || e.pin == null || e.junctionId == null) bad("Null schematic endpoint");
            if (e.junctionId.isEmpty()) {
                if (e.componentId.isEmpty() || e.pin.isEmpty()) bad("Schematic endpoint needs a numbered component pin");
            } else if (!e.componentId.isEmpty() || !e.pin.isEmpty()) bad("Schematic endpoint cannot contain both a pin and a junction");
            position(e);
            if (!expectedSheet.equals(sheet(e))) bad("Schematic endpoints must belong to the same sheet; use a hierarchical port between pages");
        }
    }
    public static Endpoint start(Wire w) { return new Endpoint(w.fromComponent, w.fromPin, w.fromJunction); }
    public static Endpoint end(Wire w) { return new Endpoint(w.toComponent, w.toPin, w.toJunction); }
    public static Endpoint terminal(NetPort p) { return new Endpoint(p.componentId, p.pin, p.junctionId); }
    public static Endpoint parent(HierarchicalPort p) { return new Endpoint(p.parentComponent, p.parentPin, p.parentJunction); }
    public static Endpoint child(HierarchicalPort p) { return new Endpoint(p.childComponent, p.childPin, p.childJunction); }
    public static Point endpoint(Project p, Wire w, boolean start) { return new Index(p).position(start ? start(w) : end(w)); }
    public static Point portPosition(Project p, NetPort port) { return new Index(p).position(terminal(port)); }
    public static List<Point> wirePoints(Project p, Wire wire) { return Collections.unmodifiableList(new Index(p).points(wire)); }
    public static void setStart(Wire w, Endpoint e) { w.fromComponent = e.componentId; w.fromPin = e.pin; w.fromJunction = e.junctionId; }
    public static void setEnd(Wire w, Endpoint e) { w.toComponent = e.componentId; w.toPin = e.pin; w.toJunction = e.junctionId; }

    /** Register aggregate IDs and validate the complete tree and all schematic attachments once. */
    static void validate(Project p, Set<String> ids) {
        if (p.sheets.size() > MAX_SHEETS) bad("Schematic hierarchy exceeds 64 child sheets");
        Index index = new Index(p); Set<String> siblingNames = new HashSet<>();
        for (SchematicSheet s : p.sheets) {
            object(s.id, ids); text(s.name, 128, "sheet name"); index.sheetExists(s.parentId);
            if (!siblingNames.add(s.parentId + "\u0000" + s.name.toLowerCase(Locale.ROOT))) bad("Duplicate sibling schematic sheet name");
            Set<String> ancestors = new HashSet<>(); String current = s.id; int depth = 0;
            while (!current.isEmpty()) {
                if (!ancestors.add(current)) bad("Schematic sheet tree contains a cycle");
                if (++depth > MAX_DEPTH) bad("Schematic sheet hierarchy exceeds 16 levels");
                SchematicSheet ancestor = index.sheets.get(current); if (ancestor == null) bad("Unknown parent schematic sheet"); current = ancestor.parentId;
            }
        }
        for (Component c : p.components) index.sheetExists(c.sheetId);
        for (Junction j : p.junctions) {
            object(j.id, ids); index.sheetExists(j.sheetId); coordinate(j.x); coordinate(j.y); ProjectValidator.netName(j.net, true);
        }
        for (Wire w : p.wires) {
            if (w == null) bad("Null wire"); index.sheetExists(w.sheetId); index.endpoint(start(w), w.sheetId); index.endpoint(end(w), w.sheetId);
            if (start(w).key().equals(end(w).key())) bad("Wire connects a terminal to itself");
        }
        for (NetPort port : p.ports) {
            if (port == null) bad("Null net port"); index.sheetExists(port.sheetId); index.endpoint(terminal(port), port.sheetId);
            if (!NetPort.GLOBAL.equals(port.scope) && !NetPort.LOCAL.equals(port.scope)) bad("Net port scope must be GLOBAL or LOCAL");
        }
        Set<String> interfaces = new HashSet<>();
        for (HierarchicalPort port : p.hierarchicalPorts) {
            if (port == null) bad("Null hierarchical port"); object(port.id, ids); text(port.name, 128, "hierarchical port name");
            index.sheetExists(port.parentSheetId); index.sheetExists(port.childSheetId);
            SchematicSheet sheet = index.sheets.get(port.childSheetId);
            if (sheet == null || !sheet.parentId.equals(port.parentSheetId)) bad("Hierarchical port must bind a direct parent and child sheet");
            if (!interfaces.add(port.childSheetId + "\u0000" + port.name)) bad("Duplicate hierarchical interface name on child sheet");
            if (!Arrays.asList("input", "output", "bidirectional", "passive").contains(port.direction)) bad("Invalid hierarchical port direction");
            index.endpoint(parent(port), port.parentSheetId); index.endpoint(child(port), port.childSheetId);
        }
    }
    private static void object(String id, Set<String> ids) {
        if (id == null || !id.matches("[A-Za-z0-9_.:-]{1,128}")) bad("Invalid schematic object ID");
        if (!ids.add(id)) bad("Duplicate object ID: " + id);
    }
    private static void text(String value, int maximum, String field) {
        if (value == null || value.trim().isEmpty() || value.length() > maximum) bad("Invalid " + field);
        ProjectValidator.netName(value, false);
    }
    private static void coordinate(double value) { if (!Double.isFinite(value) || Math.abs(value) > 1_000_000) bad("Invalid schematic coordinate"); }
    private static void bad(String message) { throw new IllegalArgumentException(message); }

    /** Split one selected wire into two branches at an explicit junction; no other crossing is joined. */
    public static Junction splitWire(Project p, String wireId, Point position, double tolerance) {
        return joinWires(p, Collections.singletonList(wireId), position, tolerance);
    }
    /**
     * Join only selected wire drawings. Preflight builds every replacement before modifying p;
     * use on an EditorSession-owned transaction copy for one undo step. Existing junction IDs
     * are merged with all their attachments; pin endpoints keep identity through a short bridge.
     */
    public static Junction joinWires(Project p, Collection<String> wireIds, Point position, double tolerance) {
        if (wireIds == null || wireIds.isEmpty()) bad("Select at least one wire for a junction");
        if (position == null) bad("Missing junction position"); coordinate(position.x); coordinate(position.y);
        if (!Double.isFinite(tolerance) || tolerance < 0 || tolerance > 1) bad("Junction tolerance must be between 0 and 1 mm");
        ProjectValidator.validate(p); Index index = new Index(p); Set<String> wanted = new LinkedHashSet<>(wireIds);
        if (wanted.size() != wireIds.size()) bad("A wire was selected more than once");
        Map<String,Wire> wires = new HashMap<>(); for (Wire w : p.wires) wires.put(w.id, w);
        Set<String> joinedIds = new TreeSet<>(); Map<String,List<Point>> drawings = new LinkedHashMap<>(); Map<String,Integer> segment = new HashMap<>();
        for (String id : wanted) {
            Wire w = wires.get(id); if (w == null) bad("Missing wire: " + id);
            List<Point> pts = index.points(w); int match = -1;
            for (int i = 1; i < pts.size(); i++) if (Geometry.pointSegmentDistance(position, pts.get(i - 1), pts.get(i)) <= tolerance + 1e-9) { match = i; break; }
            if (match < 0) bad("Junction position is outside a selected wire");
            if (!drawings.isEmpty() && !w.sheetId.equals(wires.get(drawings.keySet().iterator().next()).sheetId)) bad("A junction cannot join different sheets");
            drawings.put(id, pts); segment.put(id, match);
            if (position.distance(pts.get(0)) <= tolerance + 1e-9 && !w.fromJunction.isEmpty()) joinedIds.add(w.fromJunction);
            if (position.distance(pts.get(pts.size()-1)) <= tolerance + 1e-9 && !w.toJunction.isEmpty()) joinedIds.add(w.toJunction);
        }
        Junction junction = new Junction(); junction.sheetId = wires.get(wanted.iterator().next()).sheetId; junction.x = position.x; junction.y = position.y;
        if (!joinedIds.isEmpty()) { junction = index.junctions.get(joinedIds.iterator().next()).copy(); junction.x = position.x; junction.y = position.y; }
        Endpoint node = Endpoint.junction(junction.id); Map<String,Wire> replacements = new LinkedHashMap<>(); List<Wire> added = new ArrayList<>(); Set<String> bridgedPins = new HashSet<>();
        for (String id : wanted) {
            Wire old = wires.get(id); List<Point> pts = drawings.get(id); int at = segment.get(id);
            boolean first = position.distance(pts.get(0)) <= tolerance + 1e-9, last = position.distance(pts.get(pts.size()-1)) <= tolerance + 1e-9;
            if (first || last) {
                Endpoint terminal = first ? start(old) : end(old);
                if (terminal.junctionId.isEmpty() && bridgedPins.add(terminal.key())) {
                    Wire bridge = new Wire(); bridge.sheetId = old.sheetId; bridge.net = old.net; setStart(bridge, terminal); setEnd(bridge, node);
                    bridge.points.add(index.position(terminal)); bridge.points.add(position); added.add(bridge);
                }
                continue;
            }
            Wire before = old.copy(), after = old.copy(); after.id = Ids.newId(); setEnd(before, node); setStart(after, node);
            before.points.clear(); before.points.addAll(pts.subList(0, at)); before.points.add(position);
            after.points.clear(); after.points.add(position); after.points.addAll(pts.subList(at, pts.size()));
            replacements.put(old.id, before); added.add(after);
        }
        Project candidate = p.copy();
        final Junction committed = junction;
        candidate.junctions.removeIf(j -> joinedIds.contains(j.id)); candidate.junctions.add(junction.copy());
        for (int i = 0; i < candidate.wires.size(); i++) if (replacements.containsKey(candidate.wires.get(i).id)) candidate.wires.set(i, replacements.get(candidate.wires.get(i).id).copy());
        candidate.wires.addAll(added);
        for (Wire w : candidate.wires) { if (joinedIds.contains(w.fromJunction)) setStart(w, node); if (joinedIds.contains(w.toJunction)) setEnd(w, node); }
        for (NetPort port : candidate.ports) if (joinedIds.contains(port.junctionId)) port.junctionId = junction.id;
        for (BusTap tap : candidate.busTaps) if (joinedIds.contains(tap.junctionId)) tap.junctionId = junction.id;
        for (HierarchicalPort port : candidate.hierarchicalPorts) { if (joinedIds.contains(port.parentJunction)) port.parentJunction = junction.id; if (joinedIds.contains(port.childJunction)) port.childJunction = junction.id; }
        ProjectValidator.validate(candidate); Connectivity.rebuild(candidate); ProjectValidator.validate(candidate);
        p.wires.clear(); p.wires.addAll(candidate.wires); p.junctions.clear(); p.junctions.addAll(candidate.junctions);
        p.busTaps.clear(); p.busTaps.addAll(candidate.busTaps);
        p.ports.clear(); p.ports.addAll(candidate.ports); p.hierarchicalPorts.clear(); p.hierarchicalPorts.addAll(candidate.hierarchicalPorts);
        // Rebuild also reconciles physical net names after a successful explicit graph edit.
        Connectivity.rebuild(p); for (Junction j : p.junctions) if (j.id.equals(committed.id)) return j;
        throw new IllegalStateException("Committed junction missing");
    }

    /** Graph diagnostics are schematic warnings; geometry DRC remains a separate check. */
    public static List<Issue> diagnostics(Project p) {
        List<Issue> result = new ArrayList<>(); Map<String,Integer> degree = new HashMap<>(); Index index = new Index(p);
        for (Wire w : p.wires) { degree.merge(start(w).key(),1,Integer::sum); degree.merge(end(w).key(),1,Integer::sum); }
        for (BusTap tap : p.busTaps) degree.merge(BusTopology.terminal(tap).key(),1,Integer::sum);
        for (NetPort port : p.ports) degree.merge(terminal(port).key(),1,Integer::sum);
        for (HierarchicalPort port : p.hierarchicalPorts) { degree.merge(parent(port).key(),1,Integer::sum); degree.merge(child(port).key(),1,Integer::sum); }
        for (Junction j : p.junctions) if (degree.getOrDefault(Endpoint.junction(j.id).key(),0) < 2)
            result.add(new Issue("WARNING","DANGLING_JUNCTION","Explicit junction has fewer than two attachments.",j.id,j.x,j.y));
        for (HierarchicalPort port : p.hierarchicalPorts) if (degree.getOrDefault(parent(port).key(),0) < 2 || degree.getOrDefault(child(port).key(),0) < 2) {
            Point at = index.position(parent(port)); result.add(new Issue("WARNING","DANGLING_HIERARCHICAL_PORT","Hierarchical interface "+port.name+" lacks a wire or net-label attachment on one side.",port.id,at.x,at.y));
        }
        return Collections.unmodifiableList(result);
    }
}
