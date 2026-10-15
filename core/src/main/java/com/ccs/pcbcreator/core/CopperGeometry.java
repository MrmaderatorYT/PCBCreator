package com.ccs.pcbcreator.core;

import java.util.ArrayList;
import java.util.List;

/** Exact round-ended strokes and convex footprint rectangles shared by DRC and plotting. */
final class CopperGeometry {
    private CopperGeometry() { }
    static final double EPS = 1e-8;

    static final class Shape {
        final String id, net,objectId;
        final int layer;
        final Point a, b;
        final List<Point> polygon;
        final double radius, minX, minY, maxX, maxY;
        Shape(String id, String net, int layer, Point a, Point b, double radius, List<Point> polygon) {
            this(id,net,layer,a,b,radius,polygon,id);
        }
        Shape(String id, String net, int layer, Point a, Point b, double radius, List<Point> polygon,String objectId) {
            this.id=id; this.net=net == null ? "" : net; this.layer=layer;
            this.objectId=objectId;
            this.a=a; this.b=b; this.radius=radius; this.polygon=polygon;
            double lx=Math.min(a.x,b.x), ly=Math.min(a.y,b.y), hx=Math.max(a.x,b.x), hy=Math.max(a.y,b.y);
            if (polygon != null) for (Point p : polygon) {lx=Math.min(lx,p.x);ly=Math.min(ly,p.y);hx=Math.max(hx,p.x);hy=Math.max(hy,p.y);}
            minX=lx-radius;minY=ly-radius;maxX=hx+radius;maxY=hy+radius;
        }
    }

    static Point local(Component c, Point center, double x, double y) {
        if(c.bottom)x=-x;
        double angle=Math.toRadians(c.rotation), co=Math.cos(angle), si=Math.sin(angle);
        return new Point(center.x+x*co-y*si,center.y+x*si+y*co);
    }

    static Shape pad(Component c, Pad pad, int layer, double expansion) {
        Point p=Geometry.padPosition(c,pad);
        double w=pad.width+2*expansion,h=pad.height+2*expansion;
        String id=c.id+":"+pad.number,net=c.pinNets.get(pad.number);
        if(pad.round) {
            double radius=Math.min(w,h)/2, dx=w>h?(w-h)/2:0,dy=h>w?(h-w)/2:0;
            return new Shape(id,net,layer,local(c,p,-dx,-dy),local(c,p,dx,dy),radius,null,c.id);
        }
        List<Point> corners=new ArrayList<>(4);
        corners.add(local(c,p,-w/2,-h/2));corners.add(local(c,p,w/2,-h/2));
        corners.add(local(c,p,w/2,h/2));corners.add(local(c,p,-w/2,h/2));
        return new Shape(id,net,layer,p,p,0,corners,c.id);
    }

    static Shape stroke(String id,String net,int layer,Point a,Point b,double width) {
        return new Shape(id,net,layer,a,b,width/2,null);
    }

    static double distance(Shape a,Shape b) {
        double d;
        if(a.polygon==null&&b.polygon==null)d=Geometry.segmentDistance(a.a,a.b,b.a,b.b);
        else if(a.polygon!=null&&b.polygon!=null) {
            if(inside(a.polygon,b.polygon.get(0))||inside(b.polygon,a.polygon.get(0)))return 0;
            d=Double.POSITIVE_INFINITY;
            for(int i=0;i<a.polygon.size();i++)for(int j=0;j<b.polygon.size();j++)
                d=Math.min(d,Geometry.segmentDistance(a.polygon.get(i),a.polygon.get((i+1)%a.polygon.size()),b.polygon.get(j),b.polygon.get((j+1)%b.polygon.size())));
        } else {
            Shape p=a.polygon!=null?a:b,s=a.polygon==null?a:b;
            if(inside(p.polygon,s.a)||inside(p.polygon,s.b))d=0;
            else {d=Double.POSITIVE_INFINITY;for(int i=0;i<p.polygon.size();i++)d=Math.min(d,Geometry.segmentDistance(s.a,s.b,p.polygon.get(i),p.polygon.get((i+1)%p.polygon.size())));}
        }
        return d-a.radius-b.radius;
    }

    static boolean inside(List<Point> polygon,Point p) {
        boolean inside=false;
        for(int i=0,j=polygon.size()-1;i<polygon.size();j=i++) {
            Point a=polygon.get(i),b=polygon.get(j);
            if(Geometry.pointSegmentDistance(p,a,b)<EPS)return true;
            if((a.y>p.y)!=(b.y>p.y)&&p.x<(b.x-a.x)*(p.y-a.y)/(b.y-a.y)+a.x)inside=!inside;
        }
        return inside;
    }
}
