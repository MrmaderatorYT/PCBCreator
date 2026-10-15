package com.ccs.pcbcreator.core;

import java.util.*;

/**
 * Writes a KiCad sheet tree with embedded symbols and native, scoped electrical connections. Sheet
 * blocks are placed outside the user's drawing. Private local connector labels avoid routing a long
 * artificial wire across unrelated geometry. They never create global nets. Every generated wire is
 * checked before emission; an unrepresentable contact fails atomically.
 */
final class KiCadSchematicDocuments {
  private static final int MAX_CHARS = 32 * 1024 * 1024;
  private static final double EPS = .00015;

  private KiCadSchematicDocuments() {}

  static String instancePath(Project p, String sheetId) {
    Map<String, SchematicSheet> sheets = new HashMap<>();
    for (SchematicSheet sheet : p.sheets) sheets.put(sheet.id, sheet);
    LinkedList<String> path = new LinkedList<>();
    Set<String> seen = new HashSet<>();
    while (!sheetId.isEmpty()) {
      SchematicSheet sheet = sheets.get(sheetId);
      if (sheet == null || !seen.add(sheetId) || seen.size() > SchematicTopology.MAX_DEPTH)
        throw new IllegalArgumentException("Invalid schematic instance path");
      path.addFirst(sheetUuid(p, sheetId));
      sheetId = sheet.parentId;
    }
    path.addFirst(KiCadExporter.uuid("project:" + p.id));
    return "/" + String.join("/", path);
  }

  private static String sheetUuid(Project p, String id) {
    return KiCadExporter.uuid("sheet:" + p.id + ":" + id);
  }

  private static String filename(Project p, String id) {
    return id.isEmpty() ? "project.kicad_sch" : "sheet_" + sheetUuid(p, id) + ".kicad_sch";
  }

  static Map<String, String> write(Project original) {
    KiCadBusProjection buses = KiCadBusProjection.prepare(KiCadExporter.prepared(original));
    Project p = buses.project;
    SchematicTopology.Index topology = new SchematicTopology.Index(p);
    Map<String, Page> pages = new LinkedHashMap<>();
    pages.put("", new Page(p, "", 1));
    // Topological order also supplies deterministic, unique page numbers.
    while (pages.size() <= p.sheets.size()) {
      boolean progress = false;
      for (SchematicSheet sheet : p.sheets)
        if (!pages.containsKey(sheet.id) && pages.containsKey(sheet.parentId)) {
          pages.put(sheet.id, new Page(p, sheet.id, pages.size() + 1));
          progress = true;
        }
      if (!progress) throw new IllegalArgumentException("Invalid schematic sheet tree");
    }
    for (Component c : p.components) {
      if (Math.abs(
              KiCadExporter.angle(c.schematicRotation) / 90
                  - Math.rint(KiCadExporter.angle(c.schematicRotation) / 90))
          > 1e-9)
        throw new IllegalArgumentException("KiCad requires quarter-turn schematic rotations");
      Page page = pages.get(c.sheetId);
      page.project.components.add(c);
      for (Pin pin : p.part(c.libraryId).pins) {
        String net = c.pinNets.getOrDefault(pin.number, "");
        page.contacts.add(
            new Contact(
                topology.position(SchematicTopology.Endpoint.pin(c.id, pin.number)),
                net.isEmpty() ? "@unused:" + c.id + ":" + pin.number : net));
      }
    }
    for (Wire w : p.wires) {
      Page page = pages.get(w.sheetId);
      page.project.wires.add(w);
      List<Point> points = topology.points(w);
      for (int i = 1; i < points.size(); i++)
        if (points.get(i - 1).distance(points.get(i)) >= .00005) {
          Span span = new Span(points.get(i - 1), points.get(i), w.net);
          span.id = w.id + "wire" + i;
          page.spans.add(span);
        }
      if (!w.net.isEmpty() && !w.net.startsWith("N$"))
        page.labels.add(
            new Label(
                "global_label",
                w.net,
                points.get(0),
                "passive",
                "wire-name:" + w.id,
                w.net,
                outward(p, SchematicTopology.start(w))));
    }
    for (Junction j : p.junctions) {
      Page page = pages.get(j.sheetId);
      page.project.junctions.add(j);
      page.contacts.add(new Contact(new Point(j.x, j.y), j.net));
    }
    for (NetPort port : p.ports) {
      Page page = pages.get(port.sheetId);
      Point at = topology.position(SchematicTopology.terminal(port));
      String net = endpointNet(p, port.componentId, port.pin, port.junctionId);
      page.claimName(port.name, net);
      page.labels.add(
          new Label(
              NetPort.LOCAL.equals(port.scope) ? "label" : "global_label",
              port.name,
              at,
              "passive",
              "port:" + port.id,
              net,
              outward(p, SchematicTopology.terminal(port))));
    }
    for (Page page : pages.values()) {
      page.checkContacts();
      KiCadExporter.checkSchematicGeometry(page.project);
      KiCadExporter.checkJunctionGeometry(page.project);
      for (Label label : page.labels) {
        scalar(label.name);
        if (label.kind.equals("global_label")) page.claimName(label.name, label.net);
      }
    }
    // Interface names alias local labels in KiCad. Reject aliases that would change the graph.
    for (HierarchicalPort port : p.hierarchicalPorts) {
      scalar(port.name);
      pages
          .get(port.childSheetId)
          .claimName(
              port.name, endpointNet(p, port.childComponent, port.childPin, port.childJunction));
    }
    Set<String> reserved = new HashSet<>();
    for (NetPort port : p.ports) reserved.add(port.name);
    for (HierarchicalPort port : p.hierarchicalPorts) reserved.add(port.name);
    for (Wire wire : p.wires) reserved.add(wire.net);
    for (SchematicSheet sheet : p.sheets) {
      Page parent = pages.get(sheet.parentId), child = pages.get(sheet.id);
      List<HierarchicalPort> ports = new ArrayList<>();
      for (HierarchicalPort port : p.hierarchicalPorts)
        if (port.childSheetId.equals(sheet.id)) ports.add(port);
      double x = parent.right() + 20, y = parent.blockBottom;
      double height = Math.max(12, (ports.size() + 1) * 5.08);
      Block block = new Block(sheet, x, y, height, child.number);
      parent.blocks.add(block);
      parent.blockBottom = y + height + 15;
      int pinIndex = 0;
      for (HierarchicalPort port : ports) {
        String net = endpointNet(p, port.parentComponent, port.parentPin, port.parentJunction);
        String connector =
            "__HP_"
                + KiCadExporter.uuid("connector:" + p.id + ":" + port.id)
                    .replace("-", "")
                    .substring(0, 16);
        String base = connector;
        int suffix = 0;
        while (!reserved.add(connector)) connector = base + "_" + (++suffix);
        Point pinAt = new Point(x, y + (++pinIndex) * 5.08);
        block.pins.add(new SheetPin(port, pinAt));
        Point outer = new Point(pinAt.x - 5.08, pinAt.y);
        parent.addSpan(pinAt, outer, net, "sheet-stub:" + port.id);
        parent.labels.add(
            new Label(
                "label", connector, outer, "passive", "sheet-connector:" + port.id, net, 180));
        Point parentAt = topology.position(SchematicTopology.parent(port));
        Point parentLabel =
            parent.stub(
                parentAt,
                net,
                "parent-stub:" + port.id,
                outward(p, SchematicTopology.parent(port)));
        parent.labels.add(
            new Label(
                "label",
                connector,
                parentLabel,
                "passive",
                "parent-connector:" + port.id,
                net,
                heading(parentAt, parentLabel)));
        Point childAt = topology.position(SchematicTopology.child(port));
        Point childLabel =
            child.stub(
                childAt, net, "child-stub:" + port.id, outward(p, SchematicTopology.child(port)));
        child.labels.add(
            new Label(
                "hierarchical_label",
                port.name,
                childLabel,
                port.direction,
                "hierarchy:" + port.id,
                net,
                heading(childAt, childLabel)));
      }
    }
    checkNativeNames(p, pages);
    Map<String, String> documents = new LinkedHashMap<>();
    long chars = 0;
    for (Page page : pages.values()) {
      String text = buses.append(page.id, page.write(p));
      chars += text.length();
      if (chars > MAX_CHARS)
        throw new IllegalArgumentException("KiCad sheet tree exceeds 32 MiB text budget");
      documents.put(filename(p, page.id), text);
    }
    if(!original.variants.isEmpty())documents.put("project.kicad_pro",KiCadBoardDocuments.project(original));
    return Collections.unmodifiableMap(documents);
  }

  private static double outward(Project p, SchematicTopology.Endpoint endpoint) {
    if (!endpoint.junctionId.isEmpty()) return 0;
    for (Component c : p.components)
      if (c.id.equals(endpoint.componentId)) {
        Point at = Geometry.pinPosition(c, p.part(c.libraryId).pin(endpoint.pin));
        return heading(new Point(c.sx, c.sy), at);
      }
    throw new IllegalArgumentException("Unknown symbol terminal");
  }

  private static double heading(Point from, Point to) {
    double dx = to.x - from.x, dy = to.y - from.y;
    if (Math.abs(dx) >= Math.abs(dy)) return dx < 0 ? 180 : 0;
    return dy < 0 ? 90 : 270;
  }

  /** Distinct scoped nets must also remain unambiguous when transferred to one physical PCB. */
  private static void checkNativeNames(Project p, Map<String, Page> pages) {
    Map<String, SchematicSheet> sheets = new HashMap<>();
    for (SchematicSheet sheet : p.sheets) {
      if (sheet.name.contains("/"))
        throw new IllegalArgumentException(
            "KiCad sheet names cannot contain the hierarchy path delimiter /");
      sheets.put(sheet.id, sheet);
    }
    Map<String, String> owners = new HashMap<>();
    for (Page page : pages.values()) {
      LinkedList<String> names = new LinkedList<>();
      String cursor = page.id;
      while (!cursor.isEmpty()) {
        SchematicSheet sheet = sheets.get(cursor);
        names.addFirst(sheet.name);
        cursor = sheet.parentId;
      }
      String prefix = "/" + (names.isEmpty() ? "" : String.join("/", names) + "/");
      for (Label label : page.labels) {
        String name = label.kind.equals("global_label") ? label.name : prefix + label.name;
        String previous = owners.putIfAbsent(name, label.net);
        if (previous != null && !previous.equals(label.net))
          throw new IllegalArgumentException(
              "Distinct nets have an ambiguous KiCad physical path name: " + name);
      }
    }
  }

  private static String endpointNet(Project p, String component, String pin, String junction) {
    if (!junction.isEmpty()) {
      for (Junction j : p.junctions) if (j.id.equals(junction)) return j.net;
    } else {
      for (Component c : p.components)
        if (c.id.equals(component)) return c.pinNets.getOrDefault(pin, "");
    }
    throw new IllegalArgumentException("Unknown hierarchical endpoint");
  }

  private static void scalar(String name) {
    if (name.isEmpty() || name.matches(".*[\\[\\]{}\\s].*"))
      throw new IllegalArgumentException(
          "KiCad requires scalar labels without bus syntax or whitespace: " + name);
  }

  private static Point quantized(Point p) {
    return new Point(
        Double.parseDouble(KiCadExporter.s(p.x)), Double.parseDouble(KiCadExporter.s(p.y)));
  }

  private static final class Contact {
    final Point at;
    final String net;

    Contact(Point at, String net) {
      this.at = quantized(at);
      this.net = net;
    }
  }

  private static final class Span {
    final Point a, b;
    final String net;
    String id;

    Span(Point a, Point b, String net) {
      this.a = quantized(a);
      this.b = quantized(b);
      this.net = net;
    }
  }

  private static final class Label {
    final String kind, name, direction, id, net;
    final double rotation;
    final Point at;

    Label(
        String kind,
        String name,
        Point at,
        String direction,
        String id,
        String net,
        double rotation) {
      this.kind = kind;
      this.name = name;
      this.at = quantized(at);
      this.direction = direction;
      this.id = id;
      this.net = net;
      this.rotation = rotation;
    }

    void write(StringBuilder out) {
      out.append("  (").append(kind).append(' ').append(KiCadExporter.q(name));
      if (!kind.equals("label")) out.append(" (shape ").append(direction).append(')');
      out.append(" (at ")
          .append(KiCadExporter.s(at.x))
          .append(' ')
          .append(KiCadExporter.s(at.y))
          .append(' ')
          .append(KiCadExporter.s(rotation))
          .append(") (effects (font (size 1 1)) (justify left)) (uuid ")
          .append(KiCadExporter.uuid(id))
          .append("))\n");
    }
  }

  private static final class SheetPin {
    final HierarchicalPort port;
    final Point at;

    SheetPin(HierarchicalPort port, Point at) {
      this.port = port;
      this.at = at;
    }
  }

  private static final class Block {
    final SchematicSheet sheet;
    final double x, y, height;
    final int page;
    final List<SheetPin> pins = new ArrayList<>();

    Block(SchematicSheet sheet, double x, double y, double height, int page) {
      this.sheet = sheet;
      this.x = x;
      this.y = y;
      this.height = height;
      this.page = page;
    }

    void write(StringBuilder out, Project p, String parentId) {
      out.append("  (sheet (at ")
          .append(KiCadExporter.s(x))
          .append(' ')
          .append(KiCadExporter.s(y))
          .append(") (size 40 ")
          .append(KiCadExporter.s(height))
          .append(") (stroke (width 0.15) (type solid)) (fill (color 0 0 0 0)) (uuid ")
          .append(sheetUuid(p, sheet.id))
          .append(")\n");
      KiCadExporter.schProperty(out, "Sheetname", sheet.name, x, y - 2, false);
      KiCadExporter.schProperty(out, "Sheetfile", filename(p, sheet.id), x, y + height + 2, false);
      for (SheetPin pin : pins)
        out.append("    (pin ")
            .append(KiCadExporter.q(pin.port.name))
            .append(' ')
            .append(pin.port.direction)
            .append(" (at ")
            .append(KiCadExporter.s(pin.at.x))
            .append(' ')
            .append(KiCadExporter.s(pin.at.y))
            .append(" 180) (effects (font (size 1 1)) (justify left)) (uuid ")
            .append(KiCadExporter.uuid("sheet-pin:" + pin.port.id))
            .append("))\n");
      out.append("    (instances (project \"project\" (path ")
          .append(KiCadExporter.q(instancePath(p, parentId)))
          .append(" (page ")
          .append(KiCadExporter.q(Integer.toString(page)))
          .append("))))\n  )\n");
    }
  }

  private static final class Page {
    final String id;
    final int number;
    final Project project = new Project();
    final List<Contact> contacts = new ArrayList<>();
    final List<Span> spans = new ArrayList<>();
    final List<Label> labels = new ArrayList<>();
    final List<Block> blocks = new ArrayList<>();
    final Map<String, String> nameNets = new HashMap<>();
    double blockBottom = 10;
    long work;

    Page(Project p, String id, int number) {
      this.id = id;
      this.number = number;
      project.customParts.addAll(p.customParts);
    }

    void claimName(String name, String net) {
      String old = nameNets.putIfAbsent(name, net);
      if (old != null && !old.equals(net))
        throw new IllegalArgumentException(
            "KiCad local/global/interface labels alias different nets on one page: " + name);
    }

    void checkContacts() {
      List<Contact> sorted = new ArrayList<>(contacts);
      sorted.sort(Comparator.comparingDouble(c -> c.at.x));
      for (int i = 0; i < sorted.size(); i++) {
        Contact a = sorted.get(i);
        for (int j = i + 1; j < sorted.size(); j++) {
          Contact b = sorted.get(j);
          charge();
          if (b.at.x > a.at.x + EPS) break;
          if (!a.net.equals(b.net) && a.at.distance(b.at) <= EPS)
            throw new IllegalArgumentException(
                "Different logical pin/junction terminals occupy one KiCad position");
        }
      }
    }

    double right() {
      double right = 10;
      for (Contact contact : contacts) right = Math.max(right, contact.at.x);
      for (Span span : spans) right = Math.max(right, Math.max(span.a.x, span.b.x));
      // Keep all child blocks in one column; generated stubs cannot increase it.
      for (Block block : blocks) return block.x - 20;
      return right;
    }

    boolean safe(Point a, Point b, String net) {
      for (Contact contact : contacts) {
        charge();
        if (!contact.net.equals(net) && Geometry.pointSegmentDistance(contact.at, a, b) <= EPS)
          return false;
      }
      for (Span span : spans) {
        charge();
        if (span.net.equals(net)) continue;
        if (Geometry.pointSegmentDistance(a, span.a, span.b) <= EPS
            || Geometry.pointSegmentDistance(b, span.a, span.b) <= EPS
            || Geometry.pointSegmentDistance(span.a, a, b) <= EPS
            || Geometry.pointSegmentDistance(span.b, a, b) <= EPS) return false;
      }
      return true;
    }

    void charge() {
      if (++work > 2_000_000)
        throw new IllegalArgumentException("KiCad hierarchy contact checking exceeds its budget");
    }

    void addSpan(Point from, Point to, String net, String identity) {
      Point a = quantized(from), b = quantized(to);
      if (!safe(a, b, net))
        throw new IllegalArgumentException(
            "Cannot route a hierarchy connector without changing connectivity");
      Span span = new Span(a, b, net);
      span.id = identity;
      spans.add(span);
      contacts.add(new Contact(a, net));
      contacts.add(new Contact(b, net));
    }

    Point stub(Point from, String net, String identity, double preferredAngle) {
      Point a = quantized(from);
      double[][] directions = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};
      double angle = Math.toRadians(preferredAngle);
      Arrays.sort(
          directions,
          Comparator.comparingDouble(d -> -(d[0] * Math.cos(angle) - d[1] * Math.sin(angle))));
      for (double length : new double[] {1.27, .635, .3175})
        for (double[] d : directions) {
          Point b = quantized(new Point(a.x + d[0] * length, a.y + d[1] * length));
          if (safe(a, b, net)) {
            addSpan(a, b, net, identity);
            return b;
          }
        }
      throw new IllegalArgumentException(
          "The hierarchical endpoint has no safe short wire for KiCad");
    }

    String write(Project p) {
      String fileUuid =
          id.isEmpty()
              ? KiCadExporter.uuid("project:" + p.id)
              : KiCadExporter.uuid("page:" + p.id + ":" + id);
      StringBuilder out =
          new StringBuilder(
              "(kicad_sch (version "+(KiCadAssemblyNative.modern(p)?KiCadAssemblyNative.SCH_VERSION:20230620)+") (generator pcbcreator)\n  (uuid "
                  + fileUuid
                  + ")\n  (paper \"A4\")\n  (lib_symbols\n");
      SortedSet<String> libraries = new TreeSet<>();
      for (Component c : project.components) libraries.add(c.libraryId);
      for (String library : libraries) KiCadExporter.librarySymbol(out, p.part(library));
      out.append("  )\n");
      for (Component c : project.components) {
        Part part = p.part(c.libraryId);
        out.append("  (symbol (lib_id ")
            .append(KiCadExporter.q("PCBCreator:" + part.id))
            .append(") (at ")
            .append(KiCadExporter.s(c.sx))
            .append(' ')
            .append(KiCadExporter.s(c.sy))
            .append(' ')
            .append(KiCadExporter.s(KiCadExporter.angle(-c.schematicRotation)))
            .append(") (unit 1) (in_bom yes) (on_board yes) (uuid ")
            .append(KiCadExporter.uuid("component:" + c.id))
            .append(")\n");
        double h = KiCadExporter.symbolHeight(part);
        KiCadExporter.schProperty(out, "Reference", c.reference, c.sx, c.sy - h - 2, false);
        KiCadExporter.schProperty(out, "Value", c.value, c.sx, c.sy + h + 2, false);
        KiCadExporter.schProperty(out, "Footprint", "PCBCreator:" + part.id, c.sx, c.sy, true);
        KiCadAssemblyNative.schematicProperties(out,c);
        for (Pin pin : part.pins)
          out.append("    (pin ")
              .append(KiCadExporter.q(pin.number))
              .append(" (uuid ")
              .append(KiCadExporter.uuid("symbol-pin:" + c.id + ":" + pin.number))
              .append("))\n");
        out.append("    (instances (project \"project\" (path ")
            .append(KiCadExporter.q(instancePath(p, id)))
            .append(" (reference ")
            .append(KiCadExporter.q(c.reference))
            .append(") (unit 1)");
        KiCadAssemblyNative.variants(out,p,c);
        out.append(")))\n  )\n");
        budget(out);
      }
      int count = 0;
      for (Span span : spans) {
        String identity =
            span.id == null ? "native-wire:" + p.id + ":" + id + ":" + count : span.id;
        count++;
        out.append("  (wire (pts (xy ")
            .append(KiCadExporter.s(span.a.x))
            .append(' ')
            .append(KiCadExporter.s(span.a.y))
            .append(") (xy ")
            .append(KiCadExporter.s(span.b.x))
            .append(' ')
            .append(KiCadExporter.s(span.b.y))
            .append(")) (stroke (width 0) (type default)) (uuid ")
            .append(KiCadExporter.uuid(identity))
            .append("))\n");
        budget(out);
      }
      for (Junction j : project.junctions)
        out.append("  (junction (at ")
            .append(KiCadExporter.s(j.x))
            .append(' ')
            .append(KiCadExporter.s(j.y))
            .append(") (diameter 0) (color 0 0 0 0) (uuid ")
            .append(KiCadExporter.uuid(j.id + "junction"))
            .append("))\n");
      for (Label label : labels) {
        label.write(out);
        budget(out);
      }
      for (Block block : blocks) {
        block.write(out, p, id);
        budget(out);
      }
      if (id.isEmpty()) out.append("  (sheet_instances (path \"/\" (page \"1\")))\n");
      out.append(")\n");
      budget(out);
      return out.toString();
    }

    void budget(StringBuilder out) {
      if (out.length() > MAX_CHARS)
        throw new IllegalArgumentException("KiCad page exceeds 32 MiB text budget");
    }
  }
}
