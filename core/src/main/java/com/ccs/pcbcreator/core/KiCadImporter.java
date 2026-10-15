package com.ccs.pcbcreator.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Strict 2..32-layer PCB importer with embedded, generic-symbol definitions and explicit adaptation
 * diagnostics.
 */
public final class KiCadImporter {
    private KiCadImporter() {}

    /**
     * Project is a fresh document; notes describe display/settings metadata adaptations before the
     * caller accepts it.
     */
    public static final class ImportResult {
        public final Project project;
        public final List<String> notes;

        private ImportResult(Project project, Set<String> notes) {
            this.project = project;
            this.notes = Collections.unmodifiableList(new ArrayList<>(notes));
        }
    }

    public static ImportResult readPcb(String text) {
        return readPcb(text, false);
    }

    /** All authored companions are required; edited arbitrary DRU policies fail explicitly. */
    public static ImportResult readPcbDocuments(Map<String, String> files) {
        if (files == null
                || !files.containsKey("project.kicad_pcb")
                || !files.containsKey("project.kicad_pro")
                || !files.containsKey("project.kicad_dru"))
            fail(
                    "PCB rule bundle needs project.kicad_pcb, project.kicad_pro and"
                            + " project.kicad_dru");
        ImportResult result = readPcb(files.get("project.kicad_pcb"), true);
        KiCadBoardDocuments.readPolicies(
                result.project, files.get("project.kicad_pro"), files.get("project.kicad_dru"));
        KiCadPairs.verifyGroups(files.get("project.kicad_pcb"),result.project);
        KiCadAssemblyNative.readProjectRoster(result.project, files.get("project.kicad_pro"));
        ProjectValidator.validate(result.project);
        return result;
    }

    private static ImportResult readPcb(String text, boolean bundle) {
        SExpression.Node board = SExpression.read(text);
        if (!board.name().equals("kicad_pcb")) fail("Expected a KiCad PCB document");
        int version = board.required("version").integer(1);
        if (version < 20171130 || version > 20991231) fail("Unsupported KiCad PCB format version");
        Set<String> notes = new LinkedHashSet<>();
        Set<String> copperNames = new HashSet<>(), layerNames = new HashSet<>();
        Set<Integer> layerCodes = new HashSet<>();
        for (Object object : board.required("layers").items)
            if (object instanceof SExpression.Node) {
                SExpression.Node layer = (SExpression.Node) object;
                if (layer.items.size() < 3) fail("Malformed KiCad layer definition");
                int code = layer.integer(0);
                String name = layer.atom(1), type = layer.atom(2);
                if (!layerCodes.add(code) || !layerNames.add(name))
                    fail("Duplicate KiCad layer code or name");
                if (!Arrays.asList("signal", "mixed", "power", "jumper", "user").contains(type))
                    fail("Unsupported KiCad layer type: " + type);
                if (!type.equals("user")) {
                    if (!type.equals("signal"))
                        fail("Native mixed/power/jumper copper layer roles are unsupported");
                    int id = Layers.nativeId(name);
                    int legacy = id == 0 ? 0 : id == 1 ? 31 : id - 1,
                            modern = id == 0 ? 0 : id == 1 ? 2 : 2 * id;
                    if (code != (version >= 20241229 ? modern : legacy))
                        fail("Copper layer name contradicts its layer code");
                    copperNames.add(name);
                } else if (name.endsWith(".Cu"))
                    fail("Copper layer cannot use the user layer type");
            }
        int copperCount = copperNames.size();
        if (copperCount < 2 || copperCount > 32 || (copperCount & 1) != 0)
            fail("Copper layer count must be even and 2..32");
        for (int id = 0; id < copperCount; id++)
            if (!copperNames.contains(Layers.nativeName(id)))
                fail("Copper layer identities must be contiguous and include both outer layers");
        Map<Integer, String> nets = new HashMap<>();
        Set<String> names = new HashSet<>();
        for (SExpression.Node net : board.children("net")) {
            int code = net.integer(1);
            String name = net.atom(2);
            if (code < 0
                    || code > 1_000_000
                    || code == 0 && !name.isEmpty()
                    || code != 0 && name.trim().isEmpty()) fail("Invalid KiCad net code/name");
            ProjectValidator.netName(name, code == 0);
            if (nets.putIfAbsent(code, name) != null || !names.add(name))
                fail("Duplicate KiCad net code or name");
        }
        nets.putIfAbsent(0, "");
        SExpression.Node general = board.optional("general");
        if (general != null
                && general.optional("thickness") != null
                && general.required("thickness").number(1) <= 0)
            fail("Board thickness must be finite and positive");
        Bounds outline = outline(board);
        Project p = Project.blank("Imported KiCad PCB");
        p.copperLayers = copperCount;
        KiCadAssemblyNative.readRoster(board,p);
        readStack(board, p, notes);
        p.boardWidth = outline.width();
        p.boardHeight = outline.height();
        p.outline.addAll(outline.contours.get(0));
        for (int i = 1; i < outline.contours.size(); i++) {
            BoardCutout cutout = new BoardCutout();
            cutout.points.addAll(outline.contours.get(i));
            p.cutouts.add(cutout);
        }
        SExpression.Node title = board.optional("title_block");
        if (title != null && !bundle)
            for (SExpression.Node comment : title.children("comment"))
                if (comment.items.size() > 2
                        && comment.atom(2).contains("PCBCreator authored rules require"))
                    fail("Authored KiCad rules require readPcbDocuments and every companion file");
        if (title != null
                && title.optional("title") != null
                && !title.required("title").atom(1).trim().isEmpty())
            p.name = title.required("title").atom(1);
        if (Math.abs(outline.minX) > 1e-9 || Math.abs(outline.minY) > 1e-9)
            notes.add(
                    "The finished-board coordinate origin ("
                            + outline.minX
                            + ", "
                            + outline.minY
                            + " mm) was translated to (0, 0); every board object uses the same"
                            + " translation.");
        notes.add(
                "PCB-only import generates generic schematic symbols and persistent pin-anchored"
                        + " net ports; an original schematic is not contained in the board file.");
        if (!bundle)
            notes.add(
                    "PCB-only import uses explicit PCBCreator Default net rules; external"
                        + " project/custom rule companions are not present. Physical stack data is"
                        + " retained when supported.");
        Map<String, Part> definitions = new HashMap<>();
        int componentNumber = 0;
        for (int index = 1; index < board.items.size(); index++) {
            Object object = board.items.get(index);
            if (!(object instanceof SExpression.Node)) fail("Unexpected bare KiCad board token");
            SExpression.Node item = (SExpression.Node) object;
            switch (item.name()) {
                case "footprint":
                case "module":
                    importFootprint(item, p, nets, outline, definitions, componentNumber++, notes);
                    break;
                case "segment":
                    {
                        fields(
                                item, "start", "end", "width", "layer", "net", "uuid", "tstamp",
                                "locked");
                        Track track = new Track();
                        track.net = net(item.required("net"), nets);
                        track.layer = copper(item.required("layer").atom(1));
                        track.width = item.required("width").number(1);
                        track.points.add(point(item.required("start"), outline));
                        track.points.add(point(item.required("end"), outline));
                        p.tracks.add(track);
                        if (track.net.isEmpty())
                            notes.add(
                                    "Unassigned copper was preserved. DRC blocks fabrication until"
                                            + " it receives a valid logical net.");
                        break;
                    }
                case "via":
                    {
                        fields(
                                item, "at", "size", "drill", "layers", "net", "uuid", "tstamp",
                                "locked");
                        for (Object field : item.items)
                            if (field instanceof String
                                    && !field.equals("via")
                                    && !field.equals("locked"))
                                fail("Blind, buried and microvias are unsupported");
                        SExpression.Node layers = item.required("layers");
                        if (layers.items.size() != 3
                                || !new HashSet<>(Arrays.asList(layers.atom(1), layers.atom(2)))
                                        .equals(new HashSet<>(Arrays.asList("F.Cu", "B.Cu"))))
                            fail(
                                    "Only through vias spanning every active copper layer are"
                                            + " supported");
                        Via via = new Via();
                        Point at = point(item.required("at"), outline);
                        via.x = at.x;
                        via.y = at.y;
                        via.diameter = item.required("size").number(1);
                        via.drill = item.required("drill").number(1);
                        via.net = net(item.required("net"), nets);
                        p.vias.add(via);
                        if (via.net.isEmpty())
                            notes.add(
                                    "Unassigned copper was preserved. DRC blocks fabrication until"
                                            + " it receives a valid logical net.");
                        break;
                    }
                case "gr_rect":
                case "gr_line":
                case "gr_poly":
                    fields(
                            item, "start", "end", "pts", "stroke", "width", "fill", "layer", "uuid",
                            "tstamp", "locked");
                    if (item.optional("fill") != null
                            && !item.required("fill").atom(1).equals("none"))
                        fail("Filled Edge.Cuts graphics are unsupported");
                    if (!item.required("layer").atom(1).equals("Edge.Cuts"))
                        fail("Board graphics outside Edge.Cuts are unsupported");
                    break;
                case "gr_text":
                    importText(item, p, outline, notes);
                    break;
                case "zone":
                    importZone(item, p, nets, outline, notes);
                    break;
                case "group":
                    if(!bundle)fail("Authored coupled groups require every companion file");
                    KiCadPairs.groupSyntax(item);
                    break;
                case"arc":
                case "gr_arc":
                case "gr_curve":
                case "gr_circle":
                case "gr_text_box":
                case "dimension":
                case "target":
                case "embedded_files":
                    fail("Unsupported KiCad board primitive: " + item.name());
                    break;
                case "variants":
                case "version":
                case "generator":
                case "generator_version":
                case "general":
                case "paper":
                case "title_block":
                case "layers":
                case "setup":
                case "net":
                case "tstamp":
                case "uuid":
                case "host":
                    break;
                default:
                    fail("Unsupported KiCad board field: " + item.name());
            }
            objectBudget(p);
        }
        ProjectValidator.validate(p);
        Connectivity.rebuild(p);
        ProjectValidator.validate(p);
        return new ImportResult(p, notes);
    }

    private static void importFootprint(
            SExpression.Node fp,
            Project p,
            Map<Integer, String> nets,
            Bounds outline,
            Map<String, Part> definitions,
            int index,
            Set<String> notes) {
        String side = fp.required("layer").atom(1);
        boolean bottom = side.equals("B.Cu");
        if (!side.equals("F.Cu") && !side.equals("B.Cu"))
            fail("Footprints must be on an outer copper layer");
        SExpression.Node at = fp.required("at");
        double x = at.number(1),
                y = at.number(2),
                rotation = at.items.size() > 3 ? at.number(3) : 0;
        String reference = null, value = "";
        for (SExpression.Node text : fp.children("fp_text")) {
            if (text.atom(1).equals("reference")) {
                if (reference != null) fail("Duplicate footprint reference");
                reference = text.atom(2);
            } else if (text.atom(1).equals("value")) value = text.atom(2);
            else if (silkOrCopper(text.required("layer").atom(1)))
                fail("Additional footprint silkscreen/copper text cannot be retained");
            notes.add(
                    "Footprint field styling and placement, fabrication/courtyard graphics, library"
                            + " links and 3D models are not retained; references, values and all"
                            + " supported pad geometry are preserved.");
        }
        for (SExpression.Node property : fp.children("property")) {
            if (property.atom(1).equals("Reference")) {
                if (reference != null && !reference.equals(property.atom(2)))
                    fail("Contradictory footprint reference properties");
                reference = property.atom(2);
            }
            if (property.atom(1).equals("Value")) value = property.atom(2);
        }
        for (int i = 2; i < fp.items.size(); i++)
            if (fp.items.get(i) instanceof String
                    && !fp.items.get(i).equals("locked")
                    && !fp.items.get(i).equals("placed")) fail("Unsupported bare footprint option");
        for (Object object : fp.items)
            if (object instanceof SExpression.Node) {
                SExpression.Node field = (SExpression.Node) object;
                if (field.name().startsWith("fp_") && !field.name().equals("fp_text")) {
                    if (silkOrCopper(field.required("layer").atom(1)))
                        fail("Footprint silkscreen/copper graphic is unsupported: " + field.name());
                    notes.add(
                            "Footprint field styling and placement, fabrication/courtyard graphics,"
                                    + " library links and 3D models are not retained; references,"
                                    + " values and all supported pad geometry are preserved.");
                } else if (field.name().equals("model")) {
                    notes.add(
                            "Footprint field styling and placement, fabrication/courtyard graphics,"
                                    + " library links and 3D models are not retained; references,"
                                    + " values and all supported pad geometry are preserved.");
                } else if (field.name().equals("zone"))
                    fail("Footprint zones/keepouts are unsupported");
                else if (!FOOTPRINT_FIELDS.contains(field.name()))
                    fail("Unsupported footprint field: " + field.name());
            }
        List<Pad> pads = new ArrayList<>();
        List<String> functions = new ArrayList<>(),
                types = new ArrayList<>(),
                assigned = new ArrayList<>();
        Set<String> numbers = new HashSet<>();
        Bounds body = new Bounds();
        for (SExpression.Node pad : fp.children("pad")) {
            for (int i = 4; i < pad.items.size(); i++)
                if (pad.items.get(i) instanceof String && !pad.items.get(i).equals("locked"))
                    fail("Unsupported bare pad option");
            String number = pad.atom(1), type = pad.atom(2), shape = pad.atom(3);
            if (!Arrays.asList("rect", "circle", "oval").contains(shape))
                fail("Unsupported footprint pad shape: " + shape);
            SExpression.Node position = pad.required("at"), size = pad.required("size");
            double px = position.number(1),
                    py = position.number(2),
                    width = size.number(1),
                    height = size.number(2);
            if (width <= 0 || height <= 0) fail("Pad dimensions must be positive");
            double angle = position.items.size() > 3 ? position.number(3) : 0;
            if (shape.equals("circle") && Math.abs(width - height) > 1e-7)
                fail("A circular pad must have equal dimensions");
            if (!shape.equals("circle")) {
                double difference = normalize(angle - rotation) % 180;
                if (Math.abs(difference - 90) < 1e-7) {
                    double temporary = width;
                    width = height;
                    height = temporary;
                } else if (difference > 1e-7 && 180 - difference > 1e-7)
                    fail("Independently rotated pads are unsupported");
            }
            double drill = 0;
            SExpression.Node hole = pad.optional("drill");
            if (hole != null) {
                if (hole.items.size() != 2) fail("Slotted or offset drills are unsupported");
                drill = hole.number(1);
                if (drill <= 0) fail("Drill diameter must be positive");
            }
            SExpression.Node layers = pad.required("layers");
            for (int i = 1; i < layers.items.size(); i++)
                if (!Arrays.asList(
                                        "*.Cu", "*.Mask", "F.Cu", "B.Cu", "F.Paste", "B.Paste",
                                        "F.Mask", "B.Mask")
                                .contains(layers.atom(i))
                        && !layers.atom(i).matches("In([1-9]|[12][0-9]|30)\\.Cu"))
                    fail("Unsupported pad layer");
            for (int i = 1; i < layers.items.size(); i++)
                if (layers.atom(i).endsWith(".Cu") && !layers.atom(i).equals("*.Cu"))
                    Layers.of(p).require(Layers.nativeId(layers.atom(i)));
            String assignedNet = pad.optional("net") == null ? "" : net(pad.required("net"), nets);
            if (pad.optional("net") != null
                    && pad.required("net").items.size() > 2
                    && !pad.required("net").atom(2).equals(assignedNet))
                fail("Pad net name contradicts its board net code");
            for (Object object : pad.items)
                if (object instanceof SExpression.Node
                        && !PAD_FIELDS.contains(((SExpression.Node) object).name()))
                    fail("Unsupported pad option: " + ((SExpression.Node) object).name());
            if (type.equals("np_thru_hole")) {
                if (!shape.equals("circle")
                        || drill == 0
                        || Math.abs(width - drill) > 1e-7
                        || Math.abs(height - drill) > 1e-7
                        || !assignedNet.isEmpty())
                    fail("Only circular unconnected NPTHs with no copper annulus are supported");
                Point abs = absolute(px, py, x, y, rotation);
                Hole mechanical = new Hole();
                mechanical.x = abs.x - outline.minX;
                mechanical.y = abs.y - outline.minY;
                mechanical.diameter = drill;
                p.holes.add(mechanical);
                objectBudget(p);
                continue;
            }
            if (!type.equals("thru_hole") && !type.equals("smd"))
                fail("Unsupported pad type: " + type);
            if (type.equals("thru_hole")) {
                if (drill <= 0
                        || !(layers.hasAtom("*.Cu")
                                || layers.hasAtom("F.Cu") && layers.hasAtom("B.Cu")))
                    fail("A plated pad must span every copper layer");
                if (!layers.hasAtom("*.Cu"))
                    for (int id : Layers.of(p).physicalOrder)
                        if (!layers.hasAtom(Layers.nativeName(id)))
                            fail(
                                    "Partial or heterogeneous through-hole pad stacks are"
                                            + " unsupported");
            } else if (drill != 0
                    || !layers.hasAtom(side)
                    || layers.hasAtom(bottom ? "F.Cu" : "B.Cu")
                    || layers.hasAtom("*.Cu"))
                fail("SMD pad copper side contradicts its footprint");
            if (type.equals("smd"))
                for (int i = 1; i < layers.items.size(); i++)
                    if (layers.atom(i).startsWith("In"))
                        fail("Inner-layer SMD pads and heterogeneous pad stacks are unsupported");
            if (!numbers.add(number))
                fail("Multiple pads with the same pin number are unsupported");
            if (pads.size() >= PartValidator.MAX_PINS) fail("Footprint exceeds 128 pads");
            pads.add(
                    new Pad(
                            number,
                            bottom ? -px : px,
                            py,
                            width,
                            height,
                            drill,
                            !shape.equals("rect")));
            assigned.add(assignedNet);
            functions.add(
                    pad.optional("pinfunction") == null
                            ? number
                            : pad.required("pinfunction").atom(1));
            types.add(
                    pad.optional("pintype") == null ? "passive" : pad.required("pintype").atom(1));
            body.include(px - width / 2, py - height / 2);
            body.include(px + width / 2, py + height / 2);
        }
        if (pads.isEmpty()) {
            if (fp.children("pad").isEmpty()) fail("Footprints without pads are unsupported");
            KiCadAssemblyNative.mechanical(fp);
            return;
        }
        if (reference == null || reference.trim().isEmpty())
            fail("A component footprint needs an explicit reference");
        if (p.components.size() >= ProjectValidator.MAX_COMPONENTS)
            fail("Too many imported components");
        double bodyWidth = Math.max(.01, 2 * Math.max(Math.abs(body.minX), Math.abs(body.maxX)));
        double bodyHeight = Math.max(.01, 2 * Math.max(Math.abs(body.minY), Math.abs(body.maxY)));
        List<Pin> pins = new ArrayList<>();
        int half = (pads.size() + 1) / 2;
        for (int i = 0; i < pads.size(); i++) {
            boolean left = i < half;
            int row = left ? i : i - half;
            int rowCount = left ? half : pads.size() - half;
            pins.add(
                    new Pin(
                            pads.get(i).number,
                            functions.get(i),
                            types.get(i),
                            left ? -6 : 6,
                            (row - (rowCount - 1) / 2.0) * 2.54));
        }
        String name = fp.atom(1).isEmpty() ? "Imported footprint" : fp.atom(1);
        if (name.length() > 256) fail("Footprint name too long");
        String signature = signature(name, bodyWidth, bodyHeight, pads, pins);
        Part part = definitions.get(signature);
        if (part == null) {
            part =
                    new Part(
                            "custom_" + hash(signature),
                            name,
                            "Imported",
                            "U",
                            value,
                            bodyWidth,
                            bodyHeight,
                            pins,
                            pads);
            PartValidator.validate(part);
            if (p.customParts.size() >= PartValidator.MAX_PARTS)
                fail("KiCad import exceeds 128 distinct custom footprints");
            definitions.put(signature, part);
            p.customParts.add(part);
        }
        Component component = new Component();
        component.libraryId = part.id;
        component.reference = reference;
        component.value = value;
        component.x = x - outline.minX;
        component.y = y - outline.minY;
        component.rotation = normalize(-rotation);
        component.bottom = bottom;
        component.locked = fp.hasAtom("locked");
        component.sx = 30 + index % 20 * 40;
        component.sy = 30 + index / 20 * 200;
        KiCadAssemblyNative.readFootprint(fp,p,component,notes);
        p.components.add(component);
        for (int i = 0; i < pads.size(); i++)
            if (!assigned.get(i).isEmpty()) {
                NetPort port = new NetPort();
                port.componentId = component.id;
                port.pin = pads.get(i).number;
                port.name = assigned.get(i);
                p.ports.add(port);
                objectBudget(p);
            }
    }

    private static final Set<String> FOOTPRINT_FIELDS =
            new HashSet<>(
                    Arrays.asList(
                            "layer",
                            "at",
                            "tstamp",
                            "uuid",
                            "descr",
                            "tags",
                            "path",
                            "sheetname",
                            "sheetfile",
                            "attr",
                            "variant",
                            "property",
                            "pad",
                            "fp_text",
                            "model",
                            "version",
                            "generator",
                            "generator_version",
                            "tedit",
                            "autoplace_cost90",
                            "autoplace_cost180"));
    private static final Set<String> PAD_FIELDS =
            new HashSet<>(
                    Arrays.asList(
                            "at",
                            "size",
                            "drill",
                            "layers",
                            "net",
                            "pinfunction",
                            "pintype",
                            "uuid",
                            "tstamp"));

    private static void fields(SExpression.Node node, String... allowed) {
        Set<String> supported = new HashSet<>(Arrays.asList(allowed));
        for (Object item : node.items)
            if (item instanceof SExpression.Node
                    && !supported.contains(((SExpression.Node) item).name()))
                fail("Unsupported " + node.name() + " option: " + ((SExpression.Node) item).name());
    }

    private static void importText(
            SExpression.Node text, Project p, Bounds outline, Set<String> notes) {
        String layer = text.required("layer").atom(1);
        if (!layer.equals("F.SilkS") && !layer.equals("B.SilkS"))
            fail("Only silkscreen board text is supported");
        SExpression.Node at = text.required("at");
        if (at.items.size() > 3 && normalize(at.number(3)) > 1e-7)
            fail("Rotated board text is unsupported");
        SExpression.Node size = text.required("effects").required("font").required("size");
        if (Math.abs(size.number(1) - size.number(2)) > 1e-7) fail("Stretched text is unsupported");
        Label label = new Label();
        Point position = point(at, outline);
        label.x = position.x;
        label.y = position.y;
        label.text = text.atom(1);
        label.size = size.number(2);
        label.layer = layer.equals("F.SilkS") ? 2 : 3;
        p.labels.add(label);
        notes.add(
                "Silkscreen text uses the PCBCreator engraving font and baseline anchor; source"
                        + " font styling/alignment is not retained.");
    }

    private static String net(SExpression.Node field, Map<Integer, String> nets) {
        int code = field.integer(1);
        if (!nets.containsKey(code)) fail("Copper references an undefined KiCad net code: " + code);
        return nets.get(code);
    }

    private static void importZone(
            SExpression.Node item,
            Project p,
            Map<Integer, String> nets,
            Bounds origin,
            Set<String> notes) {
        if (item.optional("keepout") != null) fail("Copper keepouts are unsupported");
        fields(
                item,
                "name",
                "net",
                "net_name",
                "layer",
                "tstamp",
                "uuid",
                "hatch",
                "connect_pads",
                "filled_areas_thickness",
                "min_thickness",
                "fill",
                "polygon",
                "filled_polygon");
        if (item.optional("name") == null
                || !item.required("name")
                        .atom(1)
                        .matches(
                                "PCBCreator;mode=(SOLID|THERMAL);angle=-?[0-9]+(?:\\.[0-9]+)?;spokes=[1-4]"))
            fail(
                    "External copper zones need an explicit supported connection policy; arbitrary"
                            + " native zones and keepouts cannot be imported without loss");
        Zone z = new Zone();
        String[] metadata = item.required("name").atom(1).split(";");
        z.connectionMode = Zone.ConnectionMode.valueOf(metadata[1].substring(5));
        z.thermalAngle = Double.parseDouble(metadata[2].substring(6));
        z.thermalMinSpokes = Integer.parseInt(metadata[3].substring(7));
        z.net = net(item.required("net"), nets);
        if (!item.required("net_name").atom(1).equals(z.net))
            fail("Zone net name contradicts its board net code");
        z.layer = copper(item.required("layer").atom(1));
        Layers.of(p).require(z.layer);
        SExpression.Node connect = item.required("connect_pads");
        fields(connect, "clearance");
        if (z.connectionMode == Zone.ConnectionMode.SOLID && !connect.hasAtom("yes")
                || z.connectionMode == Zone.ConnectionMode.THERMAL && connect.hasAtom("yes"))
            fail("Zone connection mode contradicts authored policy");
        SExpression.Node fill = item.required("fill");
        fields(fill, "thermal_gap", "thermal_bridge_width");
        z.thermalGap = fill.required("thermal_gap").number(1);
        z.thermalSpokeWidth = fill.required("thermal_bridge_width").number(1);
        SExpression.Node polygon = item.required("polygon");
        fields(polygon, "pts");
        for (SExpression.Node point : polygon.required("pts").children("xy"))
            z.points.add(new Point(point.number(1) - origin.minX, point.number(2) - origin.minY));
        if (z.points.size() != polygon.required("pts").items.size() - 1)
            fail("Only straight source-zone vertices are supported");
        p.zones.add(z);
        if (!item.children("filled_polygon").isEmpty())
            notes.add(
                    "Cached native zone copper is derived data; PCBCreator recomputes it from the"
                            + " retained source outlines and complete connection policies before"
                            + " checking or fabrication.");
    }

    private static int copper(String layer) {
        return Layers.nativeId(layer);
    }

    private static void readStack(SExpression.Node board, Project p, Set<String> notes) {
        SExpression.Node setup = board.optional("setup"),
                stack = setup == null ? null : setup.optional("stackup"),
                general = board.optional("general");
        double total =
                general != null && general.optional("thickness") != null
                        ? general.required("thickness").number(1)
                        : 1.6;
        if (stack == null) {
            if (p.copperLayers != 2)
                fail("Multilayer import needs explicit copper/dielectric physical stack data");
            if (Math.abs(total - 1.6) > 1e-8) {
                p.stackup = LayerStack.nominal(2, total);
                notes.add(
                        "No physical copper/dielectric stack was supplied. Two-layer nominal FR4"
                            + " data was explicitly generated to retain the stated total thickness;"
                            + " verify it with the fabricator.");
            }
            return;
        }
        p.stackup = new LayerStack();
        boolean copperExpected = true;
        int physical = 0, dielectricIndex = 0;
        for (Object item : stack.items)
            if (item instanceof SExpression.Node) {
                SExpression.Node layer = (SExpression.Node) item;
                if (layer.name().equals("dielectric_constraints")) {
                    if (!layer.atom(1).equals("no"))
                        fail(
                                "Controlled-impedance dielectric constraints cannot be imported"
                                        + " without certification semantics");
                    continue;
                }
                if (!layer.name().equals("layer"))
                    fail("Unsupported physical stack option: " + layer.name());
                String name = layer.atom(1);
                if (name.endsWith(".Cu")) {
                    if (!copperExpected) fail("Missing dielectric gap between copper layers");
                    fields(layer, "type", "thickness", "material", "epsilon_r", "loss_tangent");
                    if (!layer.required("type").atom(1).equals("copper"))
                        fail("Copper stack layer has unsupported type");
                    CopperLayer c = new CopperLayer();
                    c.id = Layers.nativeId(name);
                    int expected =
                            physical == 0 ? 0 : physical == p.copperLayers - 1 ? 1 : physical + 1;
                    if (c.id != expected)
                        fail("Physical copper order contradicts stable layer identities");
                    c.name = c.id == 0 ? "Top" : c.id == 1 ? "Bottom" : "Inner " + physical;
                    for (Object definition : board.required("layers").items)
                        if (definition instanceof SExpression.Node) {
                            SExpression.Node d = (SExpression.Node) definition;
                            if (d.items.size() > 3 && d.atom(1).equals(name)) c.name = d.atom(3);
                        }
                    c.thickness = layer.required("thickness").number(1);
                    p.stackup.copper.add(c);
                    physical++;
                    copperExpected = false;
                } else if (name.startsWith("dielectric ")) {
                    if (copperExpected) fail("Unexpected dielectric gap");
                    fields(layer, "type", "thickness", "material", "epsilon_r", "loss_tangent");
                    if (!name.equals("dielectric " + (++dielectricIndex)))
                        fail("Non-contiguous dielectric identities");
                    DielectricLayer d = new DielectricLayer();
                    String type = layer.required("type").atom(1);
                    if (!type.equals("core") && !type.equals("prepreg"))
                        fail("Unsupported dielectric type");
                    d.type =
                            type.equals("core")
                                    ? DielectricLayer.Type.CORE
                                    : DielectricLayer.Type.PREPREG;
                    d.material = layer.required("material").atom(1);
                    d.thickness = layer.required("thickness").number(1);
                    d.epsilonR = layer.required("epsilon_r").number(1);
                    d.lossTangent = layer.required("loss_tangent").number(1);
                    p.stackup.dielectric.add(d);
                    copperExpected = true;
                } else if (!Arrays.asList(
                                "F.Mask", "B.Mask", "F.SilkS", "B.SilkS", "F.Paste", "B.Paste")
                        .contains(name)) fail("Unsupported stack layer: " + name);
            }
        Layers.of(p);
        if (Math.abs(p.stackup.thickness() - total) > p.copperLayers * .000001)
            fail("Stack thickness contradicts board general thickness");
    }

    private static boolean silkOrCopper(String layer) {
        return layer.equals("F.Cu")
                || layer.equals("B.Cu")
                || layer.equals("F.SilkS")
                || layer.equals("B.SilkS")
                || layer.equals("Edge.Cuts");
    }

    private static Point point(SExpression.Node node, Bounds origin) {
        return new Point(node.number(1) - origin.minX, node.number(2) - origin.minY);
    }

    private static Point absolute(double px, double py, double x, double y, double rotation) {
        double angle = Math.toRadians(rotation);
        return new Point(
                x + px * Math.cos(angle) + py * Math.sin(angle),
                y - px * Math.sin(angle) + py * Math.cos(angle));
    }

    private static double normalize(double angle) {
        return (angle % 360 + 360) % 360;
    }

    private static String signature(
            String name, double width, double height, List<Pad> pads, List<Pin> pins) {
        StringBuilder signature =
                new StringBuilder(name).append('|').append(width).append('|').append(height);
        for (int i = 0; i < pads.size(); i++) {
            Pad pad = pads.get(i);
            Pin pin = pins.get(i);
            signature
                    .append('|')
                    .append(pad.number)
                    .append('|')
                    .append(pad.x)
                    .append('|')
                    .append(pad.y)
                    .append('|')
                    .append(pad.width)
                    .append('|')
                    .append(pad.height)
                    .append('|')
                    .append(pad.drill)
                    .append('|')
                    .append(pad.round)
                    .append('|')
                    .append(pin.name)
                    .append('|')
                    .append(pin.type);
        }
        return signature.toString();
    }

    private static String hash(String signature) {
        try {
            byte[] bytes =
                    MessageDigest.getInstance("SHA-256")
                            .digest(signature.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte value : bytes) out.append(String.format(Locale.ROOT, "%02x", value & 255));
            return out.toString();
        } catch (Exception unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static void objectBudget(Project p) {
        if (p.components.size()
                        + p.ports.size()
                        + p.tracks.size()
                        + p.vias.size()
                        + p.holes.size()
                        + p.labels.size()
                > ProjectValidator.MAX_OBJECTS) fail("Too many imported design objects");
    }

    private static void fail(String message) {
        throw new IllegalArgumentException(message);
    }

    private static final class Bounds {
        double minX = Double.POSITIVE_INFINITY,
                minY = Double.POSITIVE_INFINITY,
                maxX = Double.NEGATIVE_INFINITY,
                maxY = Double.NEGATIVE_INFINITY;
        final List<List<Point>> contours = new ArrayList<>();

        void include(double x, double y) {
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
        }

        double width() {
            return maxX - minX;
        }

        double height() {
            return maxY - minY;
        }
    }

    /** Exact closed straight-edge loops, including mechanical cutouts; no endpoint snapping. */
    private static Bounds outline(SExpression.Node board) {
        List<List<Point>> loops = new ArrayList<>();
        Map<String, List<Point>> adjacent = new java.util.LinkedHashMap<>();
        Map<String, Point> positions = new java.util.LinkedHashMap<>();
        Set<String> edgeKeys = new HashSet<>();
        int count = 0;
        for (Object value : board.items) {
            if (!(value instanceof SExpression.Node)) continue;
            SExpression.Node item = (SExpression.Node) value;
            if (!Arrays.asList("gr_rect", "gr_line", "gr_poly").contains(item.name())) continue;
            if (!item.required("layer").atom(1).equals("Edge.Cuts")) continue;
            if (item.name().equals("gr_poly")) {
                List<Point> loop = new ArrayList<>();
                SExpression.Node pts = item.required("pts");
                for (int i = 1; i < pts.items.size(); i++) {
                    if (!(pts.items.get(i) instanceof SExpression.Node))
                        fail("Malformed Edge.Cuts polygon");
                    SExpression.Node xy = (SExpression.Node) pts.items.get(i);
                    if (!xy.name().equals("xy") || xy.items.size() != 3)
                        fail("Only straight xy vertices are supported in Edge.Cuts polygons");
                    loop.add(new Point(xy.number(1), xy.number(2)));
                    if (++count > BoardGeometry.MAX_POINTS)
                        fail("Imported board exceeds 4096 contour vertices");
                }
                if (loop.size() > 1 && key(loop.get(0)).equals(key(loop.get(loop.size() - 1))))
                    loop.remove(loop.size() - 1);
                loops.add(loop);
            } else {
                Point a =
                        new Point(
                                item.required("start").number(1), item.required("start").number(2));
                Point b = new Point(item.required("end").number(1), item.required("end").number(2));
                if (item.name().equals("gr_rect")) {
                    count += 4;
                    loops.add(
                            Arrays.asList(
                                    new Point(Math.min(a.x, b.x), Math.min(a.y, b.y)),
                                    new Point(Math.max(a.x, b.x), Math.min(a.y, b.y)),
                                    new Point(Math.max(a.x, b.x), Math.max(a.y, b.y)),
                                    new Point(Math.min(a.x, b.x), Math.max(a.y, b.y))));
                } else {
                    if (a.distance(b) < BoardGeometry.MIN_FEATURE - 1e-10)
                        fail("Zero or sub-micron Edge.Cuts segment");
                    String ka = key(a),
                            kb = key(b),
                            edge = ka.compareTo(kb) < 0 ? ka + "|" + kb : kb + "|" + ka;
                    if (!edgeKeys.add(edge)) fail("Duplicate Edge.Cuts segment");
                    adjacent.computeIfAbsent(ka, k -> new ArrayList<>()).add(b);
                    adjacent.computeIfAbsent(kb, k -> new ArrayList<>()).add(a);
                    positions.put(ka, a);
                    positions.put(kb, b);
                    count++;
                }
                if (count > BoardGeometry.MAX_POINTS)
                    fail("Imported board exceeds 4096 contour vertices");
            }
        }
        for (List<Point> peers : adjacent.values())
            if (peers.size() != 2)
                fail(
                        "Closed Edge.Cuts loops require exactly two segments at every endpoint;"
                                + " gaps and branches are unsupported");
        Set<String> visited = new HashSet<>();
        for (Map.Entry<String, Point> entry : positions.entrySet()) {
            if (visited.contains(entry.getKey())) continue;
            List<Point> loop = new ArrayList<>();
            Point current = entry.getValue(), previous = null;
            do {
                String id = key(current);
                if (!visited.add(id)) fail("Edge.Cuts segments do not form disjoint closed loops");
                loop.add(current);
                if (loop.size() > BoardGeometry.MAX_RING_POINTS)
                    fail("Imported contour exceeds 1024 vertices");
                List<Point> peers = adjacent.get(id);
                Point next =
                        previous != null && key(peers.get(0)).equals(key(previous))
                                ? peers.get(1)
                                : peers.get(0);
                previous = current;
                current = next;
            } while (!key(current).equals(entry.getKey()));
            loops.add(loop);
        }
        if (loops.isEmpty() || loops.size() > BoardGeometry.MAX_CUTOUTS + 1)
            fail("Expected one exterior contour and at most 64 cutouts");
        int exterior = 0;
        double largest = -1;
        for (int i = 0; i < loops.size(); i++) {
            List<Point> loop = loops.get(i);
            if (loop.size() < 3 || loop.size() > BoardGeometry.MAX_RING_POINTS)
                fail("Imported contour needs 3..1024 vertices");
            double area =
                    new org.locationtech.jts.geom.GeometryFactory()
                            .createPolygon(BoardGeometry.ring(loop))
                            .getArea();
            if (area > largest) {
                largest = area;
                exterior = i;
            }
        }
        java.util.Collections.swap(loops, 0, exterior);
        Bounds bounds = new Bounds();
        for (Point vertex : loops.get(0)) bounds.include(vertex.x, vertex.y);
        Project probe = Project.blank("Imported board contour");
        probe.boardWidth = bounds.width();
        probe.boardHeight = bounds.height();
        for (int i = 0; i < loops.size(); i++) {
            List<Point> translated = new ArrayList<>();
            for (Point vertex : loops.get(i))
                translated.add(new Point(vertex.x - bounds.minX, vertex.y - bounds.minY));
            bounds.contours.add(translated);
            if (i == 0) probe.outline.addAll(translated);
            else {
                BoardCutout cutout = new BoardCutout();
                cutout.points.addAll(translated);
                probe.cutouts.add(cutout);
            }
        }
        BoardGeometry.of(
                probe); // Reject crossings, nested/outside loops and insufficient material walls.
        return bounds;
    }

    private static String key(Point point) {
        return Double.toString(point.x == 0 ? 0 : point.x)
                + ","
                + Double.toString(point.y == 0 ? 0 : point.y);
    }
}
