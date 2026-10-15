package com.ccs.pcbcreator.core;

/** Copper polyline on one layer: zero top, one bottom, further indexes inner copper. */
public final class Track {
 public String id=Ids.newId(),net="";public int layer;public double width=.3;
 public final java.util.List<Point> points=new java.util.ArrayList<>();
 public Track copy() { Track t=new Track();t.id=id;t.net=net;t.layer=layer;t.width=width;t.points.addAll(points);return t; }
}
