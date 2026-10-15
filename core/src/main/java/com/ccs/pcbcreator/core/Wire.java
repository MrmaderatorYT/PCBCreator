package com.ccs.pcbcreator.core;

/** Logical connection with pin or junction terminals. Endpoint identity owns topology; points describe drawing. */
public final class Wire {
 public String id=Ids.newId(),fromComponent="",fromPin="",toComponent="",toPin="",net="";
 public String sheetId="",fromJunction="",toJunction="";
 public final java.util.List<Point> points=new java.util.ArrayList<>();
 public Wire copy() { Wire w=new Wire();w.id=id;w.sheetId=sheetId;w.fromJunction=fromJunction;w.toJunction=toJunction;w.fromComponent=fromComponent;w.fromPin=fromPin;w.toComponent=toComponent;w.toPin=toPin;w.net=net;w.points.addAll(points);return w; }
}
