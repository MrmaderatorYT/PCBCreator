package com.ccs.pcbcreator.core;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.operation.distance.IndexedFacetDistance;
import org.locationtech.jts.operation.valid.IsValidOp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Authoritative straight-edge finished-board material, shared by checking, routing, filling and
 * interchange. Coordinates are millimetres in the project's existing top-left coordinate field.
 * Width/height define that field; a custom polygon is never replaced by its bounding rectangle.
 * Empty Project.outline retains the legacy rectangle. Cutouts are unplated milling contours.
 */
public final class BoardGeometry {
    public static final int MAX_RING_POINTS = 1024, MAX_CUTOUTS = 64, MAX_POINTS = 4096;
    public static final double MIN_FEATURE = .001;
    private static final GeometryFactory FACTORY = new GeometryFactory();
    private static final long MAX_NANOS = 5_000_000_000L;
    private static final ThreadLocal<CacheEntry> LOCAL = new ThreadLocal<>();

    private BoardGeometry() {}

    /** Validates and detaches all contour lists; mutable JTS geometry stays package-private. */
    public static Snapshot of(Project project) {
        CacheEntry cached = LOCAL.get();
        if (cached != null && cached.same(project)) return cached.snapshot;
        LOCAL.remove(); // A failed replacement never retains a stale validation entry.
        Snapshot snapshot = build(project);
        LOCAL.set(new CacheEntry(project, snapshot));
        return snapshot;
    }

    /** Release this thread's one bounded entry when its document/worker is disposed. */
    public static void clearThreadCache() {
        LOCAL.remove();
    }

    private static Snapshot build(Project project) {
        long started = System.nanoTime();
        if (project == null
                || !Double.isFinite(project.boardWidth)
                || !Double.isFinite(project.boardHeight)
                || project.boardWidth < 1
                || project.boardHeight < 1
                || project.boardWidth > 10000
                || project.boardHeight > 10000) fail("Invalid board coordinate extent");
        if (project.cutouts.size() > MAX_CUTOUTS) fail("Board exceeds 64 mechanical cutouts");
        int points = project.outline.isEmpty() ? 4 : project.outline.size();
        for (BoardCutout cutout : project.cutouts) {
            if (cutout == null) fail("Missing board cutout");
            if (cutout.id == null || !cutout.id.matches("[A-Za-z0-9_.:-]{1,128}"))
                fail("Invalid board cutout identifier");
            points += cutout.points.size();
            if (points > MAX_POINTS) fail("Board exceeds 4096 contour vertices");
        }
        List<Point> outer =
                project.outline.isEmpty()
                        ? Arrays.asList(
                                new Point(0, 0),
                                new Point(project.boardWidth, 0),
                                new Point(project.boardWidth, project.boardHeight),
                                new Point(0, project.boardHeight))
                        : project.outline;
        List<List<Point>> loops = new ArrayList<>();
        loops.add(detachedRing(outer, project));
        Polygon exterior = FACTORY.createPolygon(ring(loops.get(0)));
        valid(exterior, "outer board contour");
        LinearRing[] holes = new LinearRing[project.cutouts.size()];
        List<Polygon> excluded = new ArrayList<>();
        for (int index = 0; index < holes.length; index++) {
            structuralBudget(started);
            List<Point> loop = detachedRing(project.cutouts.get(index).points, project);
            loops.add(loop);
            holes[index] = ring(loop);
            Polygon hole = FACTORY.createPolygon(holes[index]);
            valid(hole, "mechanical cutout");
            if (!exterior.contains(hole)
                    || exterior.getBoundary().distance(hole) < MIN_FEATURE - 1e-10)
                fail(
                        "Cutout must lie strictly inside the board with at least 0.001 mm material"
                                + " wall");
            for (Polygon peer : excluded) {
                structuralBudget(started);
                if (peer.distance(hole) < MIN_FEATURE - 1e-10)
                    fail("Cutouts must not overlap, nest or touch; minimum wall is 0.001 mm");
            }
            excluded.add(hole);
        }
        Polygon material = FACTORY.createPolygon(ring(loops.get(0)), holes);
        valid(material, "board material");
        structuralBudget(started);
        return new Snapshot(loops, material);
    }

    /**
     * Atomically replaces contour lists after structural validation. Call this inside
     * EditorSession.edit; the session supplies deep copying, undo, persistence and dirty tracking.
     * Copper outside the new material remains visible and is rejected by DRC, so it can be
     * repaired.
     */
    public static void setContours(Project project, List<Point> outer, List<BoardCutout> cutouts) {
        if (project == null || outer == null || cutouts == null) fail("Missing board contour list");
        Project probe = Project.blank("Contour validation");
        probe.boardWidth = project.boardWidth;
        probe.boardHeight = project.boardHeight;
        probe.outline.addAll(outer);
        for (BoardCutout cutout : cutouts) {
            if (cutout == null) fail("Missing board cutout");
            probe.cutouts.add(cutout.copy());
        }
        ProjectValidator.validate(probe);
        project.outline.clear();
        project.outline.addAll(probe.outline);
        project.cutouts.clear();
        project.cutouts.addAll(probe.cutouts);
    }

    /**
     * One exact cache entry per calling thread, at most 4096 vertices/65 immutable loops. No hashes
     * establish identity. Keys include extents, representation, every coordinate, cutout
     * count/order and every ID. Shared project-level ID validation still runs each edit. JTS
     * prepared/indexed lazy state belongs to the same thread; synchronized query access also
     * protects callers that deliberately hand a detached Snapshot to a different thread.
     */
    private static final class CacheEntry {
        final Snapshot snapshot;
        final double width, height;
        final boolean implicitRectangle;
        final List<String> ids;

        CacheEntry(Project project, Snapshot snapshot) {
            this.snapshot = snapshot;
            width = project.boardWidth;
            height = project.boardHeight;
            implicitRectangle = project.outline.isEmpty();
            List<String> copy = new ArrayList<>();
            for (BoardCutout cutout : project.cutouts) copy.add(cutout.id);
            ids = Collections.unmodifiableList(copy);
        }

        boolean same(Project project) {
            if (project == null
                    || Double.doubleToLongBits(width) != Double.doubleToLongBits(project.boardWidth)
                    || Double.doubleToLongBits(height)
                            != Double.doubleToLongBits(project.boardHeight)
                    || implicitRectangle != project.outline.isEmpty()
                    || ids.size() != project.cutouts.size()) return false;
            if (!implicitRectangle && !samePoints(snapshot.contours.get(0), project.outline))
                return false;
            for (int i = 0; i < ids.size(); i++) {
                BoardCutout cutout = project.cutouts.get(i);
                if (cutout == null
                        || !Objects.equals(ids.get(i), cutout.id)
                        || !samePoints(snapshot.contours.get(i + 1), cutout.points)) return false;
            }
            return true;
        }

        private static boolean samePoints(List<Point> a, List<Point> b) {
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) {
                Point x = a.get(i), y = b.get(i);
                if (y == null
                        || Double.doubleToLongBits(x.x) != Double.doubleToLongBits(y.x)
                        || Double.doubleToLongBits(x.y) != Double.doubleToLongBits(y.y))
                    return false;
            }
            return true;
        }
    }

    /**
     * Immutable loops: exterior first, then every cutout in document order. Closing points omitted.
     */
    public static final class Snapshot {
        public final List<List<Point>> contours;
        public final int vertices;
        final Polygon material;
        private final PreparedGeometry prepared;
        private final IndexedFacetDistance boundaryDistance;

        private Snapshot(List<List<Point>> contours, Polygon material) {
            this.contours = Collections.unmodifiableList(contours);
            this.material = material;
            this.prepared = PreparedGeometryFactory.prepare(material);
            this.boundaryDistance = new IndexedFacetDistance(material.getBoundary());
            int count = 0;
            for (List<Point> ring : contours) count += ring.size();
            vertices = count;
        }

        public double area() {
            return material.getArea();
        }

        public synchronized boolean contains(Point point) {
            check(1);
            boolean inside = prepared.covers(FACTORY.createPoint(coordinate(point)));
            check(0);
            return inside;
        }

        /** Signed exact clearance of a circular drilled wall; negative means outside material. */
        public double circleClearance(Point centre, double diameter) {
            return clearance(CopperGeometry.stroke("board probe", "", 0, centre, centre, diameter));
        }

        /** Exact track capsule clearance, including its complete segment and round endcaps. */
        public double strokeClearance(Point a, Point b, double width) {
            return clearance(CopperGeometry.stroke("board probe", "", 0, a, b, width));
        }

        /** Exact rotated/mirrored rectangular, circular or obround pad clearance. */
        public double padClearance(Component component, Pad pad) {
            return clearance(CopperGeometry.pad(component, pad, 0, 0));
        }

        synchronized double clearance(CopperGeometry.Shape shape) {
            if (!Double.isFinite(shape.radius) || shape.radius < 0)
                fail("Invalid board geometry probe width");
            org.locationtech.jts.geom.Geometry centre;
            if (shape.polygon != null) centre = FACTORY.createPolygon(ring(shape.polygon));
            else if (shape.a.distance(shape.b) == 0)
                centre = FACTORY.createPoint(coordinate(shape.a));
            else
                centre =
                        FACTORY.createLineString(
                                new Coordinate[] {coordinate(shape.a), coordinate(shape.b)});
            check(centre.getNumPoints());
            boolean covered = prepared.covers(centre);
            double distance = boundaryDistance.distance(centre);
            check(0);
            return (covered ? distance : -Math.max(MIN_FEATURE, distance)) - shape.radius;
        }

        synchronized double clearance(ZoneFiller.Polygon polygon) {
            check(ZoneGeometry.vertices(polygon));
            boolean covered = prepared.covers(polygon.geometry);
            double distance = boundaryDistance.distance(polygon.geometry);
            check(0);
            return covered ? distance : -Math.max(MIN_FEATURE, distance);
        }

        private void check(int count) {
            interrupted();
        }
    }

    /** One analysis owns this work/deadline budget; reusable display snapshots never expire. */
    static final class Analysis {
        final Snapshot snapshot;
        private long used;
        private final long started = System.nanoTime();

        Analysis(Project project) {
            snapshot = of(project);
        }

        double circleClearance(Point point, double diameter) {
            return clearance(CopperGeometry.stroke("board probe", "", 0, point, point, diameter));
        }

        synchronized double clearance(CopperGeometry.Shape shape) {
            charge(shape.polygon == null ? 2 : shape.polygon.size());
            double distance = snapshot.clearance(shape);
            charge(0);
            return distance;
        }

        synchronized double clearance(ZoneFiller.Polygon polygon) {
            charge(ZoneGeometry.vertices(polygon));
            double distance = snapshot.clearance(polygon);
            charge(0);
            return distance;
        }

        private void charge(int vertices) {
            used += (long) snapshot.vertices * vertices;
            interrupted();
            if (used > 2_000_000 || System.nanoTime() - started > MAX_NANOS)
                fail("Board-edge operation budget exceeded; simplify the contours or design");
        }
    }

    private static void structuralBudget(long started) {
        if (System.nanoTime() - started > MAX_NANOS)
            fail("Board contour validation exceeded its five-second budget");
    }

    private static List<Point> detachedRing(List<Point> input, Project project) {
        if (input.size() < 3 || input.size() > MAX_RING_POINTS)
            fail("Board contour needs 3..1024 vertices");
        List<Point> result = new ArrayList<>(input.size());
        Set<String> seen = new HashSet<>();
        for (Point point : input) {
            if (point == null
                    || !Double.isFinite(point.x)
                    || !Double.isFinite(point.y)
                    || point.x < 0
                    || point.y < 0
                    || point.x > project.boardWidth
                    || point.y > project.boardHeight)
                fail("Board contour vertex is outside the finite coordinate extent");
            String key =
                    Double.toString(point.x == 0 ? 0 : point.x)
                            + ":"
                            + Double.toString(point.y == 0 ? 0 : point.y);
            if (!seen.add(key))
                fail("Board contour has a duplicate vertex; omit the closing vertex");
            result.add(point);
        }
        for (int i = 0; i < result.size(); i++)
            if (result.get(i).distance(result.get((i + 1) % result.size())) < MIN_FEATURE - 1e-10)
                fail("Board contour has an edge shorter than 0.001 mm");
        return Collections.unmodifiableList(result);
    }

    static LinearRing ring(List<Point> points) {
        Coordinate[] coordinates = new Coordinate[points.size() + 1];
        for (int i = 0; i < points.size(); i++) coordinates[i] = coordinate(points.get(i));
        coordinates[points.size()] = new Coordinate(coordinates[0]);
        return FACTORY.createLinearRing(coordinates);
    }

    private static Coordinate coordinate(Point point) {
        if (point == null || !Double.isFinite(point.x) || !Double.isFinite(point.y))
            fail("Nonfinite board geometry probe");
        return new Coordinate(point.x, point.y);
    }

    private static void valid(Polygon polygon, String name) {
        if (!new IsValidOp(polygon).isValid() || polygon.getArea() < MIN_FEATURE * MIN_FEATURE)
            fail("Invalid " + name + ": simple nonzero-area polygon required");
    }

    private static void interrupted() {
        if (Thread.currentThread().isInterrupted()) fail("Board geometry validation was cancelled");
    }

    private static void fail(String message) {
        throw new IllegalArgumentException(message);
    }
}
