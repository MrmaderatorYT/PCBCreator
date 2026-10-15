package com.ccs.pcbcreator.core;

import java.util.*;

/**
 * Deterministic bounded worker router. Results contain an entire validated transaction or no edit.
 * A shove reroutes simple foreign polylines between fixed original terminals, never moves anchors,
 * and rejects ambiguous topology. Use one active plus one replaceable queued request in the UI.
 */
public final class InteractiveRouter {
    private static final double EPS = 1e-8;
    private static final int MAX_VERTICES = 4096;
    private static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1}, DY = {0, 1, 1, 1, 0, -1, -1, -1};

    private InteractiveRouter() {}

    public static RoutingResult route(Project source, RoutingRequest request) {
        Budget budget = new Budget(request);
        try {
            budget.check();
            validate(request);
            ProjectValidator.validate(source);
            if (ProjectContent.estimatedHeapBytes(source) > 32L * 1024 * 1024)
                throw new Stop(
                        RoutingResult.Status.LIMIT,
                        "Routing snapshot exceeds the 32 MiB retained-source budget");
            Project frozen = source.copy();
            Layers.of(frozen).require(request.layer);
            NetRules.Snapshot rules = NetRules.of(frozen);
            if (request.width + EPS < rules.forNet(request.net).minTrack)
                throw new Stop(
                        RoutingResult.Status.INVALID,
                        "Chosen route width is below this net class minimum");
            for (Track track : frozen.tracks)
                if (track.id.equals(request.trackId))
                    throw new Stop(
                            RoutingResult.Status.INVALID,
                            "A new route must have a fresh track identity");
            ZoneFiller.FillResult beforeFill = fill(frozen, budget);
            Connectivity.PhysicalSnapshot before =
                    Connectivity.physicalSnapshot(frozen, beforeFill);
            if (!request.startTerminal.isEmpty()) {
                Connectivity.PhysicalTerminal terminal =
                        before.terminals.get(request.startTerminal);
                if (terminal == null
                        || !terminal.position.equals(request.start)
                        || !terminal.net.equals(request.net)
                        || !terminal.allLayers && terminal.layer != request.layer)
                    throw new Stop(
                            RoutingResult.Status.INVALID,
                            "Named routing terminal does not match net, position or layer");
            }
            Project work = frozen.copy();
            Space space =
                    new Space(
                            work,
                            request.layer,
                            request.net,
                            request.width,
                            beforeFill,
                            Collections.emptySet(),
                            budget);
            List<Point> preferred =
                    elbow(request.start, request.end, request.posture, request.elbow);
            List<Track> replacements = new ArrayList<>();
            List<Point> route = null;
            if (space.clear(preferred)) route = preferred;
            else if (request.mode == RoutingRequest.Mode.SHOVE) {
                Set<String> blockers = space.trackBlockers(preferred);
                if (!blockers.isEmpty()) {
                    if (blockers.size() > request.maxShoved)
                        throw new Stop(
                                RoutingResult.Status.LIMIT, "Shove exceeds affected-track budget");
                    topology(frozen, blockers, beforeFill, budget);
                    Space fixed =
                            new Space(
                                    work,
                                    request.layer,
                                    request.net,
                                    request.width,
                                    beforeFill,
                                    blockers,
                                    budget);
                    if (fixed.clear(preferred)) {
                        route = preferred;
                        List<Track> displaced = new ArrayList<>();
                        for (Track track : work.tracks)
                            if (blockers.contains(track.id)) displaced.add(track);
                        displaced.sort(Comparator.comparing(t -> t.id));
                        work.tracks.removeIf(t -> blockers.contains(t.id));
                        Track added = track(request, route);
                        work.tracks.add(added);
                        for (Track old : displaced) {
                            budget.check();
                            ZoneFiller.FillResult interim = fill(work, budget);
                            Space reroute =
                                    new Space(
                                            work,
                                            old.layer,
                                            old.net,
                                            old.width,
                                            interim,
                                            Collections.emptySet(),
                                            budget);
                            List<Point> path =
                                    search(
                                            work,
                                            old.points.get(0),
                                            old.points.get(old.points.size() - 1),
                                            request,
                                            reroute,
                                            budget);
                            if (path == null)
                                throw new Stop(
                                        RoutingResult.Status.BLOCKED,
                                        "A displaced route cannot retain both fixed terminals");
                            Track moved = old.copy();
                            moved.points.clear();
                            moved.points.addAll(path);
                            work.tracks.add(moved);
                            replacements.add(moved);
                        }
                    }
                }
            }
            if (route == null)
                route = search(work, request.start, request.end, request, space, budget);
            if (route == null)
                throw new Stop(
                        RoutingResult.Status.BLOCKED,
                        "No clearance-safe route within this posture and grid");
            Track added = track(request, route);
            if (replacements.isEmpty()) work.tracks.add(added);
            List<Track> changes = new ArrayList<>(replacements);
            changes.add(added);
            int vertices = 0;
            for (Track change : changes) {
                vertices += change.points.size();
                if (vertices > MAX_VERTICES)
                    throw new Stop(
                            RoutingResult.Status.LIMIT,
                            "Routing transaction exceeds 4096 vertices");
                posture(change.points, request.posture);
            }
            ProjectValidator.validate(work);
            ZoneFiller.FillResult finalFill = fill(work, budget);
            // Exact final guards see every atomic peer. Failed validation exposes no partial
            // change.
            for (Track change : changes) {
                budget.check();
                List<Issue> issues = RoutingGuard.validateTrack(work, change, finalFill);
                if (!issues.isEmpty()) return failed(status(issues), issues, budget);
            }
            Connectivity.physicalSnapshot(work, finalFill).requirePreserves(before);
            budget.check();
            return new RoutingResult(
                    RoutingResult.Status.READY,
                    Collections.emptyList(),
                    budget.states,
                    budget.used,
                    frozen,
                    Collections.singletonList(added),
                    replacements);
        } catch (Stop stop) {
            return failure(stop.status, stop.getMessage(), budget);
        } catch (IllegalArgumentException invalid) {
            String message = String.valueOf(invalid.getMessage());
            return failure(
                    Thread.currentThread().isInterrupted()
                            ? RoutingResult.Status.CANCELLED
                            : message.toLowerCase(Locale.ROOT).contains("budget")
                                    ? RoutingResult.Status.LIMIT
                                    : RoutingResult.Status.INVALID,
                    message,
                    budget);
        }
    }

    private static RoutingResult.Status status(List<Issue> issues) {
        for (Issue i : issues) {
            if (i.code.contains("CANCEL")) return RoutingResult.Status.CANCELLED;
            if (i.code.contains("LIMIT")) return RoutingResult.Status.LIMIT;
        }
        return RoutingResult.Status.BLOCKED;
    }

    private static RoutingResult failure(
            RoutingResult.Status status, String message, Budget budget) {
        return failed(
                status,
                Collections.singletonList(
                        new Issue("ERROR", "INTERACTIVE_ROUTING_" + status, message, "", 0, 0)),
                budget);
    }

    private static RoutingResult failed(
            RoutingResult.Status status, List<Issue> issues, Budget budget) {
        return new RoutingResult(
                status,
                issues,
                budget.states,
                budget.used,
                null,
                Collections.emptyList(),
                Collections.emptyList());
    }

    private static Track track(RoutingRequest r, List<Point> points) {
        Track t = new Track();
        t.id = r.trackId;
        t.net = r.net;
        t.layer = r.layer;
        t.width = r.width;
        t.points.addAll(points);
        return t;
    }

    private static ZoneFiller.FillResult fill(Project p, Budget budget) {
        budget.check();
        ZoneFiller.FillResult result = ZoneFiller.fill(p);
        budget.check();
        if (!result.valid())
            throw new Stop(status(result.issues), "Exact zone fill failed: " + result.issues);
        return result;
    }

    private static void validate(RoutingRequest r) {
        if (r == null
                || r.net == null
                || r.net.isEmpty()
                || r.trackId == null
                || !r.trackId.matches("[A-Za-z0-9_.:-]{1,128}")
                || r.startTerminal == null
                || r.posture == null
                || r.elbow == null
                || r.mode == null)
            throw new Stop(
                    RoutingResult.Status.INVALID, "Missing route identity, net, posture or mode");
        ProjectValidator.netName(r.net, false);
        if (!finite(r.start)
                || !finite(r.end)
                || r.start.distance(r.end) < .001
                || !Double.isFinite(r.width)
                || r.width < .001
                || r.width > 20
                || !Double.isFinite(r.grid)
                || r.grid < .05
                || r.grid > 10)
            throw new Stop(
                    RoutingResult.Status.INVALID,
                    "Route needs finite distinct endpoints, .001..20 mm width and .05..10 mm grid");
        if (r.maxWork < 1
                || r.maxWork > 2_000_000
                || r.maxStates < 1
                || r.maxStates > 200_000
                || r.maxShoved < 0
                || r.maxShoved > 32)
            throw new Stop(RoutingResult.Status.INVALID, "Routing budgets exceed supported bounds");
    }

    private static boolean finite(Point p) {
        return p != null && Double.isFinite(p.x) && Double.isFinite(p.y);
    }

    /** Analytic exact endpoint attachment obeys the selected posture, including off-grid pads. */
    static List<Point> elbow(
            Point from, Point to, RoutingRequest.Posture posture, RoutingRequest.Elbow order) {
        double dx = to.x - from.x, dy = to.y - from.y;
        Point middle;
        if (posture == RoutingRequest.Posture.NINETY)
            middle =
                    order == RoutingRequest.Elbow.FIRST
                            ? new Point(to.x, from.y)
                            : new Point(from.x, to.y);
        else {
            double m = Math.min(Math.abs(dx), Math.abs(dy));
            middle =
                    order == RoutingRequest.Elbow.FIRST
                            ? new Point(
                                    from.x + Math.copySign(m, dx), from.y + Math.copySign(m, dy))
                            : new Point(to.x - Math.copySign(m, dx), to.y - Math.copySign(m, dy));
        }
        return simplify(Arrays.asList(from, middle, to));
    }

    static void posture(List<Point> points, RoutingRequest.Posture posture) {
        for (int i = 1; i < points.size(); i++) {
            double dx = Math.abs(points.get(i).x - points.get(i - 1).x),
                    dy = Math.abs(points.get(i).y - points.get(i - 1).y);
            if (dx < EPS
                    || dy < EPS
                    || posture == RoutingRequest.Posture.FORTY_FIVE && Math.abs(dx - dy) < EPS)
                continue;
            throw new Stop(
                    RoutingResult.Status.INVALID,
                    "A connector violates the requested 45/90-degree posture");
        }
    }

    private static List<Point> simplify(List<Point> input) {
        List<Point> result = new ArrayList<>();
        for (Point p : input) {
            if (!result.isEmpty() && result.get(result.size() - 1).distance(p) < EPS) continue;
            while (result.size() > 1) {
                Point a = result.get(result.size() - 2), b = result.get(result.size() - 1);
                double ax = b.x - a.x, ay = b.y - a.y, bx = p.x - b.x, by = p.y - b.y;
                if (Math.abs(ax * by - ay * bx) > EPS || ax * bx + ay * by < 0) break;
                result.remove(result.size() - 1);
            }
            result.add(p);
        }
        return result;
    }

    private static final class Stop extends RuntimeException {
        final RoutingResult.Status status;

        Stop(RoutingResult.Status status, String message) {
            super(message);
            this.status = status;
        }
    }

    static final class Budget {
        final int maxWork, maxStates;
        int used, states;

        Budget(RoutingRequest r) {
            maxWork = r == null ? 1 : r.maxWork;
            maxStates = r == null ? 1 : r.maxStates;
        }

        void charge(long work) {
            check();
            if (work < 0 || work > maxWork - used)
                throw new Stop(
                        RoutingResult.Status.LIMIT,
                        "Interactive route exceeded its exact-geometry work budget");
            used += (int) work;
        }

        void state() {
            check();
            if (states >= maxStates)
                throw new Stop(
                        RoutingResult.Status.LIMIT,
                        "Interactive route exceeded its search-state budget");
            states++;
        }

        void check() {
            if (Thread.currentThread().isInterrupted())
                throw new Stop(
                        RoutingResult.Status.CANCELLED,
                        "Interactive route cancelled before commit");
        }
    }

    private static final class Grid {
        final Point anchor;
        final double step;
        final int x0, y0, nx, ny, count;

        Grid(Project p, Point from, double step, int max) {
            anchor = from;
            this.step = step;
            x0 = (int) Math.ceil(-from.x / step);
            y0 = (int) Math.ceil(-from.y / step);
            long x = (long) Math.floor((p.boardWidth - from.x) / step) - x0 + 1,
                    y = (long) Math.floor((p.boardHeight - from.y) / step) - y0 + 1;
            if (x < 1 || y < 1 || x > max || y > max || x * y > max)
                throw new Stop(
                        RoutingResult.Status.LIMIT,
                        "Routing grid exceeds its bounded cell budget; choose a coarser grid");
            nx = (int) x;
            ny = (int) y;
            count = nx * ny;
        }

        Point point(int i) {
            return new Point(anchor.x + (i % nx + x0) * step, anchor.y + (i / nx + y0) * step);
        }

        int x(double v) {
            return (int) Math.round((v - anchor.x) / step) - x0;
        }

        int y(double v) {
            return (int) Math.round((v - anchor.y) / step) - y0;
        }
    }

    private static List<Point> search(
            Project p, Point from, Point to, RoutingRequest request, Space space, Budget budget) {
        List<Point> preferred = elbow(from, to, request.posture, request.elbow);
        if (space.clear(preferred)) return preferred;
        List<Point> alternate =
                elbow(
                        from,
                        to,
                        request.posture,
                        request.elbow == RoutingRequest.Elbow.FIRST
                                ? RoutingRequest.Elbow.LAST
                                : RoutingRequest.Elbow.FIRST);
        if (space.clear(alternate)) return alternate;
        Grid grid = new Grid(p, from, request.grid, request.maxStates);
        Map<Integer, List<Point>> goals = new TreeMap<>();
        int cx = grid.x(to.x), cy = grid.y(to.y);
        for (int x = cx - 2; x <= cx + 2; x++)
            for (int y = cy - 2; y <= cy + 2; y++) {
                budget.charge(1);
                if (x < 0 || y < 0 || x >= grid.nx || y >= grid.ny) continue;
                int index = y * grid.nx + x;
                Point at = grid.point(index);
                for (RoutingRequest.Elbow e : RoutingRequest.Elbow.values()) {
                    List<Point> connector = elbow(at, to, request.posture, e);
                    if (space.clear(connector)) {
                        goals.put(index, connector);
                        break;
                    }
                }
            }
        int sx = grid.x(from.x), sy = grid.y(from.y);
        if (goals.isEmpty() || sx < 0 || sy < 0 || sx >= grid.nx || sy >= grid.ny) return null;
        double[] score = new double[grid.count];
        Arrays.fill(score, Double.POSITIVE_INFINITY);
        int[] parent = new int[grid.count];
        Arrays.fill(parent, -1);
        boolean[] closed = new boolean[grid.count];
        Heap heap = new Heap(grid.count);
        int start = sy * grid.nx + sx;
        score[start] = 0;
        heap.offer(start, from.distance(to));
        while (!heap.empty()) {
            budget.state();
            int at = heap.poll();
            if (closed[at]) continue;
            closed[at] = true;
            Point point = grid.point(at);
            if (goals.containsKey(at)) {
                List<Point> path = new ArrayList<>();
                int cursor = at;
                while (cursor >= 0) {
                    path.add(grid.point(cursor));
                    cursor = parent[cursor];
                    if (path.size() > MAX_VERTICES)
                        throw new Stop(
                                RoutingResult.Status.LIMIT,
                                "Route path exceeds vertex reconstruction budget");
                }
                Collections.reverse(path);
                path.set(0, from);
                path.addAll(goals.get(at).subList(1, goals.get(at).size()));
                path.add(to);
                path = simplify(path);
                path.set(0, from);
                path.set(path.size() - 1, to);
                posture(path, request.posture);
                return space.clear(path) ? path : null;
            }
            int x = at % grid.nx, y = at / grid.nx;
            for (int direction = 0;
                    direction < 8;
                    direction += request.posture == RoutingRequest.Posture.NINETY ? 2 : 1) {
                budget.charge(1);
                int tx = x + DX[direction], ty = y + DY[direction];
                if (tx < 0 || ty < 0 || tx >= grid.nx || ty >= grid.ny) continue;
                int next = ty * grid.nx + tx;
                if (closed[next]) continue;
                Point target = grid.point(next);
                double tentative = score[at] + point.distance(target);
                if (tentative + EPS >= score[next] || !space.clear(point, target)) continue;
                score[next] = tentative;
                parent[next] = at;
                heap.offer(next, tentative + target.distance(to));
            }
        }
        return null;
    }

    /** Primitive decrease-key heap; each cell has at most one retained frontier entry. */
    private static final class Heap {
        final int[] cells, positions;
        final double[] priorities;
        int size;

        Heap(int n) {
            cells = new int[n];
            positions = new int[n];
            Arrays.fill(positions, -1);
            priorities = new double[n];
        }

        boolean empty() {
            return size == 0;
        }

        boolean less(int a, int b) {
            return priorities[cells[a]] < priorities[cells[b]]
                    || priorities[cells[a]] == priorities[cells[b]] && cells[a] < cells[b];
        }

        void swap(int a, int b) {
            int t = cells[a];
            cells[a] = cells[b];
            cells[b] = t;
            positions[cells[a]] = a;
            positions[cells[b]] = b;
        }

        void offer(int cell, double priority) {
            int at = positions[cell];
            if (at < 0) {
                at = size++;
                cells[at] = cell;
                positions[cell] = at;
            }
            priorities[cell] = priority;
            while (at > 0) {
                int p = (at - 1) / 2;
                if (!less(at, p)) break;
                swap(at, p);
                at = p;
            }
        }

        int poll() {
            int result = cells[0];
            positions[result] = -1;
            size--;
            if (size > 0) {
                cells[0] = cells[size];
                positions[cells[0]] = 0;
                int at = 0;
                while (true) {
                    int c = at * 2 + 1;
                    if (c >= size) break;
                    if (c + 1 < size && less(c + 1, c)) c++;
                    if (!less(c, at)) break;
                    swap(c, at);
                    at = c;
                }
            }
            return result;
        }
    }

    private static void topology(
            Project p, Set<String> selected, ZoneFiller.FillResult fill, Budget budget) {
        Map<String, Track> tracks = new TreeMap<>();
        Map<String, List<String>> neighbours = new HashMap<>();
        Set<String> relevant = new HashSet<>();
        for (Track t : p.tracks) if (selected.contains(t.id)) relevant.add(t.net + "|" + t.layer);
        for (Track t : p.tracks)
            if (relevant.contains(t.net + "|" + t.layer)) {
                budget.charge(t.points.size());
                if (t.net == null || t.net.isEmpty())
                    throw unsupported("Unassigned copper cannot be shoved");
                tracks.put(t.id, t);
                neighbours.put(t.id, new ArrayList<>());
            }
        List<Track> ordered = new ArrayList<>(tracks.values());
        for (int i = 0; i < ordered.size(); i++)
            for (int j = i + 1; j < ordered.size(); j++) {
                Track a = ordered.get(i), b = ordered.get(j);
                budget.charge(1);
                if (!a.net.equals(b.net) || a.layer != b.layer || !contact(a, b, budget)) continue;
                neighbours.get(a.id).add(b.id);
                neighbours.get(b.id).add(a.id);
            }
        Set<String> checked = new HashSet<>();
        for (String id : selected) {
            if (checked.contains(id)) continue;
            List<String> queue = new ArrayList<>();
            queue.add(id);
            Set<String> component = new HashSet<>();
            int edges = 0;
            for (int q = 0; q < queue.size(); q++) {
                budget.charge(1);
                String key = queue.get(q);
                if (!component.add(key)) continue;
                edges += neighbours.get(key).size();
                queue.addAll(neighbours.get(key));
            }
            checked.addAll(component);
            if (edges / 2 >= component.size())
                throw unsupported("A cyclic copper chain cannot be shoved");
            for (String key : component) {
                Track a = tracks.get(key);
                int first = 0, last = 0;
                for (String other : neighbours.get(key)) {
                    Track b = tracks.get(other);
                    Point joint = joint(a, b);
                    if (joint == null || Math.abs(a.width - b.width) > EPS)
                        throw unsupported(
                                "Interior contact, overlap or mixed-width copper is ambiguous");
                    if (joint.equals(a.points.get(0))) first++;
                    else last++;
                    for (int x = 1; x < a.points.size(); x++)
                        for (int y = 1; y < b.points.size(); y++) {
                            budget.charge(1);
                            if (Geometry.segmentDistance(
                                                    a.points.get(x - 1),
                                                    a.points.get(x),
                                                    b.points.get(y - 1),
                                                    b.points.get(y))
                                            <= (a.width + b.width) / 2 + EPS
                                    && (!endpointSegment(a, x, joint)
                                            || !endpointSegment(b, y, joint)))
                                throw unsupported("Copper chain has a secondary interior contact");
                        }
                }
                if (first > 1 || last > 1)
                    throw unsupported("A branching copper chain cannot be shoved");
            }
        }
        for (String id : selected) {
            Track t = tracks.get(id);
            for (int i = 1; i < t.points.size(); i++)
                for (int j = i + 2; j < t.points.size(); j++) {
                    budget.charge(1);
                    if (Geometry.segmentDistance(
                                    t.points.get(i - 1),
                                    t.points.get(i),
                                    t.points.get(j - 1),
                                    t.points.get(j))
                            <= t.width + EPS)
                        throw unsupported(
                                "A self-intersecting or overlapping polyline cannot be shoved");
                }
            for (Component c : p.components) {
                Part part = p.part(c.libraryId);
                for (Pad pad : part.pads)
                    if ((pad.drill > 0 || t.layer == (c.bottom ? 1 : 0))
                            && t.net.equals(c.pinNets.get(pad.number))) {
                        budget.charge(t.points.size() * 4L);
                        boolean touches = false;
                        for (int i = 1; i < t.points.size(); i++)
                            if (Geometry.segmentPadDistance(
                                            c, pad, t.points.get(i - 1), t.points.get(i))
                                    <= t.width / 2 + EPS) {
                                touches = true;
                                if (i > 1 && i < t.points.size() - 1)
                                    throw unsupported(
                                            "A pad also contacts an interior segment of the shoved"
                                                + " route");
                            }
                        if (touches
                                && Geometry.padDistance(c, pad, t.points.get(0)) > t.width / 2 + EPS
                                && Geometry.padDistance(c, pad, t.points.get(t.points.size() - 1))
                                        > t.width / 2 + EPS)
                            throw unsupported("A pad contacts the interior of the shoved route");
                    }
            }
            for (Via v : p.vias)
                if (t.net.equals(v.net)) {
                    budget.charge(t.points.size());
                    Point at = new Point(v.x, v.y);
                    boolean touches = false;
                    for (int i = 1; i < t.points.size(); i++)
                        if (Geometry.pointSegmentDistance(at, t.points.get(i - 1), t.points.get(i))
                                <= (t.width + v.diameter) / 2 + EPS) {
                            touches = true;
                            if (i > 1 && i < t.points.size() - 1)
                                throw unsupported(
                                        "A via also contacts an interior segment of the shoved"
                                            + " route");
                        }
                    if (touches
                            && at.distance(t.points.get(0)) > (t.width + v.diameter) / 2 + EPS
                            && at.distance(t.points.get(t.points.size() - 1))
                                    > (t.width + v.diameter) / 2 + EPS)
                        throw unsupported("A via contacts the interior of the shoved route");
                }
            for (ZoneFiller.FilledZone zone : fill.zones)
                if (zone.layer == t.layer && zone.net.equals(t.net))
                    for (ZoneFiller.Polygon polygon : zone.polygons) {
                        budget.charge((long) ZoneGeometry.vertices(polygon) * t.points.size() * 4);
                        if (ZoneGeometry.touches(polygon, t))
                            throw unsupported(
                                    "A poured copper attachment makes shove topology ambiguous");
                    }
        }
    }

    private static Stop unsupported(String message) {
        return new Stop(RoutingResult.Status.UNSUPPORTED, message);
    }

    private static boolean endpointSegment(Track t, int segment, Point joint) {
        return segment == 1 && joint.equals(t.points.get(0))
                || segment == t.points.size() - 1
                        && joint.equals(t.points.get(t.points.size() - 1));
    }

    private static Point joint(Track a, Track b) {
        Point found = null;
        for (Point x : Arrays.asList(a.points.get(0), a.points.get(a.points.size() - 1)))
            for (Point y : Arrays.asList(b.points.get(0), b.points.get(b.points.size() - 1)))
                if (x.equals(y)) {
                    if (found != null) return null;
                    found = x;
                }
        return found;
    }

    private static boolean contact(Track a, Track b, Budget budget) {
        for (int i = 1; i < a.points.size(); i++)
            for (int j = 1; j < b.points.size(); j++) {
                budget.charge(1);
                if (Geometry.segmentDistance(
                                a.points.get(i - 1),
                                a.points.get(i),
                                b.points.get(j - 1),
                                b.points.get(j))
                        <= (a.width + b.width) / 2 + EPS) return true;
            }
        return false;
    }

    /** Request-local spatial index; no mutable geometry/fill/cache survives the result. */
    private static final class Space {
        final Project project;
        final int layer;
        final String net;
        final double width, radius, maxClearance;
        final NetRules.Snapshot policies;
        final BoardGeometry.Analysis board;
        final Budget budget;
        final List<CopperGeometry.Shape> shapes = new ArrayList<>();
        final Map<Long, List<Integer>> bins = new HashMap<>();
        final List<ZoneFiller.Polygon> pours = new ArrayList<>();
        final Map<ZoneFiller.Polygon, Double> pourRules = new IdentityHashMap<>();
        final Set<String> trackIds = new HashSet<>();
        final int[] seen;
        int stamp;
        static final double BIN = 5;

        Space(
                Project p,
                int layer,
                String net,
                double width,
                ZoneFiller.FillResult fill,
                Set<String> excluded,
                Budget budget) {
            project = p;
            this.layer = layer;
            this.net = net;
            this.width = width;
            radius = width / 2;
            this.budget = budget;
            policies = NetRules.of(p);
            maxClearance = policies.maximumClearance();
            board = new BoardGeometry.Analysis(p);
            for (Component c : p.components)
                for (Pad pad : p.part(c.libraryId).pads) {
                    budget.charge(1);
                    if ((pad.drill > 0 || layer == (c.bottom ? 1 : 0))
                            && !net.equals(c.pinNets.get(pad.number)))
                        addShape(CopperGeometry.pad(c, pad, layer, 0));
                }
            for (Via v : p.vias) {
                budget.charge(1);
                if (!net.equals(v.net)) {
                    Point at = new Point(v.x, v.y);
                    addShape(CopperGeometry.stroke(v.id, v.net, layer, at, at, v.diameter));
                }
            }
            for (Hole h : p.holes) {
                budget.charge(1);
                Point at = new Point(h.x, h.y);
                addShape(CopperGeometry.stroke(h.id, "", layer, at, at, h.diameter));
            }
            for (Track t : p.tracks) {
                budget.charge(1);
                if (t.layer == layer && !net.equals(t.net) && !excluded.contains(t.id)) {
                    trackIds.add(t.id);
                    for (int i = 1; i < t.points.size(); i++) {
                        budget.charge(1);
                        addShape(
                                CopperGeometry.stroke(
                                        t.id,
                                        t.net,
                                        layer,
                                        t.points.get(i - 1),
                                        t.points.get(i),
                                        t.width));
                    }
                }
            }
            for (ZoneFiller.FilledZone z : fill.zones)
                if (z.layer == layer && !net.equals(z.net))
                    for (ZoneFiller.Polygon polygon : z.polygons) {
                        budget.charge(ZoneGeometry.vertices(polygon));
                        pours.add(polygon);
                        pourRules.put(polygon, policies.clearance(net, z.net));
                    }
            if (shapes.size() > 50000)
                throw new Stop(
                        RoutingResult.Status.LIMIT, "Routing obstacle index exceeds 50000 shapes");
            seen = new int[shapes.size()];
            int entries = 0;
            for (int i = 0; i < shapes.size(); i++) {
                CopperGeometry.Shape s = shapes.get(i);
                for (int x = bin(s.minX); x <= bin(s.maxX); x++)
                    for (int y = bin(s.minY); y <= bin(s.maxY); y++) {
                        budget.charge(1);
                        if (++entries > 200000)
                            throw new Stop(
                                    RoutingResult.Status.LIMIT,
                                    "Routing obstacle index exceeds 200000 entries");
                        bins.computeIfAbsent(key(x, y), k -> new ArrayList<>()).add(i);
                    }
            }
        }

        void addShape(CopperGeometry.Shape shape) {
            if (shapes.size() >= 50000)
                throw new Stop(
                        RoutingResult.Status.LIMIT, "Routing obstacle index exceeds 50000 shapes");
            shapes.add(shape);
        }

        boolean clear(List<Point> path) {
            for (int i = 1; i < path.size(); i++)
                if (!clear(path.get(i - 1), path.get(i))) return false;
            return true;
        }

        boolean clear(Point a, Point b) {
            CopperGeometry.Shape candidate =
                    CopperGeometry.stroke("probe", net, layer, a, b, width);
            budget.charge(board.snapshot.vertices);
            if (board.clearance(candidate) + EPS < policies.forNet(net).edgeClearance) return false;
            for (ZoneFiller.Polygon polygon : pours) {
                budget.charge(1);
                double gap = pourRules.get(polygon);
                if (polygon.minX > candidate.maxX + gap
                        || polygon.maxX < candidate.minX - gap
                        || polygon.minY > candidate.maxY + gap
                        || polygon.maxY < candidate.minY - gap) continue;
                budget.charge(ZoneGeometry.vertices(polygon) * 4L);
                if (ZoneGeometry.distance(polygon, candidate) + EPS < gap) return false;
            }
            return collisions(candidate, null);
        }

        Set<String> trackBlockers(List<Point> path) {
            Set<String> blockers = new TreeSet<>();
            for (int i = 1; i < path.size(); i++)
                collisions(
                        CopperGeometry.stroke(
                                "probe", net, layer, path.get(i - 1), path.get(i), width),
                        blockers);
            return blockers;
        }

        boolean collisions(CopperGeometry.Shape candidate, Set<String> blockers) {
            if (++stamp == Integer.MAX_VALUE) {
                Arrays.fill(seen, 0);
                stamp = 1;
            }
            boolean clear = true;
            for (int x = bin(candidate.minX - maxClearance);
                    x <= bin(candidate.maxX + maxClearance);
                    x++)
                for (int y = bin(candidate.minY - maxClearance);
                        y <= bin(candidate.maxY + maxClearance);
                        y++) {
                    budget.charge(1);
                    List<Integer> entries = bins.get(key(x, y));
                    if (entries == null) continue;
                    for (int index : entries) {
                        if (seen[index] == stamp) continue;
                        seen[index] = stamp;
                        budget.charge(1);
                        CopperGeometry.Shape other = shapes.get(index);
                        double gap = policies.clearance(net, other.net);
                        if (other.minX > candidate.maxX + gap
                                || other.maxX < candidate.minX - gap
                                || other.minY > candidate.maxY + gap
                                || other.maxY < candidate.minY - gap) continue;
                        budget.charge(16);
                        if (CopperGeometry.distance(candidate, other) + EPS < gap) {
                            clear = false;
                            if (blockers == null) return false;
                            if (trackIds.contains(other.id)) blockers.add(other.id);
                        }
                    }
                }
            return clear;
        }

        static int bin(double v) {
            return (int) Math.floor(v / BIN);
        }

        static long key(int x, int y) {
            return (long) x << 32 ^ (y & 0xffffffffL);
        }
    }
}
