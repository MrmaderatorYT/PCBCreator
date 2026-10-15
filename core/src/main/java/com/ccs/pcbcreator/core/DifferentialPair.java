package com.ccs.pcbcreator.core;

/** Authored geometric pair policy; lengths are centreline millimetres, never certified delay. */
public final class DifferentialPair {
    public String id = Ids.newId(), name = "Pair", positiveNet = "", negativeNet = "";
    public double width = .3, gap = .3, gapTolerance = .01, skewTolerance = .1;

    /** Zero disables the length target; otherwise both complete member paths must meet it. */
    public double targetLength = 0, lengthTolerance = .05, maxFanoutLength = 10;

    public DifferentialPair copy() {
        DifferentialPair d = new DifferentialPair();
        d.id = id;
        d.name = name;
        d.positiveNet = positiveNet;
        d.negativeNet = negativeNet;
        d.width = width;
        d.gap = gap;
        d.gapTolerance = gapTolerance;
        d.skewTolerance = skewTolerance;
        d.targetLength = targetLength;
        d.lengthTolerance = lengthTolerance;
        d.maxFanoutLength = maxFanoutLength;
        return d;
    }
}
