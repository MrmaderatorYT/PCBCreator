package com.ccs.pcbcreator.core;

/** Immutable coordinate in millimetres. */
public final class Point {
 public final double x,y;
 public Point(double x,double y) { this.x=x;this.y=y; }
 public double distance(Point other) { return Math.hypot(x-other.x,y-other.y); }
 @Override public boolean equals(Object o) { if(!(o instanceof Point))return false;Point p=(Point)o;return Double.compare(x,p.x)==0&&Double.compare(y,p.y)==0; }
 @Override public int hashCode() { return java.util.Objects.hash(x,y); }
}
