package com.ccs.pcbcreator.core;

/** Exact two-dimensional transforms and Euclidean distances used by rendering and DRC. */
public final class Geometry {
 private Geometry() {}
 public static Point padPosition(Component c,Pad p){return transform(c.x,c.y,c.rotation,c.bottom?-p.x:p.x,p.y);}
 public static Point pinPosition(Component c,Pin p){return transform(c.sx,c.sy,c.schematicRotation,p.x,p.y);}
 private static Point transform(double x,double y,double degrees,double dx,double dy){double a=Math.toRadians(degrees),cs=Math.cos(a),sn=Math.sin(a);return new Point(x+dx*cs-dy*sn,y+dx*sn+dy*cs);}
 public static double pointSegmentDistance(Point p,Point a,Point b){double dx=b.x-a.x,dy=b.y-a.y,len=dx*dx+dy*dy;if(len==0)return p.distance(a);double t=Math.max(0,Math.min(1,((p.x-a.x)*dx+(p.y-a.y)*dy)/len));return Math.hypot(p.x-a.x-t*dx,p.y-a.y-t*dy);}
 public static double segmentDistance(Point a,Point b,Point c,Point d){if(intersects(a,b,c,d))return 0;return Math.min(Math.min(pointSegmentDistance(a,c,d),pointSegmentDistance(b,c,d)),Math.min(pointSegmentDistance(c,a,b),pointSegmentDistance(d,a,b)));}
 private static double cross(Point a,Point b,Point p){return (b.x-a.x)*(p.y-a.y)-(b.y-a.y)*(p.x-a.x);}
 private static boolean intersects(Point a,Point b,Point c,Point d){double p=cross(a,b,c),q=cross(a,b,d),r=cross(c,d,a),s=cross(c,d,b);if(((p>0&&q<0)||(p<0&&q>0))&&((r>0&&s<0)||(r<0&&s>0)))return true;return Math.abs(p)<1e-10&&on(a,b,c)||Math.abs(q)<1e-10&&on(a,b,d)||Math.abs(r)<1e-10&&on(c,d,a)||Math.abs(s)<1e-10&&on(c,d,b);}
 private static boolean on(Point a,Point b,Point p){return p.x>=Math.min(a.x,b.x)-1e-10&&p.x<=Math.max(a.x,b.x)+1e-10&&p.y>=Math.min(a.y,b.y)-1e-10&&p.y<=Math.max(a.y,b.y)+1e-10;}
 /** Signed distance from point to rotated footprint copper; negative means inside. */
 public static double padDistance(Component c,Pad pad,Point point){Point centre=padPosition(c,pad);double a=Math.toRadians(c.rotation),dx=point.x-centre.x,dy=point.y-centre.y;double x=dx*Math.cos(a)+dy*Math.sin(a),y=-dx*Math.sin(a)+dy*Math.cos(a);return localPadDistance(pad,x,y);}
 private static double localPadDistance(Pad p,double x,double y){if(p.round){double r=Math.min(p.width,p.height)/2;double ax=p.width>p.height?(p.width-p.height)/2:0,ay=p.height>p.width?(p.height-p.width)/2:0;return pointSegmentDistance(new Point(x,y),new Point(-ax,-ay),new Point(ax,ay))-r;}double qx=Math.abs(x)-p.width/2,qy=Math.abs(y)-p.height/2;return Math.hypot(Math.max(qx,0),Math.max(qy,0))+Math.min(Math.max(qx,qy),0);}
 /** Minimum unsigned distance from a centreline to pad copper, before track width. */
 public static double segmentPadDistance(Component c,Pad p,Point from,Point to){Point centre=padPosition(c,p);double a=Math.toRadians(c.rotation),cs=Math.cos(a),sn=Math.sin(a);Point f=new Point((from.x-centre.x)*cs+(from.y-centre.y)*sn,-(from.x-centre.x)*sn+(from.y-centre.y)*cs),t=new Point((to.x-centre.x)*cs+(to.y-centre.y)*sn,-(to.x-centre.x)*sn+(to.y-centre.y)*cs);if(p.round){double r=Math.min(p.width,p.height)/2;double ax=p.width>p.height?(p.width-p.height)/2:0,ay=p.height>p.width?(p.height-p.width)/2:0;return Math.max(0,segmentDistance(f,t,new Point(-ax,-ay),new Point(ax,ay))-r);}if(localPadDistance(p,f.x,f.y)<=0||localPadDistance(p,t.x,t.y)<=0)return 0;Point[] corners={new Point(-p.width/2,-p.height/2),new Point(p.width/2,-p.height/2),new Point(p.width/2,p.height/2),new Point(-p.width/2,p.height/2)};double best=Double.POSITIVE_INFINITY;for(int i=0;i<4;i++)best=Math.min(best,segmentDistance(f,t,corners[i],corners[(i+1)%4]));return best;}
}
