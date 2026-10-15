package com.ccs.pcbcreator.core;

import java.util.*;

/**
 * Exact finite-segment coupled spacing proof, including swept corners and distant self-approaches.
 */
public final class PairGeometry {
    private static final double EPS = 1e-8;

    private PairGeometry() {}

    public static final class Coupling {
        public final double positiveCoupled,
                negativeCoupled,
                positiveFanout,
                negativeFanout,
                minimumGap;

        private Coupling(double p, double n, double pf, double nf, double g) {
            positiveCoupled = p;
            negativeCoupled = n;
            positiveFanout = pf;
            negativeFanout = nf;
            minimumGap = g;
        }
    }

    public static Coupling check(Project p, CoupledRoute c) {
        PairRules.validateRoutes(p, new HashSet<>());
        DifferentialPair d = PairRules.find(p, c.pairId);
        Track a = track(p, c.positiveTrack), b = track(p, c.negativeTrack);
        List<Point> x = a.points.subList(c.positiveFrom, c.positiveTo + 1),
                y = b.points.subList(c.negativeFrom, c.negativeTo + 1);
        if (x.size() != y.size() || x.size() < 2 || x.size() > 256)
            bad("Invalid paired segment cardinality");
        double sign = 0, min = Double.POSITIVE_INFINITY;
        for (int i = 1; i < x.size(); i++) {
            cancel();
            Point f = x.get(i - 1), t = x.get(i), g = y.get(i - 1), u = y.get(i);
            double len = f.distance(t), other = g.distance(u);
            if (len < EPS || other < EPS) bad("Collapsed paired offset segment");
            double dx = (t.x - f.x) / len,
                    dy = (t.y - f.y) / len,
                    ex = (u.x - g.x) / other,
                    ey = (u.y - g.y) / other;
            if (Math.abs(dx * ey - dy * ex) > EPS || dx * ex + dy * ey < 1 - EPS)
                bad("Corresponding coupled segments are not parallel in the same direction");
            double signed = dx * (g.y - f.y) - dy * (g.x - f.x), gap = Math.abs(signed) - d.width;
            if (gap < d.gap - d.gapTolerance - EPS || gap > d.gap + d.gapTolerance + EPS)
                bad("Coupled segment spacing violates authored gap tolerance");
            if (sign == 0) sign = Math.signum(signed);
            else if (sign != Math.signum(signed)) bad("Coupled polarities switch sides");
            double offset = (g.x - f.x) * dx + (g.y - f.y) * dy;
            if (Math.min(len, offset + other) - Math.max(0, offset) < EPS)
                bad("Coupled segments have no parallel overlap");
        }
        for (int i = 1; i < x.size(); i++)
            for (int j = 1; j < y.size(); j++) {
                cancel();
                double gap =
                        Geometry.segmentDistance(x.get(i - 1), x.get(i), y.get(j - 1), y.get(j))
                                - d.width;
                min = Math.min(min, gap);
                if (gap < d.gap - d.gapTolerance - EPS)
                    bad("Swept pair corner/self-approach violates minimum coupled gap");
            }
        self(x, d.width);
        self(y, d.width);
        double pl = length(x),
                nl = length(y),
                pf = length(a.points) - pl,
                nf = length(b.points) - nl;
        if (pf > d.maxFanoutLength + EPS || nf > d.maxFanoutLength + EPS)
            bad("Declared uncoupled terminal fanout exceeds pair policy");
        return new Coupling(pl, nl, pf, nf, min);
    }

    static void self(List<Point> x, double width) {
        for (int i = 1; i < x.size() - 1; i++) {
            Point a = x.get(i - 1), b = x.get(i), c = x.get(i + 1);
            double dx = b.x - a.x, dy = b.y - a.y, ex = c.x - b.x, ey = c.y - b.y;
            if (Math.abs(dx * ey - dy * ex) < EPS && dx * ex + dy * ey < 0)
                bad("Offset adjacent reversal creates overlapping copper");
        }
        for (int i = 1; i < x.size(); i++)
            for (int j = i + 2; j < x.size(); j++) {
                cancel();
                if (Geometry.segmentDistance(x.get(i - 1), x.get(i), x.get(j - 1), x.get(j))
                        <= width + EPS) bad("Offset self-approach creates a copper shortcut");
            }
    }

    static Track track(Project p, String id) {
        for (Track t : p.tracks) if (t.id.equals(id)) return t;
        throw new IllegalArgumentException("Missing coupled/tuning track");
    }

    public static double length(List<Point> points) {
        double sum = 0;
        for (int i = 1; i < points.size(); i++) sum += points.get(i - 1).distance(points.get(i));
        return sum;
    }

    static void posture(List<Point> p, RoutingRequest.Posture posture) {
        if (posture == null) bad("Missing route posture");
        for (int i = 1; i < p.size(); i++) {
            Point a = p.get(i - 1), b = p.get(i);
            if (a == null
                    || b == null
                    || !Double.isFinite(a.x)
                    || !Double.isFinite(a.y)
                    || !Double.isFinite(b.x)
                    || !Double.isFinite(b.y)
                    || Math.abs(a.x) > 1000000
                    || Math.abs(a.y) > 1000000
                    || Math.abs(b.x) > 1000000
                    || Math.abs(b.y) > 1000000) bad("Invalid routing coordinate");
            double dx = Math.abs(b.x - a.x), dy = Math.abs(b.y - a.y);
            if (dx + dy < EPS) bad("Zero route segment");
            if (dx > EPS
                    && dy > EPS
                    && (posture == RoutingRequest.Posture.NINETY || Math.abs(dx - dy) > EPS))
                bad("Segment violates selected 45/90 posture");
        }
    }

    static void cancel() {
        if (Thread.currentThread().isInterrupted()) bad("Pair calculation cancelled");
    }

    private static void bad(String m) {
        throw new IllegalArgumentException(m);
    }
}
