package com.ccs.pcbcreator.core;

import java.util.*;

/** Strict version-one optional pair extension; omitted array preserves every legacy document. */
final class PairCodec {
    private PairCodec() {}

    static List<Object> objects(Project p) {
        List<Object> a = new ArrayList<>();
        for (DifferentialPair d : p.differentialPairs)
            a.add(
                    ProjectCodec.map(
                            "id",
                            d.id,
                            "name",
                            d.name,
                            "positiveNet",
                            d.positiveNet,
                            "negativeNet",
                            d.negativeNet,
                            "width",
                            d.width,
                            "gap",
                            d.gap,
                            "gapTolerance",
                            d.gapTolerance,
                            "skewTolerance",
                            d.skewTolerance,
                            "targetLength",
                            d.targetLength,
                            "lengthTolerance",
                            d.lengthTolerance,
                            "maxFanoutLength",
                            d.maxFanoutLength));
        return a;
    }

    static void write(Map<String, Object> root, Project p) {
        if (!p.differentialPairs.isEmpty()) root.put("differentialPairs", objects(p));
        if (!p.coupledRoutes.isEmpty()) {
            List<Object> a = new ArrayList<>();
            for (CoupledRoute c : p.coupledRoutes)
                a.add(
                        ProjectCodec.map(
                                "id",
                                c.id,
                                "pairId",
                                c.pairId,
                                "positiveTrack",
                                c.positiveTrack,
                                "negativeTrack",
                                c.negativeTrack,
                                "positiveFrom",
                                c.positiveFrom,
                                "positiveTo",
                                c.positiveTo,
                                "negativeFrom",
                                c.negativeFrom,
                                "negativeTo",
                                c.negativeTo));
            root.put("coupledRoutes", a);
        }
    }

    static void read(Map<String, Object> root, Project p) {
        if (root.containsKey("differentialPairs"))
            for (Object o : ProjectCodec.list(root, "differentialPairs", PairRules.MAX_PAIRS)) {
                Map<String, Object> m = ProjectCodec.object(o, "differential pair");
                Set<String> expected =
                        new HashSet<>(
                                Arrays.asList(
                                        "id",
                                        "name",
                                        "positiveNet",
                                        "negativeNet",
                                        "width",
                                        "gap",
                                        "gapTolerance",
                                        "skewTolerance",
                                        "targetLength",
                                        "lengthTolerance",
                                        "maxFanoutLength"));
                if (!m.keySet().equals(expected))
                    throw new IllegalArgumentException(
                            "Missing or unsupported differential pair field");
                DifferentialPair d = new DifferentialPair();
                d.id = ProjectCodec.str(m, "id");
                d.name = ProjectCodec.str(m, "name");
                d.positiveNet = ProjectCodec.str(m, "positiveNet");
                d.negativeNet = ProjectCodec.str(m, "negativeNet");
                d.width = ProjectCodec.num(m, "width");
                d.gap = ProjectCodec.num(m, "gap");
                d.gapTolerance = ProjectCodec.num(m, "gapTolerance");
                d.skewTolerance = ProjectCodec.num(m, "skewTolerance");
                d.targetLength = ProjectCodec.num(m, "targetLength");
                d.lengthTolerance = ProjectCodec.num(m, "lengthTolerance");
                d.maxFanoutLength = ProjectCodec.num(m, "maxFanoutLength");
                p.differentialPairs.add(d);
            }
        if (root.containsKey("coupledRoutes"))
            for (Object o : ProjectCodec.list(root, "coupledRoutes", 512)) {
                Map<String, Object> m = ProjectCodec.object(o, "coupled route");
                if (!m.keySet()
                        .equals(
                                new HashSet<>(
                                        Arrays.asList(
                                                "id",
                                                "pairId",
                                                "positiveTrack",
                                                "negativeTrack",
                                                "positiveFrom",
                                                "positiveTo",
                                                "negativeFrom",
                                                "negativeTo"))))
                    throw new IllegalArgumentException(
                            "Missing or unsupported coupled route field");
                CoupledRoute c = new CoupledRoute();
                c.id = ProjectCodec.str(m, "id");
                c.pairId = ProjectCodec.str(m, "pairId");
                c.positiveTrack = ProjectCodec.str(m, "positiveTrack");
                c.negativeTrack = ProjectCodec.str(m, "negativeTrack");
                c.positiveFrom = ProjectCodec.integer(m, "positiveFrom");
                c.positiveTo = ProjectCodec.integer(m, "positiveTo");
                c.negativeFrom = ProjectCodec.integer(m, "negativeFrom");
                c.negativeTo = ProjectCodec.integer(m, "negativeTo");
                p.coupledRoutes.add(c);
            }
    }
}
