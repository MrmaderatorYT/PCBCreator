package com.ccs.pcbcreator.core;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.operation.buffer.BufferOp;
import org.locationtech.jts.operation.buffer.BufferParameters;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.locationtech.jts.operation.overlayng.UnaryUnionNG;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Verified solid or thermal same-net copper pours. Input is a detached canonical snapshot; no model
 * field is mutated or cached globally. All output rings are immutable and carry their source
 * geometry fingerprint for revision-gated preview caches. Each bounded JTS operation is checked
 * before and after execution. JTS itself does not provide internal interruption, so callers must
 * use a worker thread.
 */
public final class ZoneFiller {
    public static final int MAX_ZONES = 64, MAX_OUTLINE_POINTS = 4096, MAX_ZONE_POINTS = 1024;
    public static final int MAX_VERTICES = 120_000, MAX_INTERSECTION_PAIRS = 250_000;
    private static final int QUADRANTS = 18, MAX_WORK = 2_000_000;
    private static final double GUARD = .003, ARC_SCALE = 1 / Math.cos(Math.PI / (4 * QUADRANTS));
    private static final PrecisionModel PRECISION = new PrecisionModel(1000);
    private static final GeometryFactory FACTORY = new GeometryFactory();

    private ZoneFiller() {}

    /** One physically continuous island, with drilled/foreign-copper voids retained. */
    public static final class Polygon {
        public final List<Point> outer;
        public final List<List<Point>> holes;
        public final double minX, minY, maxX, maxY;
        final org.locationtech.jts.geom.Polygon geometry;

        Polygon(org.locationtech.jts.geom.Polygon geometry) {
            this.geometry = geometry;
            outer = ring(geometry.getExteriorRing().getCoordinates());
            List<List<Point>> voids = new ArrayList<>();
            for (int i = 0; i < geometry.getNumInteriorRing(); i++)
                voids.add(ring(geometry.getInteriorRingN(i).getCoordinates()));
            holes = Collections.unmodifiableList(voids);
            Envelope e = geometry.getEnvelopeInternal();
            minX = e.getMinX();
            minY = e.getMinY();
            maxX = e.getMaxX();
            maxY = e.getMaxY();
        }

        private static List<Point> ring(Coordinate[] coordinates) {
            List<Point> points = new ArrayList<>(coordinates.length - 1);
            for (int i = 0; i < coordinates.length - 1; i++)
                points.add(new Point(coordinates[i].x, coordinates[i].y));
            return Collections.unmodifiableList(points);
        }
    }

    public static final class FilledZone {
        public final String id, net;
        public final int layer;
        public final List<Polygon> polygons;

        FilledZone(Zone source, List<Polygon> polygons) {
            id = source.id;
            net = source.net;
            layer = source.layer;
            this.polygons = Collections.unmodifiableList(new ArrayList<>(polygons));
        }
    }

    public static final class FillResult {
        public final List<FilledZone> zones;
        public final List<Issue> issues;
        public final String fingerprint;

        FillResult(List<FilledZone> zones, List<Issue> issues, String fingerprint) {
            this.zones = Collections.unmodifiableList(new ArrayList<>(zones));
            this.issues = Collections.unmodifiableList(new ArrayList<>(issues));
            this.fingerprint = fingerprint;
        }

        public boolean valid() {
            return issues.isEmpty();
        }
    }

    /** All-or-nothing: a failed fill returns errors and no partially certified pours. */
    public static FillResult fill(Project p) {
        List<Issue> issues = new ArrayList<>();
        List<FilledZone> filled = new ArrayList<>();
        String fingerprint = "";
        Budget budget = new Budget();
        String id = p == null ? "" : p.id;
        try {
            budget.check();
            if (p != null && p.zones.isEmpty()) return new FillResult(filled, issues, "");
            ProjectValidator.validate(p);
            fingerprint = fingerprint(p);
            Layers.Snapshot layers = Layers.of(p);
            NetRules.Snapshot policies = NetRules.of(p);
            if (p.zones.size() > MAX_ZONES)
                throw new Failure("ZONE_LIMIT", "Copper fill exceeds 64 source zones.");
            Set<String> nets = new HashSet<>();
            for (Component c : p.components)
                for (String net : c.pinNets.values()) {
                    budget.use();
                    if (!net.isEmpty()) nets.add(net);
                }
            List<org.locationtech.jts.geom.Polygon> sources = new ArrayList<>();
            int count = 0;
            for (Zone zone : p.zones) {
                budget.check();
                id = zone.id;
                count += zone.points.size();
                if (zone.points.size() > MAX_ZONE_POINTS || count > MAX_OUTLINE_POINTS)
                    throw new Failure(
                            "ZONE_LIMIT",
                            "Zone source outlines exceed the 1024/4096 point limits.");
                if (zone.net.isEmpty() || !nets.contains(zone.net))
                    throw new Failure(
                            "UNKNOWN_ZONE_NET",
                            "Copper zone needs a resolved net with component pins.");
                if (!layers.active(zone.layer))
                    throw new Failure("ZONE_LAYER", "Copper zone must use an active copper layer.");
                org.locationtech.jts.geom.Polygon polygon = polygon(zone.points);
                if (!polygon.isValid() || polygon.getArea() < .000001)
                    throw new Failure(
                            "ZONE_GEOMETRY", "Zone outline must be a simple nonzero-area polygon.");
                sources.add(polygon);
            }
            for (int i = 0; i < p.zones.size(); i++)
                for (int j = i + 1; j < p.zones.size(); j++) {
                    budget.use();
                    Zone a = p.zones.get(i), b = p.zones.get(j);
                    if (a.layer != b.layer || a.net.equals(b.net)) continue;
                    org.locationtech.jts.geom.Polygon ga = sources.get(i), gb = sources.get(j);
                    Envelope e = new Envelope(ga.getEnvelopeInternal());
                    e.expandBy(policies.clearance(a.net, b.net) + GUARD);
                    if (!e.intersects(gb.getEnvelopeInternal())) continue;
                    budget.charge((long) ga.getNumPoints() * gb.getNumPoints());
                    if (ga.distance(gb) < policies.clearance(a.net, b.net) + GUARD)
                        throw new Failure(
                                "ZONE_NET_CONFLICT",
                                "Different-net source zones on the same layer must remain separated"
                                        + " by clearance; overlapping priorities are unsupported.");
                }
            BoardGeometry.Snapshot finished = BoardGeometry.of(p);
            BufferParameters edgeParameters =
                    new BufferParameters(
                            QUADRANTS, BufferParameters.CAP_ROUND, BufferParameters.JOIN_ROUND, 5);
            edgeParameters.setSimplifyFactor(0);
            budget.check();
            // Expanded void corners use circumscribed arcs and a grid guard, so clipping
            // never undercuts the clearance at concave exterior corners or cutout corners.
            Map<Long, org.locationtech.jts.geom.Geometry> edgeAreas = new HashMap<>();
            int edgeVertices = 0;
            for (int index = 0; index < p.zones.size(); index++) {
                Zone zone = p.zones.get(index);
                id = zone.id;
                double edgeMargin = policies.forNet(zone.net).edgeClearance;
                long edgeKey = Double.doubleToLongBits(edgeMargin);
                org.locationtech.jts.geom.Geometry board = edgeAreas.get(edgeKey);
                if (board == null) {
                    budget.charge((long) finished.vertices * finished.vertices);
                    board =
                            BufferOp.bufferOp(
                                    finished.material,
                                    -(edgeMargin * ARC_SCALE + GUARD),
                                    edgeParameters);
                    budget.output(board);
                    edgeVertices += board.getNumPoints();
                    if (edgeVertices > MAX_VERTICES)
                        throw new Failure(
                                "ZONE_LIMIT",
                                "Distinct edge-margin buffers exceed 120000 combined vertices");
                    if (board.isEmpty())
                        throw new Failure(
                                "ZONE_BOARD",
                                "Board has no copper area inside the net edge margin.");
                    edgeAreas.put(edgeKey, board);
                }
                org.locationtech.jts.geom.Geometry area =
                        overlay(sources.get(index), board, OverlayNG.INTERSECTION, budget);
                List<org.locationtech.jts.geom.Geometry> obstacles =
                        obstacles(p, zone, area.getEnvelopeInternal(), budget, policies);
                if (!obstacles.isEmpty()) {
                    preflight(obstacles, budget);
                    budget.check();
                    org.locationtech.jts.geom.Geometry excluded =
                            UnaryUnionNG.union(obstacles, FACTORY, PRECISION);
                    budget.output(excluded);
                    area = overlay(area, excluded, OverlayNG.DIFFERENCE, budget);
                }
                if (area.isEmpty())
                    throw new Failure(
                            "EMPTY_ZONE",
                            "Zone has no copper remaining after board clipping and obstacle"
                                    + " clearances.");
                if (zone.connectionMode == Zone.ConnectionMode.THERMAL)
                    area = thermals(p, zone, area, budget, policies);
                budget.result(area);
                List<Polygon> islands = new ArrayList<>();
                for (int i = 0; i < area.getNumGeometries(); i++) {
                    budget.check();
                    org.locationtech.jts.geom.Geometry island = area.getGeometryN(i);
                    if (island instanceof org.locationtech.jts.geom.Polygon)
                        islands.add(new Polygon((org.locationtech.jts.geom.Polygon) island));
                }
                if (islands.isEmpty())
                    throw new Failure(
                            "EMPTY_ZONE", "Zone contains no polygonal copper after filling.");
                filled.add(new FilledZone(zone, islands));
            }
            budget.check();
            return new FillResult(filled, issues, fingerprint);
        } catch (Failure failure) {
            issues.add(new Issue("ERROR", failure.code, failure.getMessage(), id, 0, 0));
        } catch (RuntimeException failure) {
            issues.add(
                    new Issue(
                            "ERROR",
                            "ZONE_GEOMETRY",
                            "Copper fill could not safely evaluate this geometry: "
                                    + failure.getClass().getSimpleName()
                                    + ".",
                            id,
                            0,
                            0));
        }
        return new FillResult(Collections.emptyList(), issues, fingerprint);
    }

    private static org.locationtech.jts.geom.Polygon polygon(List<Point> points) {
        int count = points.size();
        if (count > 1 && points.get(0).distance(points.get(count - 1)) < 1e-12) count--;
        Coordinate[] ring = new Coordinate[count + 1];
        for (int i = 0; i < count; i++) ring[i] = new Coordinate(points.get(i).x, points.get(i).y);
        ring[count] = new Coordinate(ring[0]);
        return FACTORY.createPolygon(ring);
    }

    private static List<org.locationtech.jts.geom.Geometry> obstacles(
            Project p, Zone zone, Envelope area, Budget budget, NetRules.Snapshot policies) {
        List<org.locationtech.jts.geom.Geometry> obstacles = new ArrayList<>();
        for (Component c : p.components)
            for (Pad pad : p.part(c.libraryId).pads) {
                budget.use();
                if ((pad.drill > 0 || zone.layer == (c.bottom ? 1 : 0))
                        && !zone.net.equals(c.pinNets.get(pad.number)))
                    addObstacle(
                            obstacles,
                            CopperGeometry.pad(c, pad, zone.layer, 0),
                            policies.clearance(zone.net, c.pinNets.get(pad.number)),
                            area,
                            budget);
            }
        for (Track track : p.tracks)
            if (track.layer == zone.layer && !zone.net.equals(track.net))
                for (int i = 1; i < track.points.size(); i++) {
                    budget.use();
                    addObstacle(
                            obstacles,
                            CopperGeometry.stroke(
                                    track.id,
                                    track.net,
                                    track.layer,
                                    track.points.get(i - 1),
                                    track.points.get(i),
                                    track.width),
                            policies.clearance(zone.net, track.net),
                            area,
                            budget);
                }
        for (Via via : p.vias) {
            budget.use();
            if (!zone.net.equals(via.net)) {
                Point at = new Point(via.x, via.y);
                addObstacle(
                        obstacles,
                        CopperGeometry.stroke(via.id, via.net, zone.layer, at, at, via.diameter),
                        policies.clearance(zone.net, via.net),
                        area,
                        budget);
            }
        }
        for (Hole hole : p.holes) {
            budget.use();
            Point at = new Point(hole.x, hole.y);
            addObstacle(
                    obstacles,
                    CopperGeometry.stroke(hole.id, "", zone.layer, at, at, hole.diameter),
                    policies.clearance(zone.net, ""),
                    area,
                    budget);
        }
        return obstacles;
    }

    private static void addObstacle(
            List<org.locationtech.jts.geom.Geometry> obstacles,
            CopperGeometry.Shape shape,
            double clearance,
            Envelope area,
            Budget budget) {
        double extra = clearance + GUARD;
        Envelope bounds =
                new Envelope(
                        shape.minX - extra,
                        shape.maxX + extra,
                        shape.minY - extra,
                        shape.maxY + extra);
        if (!bounds.intersects(area)) return;
        obstacles.add(expanded(shape, clearance, budget));
    }

    private static org.locationtech.jts.geom.Geometry expanded(
            CopperGeometry.Shape shape, double clearance, Budget budget) {
        // Reserve the worst-case primitive buffer before invoking non-interruptible JTS code.
        budget.reserve(4 * QUADRANTS + 32);
        org.locationtech.jts.geom.Geometry base;
        if (shape.polygon != null) base = polygon(shape.polygon);
        else if (shape.a.distance(shape.b) < 1e-12)
            base = FACTORY.createPoint(new Coordinate(shape.a.x, shape.a.y));
        else
            base =
                    FACTORY.createLineString(
                            new Coordinate[] {
                                new Coordinate(shape.a.x, shape.a.y),
                                new Coordinate(shape.b.x, shape.b.y)
                            });
        BufferParameters parameters =
                new BufferParameters(
                        QUADRANTS, BufferParameters.CAP_ROUND, BufferParameters.JOIN_ROUND, 5);
        parameters.setSimplifyFactor(0);
        double offset = (shape.radius + clearance) * ARC_SCALE + GUARD;
        budget.check();
        org.locationtech.jts.geom.Geometry buffered = BufferOp.bufferOp(base, offset, parameters);
        budget.output(buffered);
        return buffered;
    }

    /** A moat owns its complete-width arms; foreign obstacles never get restored by a thermal. */
    private static final class Relief {
        final String id;
        final Point center;
        final org.locationtech.jts.geom.Geometry moat;
        final List<org.locationtech.jts.geom.Geometry> requirements = new ArrayList<>();

        Relief(String id, Point center, org.locationtech.jts.geom.Geometry moat) {
            this.id = id;
            this.center = center;
            this.moat = moat;
        }
    }

    private static org.locationtech.jts.geom.Geometry thermals(
            Project p,
            Zone zone,
            org.locationtech.jts.geom.Geometry available,
            Budget budget,
            NetRules.Snapshot policies) {
        if (zone.thermalSpokeWidth + 1e-9 < policies.forNet(zone.net).minTrack)
            throw new Failure(
                    "THERMAL_WIDTH", "Thermal spoke width must meet the minimum track-width rule.");
        List<Relief> reliefs = new ArrayList<>();
        PreparedGeometry base = PreparedGeometryFactory.prepare(available);
        budget.charge(available.getNumPoints());
        Envelope bounds = available.getEnvelopeInternal();
        for (Component c : p.components)
            for (Pad pad : p.part(c.libraryId).pads) {
                budget.use();
                if ((pad.drill > 0 || zone.layer == (c.bottom ? 1 : 0))
                        && zone.net.equals(c.pinNets.get(pad.number)))
                    addRelief(
                            reliefs,
                            CopperGeometry.pad(c, pad, zone.layer, 0),
                            Math.min(pad.width, pad.height),
                            zone,
                            base,
                            bounds,
                            budget);
            }
        for (Via via : p.vias) {
            budget.use();
            if (zone.net.equals(via.net)) {
                Point center = new Point(via.x, via.y);
                addRelief(
                        reliefs,
                        CopperGeometry.stroke(
                                via.id, via.net, zone.layer, center, center, via.diameter),
                        via.diameter,
                        zone,
                        base,
                        bounds,
                        budget);
            }
        }
        if (reliefs.isEmpty()) return available;
        // Independent pad moats must not overlap: never silently add another pad's heat path.
        STRtree index = new STRtree();
        for (Relief relief : reliefs) {
            Envelope e = new Envelope(relief.moat.getEnvelopeInternal());
            e.expandBy(.025);
            index.insert(e, relief);
        }
        index.build();
        Set<String> pairs = new HashSet<>();
        for (Relief relief : reliefs)
            for (Object found : index.query(relief.moat.getEnvelopeInternal())) {
                budget.use();
                Relief other = (Relief) found;
                if (other == relief) continue;
                String key =
                        relief.id.compareTo(other.id) < 0
                                ? relief.id + "\u0000" + other.id
                                : other.id + "\u0000" + relief.id;
                if (!pairs.add(key)) continue;
                preflight(java.util.Arrays.asList(relief.moat, other.moat), budget);
                budget.charge((long) relief.moat.getNumPoints() * other.moat.getNumPoints());
                if (relief.moat.distance(other.moat) < .025)
                    throw new Failure(
                            "THERMAL_OVERLAP",
                            "Thermal pad/via moats overlap or cannot retain independently verified"
                                    + " full-width connections: "
                                    + relief.id
                                    + " / "
                                    + other.id
                                    + ".");
            }
        List<org.locationtech.jts.geom.Geometry> cutouts = new ArrayList<>();
        for (Relief relief : reliefs) {
            List<org.locationtech.jts.geom.Geometry> arms = new ArrayList<>();
            Envelope e = relief.moat.getEnvelopeInternal();
            double extent = Math.hypot(e.getWidth(), e.getHeight()) + zone.thermalSpokeWidth;
            for (int arm = 0; arm < 4; arm++) {
                budget.check();
                double angle = Math.toRadians(zone.thermalAngle + 90 * arm),
                        dx = Math.cos(angle),
                        dy = Math.sin(angle),
                        width = zone.thermalSpokeWidth + 2 * GUARD;
                org.locationtech.jts.geom.Geometry strip =
                        arm(relief.center, dx, dy, 0, extent, width);
                org.locationtech.jts.geom.Geometry requiredStrip =
                        arm(relief.center, dx, dy, 0, extent, zone.thermalSpokeWidth + GUARD);
                org.locationtech.jts.geom.Geometry stem =
                        overlay(relief.moat, requiredStrip, OverlayNG.INTERSECTION, budget);
                double exit = rayExit(relief.moat, relief.center, dx, dy, budget);
                org.locationtech.jts.geom.Geometry reach =
                        arm(
                                relief.center,
                                dx,
                                dy,
                                exit - GUARD,
                                exit + .02,
                                zone.thermalSpokeWidth + GUARD);
                budget.charge(stem.getNumPoints() + reach.getNumPoints());
                if (!stem.isEmpty() && base.covers(stem) && base.covers(reach)) {
                    arms.add(strip);
                    relief.requirements.add(stem);
                    relief.requirements.add(reach);
                }
                budget.check();
            }
            if (arms.size() < zone.thermalMinSpokes)
                throw new Failure(
                        "THERMAL_STARVED",
                        "Pad/via "
                                + relief.id
                                + " has "
                                + arms.size()
                                + " complete thermal spokes; "
                                + zone.thermalMinSpokes
                                + " required. Move the zone edge/obstacles or change the explicit"
                                + " minimum count.");
            preflight(arms, budget);
            org.locationtech.jts.geom.Geometry connectors =
                    UnaryUnionNG.union(arms, FACTORY, PRECISION);
            budget.output(connectors);
            org.locationtech.jts.geom.Geometry cutout =
                    overlay(relief.moat, connectors, OverlayNG.DIFFERENCE, budget);
            if (cutout.isEmpty())
                throw new Failure(
                        "THERMAL_WIDTH",
                        "Thermal spokes consume the entire clearance moat; reduce width or increase"
                                + " gap.");
            cutouts.add(cutout);
        }
        preflight(cutouts, budget);
        org.locationtech.jts.geom.Geometry excluded =
                UnaryUnionNG.union(cutouts, FACTORY, PRECISION);
        budget.output(excluded);
        org.locationtech.jts.geom.Geometry result =
                overlay(available, excluded, OverlayNG.DIFFERENCE, budget);
        PreparedGeometry finalCopper = PreparedGeometryFactory.prepare(result);
        budget.charge(result.getNumPoints());
        for (Relief relief : reliefs)
            for (org.locationtech.jts.geom.Geometry required : relief.requirements) {
                budget.charge(required.getNumPoints());
                if (!finalCopper.covers(required))
                    throw new Failure(
                            "THERMAL_STARVED",
                            "A neighbouring thermal removed a complete-width connection for "
                                    + relief.id
                                    + ".");
                budget.check();
            }
        return result;
    }

    private static void addRelief(
            List<Relief> reliefs,
            CopperGeometry.Shape shape,
            double minimumPadWidth,
            Zone zone,
            PreparedGeometry available,
            Envelope bounds,
            Budget budget) {
        if (!bounds.intersects(new Envelope(shape.minX, shape.maxX, shape.minY, shape.maxY)))
            return;
        Point center = new Point((shape.minX + shape.maxX) / 2, (shape.minY + shape.maxY) / 2);
        if (!available.contains(FACTORY.createPoint(new Coordinate(center.x, center.y)))) {
            org.locationtech.jts.geom.Geometry pad = expanded(shape, 0, budget);
            budget.charge(pad.getNumPoints());
            if (!available.intersects(pad)) return;
        }
        budget.check();
        if (zone.thermalSpokeWidth + 2 * GUARD >= minimumPadWidth)
            throw new Failure(
                    "THERMAL_WIDTH",
                    "Thermal spoke width must be smaller than the pad/via's smallest dimension: "
                            + shape.id
                            + ".");
        if (reliefs.size() >= 1024)
            throw new Failure(
                    "ZONE_LIMIT", "Thermal fill exceeds 1024 pad/via reliefs in one source zone.");
        reliefs.add(new Relief(shape.id, center, expanded(shape, zone.thermalGap, budget)));
    }

    private static org.locationtech.jts.geom.Polygon arm(
            Point center, double dx, double dy, double start, double end, double width) {
        double px = -dy * width / 2, py = dx * width / 2;
        Coordinate[] points = {
            new Coordinate(center.x + dx * start + px, center.y + dy * start + py),
            new Coordinate(center.x + dx * end + px, center.y + dy * end + py),
            new Coordinate(center.x + dx * end - px, center.y + dy * end - py),
            new Coordinate(center.x + dx * start - px, center.y + dy * start - py),
            null
        };
        for (int i = 0; i < 4; i++) PRECISION.makePrecise(points[i]);
        points[4] = new Coordinate(points[0]);
        return FACTORY.createPolygon(points);
    }

    private static double rayExit(
            org.locationtech.jts.geom.Geometry moat,
            Point center,
            double dx,
            double dy,
            Budget budget) {
        Coordinate[] points = moat.getCoordinates();
        double exit = 0;
        for (int i = 1; i < points.length; i++) {
            budget.use();
            Coordinate a = points[i - 1], b = points[i];
            double ex = b.x - a.x, ey = b.y - a.y, den = dx * ey - dy * ex;
            if (Math.abs(den) < 1e-12) continue;
            double ax = a.x - center.x,
                    ay = a.y - center.y,
                    t = (ax * ey - ay * ex) / den,
                    u = (ax * dy - ay * dx) / den;
            if (t >= 0 && u >= -1e-9 && u <= 1 + 1e-9) exit = Math.max(exit, t);
        }
        if (exit <= 0)
            throw new Failure("ZONE_GEOMETRY", "Could not determine a thermal moat boundary.");
        return exit;
    }

    private static org.locationtech.jts.geom.Geometry overlay(
            org.locationtech.jts.geom.Geometry a,
            org.locationtech.jts.geom.Geometry b,
            int operation,
            Budget budget) {
        preflight(java.util.Arrays.asList(a, b), budget);
        budget.check();
        OverlayNG overlay = new OverlayNG(a, b, PRECISION, operation);
        overlay.setStrictMode(true);
        org.locationtech.jts.geom.Geometry result = overlay.getResult();
        budget.output(result);
        return result;
    }

    /** Counts potentially crossing boundary envelopes before union or overlay can node them. */
    private static void preflight(
            List<org.locationtech.jts.geom.Geometry> geometries, Budget budget) {
        int vertices = 0;
        for (org.locationtech.jts.geom.Geometry g : geometries) {
            vertices += g.getNumPoints();
            if (vertices > MAX_VERTICES)
                throw new Failure(
                        "ZONE_LIMIT", "One geometry operation exceeds 120000 input vertices.");
        }
        STRtree index = new STRtree();
        List<Edge> edges = new ArrayList<>();
        int owner = 0;
        for (org.locationtech.jts.geom.Geometry geometry : geometries) {
            edges(geometry, owner++, edges, index, budget);
        }
        index.build();
        int pairs = 0;
        for (Edge edge : edges) {
            budget.use();
            for (Object item : index.query(edge.bounds)) {
                budget.use();
                Edge other = (Edge) item;
                if (other.index <= edge.index || other.owner == edge.owner) continue;
                if (++pairs > MAX_INTERSECTION_PAIRS)
                    throw new Failure(
                            "ZONE_LIMIT",
                            "Geometry boundary intersections exceed the pre-operation safety"
                                    + " budget.");
            }
        }
        budget.check();
    }

    private static void edges(
            org.locationtech.jts.geom.Geometry geometry,
            int owner,
            List<Edge> edges,
            STRtree index,
            Budget budget) {
        if (geometry instanceof org.locationtech.jts.geom.Polygon) {
            org.locationtech.jts.geom.Polygon polygon =
                    (org.locationtech.jts.geom.Polygon) geometry;
            edges(polygon.getExteriorRing(), owner, edges, index, budget);
            for (int i = 0; i < polygon.getNumInteriorRing(); i++)
                edges(polygon.getInteriorRingN(i), owner, edges, index, budget);
        } else if (geometry instanceof org.locationtech.jts.geom.LineString) {
            Coordinate[] coordinates = geometry.getCoordinates();
            for (int i = 1; i < coordinates.length; i++) {
                budget.use();
                Edge edge =
                        new Edge(
                                edges.size(),
                                owner,
                                new Envelope(coordinates[i - 1], coordinates[i]));
                edges.add(edge);
                index.insert(edge.bounds, edge);
            }
        } else
            for (int i = 0; i < geometry.getNumGeometries(); i++) {
                org.locationtech.jts.geom.Geometry child = geometry.getGeometryN(i);
                if (child != geometry) edges(child, owner, edges, index, budget);
            }
    }

    private static final class Edge {
        final int index, owner;
        final Envelope bounds;

        Edge(int index, int owner, Envelope bounds) {
            this.index = index;
            this.owner = owner;
            this.bounds = bounds;
        }
    }

    private static final class Failure extends RuntimeException {
        final String code;

        Failure(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    private static final class Budget {
        int used, reserved, resultVertices;
        final long deadline = System.nanoTime() + 5_000_000_000L;

        void use() {
            charge(1);
        }

        void charge(long amount) {
            if (amount > MAX_WORK - used)
                throw new Failure(
                        "ZONE_LIMIT", "Copper fill exceeds its bounded geometry-work budget.");
            used += (int) amount;
            if ((used & 255) == 0) check();
        }

        void reserve(int vertices) {
            if (vertices > MAX_VERTICES - reserved)
                throw new Failure(
                        "ZONE_LIMIT", "Expanded obstacles exceed the pre-buffer vertex budget.");
            reserved += vertices;
            check();
        }

        void output(org.locationtech.jts.geom.Geometry g) {
            check();
            if (g.getNumPoints() > MAX_VERTICES)
                throw new Failure("ZONE_LIMIT", "Copper fill exceeds 120000 output vertices.");
            if (!g.isValid())
                throw new Failure(
                        "ZONE_GEOMETRY", "Geometry operation returned an invalid polygon.");
        }

        void result(org.locationtech.jts.geom.Geometry g) {
            if (g.getNumPoints() > MAX_VERTICES - resultVertices)
                throw new Failure("ZONE_LIMIT", "Combined filled polygons exceed 120000 vertices.");
            resultVertices += g.getNumPoints();
        }

        void check() {
            if (Thread.currentThread().isInterrupted())
                throw new Failure("ZONE_CANCELLED", "Copper fill was cancelled before completion.");
            if (System.nanoTime() > deadline)
                throw new Failure(
                        "ZONE_LIMIT", "Copper fill exceeded its five-second worker budget.");
        }
    }

    /** Relevant geometry/net/rule content only; no modification time or display text is hashed. */
    public static String fingerprint(Project p) {
        try {
            Hash h = new Hash();
            h.number(p.boardWidth);
            h.number(p.boardHeight);
            h.points(p.outline);
            h.number(p.cutouts.size());
            for (BoardCutout cutout : p.cutouts) {
                h.text(cutout.id);
                h.points(cutout.points);
            }
            h.integer(p.copperLayers);
            h.number(p.rules.clearance);
            h.number(p.rules.edgeClearance);
            h.number(p.rules.minTrack);
            NetRules.Snapshot policies = NetRules.of(p);
            List<String> assigned = new ArrayList<>(p.netClassAssignments.keySet());
            Collections.sort(assigned);
            h.integer(assigned.size());
            for (String net : assigned) {
                h.text(net);
                NetRules.Policy rules = policies.forNet(net);
                h.number(rules.clearance);
                h.number(rules.edgeClearance);
                h.number(rules.minTrack);
                h.number(rules.minDrill);
            }

            h.integer(p.components.size());
            for (Component c : p.components) {
                h.text(c.id);
                h.text(c.libraryId);
                h.number(c.x);
                h.number(c.y);
                h.number(c.rotation);
                h.integer(c.bottom ? 1 : 0);
                Part part = p.part(c.libraryId);
                h.integer(part.pads.size());
                for (Pad pad : part.pads) {
                    h.text(pad.number);
                    h.text(c.pinNets.get(pad.number));
                    h.number(pad.x);
                    h.number(pad.y);
                    h.number(pad.width);
                    h.number(pad.height);
                    h.number(pad.drill);
                    h.integer(pad.round ? 1 : 0);
                }
            }
            h.integer(p.tracks.size());
            for (Track t : p.tracks) {
                h.text(t.id);
                h.text(t.net);
                h.integer(t.layer);
                h.number(t.width);
                h.points(t.points);
            }
            h.integer(p.vias.size());
            for (Via v : p.vias) {
                h.text(v.id);
                h.text(v.net);
                h.number(v.x);
                h.number(v.y);
                h.number(v.diameter);
                h.number(v.drill);
            }
            h.integer(p.holes.size());
            for (Hole hole : p.holes) {
                h.text(hole.id);
                h.number(hole.x);
                h.number(hole.y);
                h.number(hole.diameter);
            }
            h.integer(p.zones.size());
            for (Zone z : p.zones) {
                h.text(z.id);
                h.text(z.net);
                h.integer(z.layer);
                h.text(z.connectionMode.name());
                h.number(z.thermalGap);
                h.number(z.thermalSpokeWidth);
                h.number(z.thermalAngle);
                h.integer(z.thermalMinSpokes);
                h.points(z.points);
            }
            byte[] digest = h.digest.digest();
            StringBuilder out = new StringBuilder(64);
            for (byte value : digest) {
                int n = value & 255;
                out.append("0123456789abcdef".charAt(n >>> 4))
                        .append("0123456789abcdef".charAt(n & 15));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static final class Hash {
        final MessageDigest digest = MessageDigest.getInstance("SHA-256");
        final byte[] scalar = new byte[8];

        Hash() throws NoSuchAlgorithmException {}

        void integer(long n) {
            for (int i = 0; i < 8; i++) scalar[i] = (byte) (n >>> (i * 8));
            digest.update(scalar);
        }

        void number(double n) {
            integer(Double.doubleToLongBits(n));
        }

        void text(String s) {
            if (s == null) {
                integer(-1);
                return;
            }
            byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
            integer(bytes.length);
            digest.update(bytes);
        }

        void points(List<Point> points) {
            integer(points.size());
            for (Point point : points) {
                number(point.x);
                number(point.y);
            }
        }
    }
}
