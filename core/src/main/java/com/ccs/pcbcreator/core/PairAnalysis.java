package com.ccs.pcbcreator.core;

import java.util.*;

/** Fail-closed fabrication checks for complete two-pad pair nets and persisted coupling ranges. */
public final class PairAnalysis {
    private PairAnalysis() {}

    public static List<Issue> check(Project p, ZoneFiller.FillResult fill) {
        List<Issue> issues = new ArrayList<>();
        if (p.differentialPairs.isEmpty()) return issues;
        try {
            PairRules.validate(p, null);
            Set<String> owned = new HashSet<>();
            for (CoupledRoute c : p.coupledRoutes) {
                PairGeometry.check(p, c);
                owned.add(c.positiveTrack);
                owned.add(c.negativeTrack);
            }
            Connectivity.PhysicalSnapshot physical = Connectivity.physicalSnapshot(p, fill);
            int measuredWork = 0;
            for (DifferentialPair d : p.differentialPairs) {
                PairGeometry.cancel();
                boolean routed = false;
                for (Track t : p.tracks)
                    if (t.net.equals(d.positiveNet) || t.net.equals(d.negativeNet)) {
                        routed = true;
                        if (!owned.contains(t.id))
                            throw new IllegalArgumentException(
                                    "Pair copper requires an explicit coupled/fanout route record");
                    }
                if (!routed) continue;
                List<String> positive = pads(p, d.positiveNet), negative = pads(p, d.negativeNet);
                if (positive.size() != 2 || negative.size() != 2)
                    throw new IllegalArgumentException(
                            "Pair length analysis requires two physical pads per polarity");
                TrackLengths.Measurement
                        a = TrackLengths.measure(p, positive.get(0), positive.get(1), physical),
                        b = TrackLengths.measure(p, negative.get(0), negative.get(1), physical);
                measuredWork += a.work + b.work;
                if (measuredWork > TrackLengths.MAX_WORK)
                    throw new IllegalArgumentException(
                            "Aggregate pair length work budget exceeded");
                double pc = 0, nc = 0;
                for (CoupledRoute c : p.coupledRoutes)
                    if (c.pairId.equals(d.id)) {
                        PairGeometry.Coupling coupling = PairGeometry.check(p, c);
                        pc += coupling.positiveCoupled;
                        nc += coupling.negativeCoupled;
                    }
                if (a.planarLength - pc > d.maxFanoutLength + 1e-8
                        || b.planarLength - nc > d.maxFanoutLength + 1e-8)
                    throw new IllegalArgumentException(
                            "Total uncoupled terminal fanout exceeds pair policy");
                CoupledRouter.lengths(d, a.length, b.length);
            }
        } catch (IllegalArgumentException e) {
            issues.add(
                    new Issue(
                            "ERROR",
                            Thread.currentThread().isInterrupted()
                                    ? "PAIR_CANCELLED"
                                    : "PAIR_CONSTRAINT",
                            e.getMessage(),
                            p.id,
                            0,
                            0));
        }
        return issues;
    }

    static List<String> pads(Project p, String net) {
        List<String> result = new ArrayList<>();
        for (Component c : p.components) {
            int index = 0;
            for (Pad pad : p.part(c.libraryId).pads) {
                if (net.equals(c.pinNets.get(pad.number)))
                    result.add(Connectivity.padTerminal(c.id, index));
                index++;
            }
        }
        return result;
    }

    static String manifest(Project p) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("format", "pcbcreator-differential-geometry-v1");
        root.put(
                "lengthConvention",
                "physical track centrelines plus used copper-centre via traversal; excludes"
                        + " pad-to-die delay");
        root.put(
                "nativeViaLengthBoundary",
                "KiCad 10 native length may use a different via-height convention; via-bearing"
                    + " authored pair native policy export is rejected");
        PairCodec.write(root, p);
        List<Object> measurements = new ArrayList<>();
        ZoneFiller.FillResult fill = ZoneFiller.fill(p);
        List<Issue> issues = check(p, fill);
        if (!issues.isEmpty()) throw new IllegalArgumentException(issues.get(0).message);
        for (DifferentialPair d : p.differentialPairs) {
            List<String> a = pads(p, d.positiveNet), b = pads(p, d.negativeNet);
            if (a.size() == 2 && b.size() == 2) {
                boolean routed = false;
                for (Track t : p.tracks) if (t.net.equals(d.positiveNet)) routed = true;
                if (routed) {
                    TrackLengths.Measurement x = TrackLengths.measure(p, a.get(0), a.get(1), fill),
                            y = TrackLengths.measure(p, b.get(0), b.get(1), fill);
                    measurements.add(
                            ProjectCodec.map(
                                    "pairId",
                                    d.id,
                                    "positiveLength",
                                    x.length,
                                    "negativeLength",
                                    y.length,
                                    "skew",
                                    Math.abs(x.length - y.length),
                                    "positivePlanar",
                                    x.planarLength,
                                    "negativePlanar",
                                    y.planarLength,
                                    "positiveVia",
                                    x.viaLength,
                                    "negativeVia",
                                    y.viaLength));
                }
            }
        }
        root.put("measurements", measurements);
        return Json.write(root);
    }
}
