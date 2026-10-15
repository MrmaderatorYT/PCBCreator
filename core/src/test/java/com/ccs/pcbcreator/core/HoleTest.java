package com.ccs.pcbcreator.core;

import java.util.List;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class HoleTest {
    private static Hole hole(double x,double y,double diameter){Hole h=new Hole();h.x=x;h.y=y;h.diameter=diameter;return h;}
    private static boolean has(List<Issue> issues,String code){return issues.stream().anyMatch(i->i.isError()&&i.code.equals(code));}
    private static Project board(){Project p=Project.blank("Mechanical");Component c=new Component();c.libraryId="resistor_0805";c.reference="R1";c.x=10;c.y=10;c.pinNets.put("1","A");c.pinNets.put("2","B");p.components.add(c);return p;}
    private static Track track(int layer,double y){Track t=new Track();t.net="A";t.layer=layer;t.width=.3;t.points.add(new Point(30,y));t.points.add(new Point(70,y));return t;}

    @Test public void optionalVersionOneHolesRoundTripCopyAndUndoWithoutMutatingTheSource() {
        Project legacy=ProjectCodec.decode(ProjectCodec.encode(Project.demo()));assertTrue(legacy.holes.isEmpty());
        Project p=Project.blank("Hole document");p.holes.add(hole(20,30,3.2));String saved=ProjectCodec.encode(p);Project restored=ProjectCodec.decode(saved);
        assertEquals(saved,ProjectCodec.encode(restored));assertTrue(ProjectContent.same(p,restored));assertTrue(ProjectContent.serializedUpperBoundBytes(p)>=saved.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        Project copy=p.copy();copy.holes.get(0).diameter=4;assertEquals(3.2,p.holes.get(0).diameter,0);assertFalse(ProjectContent.same(p,copy));
        EditorSession session=new EditorSession(p);session.edit("Resize hole",q->q.holes.get(0).diameter=4);assertTrue(session.undo());assertEquals(3.2,session.project().holes.get(0).diameter,0);assertEquals(3.2,p.holes.get(0).diameter,0);
    }
    @Test public void holeGeometryAndObjectIdentifiersAreStructurallyValidated() {
        Project p=board();Hole h=hole(Double.NaN,20,3.2);p.holes.add(h);
        try{ProjectValidator.validate(p);fail();}catch(IllegalArgumentException expected){assertTrue(expected.getMessage().contains("coordinate"));}
        h.x=20;h.diameter=0;try{ProjectValidator.validate(p);fail();}catch(IllegalArgumentException expected){assertTrue(expected.getMessage().contains("diameter"));}
        h.diameter=3.2;h.id=p.components.get(0).id;try{ProjectValidator.validate(p);fail();}catch(IllegalArgumentException expected){assertTrue(expected.getMessage().contains("Duplicate"));}
    }
    @Test public void physicalHoleBlocksCopperOnBothLayersRegardlessOfItsLogicalNet() {
        for(int layer=0;layer<2;layer++){Project p=board();p.holes.add(hole(50,40,3.2));Track t=track(layer,40);p.tracks.add(t);
            assertTrue(has(RulesChecker.check(p),"HOLE_COPPER_CLEARANCE"));assertTrue(has(RoutingGuard.validateTrack(p,t),"HOLE_COPPER_CLEARANCE"));
            Via v=new Via();v.net="A";v.x=50;v.y=40;assertTrue(has(RoutingGuard.validateVia(p,v),"HOLE_COPPER_CLEARANCE"));assertTrue(has(RoutingGuard.validateVia(p,v),"DRILL_CLEARANCE"));
        }
    }
    @Test public void candidateHoleChecksCopperPadsViaAndAllDrillsWithoutAnAnnularRing() {
        Project p=board();Hole safe=hole(50,40,3.2);assertTrue(RoutingGuard.validateHole(p,safe).isEmpty());p.holes.add(safe);assertTrue(RoutingGuard.validateHole(p,safe).isEmpty());
        p.tracks.add(track(1,40));assertTrue(has(RoutingGuard.validateHole(p,safe),"HOLE_COPPER_CLEARANCE"));p.tracks.clear();
        Via via=new Via();via.net="A";via.x=50;via.y=40;p.vias.add(via);assertTrue(has(RoutingGuard.validateHole(p,safe),"DRILL_CLEARANCE"));p.vias.clear();
        Hole adjacent=hole(51,40,3.2);assertTrue(has(RoutingGuard.validateHole(p,adjacent),"DRILL_CLEARANCE"));
        Component through=new Component();through.libraryId="header_1x02";through.reference="J1";through.x=50;through.y=40;p.components.add(through);Point pad=Geometry.padPosition(through,p.part(through.libraryId).pad("1"));
        assertTrue(has(RoutingGuard.validateHole(p,hole(pad.x,pad.y,3.2)),"HOLE_COPPER_CLEARANCE"));assertTrue(has(RoutingGuard.validateHole(p,hole(pad.x,pad.y,3.2)),"DRILL_CLEARANCE"));
    }
    @Test public void drilledWallMarginsAndMinimumDrillApplyToMechanicalHoles() {
        Project p=Project.blank("Edges");Hole h=hole(1.89,20,3.2);p.holes.add(h);assertTrue(has(RulesChecker.check(p),"HOLE_BOARD_EDGE"));assertTrue(has(RoutingGuard.validateHole(p,h),"HOLE_BOARD_EDGE"));
        h.x=1.9;assertTrue(RoutingGuard.validateHole(p,h).isEmpty());assertFalse(has(RulesChecker.check(p),"HOLE_BOARD_EDGE"));
        h.x=20;h.diameter=.29;assertTrue(has(RulesChecker.check(p),"DRILL_SIZE"));assertTrue(has(RoutingGuard.validateHole(p,h),"DRILL_SIZE"));
    }
    @Test public void mechanicalDrillExportHasRealDiametersAndNoCopperAnnuli() {
        Project p=Project.blank("NPTH");p.boardHeight=40;Hole h=hole(6,6,3.2);h.id="mounting";p.holes.add(h);Map<String,String> files=ManufacturingExporter.export(p);
        String drill=files.get("nonplated-drill.drl");assertTrue(drill.contains(";TYPE=NON_PLATED"));assertTrue(drill.contains("T01C3.200000"));assertTrue(drill.contains("X6.000000Y34.000000"));
        assertFalse(files.get("plated-drill.drl").contains("T01C"));assertFalse(files.get("top-copper.gtl").contains("D03*"));assertFalse(files.get("bottom-copper.gbl").contains("D03*"));
        assertTrue(files.get("top-mask.gts").contains("C,3.300000"));assertTrue(files.get("bottom-mask.gbs").contains("C,3.300000"));assertTrue(files.get("pcb.svg").contains("data-hole-id=\"mounting\" cx=\"6.000000\" cy=\"6.000000\" r=\"1.600000\""));
    }
    @Test public void unsafeMechanicalDrillingCannotBeExported() {
        Project p=Project.demo();p.holes.add(hole(12,20,3.2));
        try{ManufacturingExporter.export(p);fail();}catch(IllegalArgumentException expected){assertTrue(expected.getMessage().contains("HOLE_COPPER_CLEARANCE")||expected.getMessage().contains("DRILL_CLEARANCE"));}
    }
    @Test public void autoRouterDetoursAroundMechanicalHolesOnEitherLayer() {
        for(int layer=0;layer<2;layer++) {
            Project p=Project.blank("NPTH routing");p.boardWidth=60;p.boardHeight=40;Component a=new Component(),b=new Component();a.libraryId=b.libraryId="header_1x02";a.reference="J1";b.reference="J2";a.x=10;b.x=50;a.y=b.y=20;p.components.add(a);p.components.add(b);
            Wire w=new Wire();w.fromComponent=a.id;w.fromPin="1";w.toComponent=b.id;w.toPin="1";w.net="A";p.wires.add(w);Connectivity.rebuild(p);p.holes.add(hole(30,18.73,10));
            AutoRouter.Result result=AutoRouter.route(p,layer,.3,.5);assertEquals(result.notes.toString(),1,result.routed);assertEquals(0,result.remaining);assertTrue(result.project.tracks.get(0).points.size()>2);assertFalse(RulesChecker.check(result.project).toString(),RulesChecker.check(result.project).stream().anyMatch(Issue::isError));assertTrue(p.tracks.isEmpty());
        }
    }
    @Test public void unfilledZonesAndCancellationFailManualGuardsExplicitly() {
        Project p=board();Zone z=new Zone();z.points.add(new Point(10,10));z.points.add(new Point(20,10));z.points.add(new Point(20,20));p.zones.add(z);assertTrue(has(RoutingGuard.validateHole(p,hole(50,40,3.2)),"UNFILLED_ZONE"));assertTrue(has(RoutingGuard.validateTrack(p,track(0,40)),"UNFILLED_ZONE"));
        p.zones.clear();Thread.currentThread().interrupt();try{assertTrue(has(RoutingGuard.validateHole(p,hole(50,40,3.2)),"ROUTING_CANCELLED"));}finally{Thread.interrupted();}
    }
}
