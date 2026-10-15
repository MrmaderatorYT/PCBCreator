package com.ccs.pcbcreator.core;

import java.util.*;

/** Complete authored pair validation and atomic logical identity remapping. */
public final class PairRules {
    public static final int MAX_PAIRS = 128;

    private PairRules() {}

    public static void validate(Project p, Set<String> objectIds) {
        if (p.differentialPairs.isEmpty()) return;
        if (objectIds == null) objectIds = new HashSet<>();
        if (p.differentialPairs.size() > MAX_PAIRS) bad("Too many differential pairs");
        Set<String> active = activeNets(p), owned = new HashSet<>(), names = new HashSet<>();
        NetRules.Snapshot policies = NetRules.of(p);
        for (DifferentialPair d : p.differentialPairs) {
            if (d == null || d.id == null || !d.id.matches("[A-Za-z0-9_.:-]{1,128}"))
                bad("Invalid differential pair ID");
            if (objectIds != null && !objectIds.add(d.id)) bad("Duplicate object ID: " + d.id);
            ProjectValidator.netName(d.name, false);
            ProjectValidator.netName(d.positiveNet, false);
            ProjectValidator.netName(d.negativeNet, false);
            if (!names.add(d.name)) bad("Duplicate differential pair name");
            if (d.positiveNet.equals(d.negativeNet)
                    || !owned.add(d.positiveNet)
                    || !owned.add(d.negativeNet))
                bad("Differential nets must have distinct single pair ownership");
            if (!active.contains(d.positiveNet) || !active.contains(d.negativeNet))
                bad("Differential pair refers to orphan logical net");
            range(d.width, .001, 20, "pair width");
            range(d.gap, .001, 100, "pair gap");
            range(d.gapTolerance, 0, 10, "gap tolerance");
            range(d.skewTolerance, 0, 10000, "skew tolerance");
            range(d.targetLength, 0, 1000000, "target length");
            range(d.lengthTolerance, .000001, 10000, "length tolerance");
            range(d.maxFanoutLength, 0, 10000, "fanout length");
            if (d.width
                    < Math.max(
                            policies.forNet(d.positiveNet).minTrack,
                            policies.forNet(d.negativeNet).minTrack))
                bad("Pair width violates effective net minima");
            if (d.gap - d.gapTolerance + 1e-10 < policies.clearance(d.positiveNet, d.negativeNet))
                bad("Pair gap tolerance violates effective net clearance");
        }
    }

    static void validateRoutes(Project p, Set<String> ids) {
        if (p.coupledRoutes.isEmpty()) return;
        if (p.coupledRoutes.size() > 512) bad("Too many coupled route records");
        Map<String, Track> tracks = new HashMap<>();
        for (Track t : p.tracks) tracks.put(t.id, t);
        Map<String, DifferentialPair> pairs = new HashMap<>();
        for (DifferentialPair d : p.differentialPairs) pairs.put(d.id, d);
        Set<String> owned = new HashSet<>();
        int vertices = 0;
        for (CoupledRoute c : p.coupledRoutes) {
            if (c == null
                    || c.id == null
                    || !c.id.matches("[A-Za-z0-9_.:-]{1,128}")
                    || !ids.add(c.id)) bad("Invalid/duplicate coupled route identity");
            DifferentialPair d = pairs.get(c.pairId);
            Track a = tracks.get(c.positiveTrack), b = tracks.get(c.negativeTrack);
            if (d == null || a == null || b == null || !owned.add(a.id) || !owned.add(b.id))
                bad("Missing/multiply owned coupled route track");
            if (!a.net.equals(d.positiveNet)
                    || !b.net.equals(d.negativeNet)
                    || a.layer != b.layer
                    || a.width != d.width
                    || b.width != d.width) bad("Coupled route polarity/layer/width mismatch");
            if (c.positiveFrom < 0
                    || c.negativeFrom < 0
                    || c.positiveTo <= c.positiveFrom
                    || c.negativeTo <= c.negativeFrom
                    || c.positiveTo >= a.points.size()
                    || c.negativeTo >= b.points.size()
                    || c.positiveTo - c.positiveFrom != c.negativeTo - c.negativeFrom
                    || c.positiveTo - c.positiveFrom > 255)
                bad("Invalid coupled/fanout vertex range");
            vertices += c.positiveTo - c.positiveFrom + 1;
            if (vertices > 4096) bad("Coupled route vertex budget exceeded");
        }
    }

    public static DifferentialPair find(Project p, String id) {
        validate(p, null);
        for (DifferentialPair d : p.differentialPairs) if (d.id.equals(id)) return d.copy();
        throw new IllegalArgumentException("Missing differential pair: " + id);
    }

    static Set<String> activeNets(Project p) {
        Set<String> a = new HashSet<>();
        for (Component c : p.components) a.addAll(c.pinNets.values());
        for (Wire w : p.wires) a.add(w.net);
        for (Junction j : p.junctions) a.add(j.net);
        for (SchematicBus b : p.buses) for (BusMember m : b.members) a.add(m.net);
        for (NetPort n : p.ports) if (NetPort.GLOBAL.equals(n.scope)) a.add(n.name);
        a.remove("");
        return a;
    }

    /**
     * Compute before any map/net publication. Merging an authored polarity into another active net
     * is unsupported.
     */
    static List<DifferentialPair> remapped(
            Project p, Map<String, String> renames, Set<String> previousActive) {
        Set<String> owned = new HashSet<>(), changing = new HashSet<>();
        for (DifferentialPair d : p.differentialPairs) {
            owned.add(d.positiveNet);
            owned.add(d.negativeNet);
        }
        for (Map.Entry<String, String> e : renames.entrySet())
            if (!e.getKey().equals(e.getValue())) changing.add(e.getKey());
        for (Map.Entry<String, String> e : renames.entrySet())
            if (!e.getKey().equals(e.getValue())
                    && (owned.contains(e.getKey()) || owned.contains(e.getValue()))
                    && previousActive.contains(e.getValue())
                    && !changing.contains(e.getValue()))
                bad("Cannot merge an authored differential polarity into an existing logical net");
        Set<String> next = new HashSet<>();
        List<DifferentialPair> result = new ArrayList<>();
        for (DifferentialPair d : p.differentialPairs) {
            DifferentialPair n = d.copy();
            n.positiveNet = renames.getOrDefault(d.positiveNet, d.positiveNet);
            n.negativeNet = renames.getOrDefault(d.negativeNet, d.negativeNet);
            if (n.positiveNet.equals(n.negativeNet)
                    || !next.add(n.positiveNet)
                    || !next.add(n.negativeNet))
                bad("Differential polarity remap collapses pair identity");
            result.add(n);
        }
        return result;
    }

    static void publish(Project p, List<DifferentialPair> pairs) {
        p.differentialPairs.clear();
        for (DifferentialPair d : pairs) p.differentialPairs.add(d.copy());
    }

    private static void range(double v, double lo, double hi, String field) {
        if (!Double.isFinite(v) || v < lo || v > hi) bad("Invalid " + field);
    }

    private static void bad(String s) {
        throw new IllegalArgumentException(s);
    }
}
