package com.ccs.pcbcreator.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Ordered copper and dielectric stackup; published changes belong to EditorSession transactions.
 */
public final class LayerStack {
    public final List<CopperLayer> copper = new ArrayList<>();
    public final List<DielectricLayer> dielectric = new ArrayList<>();

    public LayerStack copy() {
        LayerStack s = new LayerStack();
        for (CopperLayer c : copper) s.copper.add(c.copy());
        for (DielectricLayer d : dielectric) s.dielectric.add(d.copy());
        return s;
    }

    public double thickness() {
        double mm = 0;
        for (CopperLayer c : copper) mm += c.thickness;
        for (DielectricLayer d : dielectric) mm += d.thickness;
        return mm;
    }

    /** Explicit nominal evenly spaced stack, requiring manufacturer review before fabrication. */
    public static LayerStack nominal(int count, double thickness) {
        if (count < 2
                || count > 32
                || (count & 1) != 0
                || !Double.isFinite(thickness)
                || thickness < count * .035 + (count - 1) * .001
                || thickness < .1
                || thickness > 20)
            throw new IllegalArgumentException(
                    "Even copper count 2..32, total thickness up to 20 mm and dielectric gaps at"
                            + " least 0.001 mm required");
        LayerStack s = new LayerStack();
        for (int order = 0; order < count; order++) {
            CopperLayer c = new CopperLayer();
            c.id = order == 0 ? 0 : order == count - 1 ? 1 : order + 1;
            c.name = c.id == 0 ? "Top" : c.id == 1 ? "Bottom" : "Inner " + order;
            s.copper.add(c);
            if (order < count - 1) {
                DielectricLayer d = new DielectricLayer();
                d.type =
                        (order & 1) == 0 ? DielectricLayer.Type.PREPREG : DielectricLayer.Type.CORE;
                double gap =
                        Math.floor((thickness - count * .035) / (count - 1) * 1_000_000)
                                / 1_000_000;
                d.thickness =
                        order == count - 2 ? thickness - count * .035 - gap * (count - 2) : gap;
                s.dielectric.add(d);
            }
        }
        return s;
    }
}
