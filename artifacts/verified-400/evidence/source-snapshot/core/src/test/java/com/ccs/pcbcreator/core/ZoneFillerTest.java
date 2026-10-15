package com.ccs.pcbcreator.core;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class ZoneFillerTest {
    private static Project board() {Project p=Project.blank("Pours");Component c=new Component();c.libraryId="resistor_0805";c.reference="R1";c.x=10;c.y=10;c.pinNets.put("1","A");c.pinNets.put("2","B");p.components.add(c);for(String pin:Arrays.asList("1","2")){NetPort port=new NetPort();port.componentId=c.id;port.pin=pin;port.name=pin.equals("1")?"A":"B";p.ports.add(port);}return p;}
    private static Zone zone(String net,int layer,double left,double top,double right,double bottom) {Zone z=new Zone();z.net=net;z.layer=layer;z.points.addAll(Arrays.asList(new Point(left,top),new Point(right,top),new Point(right,bottom),new Point(left,bottom)));return z;}
    private static Track track(String net,int layer,double ax,double ay,double bx,double by,double width){Track t=new Track();t.net=net;t.layer=layer;t.width=width;t.points.add(new Point(ax,ay));t.points.add(new Point(bx,by));return t;}
    private static ZoneFiller.FillResult valid(Project p){ZoneFiller.FillResult result=ZoneFiller.fill(p);assertTrue(result.issues.toString(),result.valid());return result;}
    private static boolean contains(ZoneFiller.FilledZone zone,Point p){for(ZoneFiller.Polygon polygon:zone.polygons)if(ZoneGeometry.contains(polygon,p))return true;return false;}
    private static boolean has(ZoneFiller.FillResult result,String code){assertFalse(result.valid());assertTrue(result.zones.isEmpty());return result.issues.stream().anyMatch(i->i.isError()&&i.code.equals(code));}

    @Test public void sourceOutlinesRemainUntouchedAndResultsAreImmutable() {
        Project p=board();p.zones.add(zone("A",0,5,5,95,75));String before=ProjectCodec.encode(p);ZoneFiller.FillResult result=valid(p);assertEquals(before,ProjectCodec.encode(p));assertEquals(ZoneFiller.fingerprint(p),result.fingerprint);assertEquals(1,result.zones.size());
        try{result.zones.clear();fail();}catch(UnsupportedOperationException expected){}try{result.zones.get(0).polygons.get(0).outer.clear();fail();}catch(UnsupportedOperationException expected){}
    }
    @Test public void foreignCopperAndMechanicalHolesProduceRealInteriorVoidRings() {
        Project p=board();p.zones.add(zone("A",0,5,5,95,75));Track foreign=track("B",0,40,20,60,20,1);p.tracks.add(foreign);Hole hole=new Hole();hole.x=50;hole.y=40;hole.diameter=3.2;p.holes.add(hole);Via v=new Via();v.net="B";v.x=70;v.y=40;p.vias.add(v);
        ZoneFiller.FilledZone filled=valid(p).zones.get(0);assertEquals(1,filled.polygons.size());assertTrue(filled.polygons.get(0).holes.size()>=4);assertFalse(contains(filled,new Point(50,20)));assertFalse(contains(filled,new Point(50,40)));assertFalse(contains(filled,new Point(70,40)));assertTrue(contains(filled,new Point(30,40)));
        assertTrue(ZoneGeometry.distance(filled.polygons.get(0),CopperGeometry.stroke(hole.id,"",0,new Point(hole.x,hole.y),new Point(hole.x,hole.y),hole.diameter))>=p.rules.clearance);
    }
    @Test public void analyticRoundClearanceStaysSafeBetweenApproximationVertices() {
        Project p=board();p.zones.add(zone("A",0,1,1,99,79));Via v=new Via();v.net="B";v.x=50;v.y=40;v.diameter=20;v.drill=.3;p.vias.add(v);ZoneFiller.Polygon filled=valid(p).zones.get(0).polygons.get(0);
        CopperGeometry.Shape trueCircle=CopperGeometry.stroke(v.id,v.net,0,new Point(v.x,v.y),new Point(v.x,v.y),v.diameter);assertTrue(ZoneGeometry.distance(filled,trueCircle)>=p.rules.clearance);
        for(int angle=0;angle<3600;angle++){double theta=angle*Math.PI/1800;assertFalse(ZoneGeometry.contains(filled,new Point(50+(10+p.rules.clearance)*Math.cos(theta),40+(10+p.rules.clearance)*Math.sin(theta))));}
    }
    @Test public void sameNetIsSolidAndOppositeLayerForeignTracksDoNotCutThePour() {
        Project p=board();p.zones.add(zone("A",0,5,5,95,75));Track own=track("A",0,30,40,70,40,1),bottom=track("B",1,30,50,70,50,2);p.tracks.add(own);p.tracks.add(bottom);ZoneFiller.Polygon filled=valid(p).zones.get(0).polygons.get(0);assertTrue(ZoneGeometry.touches(filled,own));assertTrue(ZoneGeometry.contains(filled,new Point(50,50)));
        Component c=p.components.get(0);assertTrue(ZoneGeometry.touches(filled,c,p.part(c.libraryId).pad("1")));assertFalse(ZoneGeometry.touches(filled,c,p.part(c.libraryId).pad("2")));
    }
    @Test public void aPhysicalBarrierSplitsIslandsAndAHoleInteriorDoesNotConnectCopper() {
        Project p=board();p.zones.add(zone("A",0,5,5,95,75));p.tracks.add(track("B",0,50,1,50,79,2));Hole h=new Hole();h.x=25;h.y=40;h.diameter=8;p.holes.add(h);ZoneFiller.FilledZone filled=valid(p).zones.get(0);assertEquals(2,filled.polygons.size());assertFalse(ZoneGeometry.touches(filled.polygons.get(0),filled.polygons.get(1)));
        Via inside=new Via();inside.net="A";inside.x=25;inside.y=40;for(ZoneFiller.Polygon island:filled.polygons)assertFalse(ZoneGeometry.touches(island,inside));
    }
    @Test public void boardClippingKeepsEveryFilledVertexInsideItsManufacturingMargin() {
        Project p=board();p.zones.add(zone("A",0,-10,-10,110,90));ZoneFiller.Polygon filled=valid(p).zones.get(0).polygons.get(0);for(Point point:filled.outer){assertTrue(point.x>=p.rules.edgeClearance);assertTrue(point.y>=p.rules.edgeClearance);assertTrue(point.x<=p.boardWidth-p.rules.edgeClearance);assertTrue(point.y<=p.boardHeight-p.rules.edgeClearance);}
    }
    @Test public void invalidUnknownEmptyAndConflictingSourcePolygonsFailExplicitly() {
        Project p=board();Zone z=zone("missing",0,5,5,95,75);p.zones.add(z);assertTrue(has(ZoneFiller.fill(p),"UNKNOWN_ZONE_NET"));z.net="A";z.points.clear();z.points.addAll(Arrays.asList(new Point(5,5),new Point(50,50),new Point(50,5),new Point(5,50)));assertTrue(has(ZoneFiller.fill(p),"ZONE_GEOMETRY"));
        p.zones.clear();p.zones.add(zone("A",0,5,5,40,40));p.zones.add(zone("B",0,35,35,95,75));assertTrue(has(ZoneFiller.fill(p),"ZONE_NET_CONFLICT"));p.zones.get(1).layer=1;valid(p);
        p.zones.clear();p.zones.add(zone("A",0,150,150,160,160));assertTrue(has(ZoneFiller.fill(p),"EMPTY_ZONE"));
    }
    @Test public void fingerprintTracksRulesFootprintGeometryNetsAndHolesButIgnoresDisplayMetadata() {
        Project p=board();p.zones.add(zone("A",0,5,5,95,75));String hash=ZoneFiller.fingerprint(p);p.modified++;p.name="Other name";p.components.get(0).reference="R77";assertEquals(hash,ZoneFiller.fingerprint(p));p.components.get(0).rotation=45;assertNotEquals(hash,ZoneFiller.fingerprint(p));p.components.get(0).rotation=0;p.rules.clearance+=.1;assertNotEquals(hash,ZoneFiller.fingerprint(p));
    }
    @Test public void sourceComplexityAndCancellationAreErrorsWithNoPartialPours() {
        Project p=board();for(int i=0;i<65;i++)p.zones.add(zone("A",0,5,5,95,75));assertTrue(has(ZoneFiller.fill(p),"ZONE_LIMIT"));p.zones.clear();p.zones.add(zone("A",0,5,5,95,75));Thread.currentThread().interrupt();try{assertTrue(has(ZoneFiller.fill(p),"ZONE_CANCELLED"));}finally{Thread.interrupted();}
    }
    @Test public void denseCrossingBoundariesAreRejectedBeforeUnboundedUnionNoding() {
        Project p=board();p.zones.add(zone("A",0,1,1,99,79));for(int i=0;i<600;i++){double offset=i*.002;p.tracks.add(track("B",0,2,2+offset,98,78-offset,.2));}long started=System.nanoTime();ZoneFiller.FillResult result=ZoneFiller.fill(p);assertTrue(result.issues.toString(),has(result,"ZONE_LIMIT"));System.out.println("Zone dense preflight rejection JVM elapsed="+((System.nanoTime()-started)/1e6)+" ms");
    }
    @Test public void verifiedBottomPourRoutesTheDemoGroundAndSurvivesFullDrcAndExport() {
        Project p=Project.demo();p.tracks.removeIf(t->t.net.equals("GND"));p.zones.add(zone("GND",1,0,0,60,40));Hole hole=new Hole();hole.x=6;hole.y=6;hole.diameter=3.2;p.holes.add(hole);ZoneFiller.FillResult fill=valid(p);
        assertTrue(Connectivity.ratsnest(p,fill).isEmpty());List<Issue> issues=RulesChecker.check(p,fill);assertFalse(issues.toString(),issues.stream().anyMatch(Issue::isError));java.util.Map<String,String> files=ManufacturingExporter.export(p);String copper=files.get("bottom-copper.gbl");assertTrue(copper.contains("%LPC*%"));assertTrue(copper.lastIndexOf("%LPD*%")<copper.lastIndexOf("D03*"));assertTrue(files.get("pcb.svg").contains("fill-rule=\"evenodd\""));
        assertTrue(AutoRouter.route(p,1,.3,.5).project.tracks.size()==p.tracks.size());
    }
    @Test public void guardsReuseOnlyAFillForTheActualProposedCopperAndHoleGeometry() {
        Project p=board();p.zones.add(zone("A",0,5,5,95,75));Track candidate=track("B",0,30,40,70,40,.3);ZoneFiller.FillResult old=valid(p);assertTrue(RoutingGuard.validateTrack(p,candidate,old).stream().anyMatch(i->i.code.equals("STALE_ZONE_FILL")));
        p.tracks.add(candidate);ZoneFiller.FillResult current=valid(p);assertTrue(RoutingGuard.validateTrack(p,candidate,current).isEmpty());assertTrue(RoutingGuard.validateTrack(p,candidate).isEmpty());
        Hole h=new Hole();h.x=40;h.y=60;p.holes.add(h);ZoneFiller.FillResult withHole=valid(p);assertTrue(RoutingGuard.validateHole(p,h,withHole).isEmpty());h.diameter+=1;assertTrue(RoutingGuard.validateHole(p,h,withHole).stream().anyMatch(i->i.code.equals("STALE_ZONE_FILL")));
    }
}
