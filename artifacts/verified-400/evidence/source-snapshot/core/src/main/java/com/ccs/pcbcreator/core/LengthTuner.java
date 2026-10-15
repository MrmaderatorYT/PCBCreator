package com.ccs.pcbcreator.core;

import java.util.*;

/** Analytic single-bump tuner with measured final path, atomic guards and terminal partitions. */
public final class LengthTuner {
    private static final double EPS = 1e-8;

    private LengthTuner() {}

    public static CopperEditResult tune(Project original, LengthTuningRequest r) {
        try {
            PairGeometry.cancel();
            validate(r.targetLength, r.tolerance, r.maxAmplitude);
            ProjectValidator.validate(original);
            if (ProjectContent.estimatedHeapBytes(original) > 32L * 1024 * 1024)
                throw new IllegalArgumentException("Tuning source budget exceeded");
            Project source = original.copy(), candidate = source.copy();
            Track old = PairGeometry.track(source, r.trackId),
                    t = PairGeometry.track(candidate, r.trackId);
            if (r.segment < 0 || r.segment >= old.points.size() - 1)
                throw new IllegalArgumentException("Missing tuning segment");
            ZoneFiller.FillResult before = ZoneFiller.fill(source);
            TrackLengths.Measurement measurement =
                    TrackLengths.measure(source, r.startTerminal, r.endTerminal, before);
            if (!measurement.trackIds.contains(t.id))
                throw new IllegalArgumentException(
                        "Selected track is outside measured unique path");
            double gain = r.targetLength - measurement.length;
            if (gain < -r.tolerance)
                throw new IllegalArgumentException(
                        "Length shortening is unsupported; select a smaller authored path first");
            List<Point> bump =
                    meander(
                            old.points.get(r.segment),
                            old.points.get(r.segment + 1),
                            Math.max(0, gain),
                            r.maxAmplitude,
                            r.posture,
                            r.left);
            replace(t.points, r.segment, bump);
            PairGeometry.posture(t.points, r.posture);
            for (CoupledRoute c : candidate.coupledRoutes) {
                if (c.positiveTrack.equals(t.id)) adjust(c, true, r.segment, bump.size() - 2);
                if (c.negativeTrack.equals(t.id)) adjust(c, false, r.segment, bump.size() - 2);
            }
            ZoneFiller.FillResult fill =
                    CopperEditProof.prove(source, candidate, Collections.singletonList(t));
            TrackLengths.Measurement finalLength =
                    TrackLengths.measure(candidate, r.startTerminal, r.endTerminal, fill);
            if (Math.abs(finalLength.length - r.targetLength) > r.tolerance + EPS)
                throw new IllegalArgumentException(
                        "Measured target length could not be reached within tolerance");
            List<Issue> pairIssues = PairAnalysis.check(candidate, fill);
            if (!pairIssues.isEmpty())
                throw new IllegalArgumentException(pairIssues.get(0).message);
            return new CopperEditResult(
                    RoutingResult.Status.READY,
                    Collections.emptyList(),
                    source,
                    Collections.emptyList(),
                    Collections.singletonList(t),
                    candidate.coupledRoutes,
                    Collections.singletonList(finalLength),
                    null);
        } catch (IllegalArgumentException | NullPointerException e) {
            return CopperEditResult.rejected(e);
        }
    }

    /**
     * Tune a straight complete coupled span jointly; paired offsets are regenerated from one
     * meander.
     */
    public static CopperEditResult tunePair(
            Project original,
            String coupledRouteId,
            String ps,
            String pe,
            String ns,
            String ne,
            double target,
            double tolerance,
            double maxAmplitude,
            RoutingRequest.Posture posture,
            boolean left) {
        try {
            PairGeometry.cancel();
            validate(target, tolerance, maxAmplitude);
            ProjectValidator.validate(original);
            if (ProjectContent.estimatedHeapBytes(original) > 32L * 1024 * 1024)
                throw new IllegalArgumentException("Tuning source budget exceeded");
            Project source = original.copy(), candidate = source.copy();
            CoupledRoute c = null;
            for (CoupledRoute x : candidate.coupledRoutes) if (x.id.equals(coupledRouteId)) c = x;
            if (c == null) throw new IllegalArgumentException("Missing coupled route");
            if (c.positiveTo - c.positiveFrom != 1 || c.negativeTo - c.negativeFrom != 1)
                throw new IllegalArgumentException(
                        "Joint tuning currently requires one straight complete coupled span");
            DifferentialPair d = PairRules.find(source, c.pairId);
            Track p = PairGeometry.track(candidate, c.positiveTrack),
                    n = PairGeometry.track(candidate, c.negativeTrack);
            ZoneFiller.FillResult before = ZoneFiller.fill(source);
            TrackLengths.Measurement pl = TrackLengths.measure(source, ps, pe, before),
                    nl = TrackLengths.measure(source, ns, ne, before);
            if (!pl.net.equals(d.positiveNet)
                    || !nl.net.equals(d.negativeNet)
                    || !pl.trackIds.contains(p.id)
                    || !nl.trackIds.contains(n.id))
                throw new IllegalArgumentException("Joint tuning terminal polarity/path mismatch");
            Point pa = p.points.get(c.positiveFrom),
                    pb = p.points.get(c.positiveTo),
                    na = n.points.get(c.negativeFrom),
                    nb = n.points.get(c.negativeTo);
            Point a = new Point((pa.x + na.x) / 2, (pa.y + na.y) / 2),
                    b = new Point((pb.x + nb.x) / 2, (pb.y + nb.y) / 2);
            double gain = target - (pl.length + nl.length) / 2;
            if (gain < -tolerance)
                throw new IllegalArgumentException("Joint length shortening is unsupported");
            List<Point> spine = meander(a, b, Math.max(0, gain), maxAmplitude, posture, left);
            double cross = (b.x - a.x) * (pa.y - a.y) - (b.y - a.y) * (pa.x - a.x);
            double half = (d.width + d.gap) / 2 * Math.signum(cross);
            List<Point> positive = CoupledRouter.offset(spine, half),
                    negative = CoupledRouter.offset(spine, -half);
            if (positive.get(0).distance(pa) > EPS
                    || positive.get(positive.size() - 1).distance(pb) > EPS
                    || negative.get(0).distance(na) > EPS
                    || negative.get(negative.size() - 1).distance(nb) > EPS)
                throw new IllegalArgumentException(
                        "Coupled span endpoints are not normal-aligned offsets");
            replace(p.points, c.positiveFrom, positive);
            replace(n.points, c.negativeFrom, negative);
            c.positiveTo = c.positiveFrom + positive.size() - 1;
            c.negativeTo = c.negativeFrom + negative.size() - 1;
            PairGeometry.posture(p.points, posture);
            PairGeometry.posture(n.points, posture);
            ZoneFiller.FillResult fill =
                    CopperEditProof.prove(source, candidate, Arrays.asList(p, n));
            PairGeometry.Coupling coupling = PairGeometry.check(candidate, c);
            TrackLengths.Measurement pm = TrackLengths.measure(candidate, ps, pe, fill),
                    nm = TrackLengths.measure(candidate, ns, ne, fill);
            if (Math.abs(pm.length - target) > tolerance + EPS
                    || Math.abs(nm.length - target) > tolerance + EPS)
                throw new IllegalArgumentException(
                        "Joint measured target length is outside tolerance");
            CoupledRouter.lengths(d, pm.length, nm.length);
            return new CopperEditResult(
                    RoutingResult.Status.READY,
                    Collections.emptyList(),
                    source,
                    Collections.emptyList(),
                    Arrays.asList(p, n),
                    candidate.coupledRoutes,
                    Arrays.asList(pm, nm),
                    coupling);
        } catch (IllegalArgumentException | NullPointerException e) {
            return CopperEditResult.rejected(e);
        }
    }

    private static void adjust(CoupledRoute c, boolean positive, int segment, int added) {
        int from = positive ? c.positiveFrom : c.negativeFrom,
                to = positive ? c.positiveTo : c.negativeTo;
        if (segment >= from && segment < to)
            throw new IllegalArgumentException(
                    "Use joint pair tuning for a coupled segment; independent polarity tuning is"
                            + " unsupported");
        if (segment < from) {
            if (positive) {
                c.positiveFrom += added;
                c.positiveTo += added;
            } else {
                c.negativeFrom += added;
                c.negativeTo += added;
            }
        }
    }

    static List<Point> meander(
            Point a,
            Point b,
            double gain,
            double maxAmplitude,
            RoutingRequest.Posture posture,
            boolean left) {
        PairGeometry.posture(Arrays.asList(a, b), posture);
        double length = a.distance(b);
        if (gain < EPS) return new ArrayList<>(Arrays.asList(a, b));
        double ux = (b.x - a.x) / length,
                uy = (b.y - a.y) / length,
                nx = -uy * (left ? 1 : -1),
                ny = ux * (left ? 1 : -1);
        // 90 mode supports axis-aligned spans; 45 mode permits axis-aligned or diagonal spans,
        // because ±45-degree legs around either remain in the allowed eight directions.
        double amp =
                posture == RoutingRequest.Posture.NINETY
                        ? gain / 2
                        : gain / (2 * (Math.sqrt(2) - 1));
        if (amp > maxAmplitude + EPS)
            throw new IllegalArgumentException(
                    "Target requires amplitude outside bounded tuning region");
        double lead = length / 4;
        List<Point> points = new ArrayList<>();
        points.add(a);
        points.add(at(a, ux, uy, nx, ny, lead, 0));
        if (posture == RoutingRequest.Posture.NINETY) {
            points.add(at(a, ux, uy, nx, ny, lead, amp));
            points.add(at(a, ux, uy, nx, ny, length - lead, amp));
        } else {
            if (2 * (lead + amp) >= length - EPS)
                throw new IllegalArgumentException(
                        "45-degree tuning target exceeds available straight span");
            points.add(at(a, ux, uy, nx, ny, lead + amp, amp));
            points.add(at(a, ux, uy, nx, ny, length - lead - amp, amp));
        }
        points.add(at(a, ux, uy, nx, ny, length - lead, 0));
        points.add(b);
        PairGeometry.posture(points, posture);
        return points;
    }

    private static Point at(
            Point a, double ux, double uy, double nx, double ny, double along, double normal) {
        return new Point(a.x + ux * along + nx * normal, a.y + uy * along + ny * normal);
    }

    private static void replace(List<Point> out, int segment, List<Point> vertices) {
        out.remove(segment + 1);
        out.addAll(segment + 1, vertices.subList(1, vertices.size()));
    }

    private static void validate(double target, double tolerance, double amplitude) {
        if (!Double.isFinite(target)
                || target <= 0
                || target > 1000000
                || !Double.isFinite(tolerance)
                || tolerance < .000001
                || tolerance > 10000
                || !Double.isFinite(amplitude)
                || amplitude <= 0
                || amplitude > 1000)
            throw new IllegalArgumentException("Invalid bounded tuning target/tolerance/amplitude");
    }
}
