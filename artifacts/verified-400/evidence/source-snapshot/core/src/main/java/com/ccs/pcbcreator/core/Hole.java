package com.ccs.pcbcreator.core;

/** Circular mechanical non-plated through-hole, in board millimetres, without copper or a net. */
public final class Hole {
    public String id=Ids.newId();
    public double x,y,diameter=3.2;
    public Hole copy(){Hole h=new Hole();h.id=id;h.x=x;h.y=y;h.diameter=diameter;return h;}
}
