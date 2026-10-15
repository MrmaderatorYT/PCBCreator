package com.ccs.pcbcreator.core;

/** Footprint pad relative to footprint centre. Positive drill means plated through-hole. */
public final class Pad {
 public final String number;public final double x,y,width,height,drill;public final boolean round;
 public Pad(String number,double x,double y,double width,double height,double drill,boolean round){this.number=number;this.x=x;this.y=y;this.width=width;this.height=height;this.drill=drill;this.round=round;}
}
