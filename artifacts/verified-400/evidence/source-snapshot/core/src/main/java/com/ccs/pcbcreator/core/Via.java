package com.ccs.pcbcreator.core;

/** Plated through via, joining all copper layers. */
public final class Via {
 public String id=Ids.newId(),net="";public double x,y,diameter=.7,drill=.3;
 public Via copy() { Via v=new Via();v.id=id;v.net=net;v.x=x;v.y=y;v.diameter=diameter;v.drill=drill;return v; }
}
