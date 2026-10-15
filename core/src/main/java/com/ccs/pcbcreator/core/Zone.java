package com.ccs.pcbcreator.core;

/**
 * Copper-zone source settings in millimetres; electrical copper exists only after verified filling.
 */
public final class Zone {
    /** Legacy documents remain solid unless an explicit thermal mode was saved. */
    public enum ConnectionMode {
        SOLID,
        THERMAL
    }

    public static final double DEFAULT_THERMAL_GAP = .25;
    public static final double DEFAULT_THERMAL_SPOKE_WIDTH = .3;
    public static final double DEFAULT_THERMAL_ANGLE = 45;
    public static final int DEFAULT_THERMAL_MIN_SPOKES = 2;
    public String id = Ids.newId(), net = "";
    public int layer;
    public ConnectionMode connectionMode = ConnectionMode.SOLID;
    public double thermalGap = DEFAULT_THERMAL_GAP;
    public double thermalSpokeWidth = DEFAULT_THERMAL_SPOKE_WIDTH;

    /**
     * Board-coordinate degrees: positive angles rotate clockwise in the editor's downward Y axis.
     */
    public double thermalAngle = DEFAULT_THERMAL_ANGLE;

    /**
     * Required number of complete connections among four candidate arms, never narrowed by
     * obstacles.
     */
    public int thermalMinSpokes = DEFAULT_THERMAL_MIN_SPOKES;

    public final java.util.List<Point> points = new java.util.ArrayList<>();

    public Zone copy() {
        Zone z = new Zone();
        z.id = id;
        z.net = net;
        z.layer = layer;
        z.points.addAll(points);
        z.connectionMode = connectionMode;
        z.thermalGap = thermalGap;
        z.thermalSpokeWidth = thermalSpokeWidth;
        z.thermalAngle = thermalAngle;
        z.thermalMinSpokes = thermalMinSpokes;
        return z;
    }

    boolean hasThermalSettings() {
        return connectionMode != ConnectionMode.SOLID
                || thermalGap != DEFAULT_THERMAL_GAP
                || thermalSpokeWidth != DEFAULT_THERMAL_SPOKE_WIDTH
                || thermalAngle != DEFAULT_THERMAL_ANGLE
                || thermalMinSpokes != DEFAULT_THERMAL_MIN_SPOKES;
    }
}
