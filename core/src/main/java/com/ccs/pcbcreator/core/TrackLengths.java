package com.ccs.pcbcreator.core;

import java.util.*;

/**
 * Conservative unique centreline-path measurement. Copper shortcuts, branches and poured paths have
 * no invented length. Through-via distance counts only the two actually used copper centres.
 */
public final class TrackLengths {
    private static final double EPS = 1e-8;
    public static final int MAX_SEGMENTS = 2048, MAX_WORK = 2000000;

    private TrackLengths() {}

    public static final class Measurement {
        public final String net, startTerminal, endTerminal;
        public final double planarLength, viaLength, length;
        public final List<String> trackIds;
        public final int work;

        private Measurement(
                String net,
                String a,
                String b,
                double planar,
                double via,
                Set<String> ids,
                int work) {
            this.net = net;
            startTerminal = a;
            endTerminal = b;
            planarLength = planar;
            viaLength = via;
            length = planar + via;
            trackIds = Collections.unmodifiableList(new ArrayList<>(ids));
            this.work = work;
        }
    }

    /** A canonical project plus an exact current fill is required; failure is non-certifying. */
    public static Measurement measure(
            Project p, String start, String end, ZoneFiller.FillResult fill) {
        ProjectValidator.validate(p);
        Connectivity.PhysicalSnapshot physical = Connectivity.physicalSnapshot(p, fill);
        return measure(p, start, end, physical);
    }

    static Measurement measure(
            Project p, String start, String end, Connectivity.PhysicalSnapshot physical) {
        Connectivity.PhysicalTerminal a = physical.terminals.get(start),
                b = physical.terminals.get(end);
        if (a == null || b == null || start.equals(end) || a.net.isEmpty() || !a.net.equals(b.net))
            bad("Missing/distinct same-net length terminals required");
        for (Zone z : p.zones)
            if (z.net.equals(a.net))
                bad("Poured-net length is unsupported; remove the ambiguous zone attachment");
        Work work = new Work();
        List<Node> nodes = new ArrayList<>();
        List<Edge> edges = new ArrayList<>();
        List<Segment> segments = new ArrayList<>();
        for (Track t : p.tracks)
            if (t.net.equals(a.net)) {
                if (segments.size() + t.points.size() - 1 > MAX_SEGMENTS)
                    bad("Length path exceeds its segment budget");
                for (int i = 1; i < t.points.size(); i++) {
                    Point f = t.points.get(i - 1), to = t.points.get(i);
                    double length = f.distance(to);
                    if (length < EPS) bad("Zero-length centreline segment is unsupported");
                    Node x = node(nodes, f, t.layer, work), y = node(nodes, to, t.layer, work);
                    Edge e = new Edge(x, y, length, false, t.id);
                    edges.add(e);
                    x.edges.add(e);
                    y.edges.add(e);
                    segments.add(new Segment(t, f, to, x, y));
                }
            }
        if (edges.isEmpty()) bad("No routed centreline path");
        // Exact swept stroke comparisons: non-adjacent same-net copper must not create a shorter
        // physical path than the authored centreline graph. An ordinary shared elbow is permitted.
        for (int i = 0; i < segments.size(); i++)
            for (int j = i + 1; j < segments.size(); j++) {
                work.step();
                Segment x = segments.get(i), y = segments.get(j);
                if (x.track.layer != y.track.layer) continue;
                Node common =
                        x.x == y.x || x.x == y.y ? x.x : x.y == y.x || x.y == y.y ? x.y : null;
                if (common != null) {
                    Point xp = x.x == common ? x.to : x.from, yp = y.x == common ? y.to : y.from;
                    double ux = xp.x - common.point.x,
                            uy = xp.y - common.point.y,
                            vx = yp.x - common.point.x,
                            vy = yp.y - common.point.y;
                    if (Math.abs(ux * vy - uy * vx) < EPS && ux * vx + uy * vy > 0)
                        bad("Overlapping centreline rays are unsupported");
                } else if (Geometry.segmentDistance(x.from, x.to, y.from, y.to)
                        <= (x.track.width + y.track.width) / 2 + EPS)
                    bad("Same-net swept copper shortcut is unsupported");
            }
        List<Anchor> anchors = new ArrayList<>();
        for (Component c : p.components) {
            Part part = p.part(c.libraryId);
            int index = 0;
            for (Pad pad : part.pads) {
                String id = Connectivity.padTerminal(c.id, index++);
                if (a.net.equals(c.pinNets.get(pad.number)))
                    anchors.add(
                            new Anchor(
                                    id,
                                    Geometry.padPosition(c, pad),
                                    pad.drill > 0,
                                    c.bottom ? 1 : 0,
                                    c,
                                    pad,
                                    null));
            }
        }
        for (Via v : p.vias)
            if (a.net.equals(v.net))
                anchors.add(
                        new Anchor(
                                Connectivity.viaTerminal(v.id),
                                new Point(v.x, v.y),
                                true,
                                0,
                                null,
                                null,
                                v));
        if (anchors.size() > 4096) bad("Length anchor budget exceeded");
        Map<String, Node> terminals = new HashMap<>();
        for (Anchor anchor : anchors) {
            List<Node> at = new ArrayList<>();
            for (Node n : nodes) {
                work.step();
                if (n.point.distance(anchor.point) < EPS && (anchor.all || anchor.layer == n.layer))
                    at.add(n);
            }
            for (Segment s : segments) {
                work.step();
                if (!anchor.all && anchor.layer != s.track.layer) continue;
                double distance =
                        anchor.pad != null
                                ? Geometry.segmentPadDistance(
                                        anchor.component, anchor.pad, s.from, s.to)
                                : Geometry.pointSegmentDistance(anchor.point, s.from, s.to)
                                        - anchor.via.diameter / 2;
                if (distance <= s.track.width / 2 + EPS
                        && s.from.distance(anchor.point) >= EPS
                        && s.to.distance(anchor.point) >= EPS)
                    bad("Interior pad/via or copper-only terminal attachment is unsupported");
            }
            if (at.isEmpty()) bad("Disconnected or off-centre physical length terminal");
            if (anchor.pad != null) {
                if (at.size() != 1) bad("PTH pad layer transition is ambiguous; use a through via");
                terminals.put(anchor.id, at.get(0));
            } else {
                if (at.size() > 2) bad("Via with more than two used layers is ambiguous");
                if (at.size() == 2) {
                    Node x = at.get(0), y = at.get(1);
                    if (x.layer == y.layer) bad("Ambiguous co-located via ports");
                    double z = Math.abs(copperCentreZ(p, x.layer) - copperCentreZ(p, y.layer));
                    Edge e = new Edge(x, y, z, true, anchor.via.id);
                    edges.add(e);
                    x.edges.add(e);
                    y.edges.add(e);
                }
                if (anchor.id.equals(start) || anchor.id.equals(end)) {
                    if (at.size() != 1) bad("A transition via is not a unique endpoint terminal");
                    terminals.put(anchor.id, at.get(0));
                }
            }
        }
        // Two same-net pads/vias touching each other would bypass the line graph even when all
        // line endpoints are correctly centred. Such an attachment is deliberately rejected.
        for (int i = 0; i < anchors.size(); i++)
            for (int j = i + 1; j < anchors.size(); j++) {
                work.step();
                Anchor x = anchors.get(i), y = anchors.get(j);
                if (!x.all && !y.all && x.layer != y.layer) continue;
                double distance;
                if (x.pad != null && y.pad != null)
                    distance =
                            CopperGeometry.distance(
                                    CopperGeometry.pad(x.component, x.pad, x.layer, 0),
                                    CopperGeometry.pad(y.component, y.pad, y.layer, 0));
                else if (x.pad != null)
                    distance =
                            Geometry.padDistance(x.component, x.pad, y.point) - y.via.diameter / 2;
                else if (y.pad != null)
                    distance =
                            Geometry.padDistance(y.component, y.pad, x.point) - x.via.diameter / 2;
                else distance = x.point.distance(y.point) - (x.via.diameter + y.via.diameter) / 2;
                if (distance <= EPS)
                    bad("Touching/co-located physical length anchors are ambiguous");
            }
        Node first = terminalNode(a, terminals, nodes, work),
                last = terminalNode(b, terminals, nodes, work);
        if (first == last) bad("Length terminals collapse to one centreline node");
        for (Node n : nodes) {
            work.step();
            int expected = n == first || n == last ? 1 : 2;
            if (n.edges.size() != expected) bad("Length path must be one simple unbranched chain");
        }
        Set<Edge> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<String> ids = new LinkedHashSet<>();
        double planar = 0, vertical = 0;
        Node current = first;
        while (current != last) {
            work.step();
            Edge next = null;
            for (Edge e : current.edges)
                if (!visited.contains(e)) {
                    next = e;
                    break;
                }
            if (next == null) bad("Disconnected/cyclic length topology");
            visited.add(next);
            if (next.vertical) vertical += next.length;
            else {
                planar += next.length;
                ids.add(next.id);
            }
            current = next.a == current ? next.b : next.a;
        }
        if (visited.size() != edges.size()) bad("Disconnected/cyclic extra copper on measured net");
        if (!a.group.equals(b.group)) bad("Centreline graph is not physically connected");
        return new Measurement(a.net, start, end, planar, vertical, ids, work.count);
    }

    public static double copperCentreZ(Project p, int layer) {
        Layers.Snapshot s = Layers.of(p);
        s.require(layer);
        if (p.stackup == null) return layer == 0 ? .0175 : s.thickness - .0175;
        double z = 0;
        for (int i = 0; i < p.stackup.copper.size(); i++) {
            CopperLayer c = p.stackup.copper.get(i);
            if (c.id == layer) return z + c.thickness / 2;
            z += c.thickness;
            if (i < p.stackup.dielectric.size()) z += p.stackup.dielectric.get(i).thickness;
        }
        throw new AssertionError();
    }

    private static Node terminalNode(
            Connectivity.PhysicalTerminal t, Map<String, Node> known, List<Node> nodes, Work w) {
        Node n = known.get(t.id);
        if (n != null) return n;
        Node found = null;
        for (Node x : nodes) {
            w.step();
            if (x.point.distance(t.position) < EPS && (t.allLayers || t.layer == x.layer)) {
                if (found != null) bad("Ambiguous physical endpoint layer");
                found = x;
            }
        }
        if (found == null) bad("Missing centreline endpoint");
        return found;
    }

    private static Node node(List<Node> nodes, Point p, int layer, Work w) {
        for (Node n : nodes) {
            w.step();
            if (n.layer == layer && n.point.distance(p) < EPS) return n;
        }
        Node n = new Node(p, layer);
        nodes.add(n);
        return n;
    }

    private static final class Node {
        final Point point;
        final int layer;
        final List<Edge> edges = new ArrayList<>();

        Node(Point p, int l) {
            point = p;
            layer = l;
        }
    }

    private static final class Edge {
        final Node a, b;
        final double length;
        final boolean vertical;
        final String id;

        Edge(Node a, Node b, double l, boolean v, String id) {
            this.a = a;
            this.b = b;
            length = l;
            vertical = v;
            this.id = id;
        }
    }

    private static final class Segment {
        final Track track;
        final Point from, to;
        final Node x, y;

        Segment(Track t, Point f, Point to, Node x, Node y) {
            track = t;
            from = f;
            this.to = to;
            this.x = x;
            this.y = y;
        }
    }

    private static final class Anchor {
        final String id;
        final Point point;
        final boolean all;
        final int layer;
        final Component component;
        final Pad pad;
        final Via via;

        Anchor(String id, Point p, boolean all, int l, Component c, Pad pad, Via via) {
            this.id = id;
            point = p;
            this.all = all;
            layer = l;
            component = c;
            this.pad = pad;
            this.via = via;
        }
    }

    private static final class Work {
        int count;

        void step() {
            if (Thread.currentThread().isInterrupted()) bad("Length calculation cancelled");
            if (++count > MAX_WORK) bad("Length calculation exceeds work budget");
        }
    }

    private static void bad(String s) {
        throw new IllegalArgumentException(s);
    }
}
