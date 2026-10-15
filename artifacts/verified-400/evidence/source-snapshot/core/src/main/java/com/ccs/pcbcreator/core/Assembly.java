package com.ccs.pcbcreator.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Resolves a selected assembly as a detached immutable projection. Assembly selection is workspace
 * state; it is never a geometry edit. DNP pads, holes, logical terminals and copper remain
 * physical.
 */
public final class Assembly {
    public static final int MAX_VARIANTS = 64;

    private Assembly() {}

    public static final class Item {
        public final String componentId, reference, libraryId, description, value;
        public final String manufacturer, mpn, supplier, supplierPartNumber, notes;
        public final boolean fitted, bottom;
        public final double x, y, rotation;

        private Item(Component c, Part part, AssemblyOverride o) {
            componentId = c.id;
            reference = c.reference;
            libraryId = c.libraryId;
            description = part.name;
            value = inherited(o == null ? null : o.value, c.value);
            manufacturer = inherited(o == null ? null : o.manufacturer, c.manufacturer);
            mpn = inherited(o == null ? null : o.mpn, c.mpn);
            supplier = inherited(o == null ? null : o.supplier, c.supplier);
            supplierPartNumber =
                    inherited(o == null ? null : o.supplierPartNumber, c.supplierPartNumber);
            notes = inherited(o == null ? null : o.notes, c.assemblyNotes);
            fitted = o != null && o.fitted != null ? o.fitted : c.fitted;
            bottom = c.bottom;
            x = c.x;
            y = c.y;
            rotation = c.rotation;
        }
    }

    public static final class Snapshot {
        public final String projectId, projectName, variantId, variantName, description;
        public final List<Item> items;

        private Snapshot(Project p, AssemblyVariant variant) {
            projectId = p.id;
            projectName = p.name;
            variantId = variant == null ? "" : variant.id;
            variantName = variant == null ? "Base assembly" : variant.name;
            description = variant == null ? "" : variant.description;
            List<Item> result = new ArrayList<>();
            for (Component c : p.components) {
                result.add(
                        new Item(
                                c,
                                p.part(c.libraryId),
                                variant == null ? null : variant.overrides.get(c.id)));
            }
            result.sort((a, b) -> a.reference.compareTo(b.reference));
            items = Collections.unmodifiableList(result);
        }
    }

    /** Empty ID chooses the authored base assembly. An unknown ID never falls back silently. */
    public static Snapshot resolve(Project p, String variantId) {
        ProjectValidator.validate(p);
        if (variantId == null) fail("Missing assembly variant selection");
        AssemblyVariant selected = null;
        if (!variantId.isEmpty()) {
            for (AssemblyVariant variant : p.variants)
                if (variant.id.equals(variantId)) selected = variant;
            if (selected == null) fail("Unknown assembly variant: " + variantId);
        }
        return new Snapshot(p, selected);
    }

    /**
     * Applies only effective fit/value data to a simulation copy; connections stay physically
     * intact.
     */
    public static Project simulationProject(Project p, String variantId) {
        Snapshot snapshot = resolve(p, variantId);
        Project candidate = p.copy();
        Map<String, Component> components = new HashMap<>();
        for (Component c : candidate.components) components.put(c.id, c);
        for (Item item : snapshot.items) {
            Component c = components.get(item.componentId);
            c.fitted = item.fitted;
            c.value = item.value;
        }
        return candidate;
    }

    /** A component deletion clears its authored variant rows in the same document transaction. */
    public static void removeComponent(Project p, String componentId) {
        for (AssemblyVariant variant : p.variants) variant.overrides.remove(componentId);
    }

    /** Copy every explicit assembly choice when the editor duplicates a placed component. */
    public static void duplicateComponent(Project p, String originalId, String copyId) {
        if (originalId.equals(copyId)
                || p.component(originalId) == null
                || p.component(copyId) == null) fail("Invalid assembly duplicate identity");
        for (AssemblyVariant variant : p.variants) {
            AssemblyOverride original = variant.overrides.get(originalId);
            if (original != null) variant.overrides.put(copyId, original.copy());
        }
    }

    static void validate(Project p, Set<String> ids) {
        if (p.variants.size() > MAX_VARIANTS) fail("At most 64 assembly variants are supported");
        int rows = 0;
        for (AssemblyVariant variant : p.variants) {
            if (variant == null) fail("Missing assembly variant");
            rows += variant.overrides.size();
            if (variant.overrides.size() > ProjectValidator.MAX_COMPONENTS
                    || rows > ProjectValidator.MAX_OBJECTS) fail("Too many assembly override rows");
        }
        Set<String> components = new HashSet<>(), names = new HashSet<>();
        names.add("base assembly");
        for (Component c : p.components) {
            components.add(c.id);
            text(c.manufacturer, "manufacturer", 256, true);
            text(c.mpn, "manufacturer part number", 256, true);
            text(c.supplier, "supplier", 256, true);
            text(c.supplierPartNumber, "supplier part number", 256, true);
            text(c.assemblyNotes, "assembly notes", 2048, true);
        }
        for (AssemblyVariant variant : p.variants) {
            if (variant == null
                    || variant.id == null
                    || !variant.id.matches("[A-Za-z0-9_.:-]{1,128}")
                    || !ids.add(variant.id)) fail("Invalid or duplicate assembly variant ID");
            text(variant.name, "variant name", 128, false);
            text(variant.description, "variant description", 2048, true);
            if (!names.add(variant.name.trim().toLowerCase(Locale.ROOT)))
                fail("Duplicate assembly variant name: " + variant.name);
            for (Map.Entry<String, AssemblyOverride> entry : variant.overrides.entrySet()) {
                if (!components.contains(entry.getKey()))
                    fail("Assembly override refers to missing component: " + entry.getKey());
                AssemblyOverride o = entry.getValue();
                if (o == null) fail("Missing assembly override");
                optional(o.value, "variant value", 512);
                optional(o.manufacturer, "variant manufacturer", 256);
                optional(o.mpn, "variant manufacturer part number", 256);
                optional(o.supplier, "variant supplier", 256);
                optional(o.supplierPartNumber, "variant supplier part number", 256);
                optional(o.notes, "variant assembly notes", 2048);
                if (o.fitted == null
                        && o.value == null
                        && o.manufacturer == null
                        && o.mpn == null
                        && o.supplier == null
                        && o.supplierPartNumber == null
                        && o.notes == null)
                    fail("Empty assembly override; remove its row to inherit all fields");
            }
        }
    }

    private static String inherited(String override, String base) {
        return override == null ? base : override;
    }

    private static void optional(String value, String field, int max) {
        if (value != null) text(value, field, max, true);
    }

    private static void text(String value, String field, int max, boolean empty) {
        if (value == null || value.length() > max || (!empty && value.trim().isEmpty()))
            fail("Invalid " + field);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 32 && c != '\n' && c != '\t') fail("Invalid control character in " + field);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(++i)))
                    fail("Invalid Unicode in " + field);
            } else if (Character.isLowSurrogate(c)) fail("Invalid Unicode in " + field);
        }
    }

    private static void fail(String reason) {
        throw new IllegalArgumentException(reason);
    }
}
