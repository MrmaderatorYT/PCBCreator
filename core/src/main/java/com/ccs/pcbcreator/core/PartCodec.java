package com.ccs.pcbcreator.core;

import java.util.*;

/** Portable, data-only v1 user library format, shared by standalone parts and embedded projects. */
public final class PartCodec {
    private PartCodec() {}

    public static String encode(Part part) {
        return Json.write(ProjectCodec.map("version", 1, "part", toObject(part)));
    }

    public static Part decode(String json) {
        Map<String, Object> root = ProjectCodec.object(Json.parse(json), "part document");
        if (ProjectCodec.integer(root, "version") != 1) throw new IllegalArgumentException("Unsupported part version");
        return fromObject(ProjectCodec.required(root, "part"));
    }

    static Map<String, Object> toObject(Part part) {
        PartValidator.validate(part);
        List<Object> pins = new ArrayList<>(), pads = new ArrayList<>();
        for (Pin pin : part.pins) pins.add(ProjectCodec.map("number", pin.number, "name", pin.name,
                "type", pin.type, "x", pin.x, "y", pin.y));
        for (Pad pad : part.pads) pads.add(ProjectCodec.map("number", pad.number, "x", pad.x, "y", pad.y,
                "width", pad.width, "height", pad.height, "drill", pad.drill, "round", pad.round));
        return ProjectCodec.map("id", part.id, "name", part.name, "category", part.category,
                "prefix", part.prefix, "defaultValue", part.defaultValue, "width", part.width,
                "height", part.height, "pins", pins, "pads", pads);
    }

    static Part fromObject(Object value) {
        Map<String, Object> part = ProjectCodec.object(value, "custom part");
        List<Pin> pins = new ArrayList<>(); List<Pad> pads = new ArrayList<>();
        for (Object object : ProjectCodec.list(part, "pins", PartValidator.MAX_PINS)) {
            Map<String, Object> pin = ProjectCodec.object(object, "symbol pin");
            pins.add(new Pin(ProjectCodec.str(pin, "number"), ProjectCodec.str(pin, "name"),
                    ProjectCodec.str(pin, "type"), ProjectCodec.num(pin, "x"), ProjectCodec.num(pin, "y")));
        }
        for (Object object : ProjectCodec.list(part, "pads", PartValidator.MAX_PINS)) {
            Map<String, Object> pad = ProjectCodec.object(object, "footprint pad");
            pads.add(new Pad(ProjectCodec.str(pad, "number"), ProjectCodec.num(pad, "x"), ProjectCodec.num(pad, "y"),
                    ProjectCodec.num(pad, "width"), ProjectCodec.num(pad, "height"), ProjectCodec.num(pad, "drill"),
                    ProjectCodec.bool(pad, "round")));
        }
        Part result = new Part(ProjectCodec.str(part, "id"), ProjectCodec.str(part, "name"),
                ProjectCodec.str(part, "category"), ProjectCodec.str(part, "prefix"), ProjectCodec.str(part, "defaultValue"),
                ProjectCodec.num(part, "width"), ProjectCodec.num(part, "height"), pins, pads);
        PartValidator.validate(result);
        return result;
    }
}
