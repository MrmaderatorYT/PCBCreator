package com.ccs.pcbcreator.core;

import java.util.*;

/** Copper identity is stable; physical order is Top, inner IDs 2..31, Bottom (ID 1). */
public final class Layers {
    public static final int MAX_COPPER = 32;

    private Layers() {}

    public static Snapshot of(Project p) {
        int count = p.copperLayers;
        if (count < 2 || count > MAX_COPPER || (count & 1) != 0)
            bad("Copper layer count must be even and 2..32");
        List<Integer> order = new ArrayList<>();
        order.add(0);
        for (int id = 2; id < count; id++) order.add(id);
        order.add(1);
        if (p.stackup == null) {
            if (count != 2) bad("Multilayer board needs an explicit physical stack");
            return new Snapshot(order, 1.6);
        }
        LayerStack s = p.stackup;
        if (s.copper.size() != count || s.dielectric.size() != count - 1)
            bad("Physical stack count does not match copper layers");
        Set<String> names = new HashSet<>();
        double thickness = 0;
        for (int i = 0; i < count; i++) {
            CopperLayer c = s.copper.get(i);
            if (c == null || c.id != order.get(i))
                bad("Copper stack must preserve stable physical layer order");
            name(c.name, "copper layer name", 64);
            if (!names.add(c.name)) bad("Duplicate copper layer name");
            range(c.thickness, .001, 1, "copper thickness");
            thickness += c.thickness;
        }
        for (DielectricLayer d : s.dielectric) {
            if (d == null || d.type == null) bad("Missing dielectric type");
            name(d.material, "dielectric material", 64);
            range(d.thickness, .001, 10, "dielectric thickness");
            range(d.epsilonR, 1, 30, "dielectric relative permittivity");
            range(d.lossTangent, 0, 1, "dielectric loss tangent");
            thickness += d.thickness;
        }
        range(thickness, .1, 20, "physical board thickness");
        return new Snapshot(order, thickness);
    }

    /** Validate detached stack before replacing it; removal never renumbers existing copper. */
    public static void setStack(Project p, LayerStack stack) {
        if (stack == null)
            throw new IllegalArgumentException(
                    "Use an explicit two-layer nominal stack to reset thickness");
        Project candidate = p.copy();
        candidate.stackup = stack.copy();
        candidate.copperLayers = stack.copper.size();
        ProjectValidator.validate(candidate);
        p.stackup = candidate.stackup;
        p.copperLayers = candidate.copperLayers;
    }

    public static boolean outer(int id) {
        return id == 0 || id == 1;
    }

    public static String nativeName(int id) {
        if (id == 0) return "F.Cu";
        if (id == 1) return "B.Cu";
        if (id >= 2 && id < MAX_COPPER) return "In" + (id - 1) + ".Cu";
        bad("Unknown copper layer identity");
        return "";
    }

    public static int nativeId(String name) {
        if ("F.Cu".equals(name)) return 0;
        if ("B.Cu".equals(name)) return 1;
        if (name != null && name.matches("In([1-9]|[12][0-9]|30)\\.Cu"))
            return Integer.parseInt(name.substring(2, name.length() - 3)) + 1;
        bad("Unsupported copper layer: " + name);
        return -1;
    }

    public static final class Snapshot {
        public final List<Integer> physicalOrder;
        public final double thickness;

        private Snapshot(List<Integer> order, double thickness) {
            physicalOrder = Collections.unmodifiableList(order);
            this.thickness = thickness;
        }

        public boolean active(int id) {
            return id >= 0 && id < physicalOrder.size();
        }

        public void require(int id) {
            if (!active(id)) bad("Inactive copper layer: " + id);
        }

        public int physicalOrdinal(int id) {
            require(id);
            return id == 0 ? 1 : id == 1 ? physicalOrder.size() : id;
        }
    }

    private static void name(String value, String field, int max) {
        if (value == null || value.trim().isEmpty() || value.length() > max)
            bad("Invalid " + field);
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch < 32) bad("Invalid " + field);
            if (Character.isHighSurrogate(ch)) {
                if (++i >= value.length() || !Character.isLowSurrogate(value.charAt(i)))
                    bad("Invalid Unicode in " + field);
            } else if (Character.isLowSurrogate(ch)) bad("Invalid Unicode in " + field);
        }
    }

    private static void range(double d, double min, double max, String field) {
        if (!Double.isFinite(d) || d < min || d > max) bad("Invalid " + field);
    }

    private static void bad(String message) {
        throw new IllegalArgumentException(message);
    }
}
