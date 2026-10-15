package com.ccs.pcbcreator.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bounded, single-layer obstacle-aware A* router. Grid edges are 0/45/90 degrees; exact checked
 * attachment segments reach off-grid pad centres. Existing copper remains intact, and no vias are
 * synthesized. Each candidate must also pass the supported DRC/ERC without adding a critical issue
 * before the copy is accepted. Call from a worker thread. Interruption returns the accepted partial
 * result.
 */
public final class AutoRouter {
    private static final int MAX_CELLS = 300_000, MAX_WORK = 2_000_000;
    private static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1}, DY = {0, 1, 1, 1, 0, -1, -1, -1};

    private AutoRouter() {}

    public static final class Result {
        public final Project project;
        public final int routed, remaining;
        public final List<String> notes;

        Result(Project project, int routed, int remaining, List<String> notes) {
            this.project = project;
            this.routed = routed;
            this.remaining = remaining;
            this.notes = Collections.unmodifiableList(new ArrayList<>(notes));
        }
    }

    /** Returns an independent snapshot. Unroutable connections remain in the ratsnest. */
    public static Result route(Project source, int layer, double width, double grid) {
        Layers.of(source).require(layer);
        NetRules.of(source);
        if (!Double.isFinite(grid) || grid < .05 || grid > 10)
            throw new IllegalArgumentException("Routing grid must be between 0.05 and 10 mm.");
        if (!Double.isFinite(width) || width < .001 || width > 20)
            throw new IllegalArgumentException(
                    "Routing width must meet the minimum track rule and be at most 20 mm.");
        Project work = source.copy();
        Connectivity.rebuild(work);
        List<String> notes = new ArrayList<>();
        List<Connection> initial = snapshotConnections(work);
        int remaining = initial.size(), routed = 0;
        if (Thread.currentThread().isInterrupted()) {
            notes.add("Routing cancelled before any changes.");
            return new Result(work, 0, remaining, notes);
        }
        ZoneFiller.FillResult initialFill = ZoneFiller.fill(work);
        if (!initialFill.valid()) {
            notes.add("Routing requires a verified copper fill: " + initialFill.issues);
            return new Result(work, 0, remaining, notes);
        }
        NetRules.Snapshot policies = NetRules.of(work);
        Budget budget = new Budget();
        Set<String> failed = new HashSet<>();
        try {
            while (true) {
                budget.check();
                List<Connection> connections = Connectivity.ratsnest(work);
                remaining = connections.size();
                Connection connection = null;
                double shortest = Double.POSITIVE_INFINITY;
                for (Connection c : connections)
                    if (!failed.contains(key(c)) && c.from.distance(c.to) < shortest) {
                        connection = c;
                        shortest = c.from.distance(c.to);
                    }
                if (connection == null) break;
                String key = key(connection);
                if (width + 1e-8 < policies.forNet(connection.net).minTrack) {
                    failed.add(key);
                    notes.add(
                            "Net "
                                    + connection.net
                                    + ": chosen width is below its net class minimum.");
                    continue;
                }
                Grid space = new Grid(work, width, grid, policies.forNet(connection.net));
                if (!accessible(work, connection.from, connection.net, layer)
                        || !accessible(work, connection.to, connection.net, layer)) {
                    failed.add(key);
                    notes.add(
                            "Net "
                                    + connection.net
                                    + ": an endpoint needs a via or routing on the other side.");
                    continue;
                }
                ObstacleIndex obstacles =
                        new ObstacleIndex(work, layer, connection.net, width, grid, budget);
                List<Point> points =
                        search(space, connection.from, connection.to, obstacles, budget);
                if (points == null) {
                    failed.add(key);
                    notes.add(
                            "Net "
                                    + connection.net
                                    + ": no clearance-safe path on the selected layer/grid.");
                    continue;
                }
                Track track = new Track();
                track.net = connection.net;
                track.layer = layer;
                track.width = width;
                track.points.addAll(points);
                Project trial = work.copy();
                trial.tracks.add(track);
                Connectivity.rebuild(trial);
                Set<String> existing = critical(RulesChecker.check(work));
                List<Issue> checked = RulesChecker.check(trial);
                Issue newError = null;
                for (Issue issue : checked)
                    if (issue.isError()
                            && !"UNROUTED".equals(issue.code)
                            && !existing.contains(signature(issue))) {
                        newError = issue;
                        break;
                    }
                if (newError != null) {
                    failed.add(key);
                    notes.add(
                            "Net "
                                    + connection.net
                                    + ": candidate rejected by "
                                    + newError.code
                                    + ".");
                    continue;
                }
                work = trial;
                routed++;
                if (routed >= 1000) {
                    notes.add(
                            "Stopped after 1000 accepted routes. Run routing again for remaining"
                                    + " connections.");
                    break;
                }
            }
        } catch (Stopped stopped) {
            notes.add(
                    stopped.cancelled
                            ? "Routing cancelled; accepted routes are retained in the returned"
                                    + " copy."
                            : "Routing reached its bounded work budget; accepted routes are"
                                    + " retained in the returned copy.");
        } catch (IllegalArgumentException stopped) {
            String message = String.valueOf(stopped.getMessage());
            if (Thread.currentThread().isInterrupted() || message.contains("operation budget"))
                notes.add(
                        "Routing stopped: "
                                + message
                                + " Accepted routes are retained in the returned copy.");
            else throw stopped;
        }
        remaining = snapshotConnections(work).size();
        if (remaining > 0 && notes.isEmpty())
            notes.add(remaining + " connection(s) remain unrouted.");
        return new Result(work, routed, remaining, notes);
    }

    /**
     * Final bounded accounting preserves a pending interrupt while reporting the exact remainder.
     */
    private static List<Connection> snapshotConnections(Project p) {
        boolean interrupted = Thread.interrupted();
        try {
            return Connectivity.ratsnest(p);
        } catch (IllegalArgumentException cancelled) {
            if (!Thread.currentThread().isInterrupted()) throw cancelled;
            Thread.interrupted();
            interrupted = true;
            return Connectivity.ratsnest(p);
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static Set<String> critical(List<Issue> issues) {
        Set<String> result = new HashSet<>();
        for (Issue issue : issues)
            if (issue.isError() && !"UNROUTED".equals(issue.code)) result.add(signature(issue));
        return result;
    }

    private static String signature(Issue issue) {
        return issue.code + '|' + issue.objectId + '|' + issue.message;
    }

    private static String key(Connection c) {
        String a = c.from.x + "," + c.from.y, b = c.to.x + "," + c.to.y;
        return c.net + '|' + (a.compareTo(b) < 0 ? a + '|' + b : b + '|' + a);
    }

    private static boolean accessible(Project p, Point at, String net, int layer) {
        for (Component c : p.components)
            for (Pad pad : p.part(c.libraryId).pads)
                if (net.equals(c.pinNets.get(pad.number))
                        && Geometry.padPosition(c, pad).distance(at) < 1e-7
                        && (pad.drill > 0 || layer == (c.bottom ? 1 : 0))) return true;
        return false;
    }

    private static final class Stopped extends RuntimeException {
        final boolean cancelled;

        Stopped(boolean cancelled) {
            this.cancelled = cancelled;
        }
    }

    private static final class Budget {
        int used;

        void use() {
            if (++used > MAX_WORK) throw new Stopped(false);
            if ((used & 31) == 0) check();
        }

        void check() {
            if (Thread.currentThread().isInterrupted()) throw new Stopped(true);
        }
    }

    private static final class Grid {
        final int nx, ny, count;
        final double origin, step, margin, width, height, trackWidth, clearance;

        Grid(Project p, double trackWidth, double step, NetRules.Policy policy) {
            this.step = step;
            this.trackWidth = trackWidth;
            clearance = policy.clearance;
            margin = policy.edgeClearance + trackWidth / 2;
            origin = margin;
            width = p.boardWidth;
            height = p.boardHeight;
            if (!Double.isFinite(width)
                    || !Double.isFinite(height)
                    || width <= 2 * margin
                    || height <= 2 * margin)
                throw new IllegalArgumentException(
                        "Board has no routing area inside its edge-clearance margin.");
            long x = (long) Math.floor((width - 2 * margin) / step) + 1,
                    y = (long) Math.floor((height - 2 * margin) / step) + 1;
            if (x < 1 || y < 1 || x > MAX_CELLS || y > MAX_CELLS || x * y > MAX_CELLS)
                throw new IllegalArgumentException(
                        "Routing grid exceeds 300000 cells. Choose a coarser grid or a smaller"
                                + " board.");
            nx = (int) x;
            ny = (int) y;
            count = nx * ny;
        }

        Point point(int index) {
            return new Point(origin + (index % nx) * step, origin + (index / nx) * step);
        }

        boolean inside(Point p) {
            return p.x >= margin - 1e-8
                    && p.y >= margin - 1e-8
                    && p.x <= width - margin + 1e-8
                    && p.y <= height - margin + 1e-8;
        }

        int nearestX(double x) {
            return (int) Math.round((x - origin) / step);
        }

        int nearestY(double y) {
            return (int) Math.round((y - origin) / step);
        }
    }

    /** Coarse bins cache nearby shapes; stamps prevent repeated exact tests in adjacent bins. */
    private static final class ObstacleIndex {
        final List<CopperGeometry.Shape> shapes = new ArrayList<>();
        final List<ZoneFiller.Polygon> foreignPours = new ArrayList<>();
        final Map<ZoneFiller.Polygon, Double> pourClearance = new java.util.IdentityHashMap<>();
        final NetRules.Snapshot policies;
        final String net;
        final Map<Long, Ints> bins = new HashMap<>();
        final double binSize, radius, clearance, edgeClearance;
        final Budget budget;
        final BoardGeometry.Analysis board;
        int[] seen;
        int stamp;

        ObstacleIndex(Project p, int layer, String net, double width, double grid, Budget budget) {
            this.budget = budget;
            this.net = net;
            policies = NetRules.of(p);
            binSize = Math.max(5, grid * 8);
            radius = width / 2;
            clearance = policies.maximumClearance();
            edgeClearance = policies.forNet(net).edgeClearance;
            board = new BoardGeometry.Analysis(p);
            for (Component c : p.components)
                for (Pad pad : p.part(c.libraryId).pads)
                    if ((pad.drill > 0 || layer == (c.bottom ? 1 : 0))
                            && !net.equals(c.pinNets.get(pad.number)))
                        shapes.add(CopperGeometry.pad(c, pad, layer, 0));
            for (Via v : p.vias)
                if (!net.equals(v.net)) {
                    Point at = new Point(v.x, v.y);
                    shapes.add(CopperGeometry.stroke(v.id, v.net, layer, at, at, v.diameter));
                }
            for (Hole hole : p.holes) {
                budget.use();
                Point at = new Point(hole.x, hole.y);
                shapes.add(CopperGeometry.stroke(hole.id, "", layer, at, at, hole.diameter));
            }
            for (Track t : p.tracks)
                if (t.layer == layer && !net.equals(t.net))
                    for (int i = 1; i < t.points.size(); i++)
                        shapes.add(
                                CopperGeometry.stroke(
                                        t.id,
                                        t.net,
                                        layer,
                                        t.points.get(i - 1),
                                        t.points.get(i),
                                        t.width));
            ZoneFiller.FillResult fill = ZoneFiller.fill(p);
            if (!fill.valid())
                throw new IllegalArgumentException(
                        "Copper fill failed during routing: " + fill.issues);
            for (ZoneFiller.FilledZone zone : fill.zones)
                if (zone.layer == layer && !net.equals(zone.net)) {
                    foreignPours.addAll(zone.polygons);
                    for (ZoneFiller.Polygon polygon : zone.polygons)
                        pourClearance.put(polygon, policies.clearance(net, zone.net));
                }
            seen = new int[shapes.size()];
            for (int index = 0; index < shapes.size(); index++) {
                CopperGeometry.Shape shape = shapes.get(index);
                int x0 = bin(shape.minX),
                        x1 = bin(shape.maxX),
                        y0 = bin(shape.minY),
                        y1 = bin(shape.maxY);
                for (int x = x0; x <= x1; x++)
                    for (int y = y0; y <= y1; y++) {
                        budget.use();
                        bins.computeIfAbsent(binKey(x, y), k -> new Ints()).add(index);
                    }
            }
        }

        int bin(double coordinate) {
            return (int) Math.floor(coordinate / binSize);
        }

        boolean clear(Point a, Point b, int layer) {
            for (int i = 0; i < board.snapshot.vertices; i++) budget.use();
            if (board.clearance(CopperGeometry.stroke("board probe", "", 0, a, b, radius * 2))
                            + 1e-8
                    < edgeClearance) return false;
            CopperGeometry.Shape proposed =
                    CopperGeometry.stroke("proposed", "", layer, a, b, radius * 2);
            double minX = proposed.minX - clearance,
                    minY = proposed.minY - clearance,
                    maxX = proposed.maxX + clearance,
                    maxY = proposed.maxY + clearance;
            for (ZoneFiller.Polygon pour : foreignPours) {
                budget.use();
                if (pour.minX > maxX || pour.maxX < minX || pour.minY > maxY || pour.maxY < minY)
                    continue;
                int vertices = ZoneGeometry.vertices(pour);
                for (int i = 0; i < vertices; i++) budget.use();
                if (ZoneGeometry.distance(pour, proposed) + 1e-8 < pourClearance.get(pour))
                    return false;
            }
            if (++stamp == Integer.MAX_VALUE) {
                Arrays.fill(seen, 0);
                stamp = 1;
            }
            for (int x = bin(minX); x <= bin(maxX); x++)
                for (int y = bin(minY); y <= bin(maxY); y++) {
                    Ints entries = bins.get(binKey(x, y));
                    if (entries == null) continue;
                    for (int i = 0; i < entries.size; i++) {
                        int index = entries.values[i];
                        if (seen[index] == stamp) continue;
                        seen[index] = stamp;
                        budget.use();
                        CopperGeometry.Shape shape = shapes.get(index);
                        if (shape.minX > maxX
                                || shape.maxX < minX
                                || shape.minY > maxY
                                || shape.maxY < minY) continue;
                        if (CopperGeometry.distance(proposed, shape) + 1e-8
                                < policies.clearance(net, shape.net)) return false;
                    }
                }
            return true;
        }

        static long binKey(int x, int y) {
            return ((long) x << 32) ^ (y & 0xffffffffL);
        }
    }

    private static final class Ints {
        int[] values = new int[4];
        int size;

        void add(int value) {
            if (size == values.length) values = Arrays.copyOf(values, size * 2);
            values[size++] = value;
        }
    }

    private static List<Point> search(
            Grid grid, Point from, Point to, ObstacleIndex obstacles, Budget budget) {
        if (!grid.inside(from) || !grid.inside(to)) return null;
        // Short, fully checked direct attachment avoids introducing tiny grid
        // jogs when endpoint centres already share a legal 45-degree direction.
        double dx = Math.abs(from.x - to.x), dy = Math.abs(from.y - to.y);
        if ((dx < 1e-8 || dy < 1e-8 || Math.abs(dx - dy) < 1e-8) && obstacles.clear(from, to, 0))
            return Arrays.asList(from, to);
        double[] scores = new double[grid.count];
        Arrays.fill(scores, Double.POSITIVE_INFINITY);
        int[] parent = new int[grid.count];
        Arrays.fill(parent, -1);
        byte[] closed = new byte[grid.count];
        Heap heap = new Heap(grid.count);
        Map<Integer, Double> goals = attachments(grid, to, obstacles);
        if (goals.isEmpty()) return null;
        for (Map.Entry<Integer, Double> start : attachments(grid, from, obstacles).entrySet()) {
            int index = start.getKey();
            scores[index] = start.getValue();
            parent[index] = -2;
            heap.offer(index, scores[index] + grid.point(index).distance(to));
        }
        while (!heap.isEmpty()) {
            budget.use();
            int at = heap.poll();
            if (closed[at] != 0) continue;
            closed[at] = 1;
            Point point = grid.point(at);
            if (goals.containsKey(at)) {
                List<Point> path = new ArrayList<>();
                int cursor = at;
                while (cursor >= 0) {
                    path.add(grid.point(cursor));
                    cursor = parent[cursor];
                }
                Collections.reverse(path);
                path.add(0, from);
                path.add(to);
                path = simplify(path);
                for (int i = 1; i < path.size(); i++)
                    if (!grid.inside(path.get(i - 1))
                            || !grid.inside(path.get(i))
                            || !obstacles.clear(path.get(i - 1), path.get(i), 0)) return null;
                return path;
            }
            int x = at % grid.nx, y = at / grid.nx;
            for (int direction = 0; direction < 8; direction++) {
                int tx = x + DX[direction], ty = y + DY[direction];
                if (tx < 0 || ty < 0 || tx >= grid.nx || ty >= grid.ny) continue;
                int next = ty * grid.nx + tx;
                if (closed[next] != 0) continue;
                Point target = grid.point(next);
                double length =
                        grid.step * (DX[direction] != 0 && DY[direction] != 0 ? Math.sqrt(2) : 1);
                double tentative = scores[at] + length;
                if (parent[at] >= 0) {
                    Point previous = grid.point(parent[at]);
                    double ax = point.x - previous.x,
                            ay = point.y - previous.y,
                            bx = target.x - point.x,
                            by = target.y - point.y;
                    if (Math.abs(ax * by - ay * bx) > 1e-8) tentative += grid.step * .12;
                }
                if (tentative + 1e-9 >= scores[next] || !obstacles.clear(point, target, 0))
                    continue;
                scores[next] = tentative;
                parent[next] = at;
                heap.offer(next, tentative + target.distance(to));
            }
        }
        return null;
    }

    private static Map<Integer, Double> attachments(
            Grid grid, Point endpoint, ObstacleIndex obstacles) {
        Map<Integer, Double> result = new HashMap<>();
        int cx = grid.nearestX(endpoint.x), cy = grid.nearestY(endpoint.y);
        for (int x = cx - 2; x <= cx + 2; x++)
            for (int y = cy - 2; y <= cy + 2; y++) {
                if (x < 0 || y < 0 || x >= grid.nx || y >= grid.ny) continue;
                int index = y * grid.nx + x;
                Point point = grid.point(index);
                if (point.distance(endpoint) > grid.step * 2.5
                        || !obstacles.clear(endpoint, point, 0)) continue;
                result.put(index, endpoint.distance(point));
            }
        return result;
    }

    private static List<Point> simplify(List<Point> points) {
        List<Point> result = new ArrayList<>();
        for (Point point : points) {
            if (!result.isEmpty() && result.get(result.size() - 1).distance(point) < 1e-8) continue;
            while (result.size() >= 2) {
                Point a = result.get(result.size() - 2), b = result.get(result.size() - 1);
                double ax = b.x - a.x, ay = b.y - a.y, bx = point.x - b.x, by = point.y - b.y;
                if (Math.abs(ax * by - ay * bx) > 1e-8 || ax * bx + ay * by < 0) break;
                result.remove(result.size() - 1);
            }
            result.add(point);
        }
        return result;
    }

    /** Indexed primitive binary min-heap: decrease-key, at most one entry per cell. */
    private static final class Heap {
        final int[] cells, positions;
        final double[] priorities;
        int size;

        Heap(int count) {
            cells = new int[count];
            positions = new int[count];
            priorities = new double[count];
            Arrays.fill(positions, -1);
        }

        boolean isEmpty() {
            return size == 0;
        }

        void offer(int cell, double priority) {
            int at = positions[cell];
            if (at >= 0) {
                if (priority >= priorities[cell]) return;
                priorities[cell] = priority;
                up(at);
                return;
            }
            priorities[cell] = priority;
            cells[size] = cell;
            positions[cell] = size;
            up(size++);
        }

        int poll() {
            int result = cells[0];
            positions[result] = -1;
            if (--size > 0) {
                cells[0] = cells[size];
                positions[cells[0]] = 0;
                down(0);
            }
            return result;
        }

        void up(int at) {
            while (at > 0) {
                int parent = (at - 1) / 2;
                if (priorities[cells[parent]] <= priorities[cells[at]]) break;
                swap(at, parent);
                at = parent;
            }
        }

        void down(int at) {
            while (true) {
                int left = at * 2 + 1;
                if (left >= size) return;
                int right = left + 1,
                        best =
                                right < size && priorities[cells[right]] < priorities[cells[left]]
                                        ? right
                                        : left;
                if (priorities[cells[at]] <= priorities[cells[best]]) return;
                swap(at, best);
                at = best;
            }
        }

        void swap(int a, int b) {
            int value = cells[a];
            cells[a] = cells[b];
            cells[b] = value;
            positions[cells[a]] = a;
            positions[cells[b]] = b;
        }
    }
}
