package com.ccs.pcbcreator.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Reviewed, atomic transfer of a connected schematic drawing group between existing pages.
 * Components are indivisible: touching one numbered pin includes all its wires and attached ports.
 * Source-page LOCAL aliases extend the closure recursively, preserving copper identity; independent
 * GLOBAL-labelled drawings and other pages are never pulled into that closure. Physical PCB
 * positions and schematic coordinates do not change.
 */
public final class SchematicMoves {
    private SchematicMoves() {}

    /** Immutable review data; ordered IDs follow document order and names are sorted. */
    public static final class Plan {
        public final String projectId, selectedId, sourceSheetId, targetSheetId;
        public final List<String> componentIds, junctionIds, wireIds, portIds, targetLocalNames;
        public final int componentCount, junctionCount, wireCount, portCount, totalCount;
        private final List<String> targetLocalPortIds;
        private final List<String> attachments;
        private final long revision;

        private Plan(
                Project p, String selectedId, String source, String target, Set<String> nodes) {
            projectId = p.id;
            this.selectedId = selectedId;
            revision = p.modified;
            sourceSheetId = source;
            targetSheetId = target;
            List<String> components = new ArrayList<>(),
                    junctions = new ArrayList<>(),
                    wires = new ArrayList<>(),
                    ports = new ArrayList<>(),
                    targetPorts = new ArrayList<>();
            Set<String> names = new HashSet<>();
            List<String> bindings = new ArrayList<>();
            for (Component c : p.components) if (nodes.contains(c.id)) components.add(c.id);
            for (Junction j : p.junctions)
                if (nodes.contains(node(SchematicTopology.Endpoint.junction(j.id))))
                    junctions.add(j.id);
            for (Wire w : p.wires)
                if (w.sheetId.equals(source) && nodes.contains(node(SchematicTopology.start(w)))) {
                    wires.add(w.id);
                    bindings.add(
                            w.id
                                    + "\u0000"
                                    + SchematicTopology.start(w).key()
                                    + "\u0000"
                                    + SchematicTopology.end(w).key());
                }
            for (NetPort port : p.ports)
                if (port.sheetId.equals(source)
                        && nodes.contains(node(SchematicTopology.terminal(port)))) {
                    ports.add(port.id);
                    bindings.add(
                            port.id
                                    + "\u0000"
                                    + port.scope
                                    + "\u0000"
                                    + port.name
                                    + "\u0000"
                                    + SchematicTopology.terminal(port).key());
                    if (NetPort.LOCAL.equals(port.scope)) names.add(port.name);
                }
            Set<String> joins = new TreeSet<>();
            for (NetPort port : p.ports)
                if (port.sheetId.equals(target)
                        && NetPort.LOCAL.equals(port.scope)
                        && names.contains(port.name)) {
                    joins.add(port.name);
                    targetPorts.add(port.id);
                    bindings.add(
                            port.id
                                    + "\u0000"
                                    + port.name
                                    + "\u0000"
                                    + SchematicTopology.terminal(port).key());
                }
            componentIds = immutable(components);
            junctionIds = immutable(junctions);
            wireIds = immutable(wires);
            portIds = immutable(ports);
            targetLocalNames = immutable(new ArrayList<>(joins));
            targetLocalPortIds = immutable(targetPorts);
            attachments = immutable(bindings);
            componentCount = components.size();
            junctionCount = junctions.size();
            wireCount = wires.size();
            portCount = ports.size();
            totalCount = componentCount + junctionCount + wireCount + portCount;
        }

        private boolean sameReview(Plan other) {
            return revision == other.revision
                    && projectId.equals(other.projectId)
                    && selectedId.equals(other.selectedId)
                    && sourceSheetId.equals(other.sourceSheetId)
                    && targetSheetId.equals(other.targetSheetId)
                    && componentIds.equals(other.componentIds)
                    && junctionIds.equals(other.junctionIds)
                    && wireIds.equals(other.wireIds)
                    && portIds.equals(other.portIds)
                    && targetLocalNames.equals(other.targetLocalNames)
                    && targetLocalPortIds.equals(other.targetLocalPortIds)
                    && attachments.equals(other.attachments);
        }
    }

    /**
     * Preflights a detached candidate and reports every destination LOCAL name that will join.
     * Selecting a component, wire, junction or attached net label is supported. A missing target,
     * invalid hierarchical attachment or new conflicting named net fails without mutation.
     */
    public static Plan plan(Project project, String selectedId, String targetSheetId) {
        ProjectValidator.validate(project);
        Project candidate = project.copy();
        Connectivity.rebuild(candidate);
        return prepare(candidate, selectedId, targetSheetId);
    }

    /**
     * Commits a previously reviewed plan. Recomputing the closure and destination aliases rejects
     * stale review data. Candidate validation and Connectivity remapping finish before any source
     * fields change. Call once inside EditorSession.edit for one undoable transaction.
     */
    public static void move(Project project, Plan reviewed) {
        Objects.requireNonNull(reviewed, "Missing move plan");
        ProjectValidator.validate(project);
        Project candidate = project.copy();
        Connectivity.rebuild(candidate);
        Plan current = prepare(candidate, reviewed.selectedId, reviewed.targetSheetId);
        if (!reviewed.sameReview(current))
            throw new IllegalArgumentException(
                    "Schematic group or destination labels changed; review the move again");
        publish(project, candidate);
    }

    private static Plan prepare(Project p, String selectedId, String target) {
        if (target == null
                || (!target.isEmpty()
                        && p.sheets.stream().noneMatch(sheet -> sheet.id.equals(target))))
            throw new IllegalArgumentException("Destination schematic sheet does not exist");
        String source = null;
        Set<String> seeds = new LinkedHashSet<>();
        for (Component c : p.components)
            if (c.id.equals(selectedId)) {
                source = c.sheetId;
                seeds.add(c.id);
            }
        for (Junction j : p.junctions)
            if (j.id.equals(selectedId)) {
                source = j.sheetId;
                seeds.add(node(SchematicTopology.Endpoint.junction(j.id)));
            }
        for (Wire w : p.wires)
            if (w.id.equals(selectedId)) {
                source = w.sheetId;
                seeds.add(node(SchematicTopology.start(w)));
                seeds.add(node(SchematicTopology.end(w)));
            }
        for (NetPort port : p.ports)
            if (port.id.equals(selectedId)) {
                source = port.sheetId;
                seeds.add(node(SchematicTopology.terminal(port)));
            }
        if (source == null)
            throw new IllegalArgumentException(
                    "Select a schematic component, wire, junction or net label to move");
        if (source.equals(target))
            throw new IllegalArgumentException("Choose a different schematic sheet");
        Map<String, Set<String>> edges = new HashMap<>();
        for (Wire w : p.wires)
            if (w.sheetId.equals(source))
                edge(edges, node(SchematicTopology.start(w)), node(SchematicTopology.end(w)));
        Map<String, String> localOwners = new HashMap<>();
        for (NetPort port : p.ports)
            if (port.sheetId.equals(source) && NetPort.LOCAL.equals(port.scope)) {
                String terminal = node(SchematicTopology.terminal(port)),
                        owner = localOwners.putIfAbsent(port.name, terminal);
                if (owner != null) edge(edges, terminal, owner);
            }
        Set<String> nodes = new HashSet<>(seeds);
        ArrayDeque<String> pending = new ArrayDeque<>(seeds);
        while (!pending.isEmpty()) {
            if (Thread.currentThread().isInterrupted())
                throw new IllegalArgumentException("Schematic transfer planning cancelled");
            for (String next : edges.getOrDefault(pending.removeFirst(), Collections.emptySet()))
                if (nodes.add(next)) pending.addLast(next);
        }
        for (HierarchicalPort h : p.hierarchicalPorts)
            if (nodes.contains(node(SchematicTopology.parent(h)))
                    || nodes.contains(node(SchematicTopology.child(h))))
                throw new IllegalArgumentException(
                        "Moving this group would detach parent/child interface "
                                + h.name
                                + "; remove or reassign that interface before moving the group");
        Plan plan = new Plan(p, selectedId, source, target, nodes);
        Set<String> conflicts = new HashSet<>(p.netConflicts);
        for (Component c : p.components) if (nodes.contains(c.id)) c.sheetId = target;
        for (Junction j : p.junctions)
            if (nodes.contains(node(SchematicTopology.Endpoint.junction(j.id)))) j.sheetId = target;
        for (Wire w : p.wires)
            if (w.sheetId.equals(source) && nodes.contains(node(SchematicTopology.start(w))))
                w.sheetId = target;
        for (NetPort port : p.ports)
            if (port.sheetId.equals(source)
                    && nodes.contains(node(SchematicTopology.terminal(port))))
                port.sheetId = target;
        ProjectValidator.validate(p);
        Connectivity.rebuild(p);
        ProjectValidator.validate(p);
        for (String conflict : p.netConflicts)
            if (!conflicts.contains(conflict))
                throw new IllegalArgumentException(
                        "Destination labels would create a named-net conflict: " + conflict);
        return plan;
    }

    /** Collapse all numbered pins of a component into one movable drawing node. */
    private static String node(SchematicTopology.Endpoint endpoint) {
        return endpoint.junctionId.isEmpty() ? endpoint.componentId : "@J:" + endpoint.junctionId;
    }

    private static void edge(Map<String, Set<String>> edges, String a, String b) {
        edges.computeIfAbsent(a, ignored -> new HashSet<>()).add(b);
        edges.computeIfAbsent(b, ignored -> new HashSet<>()).add(a);
    }

    private static List<String> immutable(List<String> list) {
        return Collections.unmodifiableList(list);
    }

    /**
     * No fallible graph operation follows publication; source object and PCB geometry identities
     * stay.
     */
    private static void publish(Project project, Project candidate) {
        for (int i = 0; i < project.components.size(); i++) {
            Component out = project.components.get(i), in = candidate.components.get(i);
            out.sheetId = in.sheetId;
            out.pinNets.clear();
            out.pinNets.putAll(in.pinNets);
        }
        for (int i = 0; i < project.junctions.size(); i++) {
            Junction out = project.junctions.get(i), in = candidate.junctions.get(i);
            out.sheetId = in.sheetId;
            out.net = in.net;
        }
        for (int i = 0; i < project.wires.size(); i++) {
            Wire out = project.wires.get(i), in = candidate.wires.get(i);
            out.sheetId = in.sheetId;
            out.net = in.net;
            out.points.clear();
            out.points.addAll(in.points);
        }
        for (int i = 0; i < project.ports.size(); i++)
            project.ports.get(i).sheetId = candidate.ports.get(i).sheetId;
        for (int i = 0; i < project.tracks.size(); i++)
            project.tracks.get(i).net = candidate.tracks.get(i).net;
        for (int i = 0; i < project.vias.size(); i++)
            project.vias.get(i).net = candidate.vias.get(i).net;
        for (int i = 0; i < project.zones.size(); i++)
            project.zones.get(i).net = candidate.zones.get(i).net;
        project.netConflicts.clear();
        project.netConflicts.addAll(candidate.netConflicts);
    }
}
