import com.ccs.pcbcreator.core.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Standalone fixture generator for independent Gerber/Excellon parser validation. */
public final class ManufacturingFixtures {
    public static void main(String[] args) throws Exception {
        Path destination =
                Paths.get(
                        args.length == 0
                                ? "/private/tmp/pcbcreator-fabrication-fixtures"
                                : args[0]);
        write(destination.resolve("demo"), Project.demo());
        Project smd = Project.blank("Rotated bottom SMD");
        Component c = new Component();
        c.libraryId = "resistor_0805";
        c.reference = "R1";
        c.x = 20;
        c.y = 20;
        c.rotation = 37;
        c.bottom = true;
        smd.components.add(c);
        Label label = new Label();
        label.text = "ПЛАТА Ω µ";
        label.layer = 3;
        label.x = 35;
        label.y = 10;
        smd.labels.add(label);
        write(destination.resolve("rotated"), smd);
        Project vias = Project.demo();
        Via via = new Via();
        via.net = "GND";
        via.x = 20;
        via.y = 30;
        vias.vias.add(via);
        write(destination.resolve("via"), vias);
        Project mechanical = Project.demo();
        Hole mounting = new Hole();
        mounting.id = "mounting-hole";
        mounting.x = 6;
        mounting.y = 6;
        mounting.diameter = 3.2;
        mechanical.holes.add(mounting);
        Hole locating = new Hole();
        locating.id = "locating-hole";
        locating.x = 54;
        locating.y = 34;
        locating.diameter = 2;
        mechanical.holes.add(locating);
        write(destination.resolve("npth"), mechanical);
        Project poured = Project.demo();
        poured.tracks.removeIf(t -> t.net.equals("GND"));
        Zone ground = new Zone();
        ground.id = "ground-pour";
        ground.net = "GND";
        ground.layer = 1;
        ground.points.addAll(
                Arrays.asList(
                        new Point(0, 0), new Point(60, 0), new Point(60, 40), new Point(0, 40)));
        poured.zones.add(ground);
        poured.holes.add(mounting.copy());
        write(destination.resolve("zone"), poured);
        // Limit each coupon to 24 parts so full-library validation stays within the
        // silkscreen DRC comparison budget, even for the long dual-row headers.
        List<Part> stock = Library.all();
        for (int start = 0; start < stock.size(); start += 24) {
            Project library = Project.blank("Nominal library footprints " + start);
            library.boardWidth = 6 * 120;
            library.boardHeight = 4 * 120;
            int i = 0;
            for (Part part : stock.subList(start, Math.min(start + 24, stock.size()))) {
                Component item = new Component();
                item.libraryId = part.id;
                item.reference = library.nextReference(part.prefix);
                item.value = part.defaultValue;
                item.x = 60 + (i % 6) * 120;
                item.y = 60 + (i / 6) * 120;
                item.rotation = 37;
                item.bottom = i % 2 == 1;
                library.components.add(item);
                i++;
            }
            write(destination.resolve(start == 0 ? "library" : "library-" + start), library);
        }
        write(destination.resolve("zone-islands"), splitPour());
        Project outline = outlineBoard();
        write(destination.resolve("outline"), outline);
        Files.writeString(
                destination.resolve("outline/design.kicad_pcb"), KiCadExporter.pcb(outline));
        Project thermal = thermalBoard();
        write(destination.resolve("thermal"), thermal);
        Files.writeString(
                destination.resolve("thermal/design.kicad_pcb"), KiCadExporter.pcb(thermal));
    }

    private static Project outlineBoard() {
        Project p = Project.blank("Concave board with polygonal milling contours");
        p.boardWidth = 60;
        p.boardHeight = 60;
        p.outline.addAll(
                Arrays.asList(
                        new Point(0, 0),
                        new Point(60, 0),
                        new Point(60, 20),
                        new Point(20, 20),
                        new Point(20, 60),
                        new Point(0, 60)));
        BoardCutout rectangular = new BoardCutout();
        rectangular.id = "milled-rectangle";
        rectangular.points.addAll(
                Arrays.asList(
                        new Point(5, 30), new Point(15, 30), new Point(15, 40), new Point(5, 40)));
        p.cutouts.add(rectangular);
        BoardCutout triangular = new BoardCutout();
        triangular.id = "milled-triangle";
        triangular.points.addAll(
                Arrays.asList(new Point(5, 45), new Point(15, 45), new Point(10, 50)));
        p.cutouts.add(triangular);
        Part part =
                new Part(
                        "custom_outline_terminal",
                        "Outline terminal",
                        "Proof",
                        "J",
                        "GND",
                        2,
                        2,
                        Collections.singletonList(new Pin("1", "GND", "passive", -4, 0)),
                        Collections.singletonList(new Pad("1", 0, 0, 1, 1, 0, true)));
        p.customParts.add(part);
        Component c = new Component();
        c.libraryId = part.id;
        c.reference = "J1";
        c.x = 10;
        c.y = 15;
        c.sx = 10;
        c.sy = 15;
        p.components.add(c);
        NetPort port = new NetPort();
        port.componentId = c.id;
        port.pin = "1";
        port.name = "GND";
        p.ports.add(port);
        Via via = new Via();
        via.x = 40;
        via.y = 10;
        via.net = "GND";
        p.vias.add(via);
        Hole hole = new Hole();
        hole.x = 10;
        hole.y = 55;
        hole.diameter = 2;
        p.holes.add(hole);
        Zone zone = new Zone();
        zone.id = "concave-material-pour";
        zone.net = "GND";
        zone.points.addAll(
                Arrays.asList(
                        new Point(0, 0), new Point(60, 0), new Point(60, 60), new Point(0, 60)));
        p.zones.add(zone);
        Connectivity.rebuild(p);
        return p;
    }

    private static Project splitPour() {
        Project project = Project.blank("Split ground pour with a bottom bridge");
        project.boardWidth = 60;
        project.boardHeight = 40;
        Component left = header(project, "J1", 15, 20);
        Component right = header(project, "J2", 45, 20);
        Component barrier = header(project, "J3", 30, 8);
        port(project, left, "1", "GND");
        port(project, right, "1", "GND");
        port(project, barrier, "1", "BARRIER");
        port(project, barrier, "2", "BARRIER");
        Connectivity.rebuild(project);
        Track bridge = new Track();
        bridge.id = "bottom-ground-bridge";
        bridge.net = "GND";
        bridge.layer = 1;
        bridge.width = .3;
        bridge.points.add(Geometry.padPosition(left, project.part(left.libraryId).pad("1")));
        bridge.points.add(Geometry.padPosition(right, project.part(right.libraryId).pad("1")));
        project.tracks.add(bridge);
        Track separator = new Track();
        separator.id = "foreign-top-separator";
        separator.net = "BARRIER";
        separator.layer = 0;
        separator.width = 1;
        separator.points.add(new Point(30, .8));
        separator.points.add(new Point(30, 39.2));
        project.tracks.add(separator);
        Zone ground = new Zone();
        ground.id = "split-ground-pour";
        ground.net = "GND";
        ground.layer = 0;
        ground.points.addAll(
                Arrays.asList(
                        new Point(0, 0), new Point(60, 0), new Point(60, 40), new Point(0, 40)));
        project.zones.add(ground);
        Hole mounting = new Hole();
        mounting.id = "left-island-mounting-hole";
        mounting.x = 15;
        mounting.y = 30;
        mounting.diameter = 4;
        project.holes.add(mounting);
        ZoneFiller.FillResult fill = ZoneFiller.fill(project);
        if (!fill.valid() || fill.zones.size() != 1 || fill.zones.get(0).polygons.size() != 2)
            throw new AssertionError("Expected two complete islands: " + fill.issues);
        return project;
    }

    private static Component header(Project p, String reference, double x, double y) {
        Component c = new Component();
        c.libraryId = "header_1x02";
        c.reference = reference;
        c.x = x;
        c.y = y;
        p.components.add(c);
        return c;
    }

    private static void port(Project p, Component c, String pin, String name) {
        NetPort port = new NetPort();
        port.componentId = c.id;
        port.pin = pin;
        port.name = name;
        p.ports.add(port);
    }

    private static Project thermalBoard() {
        Project p = Project.blank("Thermal manufacture proof");
        p.boardWidth = 80;
        p.boardHeight = 60;
        Part mixed =
                new Part(
                        "custom_thermal_mixed",
                        "Mixed thermal terminal",
                        "Connector",
                        "J",
                        "Terminals",
                        30,
                        8,
                        Arrays.asList(
                                new Pin("1", "A", "passive", -6, -5),
                                new Pin("2", "B", "passive", -6, 0),
                                new Pin("3", "C", "passive", -6, 5)),
                        Arrays.asList(
                                new Pad("1", -10, 0, 2, 1.2, 0, false),
                                new Pad("2", 0, 0, 1.8, 1.8, 1, true),
                                new Pad("3", 10, 0, 2.6, 1.2, 0, true)));
        Part terminal =
                new Part(
                        "custom_thermal_terminal",
                        "Foreign terminal",
                        "Connector",
                        "J",
                        "VCC",
                        4,
                        4,
                        Arrays.asList(new Pin("1", "VCC", "passive", -6, 0)),
                        Arrays.asList(new Pad("1", 0, 0, 1.8, 1.8, 1, true)));
        p.customParts.add(mixed);
        p.customParts.add(terminal);
        Component c = new Component();
        c.libraryId = mixed.id;
        c.reference = "J1";
        c.x = 40;
        c.y = 30;
        c.rotation = 37;
        p.components.add(c);
        for (Pin pin : mixed.pins) port(p, c, pin.number, "GND");
        Component foreign = new Component();
        foreign.libraryId = terminal.id;
        foreign.reference = "J2";
        foreign.x = 40;
        foreign.y = 48;
        p.components.add(foreign);
        port(p, foreign, "1", "VCC");
        Via via = new Via();
        via.net = "GND";
        via.x = 60;
        via.y = 30;
        p.vias.add(via);
        Hole hole = new Hole();
        hole.x = 60;
        hole.y = 40;
        p.holes.add(hole);
        Zone z = new Zone();
        z.id = "thermal-ground-pour";
        z.net = "GND";
        z.connectionMode = Zone.ConnectionMode.THERMAL;
        z.thermalAngle = 0;
        z.thermalMinSpokes = 4;
        z.points.addAll(
                Arrays.asList(
                        new Point(1, 1), new Point(79, 1), new Point(79, 59), new Point(1, 59)));
        p.zones.add(z);
        Connectivity.rebuild(p);
        return p;
    }

    private static void write(Path destination, Project project) throws Exception {
        Files.createDirectories(destination);
        for (Map.Entry<String, String> entry : ManufacturingExporter.export(project).entrySet())
            Files.write(
                    destination.resolve(entry.getKey()),
                    entry.getValue().getBytes(StandardCharsets.UTF_8));
        Files.write(
                destination.resolve("source.pcbcreator"),
                ProjectCodec.encode(project).getBytes(StandardCharsets.UTF_8));
        System.out.println("Exported " + destination);
    }
}
