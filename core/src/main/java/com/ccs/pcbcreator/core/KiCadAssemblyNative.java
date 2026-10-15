package com.ccs.pcbcreator.core;

import static com.ccs.pcbcreator.core.KiCadExporter.q;

import java.util.*;

/** Native KiCad 10 assembly records. Physical endpoints and copper are never assembly variants. */
final class KiCadAssemblyNative {
  static final int PCB_VERSION = 20260206, SCH_VERSION = 20260306;
  static final String MANUFACTURER = "Manufacturer",
      MPN = "MPN",
      SUPPLIER = "Supplier",
      SUPPLIER_PART = "Supplier Part Number",
      NOTES = "Assembly Notes";

  private KiCadAssemblyNative() {}

  static boolean modern(Project p) {
    return !p.variants.isEmpty();
  }

  static boolean baseData(Component c) {
    return !c.fitted
        || !c.manufacturer.isEmpty()
        || !c.mpn.isEmpty()
        || !c.supplier.isEmpty()
        || !c.supplierPartNumber.isEmpty()
        || !c.assemblyNotes.isEmpty();
  }

  static Map<String, String> fields(Component c) {
    Map<String, String> fields = new LinkedHashMap<>();
    if (baseData(c)) {
      fields.put(MANUFACTURER, c.manufacturer);
      fields.put(MPN, c.mpn);
      fields.put(SUPPLIER, c.supplier);
      fields.put(SUPPLIER_PART, c.supplierPartNumber);
      fields.put(NOTES, c.assemblyNotes);
    }
    return fields;
  }

  static Map<String, String> fields(AssemblyOverride o) {
    Map<String, String> fields = new LinkedHashMap<>();
    if (o.value != null) fields.put("Value", o.value);
    if (o.manufacturer != null) fields.put(MANUFACTURER, o.manufacturer);
    if (o.mpn != null) fields.put(MPN, o.mpn);
    if (o.supplier != null) fields.put(SUPPLIER, o.supplier);
    if (o.supplierPartNumber != null) fields.put(SUPPLIER_PART, o.supplierPartNumber);
    if (o.notes != null) fields.put(NOTES, o.notes);
    return fields;
  }

  static void schematicProperties(StringBuilder out, Component c) {
    if (!c.fitted) out.append("    (dnp yes)\n");
    for (Map.Entry<String, String> field : fields(c).entrySet())
      KiCadExporter.schProperty(out, field.getKey(), field.getValue(), c.sx, c.sy, true);
  }

  static void footprintProperties(StringBuilder out, Project p, Component c, String side) {
    for (Map.Entry<String, String> field : fields(c).entrySet())
      out.append("    (property ")
          .append(q(field.getKey()))
          .append(' ')
          .append(q(field.getValue()))
          .append(" (at 0 0 0) (layer ")
          .append(q(side + ".Fab"))
          .append(") (hide yes) (effects (font (size 1 1))))\n");
    variants(out, p, c);
  }

  /** SCH records live inside one exact symbol instance path; PCB records inside one footprint. */
  static void variants(StringBuilder out, Project p, Component c) {
    for (AssemblyVariant v : p.variants) {
      AssemblyOverride o = v.overrides.get(c.id);
      if (o == null) continue;
      out.append(" (variant (name ").append(q(v.name)).append(')');
      if (o.fitted != null) out.append(" (dnp ").append(o.fitted ? "no" : "yes").append(')');
      for (Map.Entry<String, String> field : fields(o).entrySet())
        out.append(" (field (name ")
            .append(q(field.getKey()))
            .append(") (value ")
            .append(q(field.getValue()))
            .append("))");
      out.append(")\n");
    }
  }

  static void techLayers(StringBuilder out, boolean modern) {
    String[] names = {
      "B.Paste",
      "F.Paste",
      "B.SilkS",
      "F.SilkS",
      "B.Mask",
      "F.Mask",
      "Dwgs.User",
      "Edge.Cuts",
      "B.Fab",
      "F.Fab"
    };
    int[] legacy = {34, 35, 36, 37, 38, 39, 40, 44, 48, 49},
        codes = {15, 13, 7, 5, 3, 1, 17, 25, 33, 35};
    for (int i = 0; i < names.length; i++)
      out.append("    (")
          .append(modern ? codes[i] : legacy[i])
          .append(' ')
          .append(q(names[i]))
          .append(" user)\n");
  }

  static void boardRoster(StringBuilder out, Project p) {
    if (p.variants.isEmpty()) return;
    out.append("  (variants\n");
    for (AssemblyVariant v : p.variants)
      out.append("    (variant (name ")
          .append(q(v.name))
          .append(") (description ")
          .append(q(v.description))
          .append("))\n");
    out.append("  )\n");
  }

  static List<Object> roster(Project p) {
    List<Object> rows = new ArrayList<>();
    for (AssemblyVariant v : p.variants)
      rows.add(ProjectCodec.map("name", v.name, "description", v.description));
    return rows;
  }

  static void readRoster(SExpression.Node board, Project p) {
    SExpression.Node rows = board.optional("variants");
    if (rows != null)
      for (Object item : rows.items)
        if (item instanceof SExpression.Node) {
          SExpression.Node node = (SExpression.Node) item;
          if (!node.name().equals("variant"))
            bad("Unsupported board assembly roster field: " + node.name());
          check(node, "name", "description");
          String name = text(node.required("name"));
          if (find(p, name) != null) bad("Duplicate native assembly variant: " + name);
          AssemblyVariant v = new AssemblyVariant();
          v.name = name;
          v.description =
              node.optional("description") == null ? "" : text(node.required("description"));
          add(p, v);
        } else if (!item.equals("variants")) bad("Malformed native assembly roster");
    int total = 0;
    for (SExpression.Node fp : board.children("footprint"))
      for (SExpression.Node record : fp.children("variant")) {
        if (++total > ProjectValidator.MAX_OBJECTS)
          bad("Native assembly override resource limit exceeded");
        if (rows != null && find(p, text(record.required("name"))) == null)
          bad("Footprint references an undeclared native assembly variant");
      }
  }

  static void readFootprint(SExpression.Node fp, Project p, Component c, Set<String> notes) {
    SExpression.Node attr = fp.optional("attr");
    if (attr != null)
      for (int i = 1; i < attr.items.size(); i++) {
        String option = attr.atom(i);
        if (option.equals("dnp")) c.fitted = false;
        else if (!option.equals("smd") && !option.equals("through_hole"))
          bad("Unsupported component assembly attribute: " + option);
      }
    Set<String> seen = new HashSet<>();
    for (SExpression.Node field : fp.children("property")) {
      String name = field.atom(1);
      if (!seen.add(name)) bad("Duplicate footprint property: " + name);
      String value = field.atom(2);
      if (name.equals("Reference") || name.equals("Value") || name.equals("Footprint")) continue;
      if (name.equals("Datasheet") && value.isEmpty()) continue;
      set(c, name, value);
    }
    Set<String> variantRows = new HashSet<>();
    for (SExpression.Node node : fp.children("variant")) {
      check(node, "name", "dnp", "field");
      String name = text(node.required("name"));
      if (!variantRows.add(name)) bad("Duplicate footprint assembly variant: " + name);
      AssemblyVariant v = find(p, name);
      if (v == null) {
        v = new AssemblyVariant();
        v.name = name;
        add(p, v);
      }
      AssemblyOverride o = new AssemblyOverride();
      if (node.optional("dnp") != null) o.fitted = !bool(node.required("dnp"));
      Set<String> fields = new HashSet<>();
      for (SExpression.Node field : node.children("field")) {
        check(field, "name", "value");
        String fieldName = text(field.required("name"));
        if (!fields.add(fieldName)) bad("Duplicate assembly variant field: " + fieldName);
        set(o, fieldName, text(field.required("value")));
      }
      if (o.fitted != null || !fields.isEmpty()) v.overrides.put(c.id, o);
    }
    if (baseData(c) || !p.variants.isEmpty())
      notes.add(
          "Native fit/procurement and supported variant fields were retained. Import creates fresh"
              + " identities and generic schematic symbols; exact authored graph/nullable overrides"
              + " require an unchanged complete project bundle.");
  }

  /** Project and board must describe the same native variant roster; neither silently wins. */
  static void readProjectRoster(Project p, String source) {
    Map<String, Object> root = ProjectCodec.object(Json.parse(source), "KiCad project");
    if (!root.containsKey("schematic")) {
      if (!p.variants.isEmpty()) bad("Native board variants require the matching project roster");
      return;
    }
    Map<String, Object> schematic =
        ProjectCodec.object(root.get("schematic"), "KiCad schematic settings");
    Object records = schematic.get("variants");
    if (records == null) {
      if (!p.variants.isEmpty()) bad("Native board variants require the matching project roster");
      return;
    }
    if (!(records instanceof List)) bad("Malformed project variant roster");
    List<Object> parsed = new ArrayList<>();
    for (Object record : (List<?>) records) {
      Map<String, Object> row = ProjectCodec.object(record, "project variant");
      if (!row.keySet().equals(new HashSet<>(Arrays.asList("name", "description"))))
        bad("Unsupported project variant roster fields");
      parsed.add(
          ProjectCodec.map(
              "name",
              ProjectCodec.str(row, "name"),
              "description",
              ProjectCodec.str(row, "description")));
    }
    if (!roster(p).equals(parsed)) bad("Project and board native variant rosters disagree");
  }

  static void mechanical(SExpression.Node fp) {
    if (!fp.children("variant").isEmpty()) bad("Mechanical holes cannot carry assembly variants");
    for (SExpression.Node field : fp.children("property")) {
      String name = field.atom(1);
      if (!name.equals("Reference")
          && !name.equals("Value")
          && !name.equals("Footprint")
          && !(name.equals("Datasheet") && field.atom(2).isEmpty()))
        bad("Mechanical hole assembly property is unsupported: " + name);
    }
    SExpression.Node attr = fp.optional("attr");
    if (attr != null && attr.hasAtom("dnp")) bad("Mechanical holes cannot be marked DNP");
  }

  private static AssemblyVariant find(Project p, String name) {
    for (AssemblyVariant v : p.variants) if (v.name.equals(name)) return v;
    return null;
  }

  private static void add(Project p, AssemblyVariant v) {
    if (p.variants.size() >= Assembly.MAX_VARIANTS)
      bad("Native assembly variant resource limit exceeded");
    p.variants.add(v);
  }

  private static String text(SExpression.Node n) {
    if (n.items.size() != 2) bad("Malformed native assembly field: " + n.name());
    return n.atom(1);
  }

  private static boolean bool(SExpression.Node n) {
    String v = text(n);
    if (!v.equals("yes") && !v.equals("no")) bad("Native assembly boolean must be yes or no");
    return v.equals("yes");
  }

  private static void check(SExpression.Node n, String... allowed) {
    Set<String> names = new HashSet<>(Arrays.asList(allowed));
    for (int i = 1; i < n.items.size(); i++) {
      Object item = n.items.get(i);
      if (!(item instanceof SExpression.Node)) bad("Malformed native assembly record: " + n.name());
      SExpression.Node child = (SExpression.Node) item;
      if (!names.contains(child.name())) bad("Unsupported native assembly field: " + child.name());
    }
  }

  private static void set(Component c, String name, String value) {
    switch (name) {
      case MANUFACTURER:
        c.manufacturer = value;
        break;
      case MPN:
        c.mpn = value;
        break;
      case SUPPLIER:
        c.supplier = value;
        break;
      case SUPPLIER_PART:
        c.supplierPartNumber = value;
        break;
      case NOTES:
        c.assemblyNotes = value;
        break;
      default:
        bad("Unsupported native footprint property: " + name);
    }
  }

  private static void set(AssemblyOverride o, String name, String value) {
    switch (name) {
      case "Value":
        o.value = value;
        break;
      case MANUFACTURER:
        o.manufacturer = value;
        break;
      case MPN:
        o.mpn = value;
        break;
      case SUPPLIER:
        o.supplier = value;
        break;
      case SUPPLIER_PART:
        o.supplierPartNumber = value;
        break;
      case NOTES:
        o.notes = value;
        break;
      default:
        bad("Unsupported native assembly override property: " + name);
    }
  }

  private static void bad(String reason) {
    throw new IllegalArgumentException(reason);
  }
}
