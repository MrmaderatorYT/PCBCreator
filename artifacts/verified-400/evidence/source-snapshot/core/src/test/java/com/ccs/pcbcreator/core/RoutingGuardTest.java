package com.ccs.pcbcreator.core;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class RoutingGuardTest {
    private static Project board() {
        Project p=Project.blank("Routing guard");Component c=new Component();c.libraryId="resistor_0805";c.reference="R1";c.x=10;c.y=10;c.pinNets.put("1","A");c.pinNets.put("2","B");p.components.add(c);return p;
    }
    private static Track track(String net,int layer,double ax,double ay,double bx,double by) {
        Track t=new Track();t.net=net;t.layer=layer;t.width=.3;t.points.add(new Point(ax,ay));t.points.add(new Point(bx,by));return t;
    }
    private static Via via(String net,double x,double y) {Via v=new Via();v.net=net;v.x=x;v.y=y;v.diameter=.8;v.drill=.3;return v;}
    private static boolean has(List<Issue> issues,String code){for(Issue issue:issues){assertTrue(issue.isError());if(code.equals(issue.code))return true;}return false;}

    @Test public void onlyCandidateViolationsAreReturnedAndUnroutedNetsDoNotBlockRepair() {
        Project p=board();Track invalid=track("B",0,1,1,2,1);invalid.width=.8;p.tracks.add(invalid);
        Component remote=p.components.get(0).copy();remote.id=Ids.newId();remote.reference="R2";remote.x=90;remote.y=70;p.components.add(remote);
        assertTrue(RoutingGuard.validateTrack(p,track("A",0,30,40,70,40)).isEmpty());
        assertFalse(Connectivity.ratsnest(p).isEmpty());
    }
    @Test public void differentNetCrossingIsRejectedOnlyOnTheSameCopperLayer() {
        Project p=board();Track obstacle=track("B",1,50,30,50,50);p.tracks.add(obstacle);
        assertTrue(RoutingGuard.validateTrack(p,track("A",0,30,40,70,40)).isEmpty());
        assertTrue(has(RoutingGuard.validateTrack(p,track("A",1,30,40,70,40)),"COPPER_SHORT"));
        assertTrue(has(RoutingGuard.validateVia(p,via("A",50,40)),"COPPER_SHORT"));
    }
    @Test public void actualStrokeWidthsEnforceClearanceWithoutTreatingOwnNetAsAnObstacle() {
        Project p=board();Track obstacle=track("B",0,30,40,70,40);p.tracks.add(obstacle);
        assertTrue(has(RoutingGuard.validateTrack(p,track("A",0,30,40.45,70,40.45)),"COPPER_CLEARANCE"));
        assertTrue(RoutingGuard.validateTrack(p,track("A",0,30,40.5,70,40.5)).isEmpty());
        obstacle.net="A";assertTrue(RoutingGuard.validateTrack(p,track("A",0,30,40,70,40)).isEmpty());
    }
    @Test public void customRotatedBottomRectanglesUseTheirExactPhysicalLayerAndOutline() {
        Project p=board();Part custom=new Part("custom_rotated","Rotated","Test","U","",8,4,
                Arrays.asList(new Pin("1","B","passive",0,0),new Pin("2","A","passive",-10,0)),
                Arrays.asList(new Pad("1",0,0,4,1,0,false),new Pad("2",-10,0,1,1,0,false)));
        p.customParts.add(custom);Component c=new Component();c.libraryId=custom.id;c.reference="U1";c.x=50;c.y=40;c.bottom=true;c.rotation=45;c.pinNets.put("1","B");c.pinNets.put("2","A");p.components.add(c);
        assertTrue(RoutingGuard.validateTrack(p,track("A",0,48,40,52,40)).isEmpty());
        assertTrue(has(RoutingGuard.validateTrack(p,track("A",1,48,40,52,40)),"COPPER_SHORT"));
        assertTrue(RoutingGuard.validateTrack(p,track("A",1,50.8,39.2,51.2,38.8)).isEmpty());
    }
    @Test public void throughHolePadsOccupyBothLayersAndViaDrillsKeepWallSpacingOnOwnNet() {
        Project p=board();Component h=new Component();h.libraryId="header_1x02";h.reference="J1";h.x=50;h.y=40;h.pinNets.put("1","B");h.pinNets.put("2","A");p.components.add(h);
        Point pad=Geometry.padPosition(h,p.part(h.libraryId).pad("1"));
        for(int layer=0;layer<2;layer++)assertTrue(has(RoutingGuard.validateTrack(p,track("A",layer,pad.x-3,pad.y,pad.x+3,pad.y)),"COPPER_SHORT"));
        Via first=via("A",70,40);p.vias.add(first);assertTrue(has(RoutingGuard.validateVia(p,via("A",70.4,40)),"DRILL_CLEARANCE"));
        Point own=Geometry.padPosition(h,p.part(h.libraryId).pad("2"));assertTrue(has(RoutingGuard.validateVia(p,via("A",own.x,own.y)),"DRILL_CLEARANCE"));
    }
    @Test public void roundedStrokeAndViaBoundariesIncludeCopperRadius() {
        Project p=board();assertTrue(has(RoutingGuard.validateTrack(p,track("A",0,.44,20,10,20)),"BOARD_EDGE"));
        assertTrue(RoutingGuard.validateTrack(p,track("A",0,.45,20,10,20)).isEmpty());
        assertTrue(has(RoutingGuard.validateVia(p,via("A",.69,20)),"BOARD_EDGE"));
        assertTrue(RoutingGuard.validateVia(p,via("A",.7,20)).isEmpty());
    }
    @Test public void invalidViaDrillAnnularRingAndUnknownNetsAreExplicitErrors() {
        Project p=board();Via v=via("A",40,40);v.drill=.29;assertTrue(has(RoutingGuard.validateVia(p,v),"DRILL_SIZE"));
        v.drill=.65;assertTrue(has(RoutingGuard.validateVia(p,v),"ANNULAR_RING"));
        v=via("unknown",40,40);assertTrue(has(RoutingGuard.validateVia(p,v),"UNKNOWN_VIA_NET"));
        Track t=track("",0,30,40,70,40);assertTrue(has(RoutingGuard.validateTrack(p,t),"UNASSIGNED_TRACK"));
        t.net="A";t.width=.1;assertTrue(has(RoutingGuard.validateTrack(p,t),"TRACK_WIDTH"));
        t.width=.3;t.layer=2;assertTrue(has(RoutingGuard.validateTrack(p,t),"TRACK_LAYER"));
    }
    @Test public void candidateAlreadyInProjectIsExcludedButAtomicTransitionPeersAreChecked() {
        Project p=board();Track t=track("A",0,30,40,70,40);p.tracks.add(t);
        assertTrue(RoutingGuard.validateTrack(p,t).isEmpty());
        Via v=via("A",70,40);p.vias.add(v);assertTrue(RoutingGuard.validateTrack(p,t).isEmpty());assertTrue(RoutingGuard.validateVia(p,v).isEmpty());
        Track peer=track("B",1,65,40,75,40);p.tracks.add(peer);assertTrue(has(RoutingGuard.validateVia(p,v),"COPPER_SHORT"));
    }
    @Test public void cancellationAndBudgetExhaustionNeverReturnAnUncheckedSuccess() {
        Project p=board();Thread.currentThread().interrupt();
        try{assertTrue(has(RoutingGuard.validateTrack(p,track("A",0,30,40,70,40)),"ROUTING_CANCELLED"));}finally{Thread.interrupted();}
        Track candidate=new Track();candidate.net="A";candidate.width=.3;
        for(int i=0;i<200_000;i++)candidate.points.add(new Point(30+(i%2)*40,40));
        for(int i=0;i<20;i++)p.tracks.add(track("B",1,40+i*.01,30,40+i*.01,50));
        // Repeated comparisons exhaust the work cap while deduplication keeps
        // the actual clearance report small.
        p.tracks.clear();for(int i=0;i<20;i++)p.tracks.add(track("B",0,30+i*.01,40.49,70,40.49));
        assertTrue(has(RoutingGuard.validateTrack(p,candidate),"ROUTING_LIMIT"));
    }
}
