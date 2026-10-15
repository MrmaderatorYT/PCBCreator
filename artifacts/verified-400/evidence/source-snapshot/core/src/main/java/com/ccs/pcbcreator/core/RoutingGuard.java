package com.ccs.pcbcreator.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Candidate-only gate for manual copper transactions on a polygonal 2..32-layer board. The caller
 * supplies a canonical project snapshot and a new/replacement track, via or mechanical hole; an
 * existing object with the candidate's ID is excluded. Existing unrelated DRC violations do not
 * prevent an otherwise safe repair. Unsupported unfilled zones are rejected because their eventual
 * copper cannot be evaluated. No ratsnest, net rebuilding, project copying, or whole-board pairwise
 * check is performed. Cancellation and exhaustion are errors, so an incomplete check never permits
 * a transaction. Use the same detached candidate project for an atomic track/via layer transition,
 * validating both objects after both have been added.
 */
public final class RoutingGuard {
    private static final int MAX_WORK = 2_000_000, MAX_ISSUES = 1_000;
    private static final double EPS = 1e-8, MIN_ANNULAR_RING = .1;

    private RoutingGuard() {}

    public static List<Issue> validateTrack(Project project, Track track) {
        return validateTrack(project, track, null);
    }

    /** Reuses a fill computed after this candidate and all atomic peers were added. */
    public static List<Issue> validateTrack(
            Project project, Track track, ZoneFiller.FillResult fill) {
        Context c = new Context(project, track == null ? "" : track.id, fill);
        try {
            if (!c.board()) return c.issues;
            if (track == null) {
                c.error("TRACK_GEOMETRY", "Missing candidate track.", 0, 0);
                return c.issues;
            }
            if (track.id == null || track.id.isEmpty()) {
                c.error("INVALID_OBJECT_ID", "Candidate track needs an object identifier.", 0, 0);
                return c.issues;
            }
            Point at = track.points.isEmpty() ? new Point(0, 0) : track.points.get(0);
            if (!c.layers.active(track.layer))
                c.error(
                        "TRACK_LAYER",
                        "Track must use an active copper layer.",
                        at == null ? 0 : at.x,
                        at == null ? 0 : at.y);
            if (!positive(track.width) || track.width + EPS < c.policies.forNet(track.net).minTrack)
                c.error(
                        "TRACK_WIDTH",
                        "Track width is below the board minimum.",
                        at == null ? 0 : at.x,
                        at == null ? 0 : at.y);
            if (track.points.size() < 2)
                c.error("TRACK_GEOMETRY", "A track requires at least two points.", 0, 0);
            if (track.points.size() > ProjectValidator.MAX_POINTS)
                c.error("ROUTING_LIMIT", "Candidate track exceeds the bounded point budget.", 0, 0);
            for (Point p : track.points) {
                c.tick();
                if (!finite(p)) {
                    c.error(
                            "NONFINITE_GEOMETRY",
                            "Track contains a missing or non-finite coordinate.",
                            0,
                            0);
                    break;
                }
            }
            if (!c.issues.isEmpty()) return c.issues;
            c.net(track.net, "TRACK", at.x, at.y);
            if (!c.issues.isEmpty()) return c.issues;
            if (!c.verifyZones(track, null, null)) return c.issues;
            List<CopperGeometry.Shape> candidate = new ArrayList<>(track.points.size() - 1);
            for (int i = 1; i < track.points.size(); i++) {
                c.tick();
                CopperGeometry.Shape s =
                        CopperGeometry.stroke(
                                track.id,
                                track.net,
                                track.layer,
                                track.points.get(i - 1),
                                track.points.get(i),
                                track.width);
                candidate.add(s);
                c.edge(s);
            }
            c.clearance(candidate, track.net, track.id, track.layer);
            c.finish();
        } catch (Incomplete ignored) {
        } catch (IllegalArgumentException incomplete) {
            c.error(
                    Thread.currentThread().isInterrupted() ? "ROUTING_CANCELLED" : "ROUTING_LIMIT",
                    incomplete.getMessage(),
                    0,
                    0);
        }
        return c.issues;
    }

    public static List<Issue> validateVia(Project project, Via via) {
        return validateVia(project, via, null);
    }

    public static List<Issue> validateVia(Project project, Via via, ZoneFiller.FillResult fill) {
        Context c = new Context(project, via == null ? "" : via.id, fill);
        try {
            if (!c.board()) return c.issues;
            if (via == null) {
                c.error("VIA_GEOMETRY", "Missing candidate via.", 0, 0);
                return c.issues;
            }
            if (via.id == null || via.id.isEmpty()) {
                c.error("INVALID_OBJECT_ID", "Candidate via needs an object identifier.", 0, 0);
                return c.issues;
            }
            Point at = new Point(via.x, via.y);
            if (!finite(at))
                c.error("NONFINITE_GEOMETRY", "Via contains a non-finite coordinate.", 0, 0);
            if (!positive(via.drill) || via.drill + EPS < c.policies.forNet(via.net).minDrill)
                c.error("DRILL_SIZE", "Via drill is below the board minimum.", via.x, via.y);
            if (!positive(via.diameter) || (via.diameter - via.drill) / 2 + EPS < MIN_ANNULAR_RING)
                c.error(
                        "ANNULAR_RING",
                        "Via requires at least 0.10 mm annular ring.",
                        via.x,
                        via.y);
            if (!c.issues.isEmpty()) return c.issues;
            c.net(via.net, "VIA", via.x, via.y);
            if (!c.issues.isEmpty()) return c.issues;
            if (!c.verifyZones(null, via, null)) return c.issues;
            List<CopperGeometry.Shape> candidate = new ArrayList<>(2);
            for (int layer : c.layers.physicalOrder) {
                CopperGeometry.Shape s =
                        CopperGeometry.stroke(via.id, via.net, layer, at, at, via.diameter);
                candidate.add(s);
                c.edge(s);
            }
            c.clearance(candidate, via.net, via.id, -1);
            c.drillClearance(at, via.drill, via.id, via.net);
            c.finish();
        } catch (Incomplete ignored) {
        } catch (IllegalArgumentException incomplete) {
            c.error(
                    Thread.currentThread().isInterrupted() ? "ROUTING_CANCELLED" : "ROUTING_LIMIT",
                    incomplete.getMessage(),
                    0,
                    0);
        }
        return c.issues;
    }

    /**
     * Mechanical NPTH placement checks every active layer and every drilled wall, without a logical
     * net.
     */
    public static List<Issue> validateHole(Project project, Hole hole) {
        return validateHole(project, hole, null);
    }

    public static List<Issue> validateHole(Project project, Hole hole, ZoneFiller.FillResult fill) {
        Context c = new Context(project, hole == null ? "" : hole.id, fill);
        try {
            if (!c.board()) return c.issues;
            if (hole == null) {
                c.error("HOLE_GEOMETRY", "Missing candidate mechanical hole.", 0, 0);
                return c.issues;
            }
            if (hole.id == null || hole.id.isEmpty()) {
                c.error(
                        "INVALID_OBJECT_ID",
                        "Candidate mechanical hole needs an object identifier.",
                        0,
                        0);
                return c.issues;
            }
            Point at = new Point(hole.x, hole.y);
            if (!finite(at))
                c.error(
                        "NONFINITE_GEOMETRY",
                        "Mechanical hole contains a non-finite coordinate.",
                        0,
                        0);
            if (!positive(hole.diameter) || hole.diameter + EPS < project.rules.minDrill)
                c.error(
                        "DRILL_SIZE",
                        "Mechanical drill is below the board minimum.",
                        hole.x,
                        hole.y);
            if (!c.issues.isEmpty()) return c.issues;
            if (!c.verifyZones(null, null, hole)) return c.issues;
            List<CopperGeometry.Shape> candidate = new ArrayList<>(2);
            c.nonplatedIds.add(hole.id);
            c.boardWork();
            double edge = c.boardGeometry.circleClearance(at, hole.diameter);
            if (edge + EPS < project.rules.edgeClearance)
                c.error(
                        "HOLE_BOARD_EDGE",
                        "Mechanical drilled wall is too close to the finished board edge.",
                        hole.x,
                        hole.y);
            for (int layer : c.layers.physicalOrder)
                candidate.add(CopperGeometry.stroke(hole.id, "", layer, at, at, hole.diameter));
            c.clearance(candidate, "", hole.id, -1);
            c.drillClearance(at, hole.diameter, hole.id, "");
            c.finish();
        } catch (Incomplete ignored) {
        } catch (IllegalArgumentException incomplete) {
            c.error(
                    Thread.currentThread().isInterrupted() ? "ROUTING_CANCELLED" : "ROUTING_LIMIT",
                    incomplete.getMessage(),
                    0,
                    0);
        }
        return c.issues;
    }

    private static final class Incomplete extends RuntimeException {
        Incomplete() {
            super(null, null, false, false);
        }
    }

    private static final class Context {
        final Project p;
        final String id;
        final ZoneFiller.FillResult suppliedFill;
        final List<Issue> issues = new ArrayList<>();
        final Set<String> reported = new HashSet<>(), nonplatedIds = new HashSet<>();
        int work;
        BoardGeometry.Analysis boardGeometry;
        Layers.Snapshot layers;
        NetRules.Snapshot policies;

        Context(Project p, String id, ZoneFiller.FillResult fill) {
            this.p = p;
            this.id = id;
            suppliedFill = fill;
        }

        boolean board() {
            if (Thread.currentThread().isInterrupted()) {
                error("ROUTING_CANCELLED", "Candidate validation was cancelled.", 0, 0);
                return false;
            }
            if (p == null) {
                error("BOARD_DIMENSIONS", "Missing board.", 0, 0);
                return false;
            }
            try {
                layers = Layers.of(p);
                policies = NetRules.of(p);
                for (Track track : p.tracks) {
                    tick();
                    layers.require(track.layer);
                }
                for (Zone zone : p.zones) {
                    tick();
                    layers.require(zone.layer);
                }
            } catch (IllegalArgumentException invalid) {
                error("INVALID_STACK_OR_NET_RULES", invalid.getMessage(), 0, 0);
                return false;
            }
            if (!positive(p.boardWidth) || !positive(p.boardHeight))
                error("BOARD_DIMENSIONS", "Board dimensions must be finite and positive.", 0, 0);
            if (p.rules == null
                    || !positive(p.rules.clearance)
                    || !positive(p.rules.minTrack)
                    || !positive(p.rules.minDrill)
                    || !positive(p.rules.edgeClearance))
                error(
                        "INVALID_RULES",
                        "Board manufacturing rules must be finite and positive.",
                        0,
                        0);
            if (issues.isEmpty())
                try {
                    boardGeometry = new BoardGeometry.Analysis(p);
                } catch (IllegalArgumentException invalid) {
                    error(
                            Thread.currentThread().isInterrupted()
                                    ? "ROUTING_CANCELLED"
                                    : "INVALID_BOARD_OUTLINE",
                            invalid.getMessage(),
                            0,
                            0);
                }
            return issues.isEmpty();
        }

        boolean verifyZones(Track track, Via via, Hole hole) {
            if (p.zones.isEmpty()) {
                if (suppliedFill != null
                        && (!suppliedFill.valid() || !suppliedFill.zones.isEmpty())) {
                    error(
                            "STALE_ZONE_FILL",
                            "Supplied fill does not match a document without zones.",
                            0,
                            0);
                    return false;
                }
                return true;
            }
            finish();
            Project trial = p.copy();
            if (track != null) {
                boolean replaced = false;
                for (int i = 0; i < trial.tracks.size(); i++)
                    if (track.id.equals(trial.tracks.get(i).id)) {
                        trial.tracks.set(i, track.copy());
                        replaced = true;
                        break;
                    }
                if (!replaced) trial.tracks.add(track.copy());
            }
            if (via != null) {
                boolean replaced = false;
                for (int i = 0; i < trial.vias.size(); i++)
                    if (via.id.equals(trial.vias.get(i).id)) {
                        trial.vias.set(i, via.copy());
                        replaced = true;
                        break;
                    }
                if (!replaced) trial.vias.add(via.copy());
            }
            if (hole != null) {
                boolean replaced = false;
                for (int i = 0; i < trial.holes.size(); i++)
                    if (hole.id.equals(trial.holes.get(i).id)) {
                        trial.holes.set(i, hole.copy());
                        replaced = true;
                        break;
                    }
                if (!replaced) trial.holes.add(hole.copy());
            }
            ZoneFiller.FillResult fill =
                    suppliedFill == null ? ZoneFiller.fill(trial) : suppliedFill;
            finish();
            if (fill.valid()) {
                if (fill.zones.size() == trial.zones.size()
                        && ZoneFiller.fingerprint(trial).equals(fill.fingerprint)) return true;
                error(
                        "STALE_ZONE_FILL",
                        "Supplied fill belongs to another candidate geometry revision.",
                        0,
                        0);
                return false;
            }
            issues.addAll(fill.issues);
            error(
                    "UNFILLED_ZONE",
                    "Candidate leaves a copper zone without a verified safe fill.",
                    0,
                    0);
            return false;
        }

        void tick() {
            if (++work > MAX_WORK) {
                error(
                        "ROUTING_LIMIT",
                        "Candidate validation exceeded the bounded geometry budget; simplify the"
                                + " route.",
                        0,
                        0);
                throw new Incomplete();
            }
            if ((work & 1023) == 0) finish();
        }

        void finish() {
            if (Thread.currentThread().isInterrupted()) {
                error(
                        "ROUTING_CANCELLED",
                        "Candidate validation was cancelled before completion.",
                        0,
                        0);
                throw new Incomplete();
            }
        }

        void error(String code, String message, double x, double y) {
            if (issues.size() >= MAX_ISSUES) {
                if (issues.size() == MAX_ISSUES)
                    issues.add(
                            new Issue(
                                    "ERROR",
                                    "ROUTING_LIMIT",
                                    "Candidate report exceeds the bounded diagnostic budget.",
                                    id,
                                    0,
                                    0));
                throw new Incomplete();
            }
            issues.add(
                    new Issue(
                            "ERROR",
                            code,
                            message,
                            id,
                            Double.isFinite(x) ? x : 0,
                            Double.isFinite(y) ? y : 0));
        }

        void net(String net, String kind, double x, double y) {
            if (net == null || net.isEmpty()) {
                error("UNASSIGNED_" + kind, "Candidate copper has no logical net.", x, y);
                return;
            }
            for (Component component : p.components) {
                tick();
                for (String pinNet : component.pinNets.values()) {
                    tick();
                    if (net.equals(pinNet)) return;
                }
            }
            error("UNKNOWN_" + kind + "_NET", "Candidate net has no component pins: " + net, x, y);
        }

        void boardWork() {
            for (int i = 0; i < boardGeometry.snapshot.vertices; i++) tick();
        }

        void edge(CopperGeometry.Shape s) {
            if (!Double.isFinite(s.minX)
                    || !Double.isFinite(s.minY)
                    || !Double.isFinite(s.maxX)
                    || !Double.isFinite(s.maxY)) {
                error("NONFINITE_GEOMETRY", "Copper outline is non-finite.", s.a.x, s.a.y);
                return;
            }
            boardWork();
            double distance = boardGeometry.clearance(s);
            if (distance + EPS < policies.forNet(s.net).edgeClearance && reported.add("edge"))
                error(
                        "BOARD_EDGE",
                        "Candidate copper is too close to the board edge.",
                        s.a.x,
                        s.a.y);
        }

        void clearance(
                List<CopperGeometry.Shape> candidate, String net, String excludedId, int layer) {
            List<CopperGeometry.Shape> obstacles = new ArrayList<>();
            double minX = Double.POSITIVE_INFINITY,
                    minY = minX,
                    maxX = Double.NEGATIVE_INFINITY,
                    maxY = maxX;
            for (CopperGeometry.Shape s : candidate) {
                tick();
                minX = Math.min(minX, s.minX);
                minY = Math.min(minY, s.minY);
                maxX = Math.max(maxX, s.maxX);
                maxY = Math.max(maxY, s.maxY);
            }
            Bounds bounds =
                    new Bounds(
                            minX - policies.maximumClearance(),
                            minY - policies.maximumClearance(),
                            maxX + policies.maximumClearance(),
                            maxY + policies.maximumClearance());
            for (Component component : p.components) {
                tick();
                Part part = p.part(component.libraryId);
                if (part == null) {
                    error(
                            "UNKNOWN_PART",
                            "Cannot validate clearance against an unknown footprint: "
                                    + component.libraryId,
                            component.x,
                            component.y);
                    continue;
                }
                for (Pad pad : part.pads) {
                    tick();
                    if (!net.isEmpty() && net.equals(component.pinNets.get(pad.number))) continue;
                    int side = component.bottom ? 1 : 0;
                    if (pad.drill > 0) {
                        if (layer < 0) {
                            for (int active : layers.physicalOrder) {
                                tick();
                                accept(
                                        obstacles,
                                        CopperGeometry.pad(component, pad, active, 0),
                                        bounds);
                            }
                        } else
                            accept(obstacles, CopperGeometry.pad(component, pad, layer, 0), bounds);
                    } else if (layer < 0 || side == layer)
                        accept(obstacles, CopperGeometry.pad(component, pad, side, 0), bounds);
                }
            }
            for (Track track : p.tracks) {
                tick();
                if (excludedId.equals(track.id)
                        || !net.isEmpty() && net.equals(track.net)
                        || layer >= 0 && track.layer != layer) continue;
                for (int i = 1; i < track.points.size(); i++) {
                    tick();
                    Point a = track.points.get(i - 1), b = track.points.get(i);
                    if (!finite(a) || !finite(b) || !positive(track.width)) {
                        error(
                                "NONFINITE_GEOMETRY",
                                "Existing copper cannot be safely evaluated.",
                                0,
                                0);
                        break;
                    }
                    double radius = track.width / 2;
                    if (Math.max(a.x, b.x) + radius < bounds.minX
                            || Math.min(a.x, b.x) - radius > bounds.maxX
                            || Math.max(a.y, b.y) + radius < bounds.minY
                            || Math.min(a.y, b.y) - radius > bounds.maxY) continue;
                    accept(
                            obstacles,
                            CopperGeometry.stroke(
                                    track.id, track.net, track.layer, a, b, track.width),
                            bounds);
                }
            }
            for (Via via : p.vias) {
                tick();
                if (excludedId.equals(via.id) || !net.isEmpty() && net.equals(via.net)) continue;
                Point at = new Point(via.x, via.y);
                if (!finite(at) || !positive(via.diameter)) {
                    error("NONFINITE_GEOMETRY", "Existing via cannot be safely evaluated.", 0, 0);
                    continue;
                }
                if (layer < 0) {
                    for (int active : layers.physicalOrder) {
                        tick();
                        accept(
                                obstacles,
                                CopperGeometry.stroke(
                                        via.id, via.net, active, at, at, via.diameter),
                                bounds);
                    }
                } else
                    accept(
                            obstacles,
                            CopperGeometry.stroke(via.id, via.net, layer, at, at, via.diameter),
                            bounds);
            }
            for (Hole hole : p.holes) {
                tick();
                if (excludedId.equals(hole.id) || nonplatedIds.contains(excludedId)) continue;
                nonplatedIds.add(hole.id);
                Point at = new Point(hole.x, hole.y);
                if (!finite(at) || !positive(hole.diameter)) {
                    error(
                            "NONFINITE_GEOMETRY",
                            "Existing mechanical hole cannot be safely evaluated.",
                            0,
                            0);
                    continue;
                }
                if (layer < 0) {
                    for (int active : layers.physicalOrder) {
                        tick();
                        accept(
                                obstacles,
                                CopperGeometry.stroke(hole.id, "", active, at, at, hole.diameter),
                                bounds);
                    }
                } else
                    accept(
                            obstacles,
                            CopperGeometry.stroke(hole.id, "", layer, at, at, hole.diameter),
                            bounds);
            }
            obstacles.sort(Comparator.comparingDouble(s -> s.minX));
            double[] prefixMax = new double[obstacles.size()];
            double maximum = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < obstacles.size(); i++) {
                tick();
                maximum = Math.max(maximum, obstacles.get(i).maxX);
                prefixMax[i] = maximum;
            }
            for (CopperGeometry.Shape s : candidate) {
                tick();
                int low = 0, high = prefixMax.length;
                while (low < high) {
                    int middle = (low + high) >>> 1;
                    if (prefixMax[middle] < s.minX - policies.maximumClearance()) low = middle + 1;
                    else high = middle;
                }
                for (int i = low; i < obstacles.size(); i++) {
                    tick();
                    CopperGeometry.Shape obstacle = obstacles.get(i);
                    if (obstacle.minX > s.maxX + policies.maximumClearance()) break;
                    if (s.layer != obstacle.layer
                            || obstacle.maxX < s.minX - policies.maximumClearance()
                            || obstacle.minY > s.maxY + policies.maximumClearance()
                            || obstacle.maxY < s.minY - policies.maximumClearance()) continue;
                    double distance = CopperGeometry.distance(s, obstacle);
                    double required = policies.clearance(s.net, obstacle.net);
                    boolean mechanical =
                            nonplatedIds.contains(obstacle.id) || nonplatedIds.contains(s.id);
                    if (distance + EPS < required && reported.add(s.layer + ":" + obstacle.id))
                        error(
                                mechanical
                                        ? "HOLE_COPPER_CLEARANCE"
                                        : distance <= 0 ? "COPPER_SHORT" : "COPPER_CLEARANCE",
                                (mechanical
                                                ? "Copper is too close to a mechanical drilled wall"
                                                : distance <= 0
                                                        ? "Candidate overlaps a different net"
                                                        : "Candidate clearance "
                                                                + String.format(
                                                                        Locale.ROOT,
                                                                        "%.4f",
                                                                        distance)
                                                                + " mm is below the minimum")
                                        + " on "
                                        + Layers.nativeName(s.layer)
                                        + " copper: "
                                        + obstacle.id,
                                s.a.x,
                                s.a.y);
                }
            }
        }

        void accept(List<CopperGeometry.Shape> shapes, CopperGeometry.Shape s, Bounds bounds) {
            tick();
            if (!Double.isFinite(s.minX)
                    || !Double.isFinite(s.minY)
                    || !Double.isFinite(s.maxX)
                    || !Double.isFinite(s.maxY)) {
                error("NONFINITE_GEOMETRY", "Existing footprint cannot be safely evaluated.", 0, 0);
                return;
            }
            if (s.maxX >= bounds.minX
                    && s.minX <= bounds.maxX
                    && s.maxY >= bounds.minY
                    && s.minY <= bounds.maxY) shapes.add(s);
        }

        void drillClearance(Point at, double drill, String excludedId, String net) {
            for (Component component : p.components) {
                tick();
                Part part = p.part(component.libraryId);
                if (part == null) continue;
                for (Pad pad : part.pads) {
                    tick();
                    if (pad.drill > 0)
                        hole(
                                at,
                                drill,
                                Geometry.padPosition(component, pad),
                                pad.drill,
                                component.id + ":" + pad.number,
                                policies.clearance(net, component.pinNets.get(pad.number)));
                }
            }
            for (Via existing : p.vias) {
                tick();
                if (!excludedId.equals(existing.id))
                    hole(
                            at,
                            drill,
                            new Point(existing.x, existing.y),
                            existing.drill,
                            existing.id,
                            policies.clearance(net, existing.net));
            }
            for (Hole existing : p.holes) {
                tick();
                if (!excludedId.equals(existing.id))
                    hole(
                            at,
                            drill,
                            new Point(existing.x, existing.y),
                            existing.diameter,
                            existing.id,
                            policies.clearance(net, ""));
            }
        }

        void hole(
                Point at,
                double drill,
                Point other,
                double otherDrill,
                String otherId,
                double required) {
            tick();
            if (!finite(other) || !positive(otherDrill)) {
                error(
                        "NONFINITE_GEOMETRY",
                        "Existing drilled hole cannot be safely evaluated.",
                        0,
                        0);
                return;
            }
            double wall = at.distance(other) - (drill + otherDrill) / 2;
            if (wall + EPS < required && reported.add("hole:" + otherId))
                error(
                        "DRILL_CLEARANCE",
                        "Candidate drill wall is too close to another drilled hole: " + otherId,
                        at.x,
                        at.y);
        }
    }

    private static final class Bounds {
        final double minX, minY, maxX, maxY;

        Bounds(double minX, double minY, double maxX, double maxY) {
            this.minX = minX;
            this.minY = minY;
            this.maxX = maxX;
            this.maxY = maxY;
        }
    }

    private static boolean positive(double n) {
        return Double.isFinite(n) && n > 0;
    }

    private static boolean finite(Point p) {
        return p != null && Double.isFinite(p.x) && Double.isFinite(p.y);
    }
}
