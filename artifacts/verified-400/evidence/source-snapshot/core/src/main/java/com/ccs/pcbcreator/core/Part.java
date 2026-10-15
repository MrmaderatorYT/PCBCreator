package com.ccs.pcbcreator.core;

/** Immutable library definition with matching symbol and footprint pin identifiers. */
public final class Part {
 public final String id,name,category,prefix,defaultValue;public final double width,height;
 public final java.util.List<Pin> pins;public final java.util.List<Pad> pads;
 public Part(String id,String name,String category,String prefix,String defaultValue,double width,double height,java.util.List<Pin> pins,java.util.List<Pad> pads){this.id=id;this.name=name;this.category=category;this.prefix=prefix;this.defaultValue=defaultValue;this.width=width;this.height=height;this.pins=java.util.Collections.unmodifiableList(new java.util.ArrayList<>(pins));this.pads=java.util.Collections.unmodifiableList(new java.util.ArrayList<>(pads));}
 public Pin pin(String number){for(Pin p:pins)if(p.number.equals(number))return p;return null;}
 public Pad pad(String number){for(Pad p:pads)if(p.number.equals(number))return p;return null;}
}
