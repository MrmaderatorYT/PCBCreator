package com.ccs.pcbcreator.core;

import java.util.*;

/** Joint miter-offset generation; neither polarity is independently routed or committed. */
public final class CoupledRouter {
    private static final double EPS = 1e-8;

    private CoupledRouter() {}

    public static CopperEditResult route(Project original, PairRoutingRequest r) {
        try {
            PairGeometry.cancel();
            ProjectValidator.validate(original);
            if (ProjectContent.estimatedHeapBytes(original) > 32L * 1024 * 1024)
                throw new IllegalArgumentException("Pair source budget exceeded");
            if (r == null || r.spine.size() < 2 || r.spine.size() > 256 || r.fanoutElbow == null)
                throw new IllegalArgumentException(
                        "Paired spine needs 2..256 vertices and an explicit elbow");
            PairGeometry.posture(r.spine, r.posture);
            Layers.of(original).require(r.layer);
            DifferentialPair d = PairRules.find(original, r.pairId);
            Project source = original.copy(), candidate = source.copy();
            ZoneFiller.FillResult sourceFill = ZoneFiller.fill(source);
            if (!sourceFill.valid())
                throw new IllegalArgumentException("Source fill cannot certify pair anchors");
            Connectivity.PhysicalSnapshot terminals =
                    Connectivity.physicalSnapshot(source, sourceFill);
            Point ps = anchor(terminals, r.positiveStart, d.positiveNet, r.layer),
                    pe = anchor(terminals, r.positiveEnd, d.positiveNet, r.layer),
                    ns = anchor(terminals, r.negativeStart, d.negativeNet, r.layer),
                    ne = anchor(terminals, r.negativeEnd, d.negativeNet, r.layer);
            double half = (d.width + d.gap) / 2 * (r.positiveLeft ? 1 : -1);
            List<Point> positive = offset(r.spine, half), negative = offset(r.spine, -half);
            Track p = new Track(), n = new Track();
            p.id = r.positiveTrackId;
            n.id = r.negativeTrackId;
            p.net = d.positiveNet;
            n.net = d.negativeNet;
            p.width = n.width = d.width;
            p.layer = n.layer = r.layer;
            CoupledRoute c = new CoupledRoute();
            c.id = r.routeId;
            c.pairId = d.id;
            c.positiveTrack = p.id;
            c.negativeTrack = n.id;
            c.positiveFrom = attach(p.points, ps, positive, pe, r.posture, r.fanoutElbow);
            c.positiveTo = c.positiveFrom + positive.size() - 1;
            c.negativeFrom = attach(n.points, ns, negative, ne, r.posture, r.fanoutElbow);
            c.negativeTo = c.negativeFrom + negative.size() - 1;
            PairGeometry.posture(p.points, r.posture);
            PairGeometry.posture(n.points, r.posture);
            candidate.tracks.add(p);
            candidate.tracks.add(n);
            candidate.coupledRoutes.add(c);
            ZoneFiller.FillResult fill =
                    CopperEditProof.prove(source, candidate, Arrays.asList(p, n));
            PairGeometry.Coupling coupling = PairGeometry.check(candidate, c);
            TrackLengths.Measurement
                    pl = TrackLengths.measure(candidate, r.positiveStart, r.positiveEnd, fill),
                    nl = TrackLengths.measure(candidate, r.negativeStart, r.negativeEnd, fill);
            lengths(d, pl.length, nl.length);
            return new CopperEditResult(
                    RoutingResult.Status.READY,
                    Collections.emptyList(),
                    source,
                    Arrays.asList(p, n),
                    Collections.emptyList(),
                    candidate.coupledRoutes,
                    Arrays.asList(pl, nl),
                    coupling);
        } catch (IllegalArgumentException e) {
            return CopperEditResult.rejected(e);
        }
    }

    /**
     * Small direct endpoint-intent convenience: one joint analytic midpoint spine, no obstacle
     * search.
     */
    public static CopperEditResult direct(
            Project p,
            String pairId,
            int layer,
            String ps,
            String pe,
            String ns,
            String ne,
            RoutingRequest.Posture posture,
            RoutingRequest.Elbow elbow,
            boolean positiveLeft) {
        try {
            PairGeometry.cancel();
            ProjectValidator.validate(p);
            if (ProjectContent.estimatedHeapBytes(p) > 32L * 1024 * 1024)
                throw new IllegalArgumentException("Pair source budget exceeded");
            DifferentialPair d = PairRules.find(p, pairId);
            ZoneFiller.FillResult f = ZoneFiller.fill(p);
            Connectivity.PhysicalSnapshot s = Connectivity.physicalSnapshot(p, f);
            Point a = mid(anchor(s, ps, d.positiveNet, layer), anchor(s, ns, d.negativeNet, layer)),
                    b =
                            mid(
                                    anchor(s, pe, d.positiveNet, layer),
                                    anchor(s, ne, d.negativeNet, layer));
            return route(
                    p,
                    new PairRoutingRequest(
                            pairId,
                            layer,
                            elbow(a, b, posture, elbow),
                            ps,
                            pe,
                            ns,
                            ne,
                            posture,
                            elbow,
                            positiveLeft));
        } catch (IllegalArgumentException e) {
            return CopperEditResult.rejected(e);
        }
    }

    static void lengths(DifferentialPair d, double p, double n) {
        if (Math.abs(p - n) > d.skewTolerance + EPS)
            throw new IllegalArgumentException("Measured full-path pair skew exceeds tolerance");
        if (d.targetLength > 0
                && (Math.abs(p - d.targetLength) > d.lengthTolerance + EPS
                        || Math.abs(n - d.targetLength) > d.lengthTolerance + EPS))
            throw new IllegalArgumentException(
                    "Measured full-path pair target length is outside tolerance");
    }

    static List<Point> offset(List<Point> spine, double amount) {
        int count = spine.size();
        double[] dx = new double[count - 1], dy = new double[count - 1];
        for (int i = 1; i < count; i++) {
            PairGeometry.cancel();
            double length = spine.get(i - 1).distance(spine.get(i));
            if (length < EPS) throw new IllegalArgumentException("Collapsed pair spine");
            dx[i - 1] = (spine.get(i).x - spine.get(i - 1).x) / length;
            dy[i - 1] = (spine.get(i).y - spine.get(i - 1).y) / length;
        }
        List<Point> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Point p = spine.get(i);
            double nx, ny;
            if (i == 0) {
                nx = -dy[0];
                ny = dx[0];
            } else if (i == count - 1) {
                nx = -dy[i - 1];
                ny = dx[i - 1];
            } else {
                double dot = dx[i - 1] * dx[i] + dy[i - 1] * dy[i];
                if (dot <= -1 + EPS)
                    throw new IllegalArgumentException("Pair spine reversal is unsupported");
                nx = (-dy[i - 1] - dy[i]) / (1 + dot);
                ny = (dx[i - 1] + dx[i]) / (1 + dot);
            }
            out.add(new Point(p.x + amount * nx, p.y + amount * ny));
        }
        for (int i = 1; i < count; i++)
            if ((out.get(i).x - out.get(i - 1).x) * dx[i - 1]
                            + (out.get(i).y - out.get(i - 1).y) * dy[i - 1]
                    <= EPS)
                throw new IllegalArgumentException(
                        "Pair offset reverses/collapses a short corner segment");
        return out;
    }

    static List<Point> elbow(
            Point a, Point b, RoutingRequest.Posture posture, RoutingRequest.Elbow elbow) {
        if (posture == null || elbow == null)
            throw new IllegalArgumentException("Explicit posture and elbow required");
        List<Point> out = new ArrayList<>();
        append(out, a);
        double dx = b.x - a.x, dy = b.y - a.y;
        if (Math.abs(dx) > EPS && Math.abs(dy) > EPS) {
            Point bend;
            if (posture == RoutingRequest.Posture.NINETY)
                bend =
                        elbow == RoutingRequest.Elbow.FIRST
                                ? new Point(b.x, a.y)
                                : new Point(a.x, b.y);
            else {
                double diag = Math.min(Math.abs(dx), Math.abs(dy));
                bend =
                        elbow == RoutingRequest.Elbow.FIRST
                                ? new Point(
                                        a.x + Math.copySign(diag, dx),
                                        a.y + Math.copySign(diag, dy))
                                : new Point(
                                        b.x - Math.copySign(diag, dx),
                                        b.y - Math.copySign(diag, dy));
            }
            append(out, bend);
        }
        append(out, b);
        return out;
    }

    private static int attach(
            List<Point> out,
            Point start,
            List<Point> coupled,
            Point end,
            RoutingRequest.Posture posture,
            RoutingRequest.Elbow elbow) {
        for (Point p : elbow(start, coupled.get(0), posture, elbow)) append(out, p);
        int from = out.size() - 1;
        for (int i = 1; i < coupled.size(); i++) append(out, coupled.get(i));
        for (Point p : elbow(coupled.get(coupled.size() - 1), end, posture, elbow)) append(out, p);
        return from;
    }

    static void append(List<Point> out, Point p) {
        if (out.isEmpty() || out.get(out.size() - 1).distance(p) > EPS) out.add(p);
    }

    private static Point anchor(Connectivity.PhysicalSnapshot s, String id, String net, int layer) {
        Connectivity.PhysicalTerminal t = s.terminals.get(id);
        if (t == null || !net.equals(t.net) || (!t.allLayers && t.layer != layer))
            throw new IllegalArgumentException("Pair terminal identity/net/layer mismatch");
        return t.position;
    }

    private static Point mid(Point a, Point b) {
        return new Point((a.x + b.x) / 2, (a.y + b.y) / 2);
    }
}
