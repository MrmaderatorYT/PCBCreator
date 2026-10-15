package com.ccs.pcbcreator.core;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class AutoRouterTest {
    private static Component part(Project p,String type,String reference,double x,double y) {
        Component c=new Component();c.libraryId=type;c.reference=reference;c.x=x;c.y=y;c.sx=x;c.sy=y;p.components.add(c);return c;
    }
    private static void wire(Project p,Component a,String ap,Component b,String bp,String net) {
        Wire w=new Wire();w.fromComponent=a.id;w.fromPin=ap;w.toComponent=b.id;w.toPin=bp;w.net=net;p.wires.add(w);Connectivity.rebuild(p);
    }
    private static Project open() {
        Project p=Project.blank("Routing fixture");p.boardWidth=60;p.boardHeight=40;
        Component a=part(p,"header_1x02","J1",10,20),b=part(p,"header_1x02","J2",50,20);wire(p,a,"1",b,"1","A");return p;
    }
    private static Project barrier(boolean fullHeight) {
        Project p=open();Component a=part(p,"header_1x02","J3",30,8),b=part(p,"header_1x02","J4",30,32);
        wire(p,a,"1",b,"1","B");wire(p,a,"1",a,"2","B");wire(p,b,"1",b,"2","B");
        Track wall=new Track();wall.net="B";wall.width=2;
        wall.points.add(new Point(30,fullHeight?1.3:6.73));wall.points.add(new Point(30,fullHeight?38.7:33.27));p.tracks.add(wall);return p;
    }
    private static void noCritical(Project p) {
        List<Issue> issues=RulesChecker.check(p);assertFalse(issues.toString(),issues.stream().anyMatch(Issue::isError));
    }
    @Test public void completesOpenConnectionWithoutMutatingTheSource() {
        Project p=open();String before=ProjectCodec.encode(p);AutoRouter.Result result=AutoRouter.route(p,0,.3,.5);
        assertEquals(1,result.routed);assertEquals(0,result.remaining);assertEquals(before,ProjectCodec.encode(p));assertEquals(0,p.tracks.size());noCritical(result.project);
    }
    @Test public void routesAroundForeignCopperInsteadOfDrawingThroughIt() {
        Project p=barrier(false);AutoRouter.Result result=AutoRouter.route(p,0,.3,.5);
        assertEquals(result.notes.toString(),0,result.remaining);assertEquals(1,result.routed);noCritical(result.project);
        Track routed=result.project.tracks.stream().filter(t->t.net.equals("A")).findFirst().orElseThrow(AssertionError::new);
        assertTrue("Obstacle requires a bend",routed.points.size()>2);
    }
    @Test public void fullBoardBarrierReportsUnroutedInsteadOfUnsafeFallback() {
        Project p=barrier(true);AutoRouter.Result result=AutoRouter.route(p,0,.3,.5);
        assertEquals(0,result.routed);assertEquals(1,result.remaining);assertFalse(result.notes.isEmpty());assertEquals(p.tracks.size(),result.project.tracks.size());
        assertFalse(RulesChecker.check(result.project).toString(),RulesChecker.check(result.project).stream().anyMatch(i->i.isError()&&!i.code.equals("UNROUTED")));
    }
    @Test public void oppositeLayerTrackDoesNotBlockThroughHoleEndpoints() {
        Project p=barrier(true);AutoRouter.Result result=AutoRouter.route(p,1,.3,.5);
        assertEquals(1,result.routed);assertEquals(0,result.remaining);assertEquals(1,result.project.tracks.get(result.project.tracks.size()-1).layer);noCritical(result.project);
    }
    @Test public void offGridEndpointsAttachAtTheirExactCentres() {
        Project p=open();p.components.get(0).x=10.17;p.components.get(0).y=20.22;p.components.get(1).x=49.93;p.components.get(1).y=20.88;Connectivity.rebuild(p);
        AutoRouter.Result result=AutoRouter.route(p,0,.3,.5);assertEquals(0,result.remaining);noCritical(result.project);
        Track t=result.project.tracks.get(0);Point expected=Geometry.padPosition(p.components.get(0),Library.get("header_1x02").pad("1"));
        assertTrue(t.points.get(0).distance(expected)<1e-8||t.points.get(t.points.size()-1).distance(expected)<1e-8);
    }
    @Test public void sameNetCopperIsPassableAndViasDoNotNeedAWorkaround() {
        Project p=open();Via v=new Via();v.net="A";v.x=30;v.y=18.73;p.vias.add(v);
        AutoRouter.Result result=AutoRouter.route(p,0,.3,.5);assertEquals(0,result.remaining);assertEquals(2,result.project.tracks.get(0).points.size());noCritical(result.project);
    }
    @Test public void wrongSideSmdRequiresExplicitLayerOrVia() {
        Project p=Project.blank("Wrong side");Component a=part(p,"resistor_0805","R1",20,20),b=part(p,"resistor_0805","R2",40,20);a.bottom=true;b.bottom=true;wire(p,a,"1",b,"1","A");
        AutoRouter.Result result=AutoRouter.route(p,0,.3,.5);assertEquals(0,result.routed);assertEquals(1,result.remaining);assertTrue(result.notes.get(0).contains("other side"));
    }
    @Test public void partialRoutingCountsAcceptedAndRemainingConnections() {
        Project p=open();Component a=part(p,"resistor_0805","R1",20,30),b=part(p,"resistor_0805","R2",40,30);a.bottom=true;b.bottom=true;wire(p,a,"1",b,"1","B");
        AutoRouter.Result result=AutoRouter.route(p,0,.3,.5);assertEquals(1,result.routed);assertEquals(1,result.remaining);assertFalse(result.notes.isEmpty());
    }
    @Test public void cellLimitAndWidthRulesRejectUnboundedOrInvalidRequests() {
        Project p=open();p.boardWidth=1000;p.boardHeight=1000;
        try{AutoRouter.route(p,0,.3,.1);fail();}catch(IllegalArgumentException expected){assertTrue(expected.getMessage().contains("300000"));}
        AutoRouter.Result below=AutoRouter.route(open(),0,.05,.5);assertEquals(0,below.routed);assertTrue(below.notes.get(0).contains("net class minimum"));
    }
    @Test public void cancellationReturnsAnUnmodifiedDetachedResult() {
        Project p=open();String before=ProjectCodec.encode(p);
        try{Thread.currentThread().interrupt();AutoRouter.Result result=AutoRouter.route(p,0,.3,.5);assertEquals(0,result.routed);assertEquals(1,result.remaining);assertEquals(before,ProjectCodec.encode(result.project));assertTrue(result.notes.get(0).contains("cancelled"));}
        finally{Thread.interrupted();}
    }
}
