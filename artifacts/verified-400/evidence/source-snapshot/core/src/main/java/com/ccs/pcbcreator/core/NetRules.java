package com.ccs.pcbcreator.core;

import java.util.*;

/**
 * Complete explicit net policies. Default is Project.rules, never an implicit manufacturing floor.
 */
public final class NetRules {
    public static final int MAX_CLASSES = 128, MAX_ASSIGNMENTS = 10000;

    private NetRules() {}

    public static Snapshot of(Project p) {
        check(p.rules);
        if (p.netClasses.size() > MAX_CLASSES || p.netClassAssignments.size() > MAX_ASSIGNMENTS)
            bad("Net rule resource limit exceeded");
        Map<String, Policy> classes = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        names.add("Default");
        for (NetClass c : p.netClasses) {
            if (c == null
                    || c.id == null
                    || c.id.equals("Default")
                    || !c.id.matches("[A-Za-z0-9_.:-]{1,128}")) bad("Invalid net class ID");
            if (c.name == null
                    || c.name.trim().isEmpty()
                    || c.name.length() > 64
                    || c.name.chars().anyMatch(x -> x < 32)) bad("Invalid net class name");
            ProjectValidator.netName(c.name, false);
            if (!names.add(c.name) || classes.containsKey(c.id))
                bad("Duplicate/reserved net class identity or name");
            check(c.rules);
            classes.put(c.id, new Policy(c.rules));
        }
        Map<String, Policy> nets = new HashMap<>();
        for (Map.Entry<String, String> a : p.netClassAssignments.entrySet()) {
            ProjectValidator.netName(a.getKey(), false);
            Policy policy = classes.get(a.getValue());
            if (policy == null) bad("Assignment refers to missing net class: " + a.getValue());
            nets.put(a.getKey(), policy);
        }
        if (!nets.isEmpty()) {
            Set<String> missing = new HashSet<>(nets.keySet());
            for (Component c : p.components) missing.removeAll(c.pinNets.values());
            for (Wire w : p.wires) missing.remove(w.net);
            for (NetPort port : p.ports) missing.remove(port.name);
            for (Junction junction : p.junctions) missing.remove(junction.net);
            for (SchematicBus bus : p.buses)
                for (BusMember member : bus.members) missing.remove(member.net);
            if (!missing.isEmpty())
                bad(
                        "Net class assignment refers to an orphan logical net: "
                                + missing.iterator().next());
        }
        return new Snapshot(new Policy(p.rules), nets);
    }

    private static void check(Rules r) {
        if (r == null) bad("Missing complete net policy");
        range(r.clearance);
        range(r.minTrack);
        range(r.minDrill);
        range(r.edgeClearance);
    }

    private static void range(double d) {
        if (!Double.isFinite(d) || d < .001 || d > 100)
            bad("Net rule value must be finite and .001..100 mm");
    }

    public static final class Policy {
        public final double clearance, minTrack, minDrill, edgeClearance;

        private Policy(Rules r) {
            clearance = r.clearance;
            minTrack = r.minTrack;
            minDrill = r.minDrill;
            edgeClearance = r.edgeClearance;
        }
    }

    public static final class Snapshot {
        public final Policy defaults;
        private final Map<String, Policy> nets;
        private final double maximum;

        private Snapshot(Policy defaults, Map<String, Policy> nets) {
            this.defaults = defaults;
            this.nets = Collections.unmodifiableMap(nets);
            double max = defaults.clearance;
            for (Policy p : nets.values()) max = Math.max(max, p.clearance);
            maximum = max;
        }

        public Policy forNet(String net) {
            Policy policy = nets.get(net);
            return policy == null ? defaults : policy;
        }

        public double clearance(String a, String b) {
            return Math.max(forNet(a).clearance, forNet(b).clearance);
        }

        public double maximumClearance() {
            return maximum;
        }
    }

    /**
     * Compute all merged assignments before publishing any change; different policies never choose
     * a winner.
     */
    public static void remapAssignments(
            Project p, Map<String, String> renames, Set<String> previousActive) {
        of(p);
        List<DifferentialPair> pairs=PairRules.remapped(p,renames,previousActive);Map<String, String> next = new LinkedHashMap<>(p.netClassAssignments);
        Set<String> sources = new HashSet<>();
        for (Map.Entry<String, String> rename : renames.entrySet())
            if (!rename.getKey().equals(rename.getValue())) sources.add(rename.getKey());
        Map<String, String> claimed = new HashMap<>();
        for (Map.Entry<String, String> rename : renames.entrySet()) {
            String from = rename.getKey(), to = rename.getValue();
            if (from.equals(to)) continue;
            String source = p.netClassAssignments.get(from), target = p.netClassAssignments.get(to);
            if ((previousActive.contains(to) && !sources.contains(to) || target != null)
                    && !Objects.equals(source, target))
                bad("Cannot merge nets with different net classes: " + from + " / " + to);
            if (claimed.containsKey(to) && !Objects.equals(claimed.get(to), source))
                bad("Cannot merge nets with different net classes: " + to);
            claimed.put(to, source);
            next.remove(from);
        }
        for (Map.Entry<String, String> claim : claimed.entrySet())
            if (claim.getValue() == null) next.remove(claim.getKey());
            else next.put(claim.getKey(), claim.getValue());
        p.netClassAssignments.clear();
        p.netClassAssignments.putAll(next);
    PairRules.publish(p,pairs);}

    private static void bad(String message) {
        throw new IllegalArgumentException(message);
    }
}
