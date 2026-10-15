package com.ccs.pcbcreator.core;

/** Symbol pin terminal relative to the symbol centre, in millimetres. */
public final class Pin {
 public final String number,name,type;public final double x,y;
 public Pin(String number,String name,String type,double x,double y){this.number=number;this.name=name;this.type=type;this.x=x;this.y=y;}
}
