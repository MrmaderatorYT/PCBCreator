package com.ccs.pcbcreator.core;

import java.util.*;

/** Structural validation of immutable, project-embedded user symbols and footprints. */
public final class PartValidator {
    public static final int MAX_PARTS = 128, MAX_PINS = 128;
    private static final Set<String> ELECTRICAL_TYPES = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            "input", "output", "bidirectional", "tri_state", "passive", "free", "unspecified",
            "power_in", "power_out", "open_collector", "open_emitter", "no_connect")));

    private PartValidator() {}

    /** The supported KiCad/ERC pin types; the returned set cannot be mutated. */
    public static Set<String> electricalTypes() { return ELECTRICAL_TYPES; }

    /** Reject invalid geometry, mismatched terminals, and built-in shadowing. */
    public static void validate(Part part) {
        if (part == null) bad("Missing custom part");
        if (part.id == null || !part.id.matches("custom_[A-Za-z0-9_-]{1,121}"))
            bad("Custom part ID must start with custom_ and contain at most 128 safe characters");
        if (Library.get(part.id) != null) bad("Custom parts cannot replace built-in definitions");
        text(part.name, "part name", 256, false);
        text(part.category, "part category", 64, false);
        if (part.prefix == null || !part.prefix.matches("[A-Za-z][A-Za-z0-9]{0,15}")) bad("Invalid reference prefix");
        text(part.defaultValue, "default value", 512, true);
        range(part.width, .01, 1000, "body width"); range(part.height, .01, 1000, "body height");
        if (part.pins.isEmpty() || part.pins.size() > MAX_PINS || part.pads.size() != part.pins.size())
            bad("Custom parts need 1..128 matching pins and pads");
        Set<String> pins = new HashSet<>(), pads = new HashSet<>();
        for (Pin pin : part.pins) {
            if (pin == null) bad("Null custom symbol pin");
            terminal(pin.number, pins, "pin"); text(pin.name, "pin name", 128, true);
            if (!ELECTRICAL_TYPES.contains(pin.type)) bad("Unsupported electrical pin type: " + pin.type);
            coordinate(pin.x); coordinate(pin.y);
        }
        for (Pad pad : part.pads) {
            if (pad == null) bad("Null custom footprint pad");
            terminal(pad.number, pads, "pad"); coordinate(pad.x); coordinate(pad.y);
            range(pad.width, .01, 1000, "pad width"); range(pad.height, .01, 1000, "pad height");
            range(pad.drill, 0, 1000, "pad drill");
            if (pad.drill >= Math.min(pad.width, pad.height)) bad("Pad drill must be smaller than both copper dimensions");
        }
        if (!pins.equals(pads)) bad("Symbol pin numbers must exactly match footprint pad numbers");
    }

    /** A project validates all definitions before resolving any component reference. */
    static void validateAll(List<Part> parts) {
        if (parts.size() > MAX_PARTS) bad("Too many custom parts (maximum 128)");
        Set<String> identifiers = new HashSet<>();
        for (Part part : parts) {
            validate(part);
            if (!identifiers.add(part.id)) bad("Duplicate custom part ID: " + part.id);
        }
    }

    private static void terminal(String number, Set<String> used, String type) {
        if (number == null || !number.matches("[A-Za-z0-9_+.\\-]{1,32}")) bad("Invalid " + type + " number");
        if (!used.add(number)) bad("Duplicate " + type + " number: " + number);
    }
    private static void coordinate(double value) { range(value, -1000, 1000, "relative coordinate"); }
    private static void range(double value, double minimum, double maximum, String name) {
        if (!Double.isFinite(value) || value < minimum || value > maximum) bad("Invalid " + name + ": " + value);
    }
    private static void text(String value, String name, int limit, boolean allowEmpty) {
        if (value == null || value.length() > limit || !allowEmpty && value.trim().isEmpty()) bad("Invalid " + name);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 32 && c != '\n' && c != '\t') bad("Invalid control character in " + name);
            if (Character.isHighSurrogate(c)) {
                if (++i >= value.length() || !Character.isLowSurrogate(value.charAt(i))) bad("Invalid Unicode in " + name);
            } else if (Character.isLowSurrogate(c)) bad("Invalid Unicode in " + name);
        }
    }
    private static void bad(String message) { throw new IllegalArgumentException(message); }
}
