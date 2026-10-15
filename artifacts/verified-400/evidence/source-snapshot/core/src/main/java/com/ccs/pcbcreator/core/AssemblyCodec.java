package com.ccs.pcbcreator.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Optional v1 assembly extension. Missing fields inherit; explicit null and wrong types fail. */
final class AssemblyCodec {
    private AssemblyCodec() {}

    static void write(Map<String, Object> root, Project p) {
        if (p.variants.isEmpty()) return;
        List<Object> variants = new ArrayList<>();
        for (AssemblyVariant v : p.variants) {
            Map<String, Object> rows = new LinkedHashMap<>();
            for (Map.Entry<String, AssemblyOverride> entry : v.overrides.entrySet()) {
                AssemblyOverride o = entry.getValue();
                Map<String, Object> row = new LinkedHashMap<>();
                if (o.fitted != null) row.put("fitted", o.fitted);
                put(row, "value", o.value);
                put(row, "manufacturer", o.manufacturer);
                put(row, "mpn", o.mpn);
                put(row, "supplier", o.supplier);
                put(row, "supplierPartNumber", o.supplierPartNumber);
                put(row, "notes", o.notes);
                rows.put(entry.getKey(), row);
            }
            variants.add(
                    ProjectCodec.map(
                            "id",
                            v.id,
                            "name",
                            v.name,
                            "description",
                            v.description,
                            "overrides",
                            rows));
        }
        root.put("assemblyVariants", variants);
    }

    static void read(Map<String, Object> root, Project p) {
        if (!root.containsKey("assemblyVariants")) return;
        int rowCount = 0;
        for (Object value : ProjectCodec.list(root, "assemblyVariants", Assembly.MAX_VARIANTS)) {
            Map<String, Object> data = ProjectCodec.object(value, "assembly variant");
            AssemblyVariant v = new AssemblyVariant();
            v.id = ProjectCodec.str(data, "id");
            v.name = ProjectCodec.str(data, "name");
            v.description = ProjectCodec.str(data, "description");
            Map<String, Object> rows =
                    ProjectCodec.object(
                            ProjectCodec.required(data, "overrides"), "assembly overrides");
            if (rows.size() > ProjectValidator.MAX_COMPONENTS
                    || rowCount + rows.size() > ProjectValidator.MAX_OBJECTS)
                throw new IllegalArgumentException("Too many assembly override rows");
            rowCount += rows.size();
            for (Map.Entry<String, Object> entry : rows.entrySet()) {
                Map<String, Object> row =
                        ProjectCodec.object(entry.getValue(), "assembly override");
                for (String key : row.keySet())
                    if (!allowed(key))
                        throw new IllegalArgumentException(
                                "Unsupported assembly override field: " + key);
                AssemblyOverride o = new AssemblyOverride();
                if (row.containsKey("fitted")) o.fitted = ProjectCodec.bool(row, "fitted");
                o.value = optional(row, "value");
                o.manufacturer = optional(row, "manufacturer");
                o.mpn = optional(row, "mpn");
                o.supplier = optional(row, "supplier");
                o.supplierPartNumber = optional(row, "supplierPartNumber");
                o.notes = optional(row, "notes");
                v.overrides.put(entry.getKey(), o);
            }
            p.variants.add(v);
        }
    }

    static void writeComponent(Map<String, Object> row, Component c) {
        if (!c.fitted) row.put("fitted", false);
        if (!c.manufacturer.isEmpty()) row.put("manufacturer", c.manufacturer);
        if (!c.mpn.isEmpty()) row.put("mpn", c.mpn);
        if (!c.supplier.isEmpty()) row.put("supplier", c.supplier);
        if (!c.supplierPartNumber.isEmpty()) row.put("supplierPartNumber", c.supplierPartNumber);
        if (!c.assemblyNotes.isEmpty()) row.put("assemblyNotes", c.assemblyNotes);
    }

    static void readComponent(Map<String, Object> row, Component c) {
        if (row.containsKey("fitted")) c.fitted = ProjectCodec.bool(row, "fitted");
        c.manufacturer = fallback(optional(row, "manufacturer"));
        c.mpn = fallback(optional(row, "mpn"));
        c.supplier = fallback(optional(row, "supplier"));
        c.supplierPartNumber = fallback(optional(row, "supplierPartNumber"));
        c.assemblyNotes = fallback(optional(row, "assemblyNotes"));
    }

    private static String optional(Map<String, Object> row, String key) {
        return row.containsKey(key) ? ProjectCodec.str(row, key) : null;
    }

    private static boolean allowed(String key) {
        return key.equals("fitted")
                || key.equals("value")
                || key.equals("manufacturer")
                || key.equals("mpn")
                || key.equals("supplier")
                || key.equals("supplierPartNumber")
                || key.equals("notes");
    }

    private static String fallback(String value) {
        return value == null ? "" : value;
    }

    private static void put(Map<String, Object> map, String key, String value) {
        if (value != null) map.put(key, value);
    }
}
