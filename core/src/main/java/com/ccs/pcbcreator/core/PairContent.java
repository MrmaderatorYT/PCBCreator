package com.ccs.pcbcreator.core;

import java.util.Objects;

/** Exact equality and conservative positive history budgets for every authored pair field. */
final class PairContent {
    private PairContent() {}

    static boolean same(Project a, Project b) {
        if (a.differentialPairs.size() != b.differentialPairs.size()
                || a.coupledRoutes.size() != b.coupledRoutes.size()) return false;
        for (int i = 0; i < a.differentialPairs.size(); i++) {
            DifferentialPair x = a.differentialPairs.get(i), y = b.differentialPairs.get(i);
            if (!Objects.equals(x.id, y.id)
                    || !Objects.equals(x.name, y.name)
                    || !Objects.equals(x.positiveNet, y.positiveNet)
                    || !Objects.equals(x.negativeNet, y.negativeNet)
                    || !d(x.width, y.width)
                    || !d(x.gap, y.gap)
                    || !d(x.gapTolerance, y.gapTolerance)
                    || !d(x.skewTolerance, y.skewTolerance)
                    || !d(x.targetLength, y.targetLength)
                    || !d(x.lengthTolerance, y.lengthTolerance)
                    || !d(x.maxFanoutLength, y.maxFanoutLength)) return false;
        }
        for (int i = 0; i < a.coupledRoutes.size(); i++) {
            CoupledRoute x = a.coupledRoutes.get(i), y = b.coupledRoutes.get(i);
            if (!Objects.equals(x.id, y.id)
                    || !Objects.equals(x.pairId, y.pairId)
                    || !Objects.equals(x.positiveTrack, y.positiveTrack)
                    || !Objects.equals(x.negativeTrack, y.negativeTrack)
                    || x.positiveFrom != y.positiveFrom
                    || x.positiveTo != y.positiveTo
                    || x.negativeFrom != y.negativeFrom
                    || x.negativeTo != y.negativeTo) return false;
        }
        return true;
    }

    private static boolean d(double a, double b) {
        return Double.doubleToLongBits(a) == Double.doubleToLongBits(b);
    }

    static long heap(Project p) {
        long n = 80 + 16L * p.differentialPairs.size();
        for (DifferentialPair d : p.differentialPairs)
            n +=
                    192
                            + ProjectContent.stringBytes(d.id)
                            + ProjectContent.stringBytes(d.name)
                            + ProjectContent.stringBytes(d.positiveNet)
                            + ProjectContent.stringBytes(d.negativeNet);
        for (CoupledRoute c : p.coupledRoutes)
            n +=
                    192
                            + ProjectContent.stringBytes(c.id)
                            + ProjectContent.stringBytes(c.pairId)
                            + ProjectContent.stringBytes(c.positiveTrack)
                            + ProjectContent.stringBytes(c.negativeTrack);
        return n;
    }

    static long serialized(Project p) {
        long n = 64;
        for (DifferentialPair d : p.differentialPairs)
            n +=
                    1024
                            + 6L
                                    * (d.id.length()
                                            + d.name.length()
                                            + d.positiveNet.length()
                                            + d.negativeNet.length());
        for (CoupledRoute c : p.coupledRoutes)
            n +=
                    768
                            + 6L
                                    * (c.id.length()
                                            + c.pairId.length()
                                            + c.positiveTrack.length()
                                            + c.negativeTrack.length());
        return n;
    }
}
