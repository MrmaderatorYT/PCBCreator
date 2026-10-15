package com.ccs.pcbcreator.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Variant-resolved assembly outputs over unchanged board coordinates. The BOM explicitly includes
 * DNP rows; pick-and-place includes only fitted components. Every output identifies the selection.
 */
public final class AssemblyExporter {
    private AssemblyExporter() {}

    public static String bom(Project p, String variantId) {
        return bom(Assembly.resolve(p, variantId));
    }

    public static String placement(Project p, String variantId) {
        return placement(Assembly.resolve(p, variantId), p.boardHeight);
    }

    public static Map<String, String> files(Project source, String variantId) {
        ProjectValidator.validate(source);
        Project p = source.copy();
        Assembly.Snapshot snapshot = Assembly.resolve(p, variantId);
        Map<String, String> result = new LinkedHashMap<>();
        result.put("BOM.csv", bom(snapshot));
        result.put("placement.csv", placement(snapshot, p.boardHeight));
        result.put("assembly-manifest.json", manifest(snapshot));
        result.put("assembly-top.svg", AssemblyDrawing.render(p, snapshot, false));
        result.put("assembly-bottom.svg", AssemblyDrawing.render(p, snapshot, true));
        result.put(
                "README.txt",
                "Assembly: "
                        + snapshot.variantName
                        + "\n"
                        + "BOM.csv marks every row FITTED or DNP. Quantity is the number of"
                        + " references in that row; DNP components are not fitted or placed."
                        + " References is a readable display; ReferenceListJSON is the exact"
                        + " ordered array of authored references, including whitespace and"
                        + " punctuation. Machine consumers must use that array."
                        + " Procurement groups include value, footprint, manufacturer, manufacturer"
                        + " part number, supplier, supplier part number and notes.\n"
                        + "placement.csv contains fitted components only. Coordinates are"
                        + " millimetres from the board field's bottom-left origin, viewed from the"
                        + " top; rotation is counter-clockwise. The Side column is explicit."
                        + " Confirm the assembler's bottom-side rotation convention.\n"
                        + "Assembly selection never removes physical pads, drilled holes or copper."
                        + " Alternate procurement parts share the authored footprint and terminal"
                        + " map; vendor package and pin compatibility require engineering"
                        + " qualification.\n"
                        + "assembly-top.svg and assembly-bottom.svg show actual pads and pin-1"
                        + " marks for components mounted on that side, drilled openings and the"
                        + " finished board/milling contours. Bottom viewing mirrors X while keeping"
                        + " text readable. DNP parts retain their physical pads and carry red"
                        + " crosses. These are placement drawings, not package courtyards or body"
                        + " models.\n");
        return Collections.unmodifiableMap(result);
    }

    private static String bom(Assembly.Snapshot snapshot) {
        Map<List<String>, List<Assembly.Item>> groups =
                new TreeMap<>(
                        (a, b) -> {
                            for (int i = 0; i < a.size(); i++) {
                                int order = a.get(i).compareTo(b.get(i));
                                if (order != 0) return order;
                            }
                            return 0;
                        });
        for (Assembly.Item item : snapshot.items) {
            List<String> key =
                    Arrays.asList(
                            item.libraryId,
                            item.value,
                            item.manufacturer,
                            item.mpn,
                            item.supplier,
                            item.supplierPartNumber,
                            item.notes,
                            item.fitted ? "FITTED" : "DNP");
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(item);
        }
        StringBuilder out =
                new StringBuilder(
                        "References,Value,Footprint,Description,Quantity,Manufacturer,MPN,Supplier,SupplierPartNumber,Fit,Notes,Variant,ReferenceListJSON\r\n");
        for (List<Assembly.Item> group : groups.values()) {
            Assembly.Item item = group.get(0);
            List<String> references = new ArrayList<>();
            for (Assembly.Item member : group) references.add(member.reference);
            row(
                    out,
                    String.join(" ", references),
                    item.value,
                    item.libraryId,
                    item.description,
                    Integer.toString(group.size()),
                    item.manufacturer,
                    item.mpn,
                    item.supplier,
                    item.supplierPartNumber,
                    item.fitted ? "FITTED" : "DNP",
                    item.notes,
                    snapshot.variantName,
                    Json.write(references));
        }
        return out.toString();
    }

    private static String placement(Assembly.Snapshot snapshot, double height) {
        StringBuilder out =
                new StringBuilder(
                        "Reference,Value,Footprint,X_mm,Y_mm,Rotation_deg,Side,Manufacturer,MPN,Variant\r\n");
        for (Assembly.Item item : snapshot.items)
            if (item.fitted) {
                row(
                        out,
                        item.reference,
                        item.value,
                        item.libraryId,
                        decimal(item.x),
                        decimal(height - item.y),
                        decimal((-item.rotation % 360 + 360) % 360),
                        item.bottom ? "Bottom" : "Top",
                        item.manufacturer,
                        item.mpn,
                        snapshot.variantName);
            }
        return out.toString();
    }

    private static String manifest(Assembly.Snapshot snapshot) {
        List<Object> components = new ArrayList<>();
        for (Assembly.Item item : snapshot.items)
            components.add(
                    ProjectCodec.map(
                            "componentId",
                            item.componentId,
                            "reference",
                            item.reference,
                            "fitted",
                            item.fitted,
                            "value",
                            item.value,
                            "footprint",
                            item.libraryId,
                            "manufacturer",
                            item.manufacturer,
                            "mpn",
                            item.mpn,
                            "supplier",
                            item.supplier,
                            "supplierPartNumber",
                            item.supplierPartNumber,
                            "notes",
                            item.notes));
        return Json.write(
                ProjectCodec.map(
                        "format",
                        "pcbcreator-assembly",
                        "version",
                        1,
                        "projectId",
                        snapshot.projectId,
                        "projectName",
                        snapshot.projectName,
                        "variantId",
                        snapshot.variantId,
                        "variantName",
                        snapshot.variantName,
                        "description",
                        snapshot.description,
                        "components",
                        components));
    }

    private static String decimal(double value) {
        return String.format(Locale.ROOT, "%.6f", value == 0 ? 0 : value);
    }

    private static void row(StringBuilder out, String... values) {
        for (int i = 0; i < values.length; i++) {
            if (i > 0) out.append(',');
            out.append(csv(values[i]));
        }
        out.append("\r\n");
    }

    /** Quotes text and protects spreadsheet interpretation even after leading whitespace. */
    private static String csv(String value) {
        int significant = 0;
        while (significant < value.length() && Character.isWhitespace(value.charAt(significant)))
            significant++;
        if (!value.isEmpty()
                && ("=+-@\t\r\n".indexOf(value.charAt(0)) >= 0
                        || significant < value.length()
                                && "=+-@".indexOf(value.charAt(significant)) >= 0))
            value = "'" + value;
        return '"' + value.replace("\"", "\"\"") + '"';
    }
}
