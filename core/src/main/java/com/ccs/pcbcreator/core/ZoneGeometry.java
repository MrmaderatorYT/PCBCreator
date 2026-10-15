package com.ccs.pcbcreator.core;

import java.util.List;

/** Exact shared linear ring/void geometry for pour connectivity and copper DRC. */
public final class ZoneGeometry {
    private ZoneGeometry() { }
    public static boolean contains(ZoneFiller.Polygon polygon,Point point) {
        if(!CopperGeometry.inside(polygon.outer,point))return false;for(List<Point> hole:polygon.holes)if(CopperGeometry.inside(hole,point))return false;return true;
    }
    public static boolean touches(ZoneFiller.Polygon polygon,Component component,Pad pad){return distance(polygon,CopperGeometry.pad(component,pad,0,0))<=1e-8;}
    public static boolean touches(ZoneFiller.Polygon polygon,Via via){Point at=new Point(via.x,via.y);return distance(polygon,CopperGeometry.stroke(via.id,via.net,0,at,at,via.diameter))<=1e-8;}
    public static boolean touches(ZoneFiller.Polygon polygon,Track track){for(int i=1;i<track.points.size();i++)if(distance(polygon,CopperGeometry.stroke(track.id,track.net,track.layer,track.points.get(i-1),track.points.get(i),track.width))<=1e-8)return true;return false;}
    public static boolean touches(ZoneFiller.Polygon a,ZoneFiller.Polygon b){return a.geometry.distance(b.geometry)<=1e-8;}
    static double distance(ZoneFiller.Polygon polygon,CopperGeometry.Shape shape) {
        if(contains(polygon,shape.a)||contains(polygon,shape.b))return 0;
        double distance=ringDistance(polygon.outer,shape);for(List<Point> hole:polygon.holes)distance=Math.min(distance,ringDistance(hole,shape));return Math.max(0,distance);
    }
    private static double ringDistance(List<Point> ring,CopperGeometry.Shape shape) {
        double distance=Double.POSITIVE_INFINITY;for(int i=0;i<ring.size();i++){CopperGeometry.Shape boundary=CopperGeometry.stroke("ring","",0,ring.get(i),ring.get((i+1)%ring.size()),0);distance=Math.min(distance,CopperGeometry.distance(shape,boundary));if(distance<=0)return 0;}return distance;
    }
    static int vertices(ZoneFiller.Polygon polygon){int count=polygon.outer.size();for(List<Point> hole:polygon.holes)count+=hole.size();return count;}
}
