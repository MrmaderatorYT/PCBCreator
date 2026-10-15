import com.ccs.pcbcreator.core.*;

import java.nio.file.*;
import java.util.*;

/** Committed routing/shove geometry is exported unchanged to both native KiCad and core CAM. */
public final class InteractiveRoutingFixtures {
    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]);
        for (String name :
                Arrays.asList(
                        "route-45",
                        "route-90",
                        "walk-around",
                        "shove-45",
                        "shove-90",
                        "inner-through",
                        "material-detour")) {
            Project p = board(name);
            int layer = 0;
            RoutingRequest.Posture posture =
                    name.endsWith("90")
                            ? RoutingRequest.Posture.NINETY
                            : RoutingRequest.Posture.FORTY_FIVE;
            RoutingRequest.Mode mode =
                    name.startsWith("shove")
                            ? RoutingRequest.Mode.SHOVE
                            : RoutingRequest.Mode.WALK_AROUND;
            if (name.contains("shove") || name.equals("walk-around")) {
                Track b = new Track();
                b.id = "old-B";
                b.net = "B";
                b.width = .3;
                b.points.addAll(Arrays.asList(new Point(15, 5), new Point(15, 25)));
                p.tracks.add(b);
            }
            if (name.startsWith("route")) {
                p.components.get(0).x = 5.173;
                p.components.get(0).y = 15.231;
                p.components.get(1).x = 25.413;
                p.components.get(1).y = 22.727;
            }
            if (name.equals("inner-through")) {
                Layers.setStack(p, LayerStack.nominal(4, 1.6));
                layer = 2;
                Via v = new Via();
                v.id = "fixed-via";
                v.net = "B";
                v.x = 15;
                v.y = 15;
                p.vias.add(v);
            }
            if (name.equals("material-detour")) {
                Hole h = new Hole();
                h.id = "fixed-npth";
                h.x = 12;
                h.y = 15;
                h.diameter = 2;
                p.holes.add(h);
                BoardCutout c = new BoardCutout();
                c.id = "milled-cutout";
                c.points.addAll(
                        Arrays.asList(
                                new Point(16, 12),
                                new Point(19, 12),
                                new Point(19, 18),
                                new Point(16, 18)));
                p.cutouts.add(c);
            }
            if (!name.startsWith("shove") && !name.equals("walk-around")) {
                Track fixed = new Track();
                fixed.id = "fixed-bottom-B";
                fixed.net = "B";
                fixed.layer = 1;
                fixed.width = .3;
                fixed.points.addAll(Arrays.asList(new Point(15, 5), new Point(15, 25)));
                p.tracks.add(fixed);
            }
            Connectivity.rebuild(p);
            Project before = p.copy();
            Point from = new Point(p.components.get(0).x, p.components.get(0).y),
                    to = new Point(p.components.get(1).x, p.components.get(1).y);
            RoutingRequest r =
                    new RoutingRequest(
                            "added-A",
                            "A",
                            layer,
                            .3,
                            .5,
                            from,
                            to,
                            posture,
                            RoutingRequest.Elbow.FIRST,
                            mode,
                            Connectivity.terminalKeyForPad(
                                    p, p.components.get(0).id, "1", from, layer),
                            2000000,
                            200000,
                            32);
            RoutingResult result = InteractiveRouter.route(p, r);
            if (!result.ready()) throw new IllegalStateException(name + ": " + result.issues);
            result.applyTo(p);
            Path out = root.resolve(name);
            Files.createDirectories(out);
            Files.writeString(out.resolve("before.pcbcreator"), ProjectCodec.encode(before));
            Files.writeString(out.resolve("source.pcbcreator"), ProjectCodec.encode(p));
            for (Map.Entry<String, String> e : ManufacturingExporter.export(p).entrySet())
                Files.writeString(out.resolve(e.getKey()), e.getValue());
            for (Map.Entry<String, String> e : KiCadExporter.pcbDocuments(p).entrySet())
                Files.writeString(out.resolve(e.getKey()), e.getValue());
            List<Issue> issues = RulesChecker.check(p);
            StringBuilder text = new StringBuilder();
            for (Issue issue : issues) text.append(issue).append('\n');
            Files.writeString(out.resolve("core-drc.txt"), text);
            Files.writeString(
                    out.resolve("route-proof.txt"),
                    "posture="
                            + posture
                            + "\nstatus="
                            + result.status
                            + "\nshoved="
                            + result.replacementTracks().size()
                            + "\nstates="
                            + result.exploredStates
                            + "\nwork="
                            + result.geometryWork
                            + "\n");
            System.out.println(
                    name
                            + ": "
                            + result.status
                            + ", shove="
                            + result.replacementTracks().size()
                            + ", states="
                            + result.exploredStates
                            + ", work="
                            + result.geometryWork);
        }
    }

    static Project board(String name) {
        Project p = Project.blank(name);
        p.id = "routing-proof";
        p.boardWidth = p.boardHeight = 30;
        p.customParts.add(
                new Part(
                        "custom_route_terminal",
                        "Terminal",
                        "Connector",
                        "J",
                        "",
                        2,
                        2,
                        Arrays.asList(new Pin("1", "Terminal", "passive", 0, 0)),
                        Arrays.asList(new Pad("1", 0, 0, 1, 1, .4, true))));
        pin(p, "A", 5, 15);
        pin(p, "A", 25, 15);
        pin(p, "B", 15, 5);
        pin(p, "B", 15, 25);
        p.rules.minTrack = .8;
        policy(p, "Fine", "A", .15);
        policy(p, "Power", "B", .45);
        return p;
    }

    static void pin(Project p, String net, double x, double y) {
        Component c = new Component();
        c.reference = c.id = "J" + (p.components.size() + 1);
        c.libraryId = "custom_route_terminal";
        c.x = c.sx = x;
        c.y = c.sy = y;
        p.components.add(c);
        NetPort n = new NetPort();
        n.id = "port-" + c.id;
        n.componentId = c.id;
        n.pin = "1";
        n.name = net;
        p.ports.add(n);
    }

    static void policy(Project p, String name, String net, double gap) {
        NetClass n = new NetClass();
        n.id = "class-" + name;
        n.name = name;
        n.rules.minTrack = .3;
        n.rules.clearance = gap;
        n.rules.minDrill = .3;
        n.rules.edgeClearance = .25;
        p.netClasses.add(n);
        p.netClassAssignments.put(net, n.id);
    }
}
