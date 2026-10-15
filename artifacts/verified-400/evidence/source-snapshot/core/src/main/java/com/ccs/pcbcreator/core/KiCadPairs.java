package com.ccs.pcbcreator.core;

import java.util.*;

/**
 * Native suffix-pair constraints plus guarded exact core coupling provenance in the project file.
 */
final class KiCadPairs {
    private static final double EPS = .000002;

    private KiCadPairs() {}

    static void write(Map<String, Object> root, Project p) {
        if (p.differentialPairs.isEmpty()) return;
        PairRules.validate(p, null);
        List<Issue> issues = PairAnalysis.check(p, ZoneFiller.fill(p));
        if (!issues.isEmpty()) throw new IllegalArgumentException(issues.get(0).message);
        Map<String, Object> metadata =
                ProjectCodec.object(root.get("pcbcreator"), "policy manifest");
        PairCodec.write(metadata, p);
        List<Object> tracks = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (CoupledRoute c : p.coupledRoutes) {
            used.add(c.positiveTrack);
            used.add(c.negativeTrack);
        }
        for (Track t : p.tracks)
            if (used.contains(t.id)) {
                List<Object> points = new ArrayList<>();
                for (Point v : t.points) points.add(Arrays.asList(v.x, v.y));
                tracks.add(
                        ProjectCodec.map(
                                "id", t.id, "net", t.net, "layer", t.layer, "width", t.width,
                                "points", points));
            }
        metadata.put("coupledGeometry", tracks);
        List<Object> metrics = new ArrayList<>();
        for (DifferentialPair d : p.differentialPairs)
            metrics.add(
                    ProjectCodec.map(
                            "pairId",
                            d.id,
                            "bendProjectionAllowance",
                            bendAllowance(p, d),
                            "nativeMaxUncoupled",
                            d.maxFanoutLength + bendAllowance(p, d)));
        metadata.put("nativeCouplingMetrics", metrics);
    }

    static String rules(Project p) {
        StringBuilder out = new StringBuilder();
        for (DifferentialPair d : p.differentialPairs) {
            nativeNames(d);
            for (Via via : p.vias)
                if (via.net.equals(d.positiveNet) || via.net.equals(d.negativeNet))
                    throw new IllegalArgumentException(
                            "Native via-bearing pair length/skew policy cannot represent the"
                                    + " copper-centre convention without loss");
            String condition =
                    "A.NetName == '" + d.positiveNet + "' || A.NetName == '" + d.negativeNet + "'";
            out.append("(rule ")
                    .append(KiCadExporter.q("PCBCreator differential " + d.id))
                    .append("\n (condition ")
                    .append(KiCadExporter.q(condition))
                    .append(")\n")
                    .append(" (constraint track_width (min ")
                    .append(n(d.width))
                    .append("mm) (opt ")
                    .append(n(d.width))
                    .append("mm) (max ")
                    .append(n(d.width))
                    .append("mm))\n")
                    .append(" (constraint diff_pair_uncoupled (max ")
                    .append(n(d.maxFanoutLength + bendAllowance(p, d)))
                    .append("mm))\n")
                    .append(" (constraint skew (max ")
                    .append(n(d.skewTolerance))
                    .append("mm) (within_diff_pairs))\n");
            if (d.targetLength > 0)
                out.append(" (constraint length (min ")
                        .append(n(Math.max(0, d.targetLength - d.lengthTolerance)))
                        .append("mm) (opt ")
                        .append(n(d.targetLength))
                        .append("mm) (max ")
                        .append(n(d.targetLength + d.lengthTolerance))
                        .append("mm))\n");
            out.append(")\n");
            String coupled = coupledCondition(p, d);
            if (!coupled.isEmpty())
                out.append("(rule ")
                        .append(KiCadExporter.q("PCBCreator coupled gap " + d.id))
                        .append("\n (condition ")
                        .append(KiCadExporter.q(coupled))
                        .append(")\n (constraint diff_pair_gap (min ")
                        .append(n(d.gap - d.gapTolerance))
                        .append("mm) (opt ")
                        .append(n(d.gap))
                        .append("mm) (max ")
                        .append(n(d.gap + d.gapTolerance))
                        .append("mm)))\n");
        }
        return out.toString();
    }

    /**
     * KiCad counts unmatched parallel projection at mitred bends as uncoupled length. The native
     * budget therefore includes this explicit geometry-derived allowance; the authored terminal
     * fanout limit remains independently enforced against the complete centreline path.
     */
    private static double bendAllowance(Project p, DifferentialPair d) {
        double positive = 0, negative = 0, overlap = 0;
        for (CoupledRoute c : p.coupledRoutes) {
            if (!c.pairId.equals(d.id)) continue;
            Track a = PairGeometry.track(p, c.positiveTrack);
            Track b = PairGeometry.track(p, c.negativeTrack);
            for (int i = 1; i <= c.positiveTo - c.positiveFrom; i++) {
                PairGeometry.cancel();
                Point f = a.points.get(c.positiveFrom + i - 1);
                Point t = a.points.get(c.positiveFrom + i);
                Point g = b.points.get(c.negativeFrom + i - 1);
                Point u = b.points.get(c.negativeFrom + i);
                double lp = f.distance(t), ln = g.distance(u);
                if (lp <= 1e-8 || ln <= 1e-8)
                    throw new IllegalArgumentException("Collapsed native coupled projection");
                double offset = ((g.x - f.x) * (t.x - f.x) + (g.y - f.y) * (t.y - f.y)) / lp;
                positive += lp;
                negative += ln;
                overlap += Math.max(0, Math.min(lp, offset + ln) - Math.max(0, offset));
            }
        }
        return Math.max(0, Math.max(positive, negative) - overlap);
    }

    /** Native group membership survives geometric editing, without coordinate selection. */
    private static String coupledCondition(Project p, DifferentialPair d) {
        for (CoupledRoute c : p.coupledRoutes)
            if (c.pairId.equals(d.id)) return "A.memberOfGroup('" + groupName(d.id) + "')";
        return "";
    }

    private static String groupName(String pairId) {
        return "PCBCreator Coupled " + pairId;
    }

    private static Map<String, Set<String>> groups(Project p) {
        Map<String, Set<String>> result = new TreeMap<>();
        for (CoupledRoute c : p.coupledRoutes) {
            Set<String> members = result.computeIfAbsent(groupName(c.pairId), k -> new TreeSet<>());
            for (int i = c.positiveFrom + 1; i <= c.positiveTo; i++)
                members.add(KiCadExporter.uuid(c.positiveTrack + "segment" + i));
            for (int i = c.negativeFrom + 1; i <= c.negativeTo; i++)
                members.add(KiCadExporter.uuid(c.negativeTrack + "segment" + i));
        }
        return result;
    }

    static String pcb(String text, Project p) {
        if (p.coupledRoutes.isEmpty()) return text;
        int end = text.lastIndexOf(')');
        StringBuilder out = new StringBuilder(text.substring(0, end));
        for (Map.Entry<String, Set<String>> e : groups(p).entrySet()) {
            String id = e.getKey().substring("PCBCreator Coupled ".length());
            out.append(" (group ")
                    .append(KiCadExporter.q(e.getKey()))
                    .append(" (id ")
                    .append(KiCadExporter.uuid("pairgroup:" + id))
                    .append(") (members");
            for (String member : e.getValue()) out.append(' ').append(member);
            out.append("))\n");
        }
        return out.append(text.substring(end)).toString();
    }

    static void groupSyntax(SExpression.Node item) {
        if (item.items.size() != 4
                || !item.atom(1).startsWith("PCBCreator Coupled ")
                || !item.atom(1)
                        .substring("PCBCreator Coupled ".length())
                        .matches("[A-Za-z0-9_.:-]{1,128}"))
            throw new IllegalArgumentException("Unsupported native group");
        SExpression.Node id = item.required("id"), members = item.required("members");
        if (id.items.size() != 2 || members.items.size() < 2 || members.items.size() > 8193)
            throw new IllegalArgumentException("Invalid native pair group cardinality");
    }

    static void verifyGroups(String text, Project p) {
        Map<String, Set<String>> expected = groups(p), actual = new TreeMap<>();
        SExpression.Node board = SExpression.read(text);
        Map<String, SExpression.Node> segments = new HashMap<>();
        for (Object o : board.items)
            if (o instanceof SExpression.Node) {
                SExpression.Node n = (SExpression.Node) o;
                if (n.name().equals("segment")) {
                    SExpression.Node uuid = n.optional("uuid");
                    if (uuid == null) uuid = n.required("tstamp");
                    if (segments.put(uuid.atom(1), n) != null)
                        throw new IllegalArgumentException("Duplicate native segment UUID");
                }
            }
        for (Object o : board.items)
            if (o instanceof SExpression.Node) {
                SExpression.Node item = (SExpression.Node) o;
                if (item.name().equals("group")) {
                    groupSyntax(item);
                    String name = item.atom(1), id = name.substring("PCBCreator Coupled ".length());
                    if (!item.required("id").atom(1).equals(KiCadExporter.uuid("pairgroup:" + id)))
                        throw new IllegalArgumentException("Native pair group identity changed");
                    Set<String> members = new TreeSet<>();
                    SExpression.Node m = item.required("members");
                    for (int i = 1; i < m.items.size(); i++)
                        if (!members.add(m.atom(i)))
                            throw new IllegalArgumentException(
                                    "Duplicate native pair group member");
                    if (actual.put(name, members) != null)
                        throw new IllegalArgumentException("Duplicate native pair group");
                }
            }
        for (CoupledRoute c : p.coupledRoutes) {
            nativeMembers(
                    segments, PairGeometry.track(p, c.positiveTrack), c.positiveFrom, c.positiveTo);
            nativeMembers(
                    segments, PairGeometry.track(p, c.negativeTrack), c.negativeFrom, c.negativeTo);
        }
        if (!actual.equals(expected))
            throw new IllegalArgumentException(
                    "Native coupled groups contradict declared coupled/fanout geometry");
    }

    private static void nativeMembers(
            Map<String, SExpression.Node> segments, Track t, int from, int to) {
        for (int i = from + 1; i <= to; i++) {
            SExpression.Node n = segments.get(KiCadExporter.uuid(t.id + "segment" + i));
            if (n == null)
                throw new IllegalArgumentException(
                        "Native coupled member UUID no longer resolves to its segment");
            SExpression.Node a = n.required("start"), b = n.required("end");
            Point f = new Point(a.number(1), a.number(2)),
                    end = new Point(b.number(1), b.number(2));
            Point expected = t.points.get(i - 1), expectedEnd = t.points.get(i);
            if (!((close(f, expected) && close(end, expectedEnd))
                            || (close(f, expectedEnd) && close(end, expected)))
                    || Math.abs(n.required("width").number(1) - t.width) > EPS
                    || !n.required("layer").atom(1).equals(Layers.nativeName(t.layer)))
                throw new IllegalArgumentException(
                        "Native coupled member UUID refers to changed geometry");
        }
    }

    private static String n(double d) {
        return KiCadExporter.n(d);
    }

    private static void nativeNames(DifferentialPair d) {
        String p = d.positiveNet, n = d.negativeNet;
        if (p.length() < 2
                || !p.matches("[A-Za-z0-9_./+-]{1,128}")
                || !n.matches("[A-Za-z0-9_./+-]{1,128}")
                || !((p.endsWith("+") && n.equals(p.substring(0, p.length() - 1) + "-"))
                        || (p.endsWith("P") && n.equals(p.substring(0, p.length() - 1) + "N"))))
            throw new IllegalArgumentException(
                    "KiCad requires matching +/− or P/N polarity suffixes; native pair export would"
                            + " lose identity");
    }

    /** Restore grouping only after every exported segment still has exact native geometry. */
    static void read(Map<String, Object> metadata, Project p) {
        PairCodec.read(metadata, p);
        if (p.differentialPairs.isEmpty()) {
            if (metadata.containsKey("coupledGeometry"))
                throw new IllegalArgumentException("Orphan native coupled geometry");
            return;
        }
        Set<Track> consumed = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Track> grouped = new ArrayList<>();
        int work = 0, points = 0;
        for (Object o : ProjectCodec.list(metadata, "coupledGeometry", 1024)) {
            Map<String, Object> m = ProjectCodec.object(o, "coupled native track");
            if (!m.keySet()
                    .equals(new HashSet<>(Arrays.asList("id", "net", "layer", "width", "points"))))
                throw new IllegalArgumentException("Unsupported native coupling geometry field");
            Track t = new Track();
            t.id = ProjectCodec.str(m, "id");
            t.net = ProjectCodec.str(m, "net");
            t.layer = ProjectCodec.integer(m, "layer");
            t.width = ProjectCodec.num(m, "width");
            List<?> coordinateList = ProjectCodec.list(m, "points", ProjectValidator.MAX_POINTS);
            points += coordinateList.size();
            if (points > ProjectValidator.MAX_POINTS)
                throw new IllegalArgumentException("Native coupling point budget exceeded");
            for (Object value : coordinateList) {
                if (!(value instanceof List) || ((List<?>) value).size() != 2)
                    throw new IllegalArgumentException("Invalid native coupling coordinate");
                List<?> xy = (List<?>) value;
                if (!(xy.get(0) instanceof Number) || !(xy.get(1) instanceof Number))
                    throw new IllegalArgumentException("Invalid native coupling coordinate type");
                t.points.add(
                        new Point(
                                ((Number) xy.get(0)).doubleValue(),
                                ((Number) xy.get(1)).doubleValue()));
            }
            for (int i = 1; i < t.points.size(); i++) {
                Point a = t.points.get(i - 1), b = t.points.get(i);
                Track match = null;
                for (Track candidate : p.tracks) {
                    PairGeometry.cancel();
                    if (++work > 2000000)
                        throw new IllegalArgumentException(
                                "Native coupling reconstruction work budget exceeded");
                    if (!consumed.contains(candidate)
                            && candidate.points.size() == 2
                            && candidate.layer == t.layer
                            && candidate.net.equals(t.net)
                            && Math.abs(candidate.width - t.width) < EPS
                            && ((close(a, candidate.points.get(0))
                                            && close(b, candidate.points.get(1)))
                                    || (close(b, candidate.points.get(0))
                                            && close(a, candidate.points.get(1))))) {
                        if (match != null)
                            throw new IllegalArgumentException(
                                    "Ambiguous duplicate native coupled segment");
                        match = candidate;
                    }
                }
                if (match == null)
                    throw new IllegalArgumentException(
                            "Native copper changed; cannot restore authored coupling without"
                                    + " geometry loss");
                consumed.add(match);
            }
            grouped.add(t);
        }
        p.tracks.removeIf(consumed::contains);
        p.tracks.addAll(grouped);
        ProjectValidator.validate(p);
        for (CoupledRoute c : p.coupledRoutes) PairGeometry.check(p, c);
    }

    private static boolean close(Point a, Point b) {
        return a.distance(b) < EPS;
    }
}
