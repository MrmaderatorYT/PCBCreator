package com.ccs.pcbcreator.core;

/** Minimum manufacturing constraints, in millimetres. */
public final class Rules {
 public double clearance=.2,minTrack=.2,minDrill=.3,edgeClearance=.3;
 public Rules copy() { Rules r=new Rules();r.clearance=clearance;r.minTrack=minTrack;r.minDrill=minDrill;r.edgeClearance=edgeClearance;return r; }
}
