package com.ccs.pcbcreator.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Checks the supported straight-edge polygonal 2..32-layer board model. Copper checks use the
 * actual rotated pad outlines and round-ended track segments, including PTHs on every active layer.
 * A sweep broad phase avoids comparing distant geometry.
 */
public final class RulesChecker {
    private RulesChecker() {}

    private static final int MAX_COMPARISONS = 2_000_000;
    private static final int MAX_FONT_CHARACTERS = 16_000;
    private static final int MAX_ISSUES = 10_000;
    private static final double MIN_ANNULAR_RING = .1;

    public static List<Issue> check(Project source) {
        Project p = source.copy();
        Connectivity.rebuild(p);
        return safeCanonical(p, ZoneFiller.fill(p));
    }

    /** Reuses one verified fill on the same canonical snapshot for manufacturing/connectivity. */
    public static List<Issue> check(Project source, ZoneFiller.FillResult fill) {
        Project p = source.copy();
        Connectivity.rebuild(p);
        return safeCanonical(p, fill);
    }

    private static List<Issue> safeCanonical(Project p, ZoneFiller.FillResult fill) {
        try {
            return checkCanonical(p, fill);
        } catch (IllegalArgumentException incomplete) {
            return java.util.Collections.singletonList(
                    new Issue(
                            "ERROR",
                            Thread.currentThread().isInterrupted() ? "DRC_CANCELLED" : "DRC_LIMIT",
                            incomplete.getMessage(),
                            p.id,
                            0,
                            0));
        }
    }

    private static List<Issue> checkCanonical(Project p, ZoneFiller.FillResult fill) {
        List<Issue> issues = new ArrayList<>();
        issues.addAll(SchematicTopology.diagnostics(p));issues.addAll(BusTopology.diagnostics(p));issues.addAll(PairAnalysis.check(p,fill));
        if (Thread.currentThread().isInterrupted()) {
            add(
                    issues,
                    "ERROR",
                    "DRC_CANCELLED",
                    "Rule checking was cancelled before completion.",
                    p.id,
                    0,
                    0);
            return issues;
        }
        int characters = 0;
        for (Component c : p.components)
            characters += c.reference == null ? 0 : c.reference.toUpperCase(Locale.ROOT).length();
        for (Label l : p.labels)
            characters += l.text == null ? 0 : l.text.toUpperCase(Locale.ROOT).length();
        if (characters > MAX_FONT_CHARACTERS) {
            add(
                    issues,
                    "ERROR",
                    "SILK_COMPLEXITY",
                    "Fabrication engraving text exceeds the bounded 16000-character budget.",
                    p.id,
                    0,
                    0);
            return issues;
        }
        Layers.Snapshot layers;
        NetRules.Snapshot policies;
        try {
            layers = Layers.of(p);
        } catch (IllegalArgumentException invalid) {
            add(issues, "ERROR", "INVALID_STACKUP", invalid.getMessage(), p.id, 0, 0);
            return issues;
        }
        try {
            policies = NetRules.of(p);
        } catch (IllegalArgumentException invalid) {
            add(issues, "ERROR", "INVALID_RULES", invalid.getMessage(), p.id, 0, 0);
            return issues;
        }
        if (!positive(p.boardWidth) || !positive(p.boardHeight))
            add(
                    issues,
                    "ERROR",
                    "BOARD_DIMENSIONS",
                    "Board dimensions must be finite and positive.",
                    p.id,
                    0,
                    0);
        Rules rules = p.rules;
        if (rules == null
                || !positive(rules.clearance)
                || !positive(rules.minTrack)
                || !positive(rules.minDrill)
                || !positive(rules.edgeClearance)) {
            add(
                    issues,
                    "ERROR",
                    "INVALID_RULES",
                    "Clearance, width, drill and edge rules must be finite and positive.",
                    p.id,
                    0,
                    0);
            return issues;
        }
        BoardGeometry.Analysis board;
        try {
            board = new BoardGeometry.Analysis(p);
        } catch (IllegalArgumentException invalid) {
            add(
                    issues,
                    "ERROR",
                    Thread.currentThread().isInterrupted()
                            ? "DRC_CANCELLED"
                            : "INVALID_BOARD_OUTLINE",
                    invalid.getMessage(),
                    p.id,
                    0,
                    0);
            return issues;
        }
        for (String conflict : p.netConflicts)
            add(issues, "ERROR", "NET_NAME_CONFLICT", conflict, p.id, 0, 0);
        boolean fillCompatible =
                p.zones.isEmpty()
                        || fill != null
                                && fill.valid()
                                && ZoneFiller.fingerprint(p).equals(fill.fingerprint);
        if (fill != null && !fill.valid()) issues.addAll(fill.issues);
        else if (!fillCompatible)
            add(
                    issues,
                    "ERROR",
                    "STALE_ZONE_FILL",
                    "Copper fill is missing or belongs to a different geometry revision.",
                    p.id,
                    0,
                    0);
        List<CopperGeometry.Shape> shapes = new ArrayList<>();
        List<CopperGeometry.Shape> maskOpenings = new ArrayList<>(), silkscreen = new ArrayList<>();
        List<HoleRef> holes = new ArrayList<>();
        Set<String> nonplatedIds = new HashSet<>();
        Set<String> references = new HashSet<>();
        Map<String, List<PinRef>> nets = new HashMap<>();
        for (Component c : p.components) {
            Part part = p.part(c.libraryId);
            if (part == null) {
                add(
                        issues,
                        "ERROR",
                        "UNKNOWN_PART",
                        "Unknown component library entry: " + c.libraryId,
                        c.id,
                        c.x,
                        c.y);
                continue;
            }
            if (!references.add(c.reference))
                add(
                        issues,
                        "ERROR",
                        "DUPLICATE_REFERENCE",
                        "Duplicate reference " + c.reference,
                        c.id,
                        c.x,
                        c.y);
            if (!StrokeFont.supports(c.reference))
                add(
                        issues,
                        "ERROR",
                        "UNSUPPORTED_SILK_TEXT",
                        "Reference contains characters unsupported by the fabrication stroke font.",
                        c.id,
                        c.x,
                        c.y);
            else
                silkscreen.addAll(
                        StrokeFont.strokes(
                                c.id, c.reference, c.x, c.y - part.height / 2 - .6, 1.2, c.bottom));
            for (Pin pin : part.pins) {
                String net = c.pinNets.get(pin.number);
                if (net == null || net.isEmpty()) {
                    if (!"no_connect".equals(pin.type))
                        add(
                                issues,
                                "WARNING",
                                "UNCONNECTED_PIN",
                                c.reference
                                        + " pin "
                                        + pin.number
                                        + " ("
                                        + pin.name
                                        + ") has no net.",
                                c.id,
                                c.x,
                                c.y);
                } else {
                    nets.computeIfAbsent(net, k -> new ArrayList<>()).add(new PinRef(c, pin));
                    if ("no_connect".equals(pin.type))
                        add(
                                issues,
                                "ERROR",
                                "NO_CONNECT_WIRED",
                                c.reference + " reserved pin " + pin.number + " is connected.",
                                c.id,
                                c.x,
                                c.y);
                }
            }
            for (Pad pad : part.pads) {
                Point at = Geometry.padPosition(c, pad);
                if (pad.drill > 0) {
                    drill(
                            issues,
                            policies.forNet(c.pinNets.get(pad.number)),
                            c.id,
                            at,
                            pad.drill,
                            Math.min(pad.width, pad.height));
                    holes.add(
                            new HoleRef(
                                    c.id + ":" + pad.number,
                                    c.id,
                                    at,
                                    pad.drill,
                                    c.pinNets.getOrDefault(pad.number, "")));
                    for (int layer : layers.physicalOrder) {
                        addShape(
                                issues,
                                shapes,
                                policies,
                                board,
                                CopperGeometry.pad(c, pad, layer, 0));
                        if (Layers.outer(layer))
                            maskOpenings.add(CopperGeometry.pad(c, pad, layer + 2, .05));
                    }
                } else {
                    addShape(
                            issues,
                            shapes,
                            policies,
                            board,
                            CopperGeometry.pad(c, pad, c.bottom ? 1 : 0, 0));
                    maskOpenings.add(CopperGeometry.pad(c, pad, c.bottom ? 3 : 2, .05));
                }
            }
        }
        for (Track t : p.tracks) {
            Point at = t.points.isEmpty() ? new Point(0, 0) : t.points.get(0);
            if (!layers.active(t.layer))
                add(
                        issues,
                        "ERROR",
                        "TRACK_LAYER",
                        "Track is on an unsupported copper layer.",
                        t.id,
                        at.x,
                        at.y);
            if (!positive(t.width) || t.width + 1e-8 < policies.forNet(t.net).minTrack)
                add(
                        issues,
                        "ERROR",
                        "TRACK_WIDTH",
                        "Track width "
                                + mm(t.width)
                                + " mm is below "
                                + mm(policies.forNet(t.net).minTrack)
                                + " mm.",
                        t.id,
                        at.x,
                        at.y);
            if (t.points.size() < 2)
                add(
                        issues,
                        "ERROR",
                        "TRACK_GEOMETRY",
                        "A track requires at least two points.",
                        t.id,
                        at.x,
                        at.y);
            if (t.net == null || t.net.isEmpty())
                add(
                        issues,
                        "ERROR",
                        "UNASSIGNED_TRACK",
                        "Track has no logical net.",
                        t.id,
                        at.x,
                        at.y);
            else if (!nets.containsKey(t.net))
                add(
                        issues,
                        "ERROR",
                        "UNKNOWN_TRACK_NET",
                        "Track net has no component pins: " + t.net,
                        t.id,
                        at.x,
                        at.y);
            for (int i = 1; i < t.points.size(); i++)
                addShape(
                        issues,
                        shapes,
                        policies,
                        board,
                        CopperGeometry.stroke(
                                t.id,
                                t.net,
                                t.layer,
                                t.points.get(i - 1),
                                t.points.get(i),
                                t.width));
        }
        for (Via v : p.vias) {
            Point at = new Point(v.x, v.y);
            drill(issues, policies.forNet(v.net), v.id, at, v.drill, v.diameter);
            holes.add(new HoleRef(v.id, v.id, at, v.drill, v.net));
            if (v.net == null || v.net.isEmpty())
                add(issues, "ERROR", "UNASSIGNED_VIA", "Via has no logical net.", v.id, v.x, v.y);
            else if (!nets.containsKey(v.net))
                add(
                        issues,
                        "ERROR",
                        "UNKNOWN_VIA_NET",
                        "Via net has no component pins: " + v.net,
                        v.id,
                        v.x,
                        v.y);
            for (int layer : layers.physicalOrder) {
                addShape(
                        issues,
                        shapes,
                        policies,
                        board,
                        CopperGeometry.stroke(v.id, v.net, layer, at, at, v.diameter));
                if (Layers.outer(layer))
                    maskOpenings.add(
                            CopperGeometry.stroke(v.id, v.net, layer + 2, at, at, v.diameter + .1));
            }
        }
        for (Hole hole : p.holes) {
            Point at = new Point(hole.x, hole.y);
            nonplatedIds.add(hole.id);
            if (!positive(hole.diameter) || hole.diameter + 1e-8 < rules.minDrill)
                add(
                        issues,
                        "ERROR",
                        "DRILL_SIZE",
                        "Mechanical drill is below the board minimum drill size.",
                        hole.id,
                        hole.x,
                        hole.y);
            double edge = board.circleClearance(at, hole.diameter);
            if (!Double.isFinite(edge))
                add(
                        issues,
                        "ERROR",
                        "NONFINITE_GEOMETRY",
                        "Mechanical hole contains non-finite geometry.",
                        hole.id,
                        0,
                        0);
            else if (edge + 1e-8 < rules.edgeClearance)
                add(
                        issues,
                        "ERROR",
                        "HOLE_BOARD_EDGE",
                        "Mechanical drilled wall is too close to the finished board edge.",
                        hole.id,
                        hole.x,
                        hole.y);
            holes.add(new HoleRef(hole.id, hole.id, at, hole.diameter, ""));
            for (int layer : layers.physicalOrder) {
                shapes.add(CopperGeometry.stroke(hole.id, "", layer, at, at, hole.diameter));
                if (Layers.outer(layer))
                    maskOpenings.add(
                            CopperGeometry.stroke(
                                    hole.id, "", layer + 2, at, at, hole.diameter + .1));
            }
        }
        for (Label label : p.labels) {
            if (label.layer != 2 && label.layer != 3)
                add(
                        issues,
                        "ERROR",
                        "UNSUPPORTED_TEXT_LAYER",
                        "Text is supported on top and bottom silkscreen only.",
                        label.id,
                        label.x,
                        label.y);
            if (!StrokeFont.supports(label.text))
                add(
                        issues,
                        "ERROR",
                        "UNSUPPORTED_SILK_TEXT",
                        "Text contains characters unsupported by the fabrication stroke font.",
                        label.id,
                        label.x,
                        label.y);
            else if (positive(label.size))
                silkscreen.addAll(
                        StrokeFont.strokes(
                                label.id,
                                label.text,
                                label.x,
                                label.y,
                                label.size,
                                label.layer == 3));
            if (!positive(label.size))
                add(
                        issues,
                        "ERROR",
                        "TEXT_SIZE",
                        "Text height must be positive.",
                        label.id,
                        label.x,
                        label.y);
            else if (label.size < .875)
                add(
                        issues,
                        "WARNING",
                        "SILK_STROKE_WIDTH",
                        "Text has strokes below 0.10 mm; confirm silkscreen resolution with the"
                                + " manufacturer.",
                        label.id,
                        label.x,
                        label.y);
        }
        checkClearance(shapes, policies, issues, nonplatedIds);
        if (fillCompatible && fill != null && fill.valid())
            checkFilledZones(p, fill, shapes, issues, board, policies);
        checkSilkscreen(p, silkscreen, maskOpenings, issues, board);
        checkHoles(holes, policies, issues);
        for (Map.Entry<String, List<PinRef>> entry : nets.entrySet()) {
            int power = 0, outputs = 0;
            for (PinRef ref : entry.getValue()) {
                if ("power_out".equals(ref.pin.type)) power++;
                if ("output".equals(ref.pin.type)) outputs++;
            }
            PinRef at = entry.getValue().get(0);
            if (power > 1)
                add(
                        issues,
                        "ERROR",
                        "POWER_OUTPUT_CONFLICT",
                        "Net " + entry.getKey() + " joins " + power + " power outputs.",
                        at.component.id,
                        at.component.x,
                        at.component.y);
            if (outputs > 1 || outputs > 0 && power > 0)
                add(
                        issues,
                        "ERROR",
                        "OUTPUT_CONFLICT",
                        "Net " + entry.getKey() + " joins incompatible driven outputs.",
                        at.component.id,
                        at.component.x,
                        at.component.y);
        }
        if (fillCompatible)
            try {
                for (Connection connection : Connectivity.ratsnest(p, fill))
                    add(
                            issues,
                            "ERROR",
                            "UNROUTED",
                            "Net " + connection.net + " has disconnected physical copper.",
                            "",
                            connection.from.x,
                            connection.from.y);
            } catch (IllegalArgumentException incomplete) {
                add(
                        issues,
                        "ERROR",
                        Thread.currentThread().isInterrupted() ? "DRC_CANCELLED" : "DRC_LIMIT",
                        incomplete.getMessage(),
                        p.id,
                        0,
                        0);
            }
        return issues;
    }

    private static void checkFilledZones(
            Project p,
            ZoneFiller.FillResult fill,
            List<CopperGeometry.Shape> shapes,
            List<Issue> issues,
            BoardGeometry.Analysis board,
            NetRules.Snapshot policies) {
        int comparisons = 0;
        Set<String> reported = new HashSet<>();
        for (ZoneFiller.FilledZone zone : fill.zones)
            for (ZoneFiller.Polygon polygon : zone.polygons) {
                int vertices = ZoneGeometry.vertices(polygon);
                double edge = board.clearance(polygon);
                if (edge + 1e-8 < policies.forNet(zone.net).edgeClearance)
                    add(
                            issues,
                            "ERROR",
                            "ZONE_BOARD_EDGE",
                            "Filled copper violates the board-edge margin.",
                            zone.id,
                            polygon.minX,
                            polygon.minY);
                for (CopperGeometry.Shape shape : shapes) {
                    double required = policies.clearance(zone.net, shape.net);
                    if (++comparisons > MAX_COMPARISONS) {
                        add(
                                issues,
                                "ERROR",
                                "DRC_LIMIT",
                                "Filled copper exceeds the bounded zone DRC budget.",
                                zone.id,
                                0,
                                0);
                        return;
                    }
                    if ((comparisons & 1023) == 0 && Thread.currentThread().isInterrupted()) {
                        add(
                                issues,
                                "ERROR",
                                "DRC_CANCELLED",
                                "Filled copper checking was cancelled.",
                                zone.id,
                                0,
                                0);
                        return;
                    }
                    if (zone.layer != shape.layer
                            || zone.net.equals(shape.net)
                            || shape.minX > polygon.maxX + required
                            || shape.maxX < polygon.minX - required
                            || shape.minY > polygon.maxY + required
                            || shape.maxY < polygon.minY - required) continue;
                    if (vertices > MAX_COMPARISONS - comparisons) {
                        add(
                                issues,
                                "ERROR",
                                "DRC_LIMIT",
                                "Filled copper exceeds the bounded zone DRC budget.",
                                zone.id,
                                0,
                                0);
                        return;
                    }
                    comparisons += vertices;
                    if (Thread.currentThread().isInterrupted()) {
                        add(
                                issues,
                                "ERROR",
                                "DRC_CANCELLED",
                                "Filled copper checking was cancelled.",
                                zone.id,
                                0,
                                0);
                        return;
                    }
                    double distance = ZoneGeometry.distance(polygon, shape);
                    if (distance + 1e-8 < required && reported.add(zone.id + ":" + shape.id))
                        add(
                                issues,
                                "ERROR",
                                "ZONE_CLEARANCE",
                                "Verified filled copper is too close to a foreign conductor or"
                                        + " mechanical drilled wall: "
                                        + shape.id,
                                zone.id,
                                shape.a.x,
                                shape.a.y);
                }
            }
    }

    private static final class PinRef {
        final Component component;
        final Pin pin;

        PinRef(Component component, Pin pin) {
            this.component = component;
            this.pin = pin;
        }
    }

    private static final class HoleRef {
        final String id, objectId, net;
        final Point at;
        final double diameter;

        HoleRef(String id, String objectId, Point at, double diameter, String net) {
            this.id = id;
            this.objectId = objectId;
            this.at = at;
            this.diameter = diameter;
            this.net = net;
        }
    }

    private static boolean positive(double n) {
        return Double.isFinite(n) && n > 0;
    }

    private static String mm(double n) {
        return String.format(Locale.ROOT, "%.4f", n);
    }

    private static void drill(
            List<Issue> issues,
            NetRules.Policy rules,
            String id,
            Point at,
            double drill,
            double outer) {
        if (!positive(drill) || drill + 1e-8 < rules.minDrill)
            add(
                    issues,
                    "ERROR",
                    "DRILL_SIZE",
                    "Drill " + mm(drill) + " mm is below " + mm(rules.minDrill) + " mm.",
                    id,
                    at.x,
                    at.y);
        if (!positive(outer) || (outer - drill) / 2 + 1e-8 < MIN_ANNULAR_RING)
            add(
                    issues,
                    "ERROR",
                    "ANNULAR_RING",
                    "Plated drill requires at least 0.10 mm annular ring.",
                    id,
                    at.x,
                    at.y);
    }

    private static void addShape(
            List<Issue> issues,
            List<CopperGeometry.Shape> shapes,
            NetRules.Snapshot policies,
            BoardGeometry.Analysis board,
            CopperGeometry.Shape shape) {
        if (!Double.isFinite(shape.minX)
                || !Double.isFinite(shape.minY)
                || !Double.isFinite(shape.maxX)
                || !Double.isFinite(shape.maxY)) {
            add(
                    issues,
                    "ERROR",
                    "NONFINITE_GEOMETRY",
                    "Copper geometry contains a non-finite number.",
                    shape.objectId,
                    0,
                    0);
            return;
        }
        double edge = board.clearance(shape);
        if (edge + 1e-8 < policies.forNet(shape.net).edgeClearance)
            add(
                    issues,
                    "ERROR",
                    "BOARD_EDGE",
                    "Copper edge clearance "
                            + mm(edge)
                            + " mm is below "
                            + mm(policies.forNet(shape.net).edgeClearance)
                            + " mm.",
                    shape.objectId,
                    shape.a.x,
                    shape.a.y);
        shapes.add(shape);
    }

    private static void checkClearance(
            List<CopperGeometry.Shape> shapes,
            NetRules.Snapshot rules,
            List<Issue> issues,
            Set<String> nonplatedIds) {
        shapes.sort(Comparator.comparingDouble(s -> s.minX));
        Set<String> reported = new HashSet<>();
        int comparisons = 0;
        for (int i = 0; i < shapes.size(); i++) {
            CopperGeometry.Shape a = shapes.get(i);
            for (int j = i + 1; j < shapes.size(); j++) {
                CopperGeometry.Shape b = shapes.get(j);
                double required = rules.clearance(a.net, b.net);
                if (b.minX > a.maxX + rules.maximumClearance()) break;
                if ((++comparisons & 1023) == 0 && Thread.currentThread().isInterrupted()) {
                    add(
                            issues,
                            "ERROR",
                            "DRC_CANCELLED",
                            "Rule checking was cancelled before completion.",
                            "",
                            0,
                            0);
                    return;
                }
                if (comparisons > MAX_COMPARISONS) {
                    add(
                            issues,
                            "ERROR",
                            "DRC_LIMIT",
                            "Copper density exceeds the bounded DRC comparison budget. Split or"
                                    + " simplify this design.",
                            "",
                            0,
                            0);
                    return;
                }
                boolean holeA = nonplatedIds.contains(a.id), holeB = nonplatedIds.contains(b.id);
                if (a.layer != b.layer
                        || a.id.equals(b.id)
                        || holeA && holeB
                        || !a.net.isEmpty() && a.net.equals(b.net)
                        || b.minY > a.maxY + required
                        || a.minY > b.maxY + required) continue;
                double distance = CopperGeometry.distance(a, b);
                if (distance + 1e-8 < required) {
                    String key =
                            a.layer
                                    + ":"
                                    + (a.id.compareTo(b.id) < 0
                                            ? a.id + "|" + b.id
                                            : b.id + "|" + a.id);
                    if (reported.add(key))
                        add(
                                issues,
                                "ERROR",
                                holeA || holeB
                                        ? "HOLE_COPPER_CLEARANCE"
                                        : distance <= 0 ? "COPPER_SHORT" : "COPPER_CLEARANCE",
                                (holeA || holeB
                                                ? "Copper is too close to a mechanical drilled wall"
                                                : distance <= 0
                                                        ? "Different nets overlap"
                                                        : "Copper clearance "
                                                                + mm(distance)
                                                                + " mm is below "
                                                                + mm(required)
                                                                + " mm")
                                        + " on "
                                        + Layers.nativeName(a.layer)
                                        + " copper: "
                                        + a.id
                                        + " / "
                                        + b.id,
                                holeA ? a.objectId : holeB ? b.objectId : a.objectId,
                                (a.a.x + b.a.x) / 2,
                                (a.a.y + b.a.y) / 2);
                }
            }
        }
    }

    private static void checkSilkscreen(
            Project p,
            List<CopperGeometry.Shape> silk,
            List<CopperGeometry.Shape> masks,
            List<Issue> issues,
            BoardGeometry.Analysis board) {
        Set<String> offboard = new HashSet<>(), overlap = new HashSet<>();
        int comparisons = 0;
        masks.sort(Comparator.comparingDouble(s -> s.minX));
        for (CopperGeometry.Shape letter : silk) {
            if (board.clearance(letter) < -1e-8)
                if (offboard.add(letter.id))
                    add(
                            issues,
                            "ERROR",
                            "SILK_OFF_BOARD",
                            "Silkscreen extends beyond the finished board outline.",
                            letter.id,
                            letter.a.x,
                            letter.a.y);
            if (overlap.contains(letter.id)) continue;
            for (CopperGeometry.Shape mask : masks) {
                if (mask.minX > letter.maxX + .05) break;
                if (++comparisons > MAX_COMPARISONS) {
                    add(
                            issues,
                            "ERROR",
                            "DRC_LIMIT",
                            "Silkscreen density exceeds the bounded DRC comparison budget.",
                            "",
                            0,
                            0);
                    return;
                }
                if ((comparisons & 1023) == 0 && Thread.currentThread().isInterrupted()) {
                    add(
                            issues,
                            "ERROR",
                            "DRC_CANCELLED",
                            "Rule checking was cancelled before completion.",
                            "",
                            0,
                            0);
                    return;
                }
                if (mask.maxX < letter.minX - .05
                        || mask.layer != letter.layer
                        || mask.minY > letter.maxY + .05
                        || mask.maxY < letter.minY - .05) continue;
                if (CopperGeometry.distance(letter, mask) < .05) {
                    overlap.add(letter.id);
                    add(
                            issues,
                            "WARNING",
                            "SILK_MASK_CLEARANCE",
                            "Silkscreen is within 0.05 mm of a solder-mask opening and may be"
                                    + " removed by the fabricator.",
                            letter.id,
                            letter.a.x,
                            letter.a.y);
                    break;
                }
            }
        }
    }

    private static void checkHoles(
            List<HoleRef> holes, NetRules.Snapshot rules, List<Issue> issues) {
        int comparisons = 0;
        holes.sort(Comparator.comparingDouble(h -> h.at.x - h.diameter / 2));
        for (int i = 0; i < holes.size(); i++)
            for (int j = i + 1; j < holes.size(); j++) {
                HoleRef a = holes.get(i), b = holes.get(j);
                double required = rules.clearance(a.net, b.net);
                if (b.at.x - b.diameter / 2 > a.at.x + a.diameter / 2 + rules.maximumClearance())
                    break;
                if (++comparisons > MAX_COMPARISONS) {
                    add(
                            issues,
                            "ERROR",
                            "DRC_LIMIT",
                            "Drill density exceeds the bounded DRC comparison budget.",
                            "",
                            0,
                            0);
                    return;
                }
                if ((comparisons & 1023) == 0 && Thread.currentThread().isInterrupted()) {
                    add(
                            issues,
                            "ERROR",
                            "DRC_CANCELLED",
                            "Rule checking was cancelled before completion.",
                            "",
                            0,
                            0);
                    return;
                }
                double web = a.at.distance(b.at) - (a.diameter + b.diameter) / 2;
                if (web + 1e-8 < required)
                    add(
                            issues,
                            "ERROR",
                            "DRILL_CLEARANCE",
                            "Drill wall spacing "
                                    + mm(web)
                                    + " mm is below "
                                    + mm(required)
                                    + " mm: "
                                    + a.id
                                    + " / "
                                    + b.id,
                            a.objectId,
                            a.at.x,
                            a.at.y);
            }
    }

    private static void add(
            List<Issue> issues,
            String severity,
            String code,
            String message,
            String id,
            double x,
            double y) {
        if (issues.size() == MAX_ISSUES) {
            issues.add(
                    new Issue(
                            "ERROR",
                            "ISSUE_LIMIT",
                            "Rule report exceeds 10000 diagnostics. Fix the reported issues and"
                                    + " check again.",
                            "",
                            0,
                            0));
            return;
        }
        if (issues.size() > MAX_ISSUES) return;
        issues.add(new Issue(severity, code, message, id, x, y));
    }
}
