import com.ccs.pcbcreator.core.*;

import java.nio.file.*;
import java.util.*;

/** Native/CAM fixtures share the same explicit typed source as the application. */
public final class LayerStackFixtures {
    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]);
        for (int count : new int[] {4, 6, 8, 32}) {
            Project p = Project.demo();
            Layers.setStack(p, LayerStack.nominal(count, 1.6));
            p.stackup.dielectric.get(0).material = "Proof FR408";
            p.stackup.dielectric.get(0).epsilonR = 3.7;
            p.stackup.dielectric.get(0).thickness += .005;
            p.stackup.dielectric.get(count - 2).thickness -= .005;
            for (Track t : p.tracks) t.layer = count - 1;
            Via via = new Via();
            via.net = "GND";
            via.x = 20;
            via.y = 30;
            p.vias.add(via);
            Hole h = new Hole();
            h.x = 5;
            h.y = 5;
            h.diameter = 2;
            p.holes.add(h);
            Component smd = new Component();
            smd.libraryId = "resistor_0805";
            smd.reference = "R4";
            smd.x = 50;
            smd.y = 5;
            p.components.add(smd);
            Zone zone = new Zone();
            zone.net = "GND";
            zone.layer = 2;
            zone.points.addAll(
                    Arrays.asList(
                            new Point(0, 0),
                            new Point(30, 0),
                            new Point(30, 40),
                            new Point(0, 40)));
            p.zones.add(zone);
            write(root.resolve("layers-" + count), p, true);
        }
        Project low = base();
        low.rules.minTrack = .8;
        NetClass c = assign(low, "Fine", "A", .3, .15, .2, .1);
        write(root.resolve("low-class-pass"), low, false);
        Project width = low.copy();
        width.tracks.get(0).width = .29;
        write(root.resolve("class-width-fail"), width, false);
        Project drill = low.copy();
        Via v = new Via();
        v.net = "A";
        v.x = 20;
        v.y = 20;
        v.drill = .19;
        v.diameter = .6;
        drill.vias.add(v);
        write(root.resolve("class-drill-fail"), drill, false);
        Project edge = low.copy();
        Track t = new Track();
        t.net = "A";
        t.width = .3;
        t.points.add(new Point(.2, 5));
        t.points.add(new Point(.2, 10));
        edge.tracks.add(t);
        write(root.resolve("class-edge-fail"), edge, false);
        Project pair = base();
        pair.tracks.get(0).points.clear();
        pair.tracks.get(0).points.add(new Point(15, 20));
        pair.tracks.get(0).points.add(new Point(35, 20));
        Track other = pair.tracks.get(0).copy();
        other.id = UUID.randomUUID().toString();
        other.net = "B";
        other.points.clear();
        other.points.add(new Point(15, 20.6));
        other.points.add(new Point(35, 20.6));
        pair.tracks.add(other);
        assign(pair, "Fine", "A", .3, .1, .2, .1);
        assign(pair, "Power", "B", .3, .5, .3, .2);
        write(root.resolve("pair-clearance-fail"), pair, false);
        Project goodPair = pair.copy();
        goodPair.tracks.get(1).points.clear();
        goodPair.tracks.get(1).points.add(new Point(15, 20.81));
        goodPair.tracks.get(1).points.add(new Point(35, 20.81));
        write(root.resolve("pair-clearance-pass"), goodPair, false);
    }

    static Project base() {
        Project p = Project.blank("Class proof");
        p.boardWidth = 60;
        p.boardHeight = 40;
        Layers.setStack(p, LayerStack.nominal(4, 1.6));
        Part part =
                new Part(
                        "custom_proof",
                        "Proof terminal",
                        "Validation",
                        "J",
                        "",
                        2,
                        2,
                        Collections.singletonList(new Pin("1", "IO", "passive", -4, 0)),
                        Collections.singletonList(new Pad("1", 0, 0, 1, 1, .4, true)));
        p.customParts.add(part);
        for (int i = 0; i < 3; i++) {
            Component a = new Component();
            a.libraryId = part.id;
            a.reference = "J" + (i + 1);
            a.x = i == 0 ? 10 : i == 1 ? 40 : 50;
            a.y = i == 2 ? 30 : 20;
            a.sx = a.x;
            a.sy = a.y;
            p.components.add(a);
            NetPort port = new NetPort();
            port.componentId = a.id;
            port.pin = "1";
            port.name = i == 2 ? "B" : "A";
            p.ports.add(port);
        }
        Connectivity.rebuild(p);
        Track t = new Track();
        t.net = "A";
        t.layer = 2;
        t.width = .3;
        t.points.add(new Point(10, 20));
        t.points.add(new Point(40, 20));
        p.tracks.add(t);
        return p;
    }

    static NetClass assign(
            Project p,
            String name,
            String net,
            double width,
            double clearance,
            double drill,
            double edge) {
        NetClass c = new NetClass();
        c.name = name;
        c.rules.minTrack = width;
        c.rules.clearance = clearance;
        c.rules.minDrill = drill;
        c.rules.edgeClearance = edge;
        p.netClasses.add(c);
        p.netClassAssignments.put(net, c.id);
        return c;
    }

    static void write(Path destination, Project p, boolean fabrication) throws Exception {
        Files.createDirectories(destination);
        Files.writeString(destination.resolve("source.pcbcreator"), ProjectCodec.encode(p));
        for (Map.Entry<String, String> e : KiCadExporter.pcbDocuments(p).entrySet())
            Files.writeString(destination.resolve(e.getKey()), e.getValue());
        if (fabrication)
            for (Map.Entry<String, String> e : ManufacturingExporter.export(p).entrySet())
                Files.writeString(destination.resolve(e.getKey()), e.getValue());
        List<Issue> issues = RulesChecker.check(p);
        StringBuilder out = new StringBuilder();
        for (Issue i : issues) out.append(i.code).append(": ").append(i.message).append('\n');
        Files.writeString(destination.resolve("core-drc.txt"), out);
    }
}
