package com.ccs.pcbcreator.core;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Bounded SVG placement drawing from actual pads/material; it makes no package-courtyard claim. */
final class AssemblyDrawing {
    private static final int MAX_PADS = 100000, MAX_CHARACTERS = 4 * 1024 * 1024;

    private AssemblyDrawing() {}

    static String render(Project p, Assembly.Snapshot assembly, boolean bottom) {
        int pads = 0;
        for (Component c : p.components) {
            pads += p.part(c.libraryId).pads.size();
            if (pads > MAX_PADS)
                throw new IllegalArgumentException("Assembly drawing exceeds 100000 pads");
        }
        double[] bounds = drawingBounds(p, assembly, bottom);
        StringBuilder out =
                new StringBuilder("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"");
        out.append(f(bounds[0] - 5))
                .append(' ')
                .append(f(bounds[1] - 5))
                .append(' ')
                .append(f(bounds[2] - bounds[0] + 10))
                .append(' ')
                .append(f(bounds[3] - bounds[1] + 10))
                .append("\">\n");
        text(out, 0, -7, assembly.projectName + " · " + assembly.variantName, 2.2, "#111827");
        text(
                out,
                0,
                -3,
                bottom
                        ? "BOTTOM · viewed from bottom · DNP marked ×"
                        : "TOP · viewed from top · DNP marked ×",
                1.5,
                "#374151");
        out.append(
                "<path fill=\"#f3f4f6\" stroke=\"#111827\" stroke-width=\"0.15\""
                        + " fill-rule=\"evenodd\" d=\"");
        for (List<Point> contour : BoardGeometry.of(p).contours)
            path(out, contour, p.boardWidth, bottom);
        out.append("\"/>\n");
        for (Hole hole : p.holes)
            circle(out, x(hole.x, p.boardWidth, bottom), hole.y, hole.diameter / 2, "#ffffff");
        for (Via via : p.vias)
            circle(out, x(via.x, p.boardWidth, bottom), via.y, via.drill / 2, "#ffffff");
        Map<String, Component> components = new HashMap<>();
        for (Component c : p.components) {
            components.put(c.id, c);
            for (Pad pad : p.part(c.libraryId).pads)
                if (pad.drill > 0) {
                    Point centre = Geometry.padPosition(c, pad);
                    circle(
                            out,
                            x(centre.x, p.boardWidth, bottom),
                            centre.y,
                            pad.drill / 2,
                            "#ffffff");
                }
            check(out);
        }
        for (Assembly.Item item : assembly.items) {
            if (item.bottom != bottom) continue;
            Component c = components.get(item.componentId);
            Part part = p.part(item.libraryId);
            out.append("<g data-reference=\"")
                    .append(xml(item.reference))
                    .append("\" data-fit=\"")
                    .append(item.fitted ? "FITTED" : "DNP")
                    .append("\">\n");
            for (Pad pad : part.pads) {
                CopperGeometry.Shape shape = CopperGeometry.pad(c, pad, c.bottom ? 1 : 0, 0);
                String color = item.fitted ? "#64748b" : "#cbd5e1";
                if (shape.polygon != null) {
                    out.append("<path fill=\"").append(color).append("\" d=\"");
                    path(out, shape.polygon, p.boardWidth, bottom);
                    out.append("\"/>\n");
                } else if (shape.a.distance(shape.b) < 1e-12) {
                    circle(out, x(shape.a.x, p.boardWidth, bottom), shape.a.y, shape.radius, color);
                } else {
                    out.append("<line stroke=\"")
                            .append(color)
                            .append("\" stroke-linecap=\"round\" stroke-width=\"")
                            .append(f(2 * shape.radius))
                            .append("\" x1=\"")
                            .append(f(x(shape.a.x, p.boardWidth, bottom)))
                            .append("\" y1=\"")
                            .append(f(shape.a.y))
                            .append("\" x2=\"")
                            .append(f(x(shape.b.x, p.boardWidth, bottom)))
                            .append("\" y2=\"")
                            .append(f(shape.b.y))
                            .append("\"/>\n");
                }
                if (pad.drill > 0) {
                    Point at = Geometry.padPosition(c, pad);
                    circle(out, x(at.x, p.boardWidth, bottom), at.y, pad.drill / 2, "#ffffff");
                }
                check(out);
            }
            double cx = x(item.x, p.boardWidth, bottom);
            if (!item.fitted) {
                out.append("<path fill=\"none\" stroke=\"#b91c1c\" stroke-width=\"0.3\" d=\"M")
                        .append(f(cx - 2))
                        .append(' ')
                        .append(f(item.y - 2))
                        .append(" L")
                        .append(f(cx + 2))
                        .append(' ')
                        .append(f(item.y + 2))
                        .append(" M")
                        .append(f(cx - 2))
                        .append(' ')
                        .append(f(item.y + 2))
                        .append(" L")
                        .append(f(cx + 2))
                        .append(' ')
                        .append(f(item.y - 2))
                        .append("\"/>\n");
            }
            text(
                    out,
                    cx + 1,
                    item.y - 1,
                    item.reference + (item.fitted ? "" : " · DNP"),
                    1.6,
                    item.fitted ? "#111827" : "#b91c1c");
            text(out, cx + 1, item.y + 1, item.value, 1.2, "#374151");
            Pad first = part.pad("1");
            if (first != null) {
                Point at = Geometry.padPosition(c, first);
                circle(out, x(at.x, p.boardWidth, bottom), at.y, .2, "#b91c1c");
            }
            out.append("</g>\n");
            check(out);
        }
        return out.append("</svg>\n").toString();
    }

    private static void path(StringBuilder out, List<Point> points, double width, boolean bottom) {
        for (int i = 0; i < points.size(); i++) {
            Point point = points.get(i);
            out.append(i == 0 ? 'M' : 'L')
                    .append(f(x(point.x, width, bottom)))
                    .append(' ')
                    .append(f(point.y))
                    .append(' ');
        }
        out.append("Z ");
    }

    private static void circle(StringBuilder out, double x, double y, double radius, String color) {
        out.append("<circle cx=\"")
                .append(f(x))
                .append("\" cy=\"")
                .append(f(y))
                .append("\" r=\"")
                .append(f(radius))
                .append("\" fill=\"")
                .append(color)
                .append("\"/>\n");
    }

    private static void text(
            StringBuilder out, double x, double y, String label, double size, String color) {
        out.append("<text x=\"")
                .append(f(x))
                .append("\" y=\"")
                .append(f(y))
                .append("\" font-family=\"monospace\" font-size=\"")
                .append(f(size))
                .append("\" fill=\"")
                .append(color)
                .append("\" textLength=\"")
                .append(f(textWidth(label, size)))
                .append("\" lengthAdjust=\"spacingAndGlyphs\" xml:space=\"preserve\">")
                .append(xml(label))
                .append("</text>\n");
    }

    /** Draft components outside the board must remain visible rather than disappear from an SVG. */
    private static double[] drawingBounds(Project p, Assembly.Snapshot assembly, boolean bottom) {
        double[] b = {0, -9.2, p.boardWidth, p.boardHeight};
        include(
                b,
                0,
                -9.2,
                textWidth(assembly.projectName + " · " + assembly.variantName, 2.2),
                -7);
        String caption =
                bottom
                        ? "BOTTOM · viewed from bottom · DNP marked ×"
                        : "TOP · viewed from top · DNP marked ×";
        include(b, 0, -4.5, textWidth(caption, 1.5), -3);
        for (Hole hole : p.holes)
            include(
                    b,
                    x(hole.x, p.boardWidth, bottom) - hole.diameter / 2,
                    hole.y - hole.diameter / 2,
                    x(hole.x, p.boardWidth, bottom) + hole.diameter / 2,
                    hole.y + hole.diameter / 2);
        for (Via via : p.vias)
            include(
                    b,
                    x(via.x, p.boardWidth, bottom) - via.drill / 2,
                    via.y - via.drill / 2,
                    x(via.x, p.boardWidth, bottom) + via.drill / 2,
                    via.y + via.drill / 2);
        Map<String, Assembly.Item> items = new HashMap<>();
        for (Assembly.Item item : assembly.items) items.put(item.componentId, item);
        for (Component c : p.components) {
            if (Thread.currentThread().isInterrupted())
                throw new IllegalStateException("Assembly drawing cancelled");
            for (Pad pad : p.part(c.libraryId).pads) {
                if (c.bottom == bottom) {
                    CopperGeometry.Shape shape = CopperGeometry.pad(c, pad, c.bottom ? 1 : 0, 0);
                    if (shape.polygon != null)
                        for (Point at : shape.polygon)
                            include(
                                    b,
                                    x(at.x, p.boardWidth, bottom),
                                    at.y,
                                    x(at.x, p.boardWidth, bottom),
                                    at.y);
                    else {
                        double ax = x(shape.a.x, p.boardWidth, bottom),
                                bx = x(shape.b.x, p.boardWidth, bottom);
                        include(
                                b,
                                Math.min(ax, bx) - shape.radius,
                                Math.min(shape.a.y, shape.b.y) - shape.radius,
                                Math.max(ax, bx) + shape.radius,
                                Math.max(shape.a.y, shape.b.y) + shape.radius);
                    }
                }
                if (pad.drill > 0) {
                    Point at = Geometry.padPosition(c, pad);
                    include(
                            b,
                            x(at.x, p.boardWidth, bottom) - pad.drill / 2,
                            at.y - pad.drill / 2,
                            x(at.x, p.boardWidth, bottom) + pad.drill / 2,
                            at.y + pad.drill / 2);
                }
            }
            if (c.bottom != bottom) continue;
            Assembly.Item item = items.get(c.id);
            double cx = x(c.x, p.boardWidth, bottom);
            String reference = item.reference + (item.fitted ? "" : " · DNP");
            include(b, cx + 1, c.y - 2.6, cx + 1 + textWidth(reference, 1.6), c.y - 1);
            include(b, cx + 1, c.y - .2, cx + 1 + textWidth(item.value, 1.2), c.y + 1);
            if (!item.fitted) include(b, cx - 2.2, c.y - 2.2, cx + 2.2, c.y + 2.2);
        }
        return b;
    }

    private static double textWidth(String text, double size) {
        return Math.max(.01, text.codePointCount(0, text.length()) * .65 * size);
    }

    private static void include(double[] b, double x1, double y1, double x2, double y2) {
        b[0] = Math.min(b[0], x1);
        b[1] = Math.min(b[1], y1);
        b[2] = Math.max(b[2], x2);
        b[3] = Math.max(b[3], y2);
    }

    private static double x(double value, double width, boolean bottom) {
        return bottom ? width - value : value;
    }

    private static String f(double value) {
        return String.format(Locale.ROOT, "%.6f", value == 0 ? 0 : value);
    }

    private static String xml(String text) {
        StringBuilder escaped = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            int code = text.codePointAt(i);
            i += Character.charCount(code);
            if (!(code == 9
                    || code == 10
                    || code == 13
                    || code >= 32 && code <= 0xd7ff
                    || code >= 0xe000 && code <= 0xfffd
                    || code >= 0x10000 && code <= 0x10ffff))
                throw new IllegalArgumentException(
                        "Assembly SVG text contains an unsupported XML character U+"
                                + Integer.toHexString(code));
            switch (code) {
                case '&':
                    escaped.append("&amp;");
                    break;
                case '<':
                    escaped.append("&lt;");
                    break;
                case '>':
                    escaped.append("&gt;");
                    break;
                case '"':
                    escaped.append("&quot;");
                    break;
                case 9:
                    escaped.append("&#9;");
                    break;
                case 10:
                    escaped.append("&#10;");
                    break;
                case 13:
                    escaped.append("&#13;");
                    break;
                default:
                    escaped.appendCodePoint(code);
            }
        }
        return escaped.toString();
    }

    private static void check(StringBuilder out) {
        if (out.length() > MAX_CHARACTERS)
            throw new IllegalArgumentException(
                    "Assembly drawing exceeds the 4 Mi-character budget");
        if (Thread.currentThread().isInterrupted())
            throw new IllegalArgumentException("Assembly drawing cancelled");
    }
}
