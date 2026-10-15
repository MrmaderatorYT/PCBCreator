package com.ccs.pcbcreator.core;

/** Visible free text on a drawing layer. Copper labels are unsupported manufacturing objects. */
public final class Label {
 public String id=Ids.newId(),text="";public double x,y,size=1.2;public int layer=2;
 public Label copy() { Label l=new Label();l.id=id;l.text=text;l.x=x;l.y=y;l.size=size;l.layer=layer;return l; }
}
