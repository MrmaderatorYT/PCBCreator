package com.ccs.pcbcreator.core;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Complete DRC-gated fabrication workloads; independent tooling re-measures their CAM strokes. */
public final class DifferentialRoutingFixtures {
    static Project board() {
        Project p = Project.blank("Differential native proof");
        p.id = "fixture-board";
        p.boardWidth = 40;
        p.boardHeight = 35;
        p.modified = 0;
        p.customParts.add(
                new Part(
                        "custom_dp_fixture",
                        "Terminal",
                        "Connector",
                        "J",
                        "",
                        .5,
                        .5,
                        Arrays.asList(new Pin("1", "", "passive", 0, 0)),
                        Arrays.asList(new Pad("1", 0, 0, .3, .3, 0, true))));
        pin(p, "USB_P", 5, 15.3);
        pin(p, "USB_P", 30, 15.3);
        pin(p, "USB_N", 5, 14.7);
        pin(p, "USB_N", 30, 14.7);
        Connectivity.rebuild(p);
        DifferentialPair d = new DifferentialPair();
        d.id = "pair-usb";
        d.name = "USB";
        d.positiveNet = "USB_P";
        d.negativeNet = "USB_N";
        d.skewTolerance = 2;
        p.differentialPairs.add(d);
        return p;
    }

    static void pin(Project p, String net, double x, double y) {
        int i = p.components.size();
        Component c = new Component();
        c.id = "component-" + i;
        c.libraryId = "custom_dp_fixture";
        c.reference = "J" + (i + 1);
        c.x = c.sx = x;
        c.y = c.sy = y;
        p.components.add(c);
        NetPort port = new NetPort();
        port.id = "port-" + i;
        port.componentId = c.id;
        port.pin = "1";
        port.name = net;
        p.ports.add(port);
    }

    static String terminal(Project p, int i) {
        return Connectivity.padTerminal(p.components.get(i).id, 0);
    }

    static Project apply(Project p, CopperEditResult r) {
        if (!r.ready()) throw new IllegalArgumentException(r.issues.toString());
        Project q = p.copy();
        r.applyTo(q);
        return q;
    }

    static PairRoutingRequest request(
            Project p, RoutingRequest.Posture posture, List<Point> spine) {
        return new PairRoutingRequest(
                "pair-usb",
                0,
                spine,
                terminal(p, 0),
                terminal(p, 1),
                terminal(p, 2),
                terminal(p, 3),
                posture,
                RoutingRequest.Elbow.FIRST,
                true,
                "track-positive",
                "track-negative",
                "route-usb");
    }

    static void move(Component c, Point p) {
        c.x = p.x;
        c.y = p.y;
    }

    static Project route(Project p, RoutingRequest.Posture posture, List<Point> spine) {
        return apply(p, CoupledRouter.route(p, request(p, posture, spine)));
    }

    static void write(
            Path root,
            String name,
            Project before,
            Project source,
            RoutingRequest.Posture posture,
            double target)
            throws Exception {
        Path out = root.resolve(name);
        Files.createDirectories(out);
        List<Issue> drc = RulesChecker.check(source);
        if (drc.stream().anyMatch(Issue::isError))
            throw new IllegalArgumentException(name + ": " + drc);
        Map<String, String> all = new LinkedHashMap<>(ManufacturingExporter.export(source));
        all.putAll(KiCadExporter.pcbDocuments(source));
        all.put("source.pcbcreator", ProjectCodec.encode(source));
        all.put("before.pcbcreator", ProjectCodec.encode(before));
        List<Object> lengths = new ArrayList<>();
        for (String net : Arrays.asList("USB_P", "USB_N")) {
            List<String> pads = PairAnalysis.pads(source, net);
            if (pads.size() == 2) {
                TrackLengths.Measurement m =
                        TrackLengths.measure(
                                source, pads.get(0), pads.get(1), ZoneFiller.fill(source));
                lengths.add(
                        ProjectCodec.map(
                                "net",
                                net,
                                "length",
                                m.length,
                                "planar",
                                m.planarLength,
                                "via",
                                m.viaLength));
            }
        }
        all.put(
                "length-proof.json",
                Json.write(
                        ProjectCodec.map(
                                "posture", posture.name(), "target", target, "lengths", lengths)));
        for (Map.Entry<String, String> e : all.entrySet())
            Files.writeString(out.resolve(e.getKey()), e.getValue(), StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        for (RoutingRequest.Posture posture : RoutingRequest.Posture.values()) {
            Project p = board();
            List<Point> straight = Arrays.asList(new Point(5, 15), new Point(30, 15));
            Project q = route(p, posture, straight);
            write(
                    root,
                    "pair-straight-" + posture.name().toLowerCase(Locale.ROOT),
                    p,
                    q,
                    posture,
                    25);
            double target = posture == RoutingRequest.Posture.NINETY ? 29 : 27;
            q.differentialPairs.get(0).targetLength = target;
            q.differentialPairs.get(0).lengthTolerance = .01;
            Project before = q.copy();
            q =
                    apply(
                            q,
                            LengthTuner.tunePair(
                                    q,
                                    "route-usb",
                                    terminal(q, 0),
                                    terminal(q, 1),
                                    terminal(q, 2),
                                    terminal(q, 3),
                                    target,
                                    .000001,
                                    10,
                                    posture,
                                    true));
            write(
                    root,
                    "pair-tuned-" + posture.name().toLowerCase(Locale.ROOT),
                    before,
                    q,
                    posture,
                    target);
            p = board();
            List<Point> corner =
                    posture == RoutingRequest.Posture.NINETY
                            ? Arrays.asList(new Point(5, 10), new Point(25, 10), new Point(25, 25))
                            : Arrays.asList(new Point(5, 10), new Point(15, 20), new Point(30, 20));
            List<Point> pos = CoupledRouter.offset(corner, .3),
                    neg = CoupledRouter.offset(corner, -.3);
            move(p.components.get(0), pos.get(0));
            move(p.components.get(1), pos.get(pos.size() - 1));
            move(p.components.get(2), neg.get(0));
            move(p.components.get(3), neg.get(neg.size() - 1));
            p.differentialPairs.get(0).maxFanoutLength = 0;
            q = route(p, posture, corner);
            write(root, "pair-corner-" + posture.name().toLowerCase(Locale.ROOT), p, q, posture, 0);
            p = board();
            p.differentialPairs.clear();
            p.components.subList(2, 4).clear();
            p.ports.subList(2, 4).clear();
            Connectivity.rebuild(p);
            Track t = new Track();
            t.id = "track-single";
            t.net = "USB_P";
            t.width = .3;
            t.points.addAll(Arrays.asList(new Point(5, 15.3), new Point(30, 15.3)));
            p.tracks.add(t);
            before = p.copy();
            q =
                    apply(
                            p,
                            LengthTuner.tune(
                                    p,
                                    new LengthTuningRequest(
                                            t.id,
                                            0,
                                            terminal(p, 0),
                                            terminal(p, 1),
                                            target,
                                            .000001,
                                            10,
                                            posture,
                                            true)));
            write(
                    root,
                    "single-tuned-" + posture.name().toLowerCase(Locale.ROOT),
                    before,
                    q,
                    posture,
                    target);
        }
        Project fine = board();
        fine.rules.minTrack = .8;
        fine.rules.clearance = .8;
        NetClass cls = new NetClass();
        cls.id = "class-fine";
        cls.name = "Fine";
        cls.rules.minTrack = .2;
        cls.rules.clearance = .2;
        fine.netClasses.add(cls);
        fine.netClassAssignments.put("USB_P", cls.id);
        fine.netClassAssignments.put("USB_N", cls.id);
        Project fq =
                route(
                        fine,
                        RoutingRequest.Posture.NINETY,
                        Arrays.asList(new Point(5, 15), new Point(30, 15)));
        write(root, "pair-class-below-default", fine, fq, RoutingRequest.Posture.NINETY, 25);
        Project inner = board();
        Part definition = inner.customParts.get(0);
        inner.customParts.set(
                0,
                new Part(
                        definition.id,
                        definition.name,
                        definition.category,
                        definition.prefix,
                        definition.defaultValue,
                        definition.width,
                        definition.height,
                        definition.pins,
                        Arrays.asList(new Pad("1", 0, 0, .3, .3, .1, true))));
        inner.rules.minDrill = .1;
        inner.stackup = LayerStack.nominal(4, 1.6);
        inner.copperLayers = 4;
        PairRoutingRequest ir =
                new PairRoutingRequest(
                        "pair-usb",
                        2,
                        Arrays.asList(new Point(5, 15), new Point(30, 15)),
                        terminal(inner, 0),
                        terminal(inner, 1),
                        terminal(inner, 2),
                        terminal(inner, 3),
                        RoutingRequest.Posture.NINETY,
                        RoutingRequest.Elbow.FIRST,
                        true,
                        "track-positive",
                        "track-negative",
                        "route-usb");
        Project iq = apply(inner, CoupledRouter.route(inner, ir));
        write(root, "pair-inner-through", inner, iq, RoutingRequest.Posture.NINETY, 25);
        Project p = board();
        for (Component c : p.components) c.y = c.pinNets.get("1").equals("USB_P") ? 16 : 14;
        Project q =
                route(
                        p,
                        RoutingRequest.Posture.FORTY_FIVE,
                        Arrays.asList(new Point(7, 15), new Point(28, 15)));
        write(root, "pair-fanout", p, q, RoutingRequest.Posture.FORTY_FIVE, 0);
        p = board();
        p.differentialPairs.clear();
        p.components.subList(2, 4).clear();
        p.ports.subList(2, 4).clear();
        p.stackup = LayerStack.nominal(4, 1.6);
        p.copperLayers = 4;
        p.components.get(1).bottom = true;
        Connectivity.rebuild(p);
        Via v = new Via();
        v.id = "through-via";
        v.net = "USB_P";
        v.x = 15;
        v.y = 15.3;
        v.diameter = .7;
        v.drill = .3;
        p.vias.add(v);
        Track top = new Track();
        top.id = "track-top";
        top.net = "USB_P";
        top.width = .3;
        top.points.addAll(Arrays.asList(new Point(5, 15.3), new Point(15, 15.3)));
        p.tracks.add(top);
        Track bottom = new Track();
        bottom.id = "track-bottom";
        bottom.net = "USB_P";
        bottom.width = .3;
        bottom.layer = 1;
        bottom.points.addAll(Arrays.asList(new Point(15, 15.3), new Point(30, 15.3)));
        p.tracks.add(bottom);
        write(root, "through-via-height", p, p, RoutingRequest.Posture.NINETY, 0);
        Project partial = p.copy();
        Part pd = partial.customParts.get(0);
        partial.customParts.set(
                0,
                new Part(
                        pd.id,
                        pd.name,
                        pd.category,
                        pd.prefix,
                        pd.defaultValue,
                        pd.width,
                        pd.height,
                        pd.pins,
                        Arrays.asList(new Pad("1", 0, 0, .3, .3, .1, true))));
        partial.rules.minDrill = .1;
        partial.tracks.get(1).layer = 2;
        write(
                root,
                "through-via-partial-height",
                partial,
                partial,
                RoutingRequest.Posture.NINETY,
                0);
    }
}
