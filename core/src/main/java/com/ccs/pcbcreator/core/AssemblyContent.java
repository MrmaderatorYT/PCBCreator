package com.ccs.pcbcreator.core;

import java.util.Map;
import java.util.Objects;

/** Exact assembly content and conservative persistence/history accounting; no hash equality. */
final class AssemblyContent {
    private AssemblyContent() {}

    static boolean same(Project a, Project b) {
        if (a.variants.size() != b.variants.size()) return false;
        for (int i = 0; i < a.components.size(); i++) {
            Component x = a.components.get(i), y = b.components.get(i);
            if (x.fitted != y.fitted
                    || !eq(x.manufacturer, y.manufacturer)
                    || !eq(x.mpn, y.mpn)
                    || !eq(x.supplier, y.supplier)
                    || !eq(x.supplierPartNumber, y.supplierPartNumber)
                    || !eq(x.assemblyNotes, y.assemblyNotes)) return false;
        }
        for (int i = 0; i < a.variants.size(); i++) {
            AssemblyVariant x = a.variants.get(i), y = b.variants.get(i);
            if (!eq(x.id, y.id)
                    || !eq(x.name, y.name)
                    || !eq(x.description, y.description)
                    || x.overrides.size() != y.overrides.size()) return false;
            for (Map.Entry<String, AssemblyOverride> entry : x.overrides.entrySet()) {
                AssemblyOverride u = entry.getValue(), v = y.overrides.get(entry.getKey());
                if (v == null
                        || !eq(u.fitted, v.fitted)
                        || !eq(u.value, v.value)
                        || !eq(u.manufacturer, v.manufacturer)
                        || !eq(u.mpn, v.mpn)
                        || !eq(u.supplier, v.supplier)
                        || !eq(u.supplierPartNumber, v.supplierPartNumber)
                        || !eq(u.notes, v.notes)) return false;
            }
        }
        return true;
    }

    static long heapBytes(Project p) {
        long bytes = 80 + 16L * p.variants.size();
        for (Component c : p.components)
            bytes +=
                    48
                            + str(c.manufacturer)
                            + str(c.mpn)
                            + str(c.supplier)
                            + str(c.supplierPartNumber)
                            + str(c.assemblyNotes);
        for (AssemblyVariant v : p.variants) {
            bytes += 192 + str(v.id) + str(v.name) + str(v.description);
            for (Map.Entry<String, AssemblyOverride> entry : v.overrides.entrySet()) {
                AssemblyOverride o = entry.getValue();
                bytes +=
                        256
                                + str(entry.getKey())
                                + str(o.value)
                                + str(o.manufacturer)
                                + str(o.mpn)
                                + str(o.supplier)
                                + str(o.supplierPartNumber)
                                + str(o.notes);
            }
        }
        return bytes;
    }

    static long serializedBytes(Project p) {
        long bytes = 64;
        for (Component c : p.components)
            bytes +=
                    128
                            + esc(c.manufacturer)
                            + esc(c.mpn)
                            + esc(c.supplier)
                            + esc(c.supplierPartNumber)
                            + esc(c.assemblyNotes);
        for (AssemblyVariant v : p.variants) {
            bytes += 1024 + esc(v.id) + esc(v.name) + esc(v.description);
            for (Map.Entry<String, AssemblyOverride> entry : v.overrides.entrySet()) {
                AssemblyOverride o = entry.getValue();
                bytes +=
                        1024
                                + esc(entry.getKey())
                                + esc(o.value)
                                + esc(o.manufacturer)
                                + esc(o.mpn)
                                + esc(o.supplier)
                                + esc(o.supplierPartNumber)
                                + esc(o.notes);
            }
        }
        return bytes;
    }

    private static long str(String value) {
        return ProjectContent.stringBytes(value);
    }

    private static long esc(String value) {
        return value == null ? 0 : 6L * value.length();
    }

    private static boolean eq(Object x, Object y) {
        return Objects.equals(x, y);
    }
}
