import com.ccs.pcbcreator.core.*;
import java.nio.file.*;
import java.util.*;

/** Standalone fixtures for independent KiCad parsing; requires only the compiled Java core. */
public final class KiCadFixtures {
    public static void main(String[] args) throws Exception {
        Path directory = Paths.get(args.length == 0 ? "/private/tmp/pcbcreator-kicad-fixtures" : args[0]);
        write(directory.resolve("demo"), Project.demo());
        Project library = Project.blank("All built-in footprints");
        library.boardWidth = 12 * 120;
        library.boardHeight = (Library.all().size() + 11) / 12 * 120;
        int i = 0;
        for (Part part : Library.all()) {
            Component c = new Component(); c.libraryId = part.id; c.reference = "P" + (++i); c.value = part.defaultValue;
            c.x = c.sx = 60 + (i - 1) % 12 * 120; c.y = c.sy = 60 + (i - 1) / 12 * 120;
            c.rotation = 37.5; c.bottom = i % 2 == 1; c.schematicRotation = i % 4 * 90;
            library.components.add(c);
        }
        write(directory.resolve("library"), library);
        Project custom = Project.blank("Authored mixed-pad connector");
        Part part = new Part("custom_gpio", "GPIO prototype", "Connector", "J", "Prototype", 6, 8,
                Arrays.asList(new Pin("A1", "PWR", "passive", -6, 0), new Pin("A2", "RETURN", "passive", 6, 0), new Pin("G", "RESERVED", "no_connect", -6, 2.54)),
                Arrays.asList(new Pad("A1", -2, 0, .8, 1.6, 0, false), new Pad("A2", 2, 0, 1.6, 2.4, .8, true), new Pad("G", 0, 3, 1.2, 1.2, 0, true)));
        custom.customParts.add(part); Component c = new Component(); c.libraryId = part.id; c.reference = "J1";
        c.x = c.sx = 25; c.y = c.sy = 25; c.rotation = 37; c.schematicRotation = 90; c.bottom = true; custom.components.add(c);
        Wire w = new Wire(); w.fromComponent = c.id; w.fromPin = "A1"; w.toComponent = c.id; w.toPin = "A2"; w.net = "CUSTOM_SIGNAL"; custom.wires.add(w);
        Connectivity.rebuild(custom); Track t = new Track(); t.layer = 1; t.net = w.net; t.width = .3;
        t.points.add(Geometry.padPosition(c, part.pad("A1"))); t.points.add(Geometry.padPosition(c, part.pad("A2"))); custom.tracks.add(t);
        Hole hole = new Hole(); hole.x = 10; hole.y = 10; hole.diameter = 3.2; custom.holes.add(hole);
        write(directory.resolve("custom"), custom);
    }

    private static void write(Path directory, Project p) throws Exception {
        Files.createDirectories(directory); Connectivity.rebuild(p);
        Files.writeString(directory.resolve("design.kicad_pcb"), KiCadExporter.pcb(p));
        Files.writeString(directory.resolve("design.kicad_sch"), KiCadExporter.schematic(p));
        Files.writeString(directory.resolve("source.pcbcreator"), ProjectCodec.encode(p));
        StringBuilder pads = new StringBuilder("reference,number,x,y,width,height,drill,angle,bottom,net\n");
        StringBuilder pins = new StringBuilder("reference,number,x,y,type,name,net\n");
        for (Component c : p.components) {
            Part part = p.part(c.libraryId);
            for (Pad pad : part.pads) {
                Point at = Geometry.padPosition(c, pad);
                pads.append(csv(c.reference)).append(',').append(csv(pad.number)).append(',').append(at.x).append(',').append(at.y)
                        .append(',').append(pad.width).append(',').append(pad.height).append(',').append(pad.drill)
                        .append(',').append((-c.rotation % 360 + 360) % 360).append(',').append(c.bottom)
                        .append(',').append(csv(c.pinNets.getOrDefault(pad.number, ""))).append('\n');
            }
            for (Pin pin : part.pins) {
                Point at = Geometry.pinPosition(c, pin);
                pins.append(csv(c.reference)).append(',').append(csv(pin.number)).append(',').append(at.x).append(',').append(at.y)
                        .append(',').append(csv(pin.type)).append(',').append(csv(pin.name)).append(',').append(csv(c.pinNets.getOrDefault(pin.number, ""))).append('\n');
            }
        }
        Files.writeString(directory.resolve("expected-pads.csv"), pads);
        Files.writeString(directory.resolve("expected-pins.csv"), pins);
        System.out.println("Generated " + directory);
    }
    private static String csv(String value) { return '"' + value.replace("\"", "\"\"") + '"'; }
}
