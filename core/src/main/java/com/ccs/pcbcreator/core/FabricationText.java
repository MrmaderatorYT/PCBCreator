package com.ccs.pcbcreator.core;

import java.util.*;

/** Exact immutable engraving geometry for previews and hit testing in the common top-view board frame. */
public final class FabricationText {
    private FabricationText() {}

    /** A round-ended line; a == b represents a circular dot of diameter width. */
    public static final class Segment {
        public final Point a, b;
        public final double width;
        private Segment(Point a, Point b, double width) { this.a = a; this.b = b; this.width = width; }
    }

    public static boolean supports(String text) { return StrokeFont.supports(text); }

    /** Bottom silkscreen mirrors horizontal glyph coordinates once, exactly as fabrication plotting does. */
    public static List<Segment> strokes(Label label) {
        if (label == null || label.text == null || label.text.length() > 4096 || !Double.isFinite(label.x)
                || !Double.isFinite(label.y) || !Double.isFinite(label.size) || label.size < .1 || label.size > 100
                || label.layer != 2 && label.layer != 3) throw new IllegalArgumentException("Invalid fabrication label");
        List<Segment> segments = new ArrayList<>();
        for (CopperGeometry.Shape shape : StrokeFont.strokes(label.id, label.text, label.x, label.y, label.size, label.layer == 3))
            segments.add(new Segment(shape.a, shape.b, shape.radius * 2));
        return Collections.unmodifiableList(segments);
    }
}
