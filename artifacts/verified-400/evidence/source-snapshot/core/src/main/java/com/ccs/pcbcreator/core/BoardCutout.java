package com.ccs.pcbcreator.core;

import java.util.ArrayList;
import java.util.List;

/** Closed, unplated mechanical milling contour. The final edge closes to the first vertex. */
public final class BoardCutout {
    public String id = Ids.newId();
    public final List<Point> points = new ArrayList<>();

    public BoardCutout copy() {
        BoardCutout result = new BoardCutout();
        result.id = id;
        result.points.addAll(points); // Point is immutable.
        return result;
    }
}
