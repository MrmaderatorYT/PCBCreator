package com.ccs.pcbcreator.core;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

/** Behavioral checks for fabrication hazards, including the historical demo short. */
public class RulesCheckerTest {
    private static boolean has(Project p,String code){return RulesChecker.check(p).stream().anyMatch(i->code.equals(i.code));}
    private static Component part(Project p,String id,String reference,double x,double y) {
        Component c=new Component();c.libraryId=id;c.reference=reference;c.x=x;c.y=y;c.sx=x;c.sy=y;p.components.add(c);return c;
    }
    private static void wire(Project p,Component a,String ap,Component b,String bp,String net) {
        Wire w=new Wire();w.fromComponent=a.id;w.fromPin=ap;w.toComponent=b.id;w.toPin=bp;w.net=net;p.wires.add(w);Connectivity.rebuild(p);
    }
    private static Track route(Project p,Component a,Component b,String net,int layer) {
        Track t=new Track();t.net=net;t.layer=layer;
        t.points.add(Geometry.padPosition(a,Library.get(a.libraryId).pad("1")));
        t.points.add(Geometry.padPosition(b,Library.get(b.libraryId).pad("1")));p.tracks.add(t);return t;
    }
    private static Project crossing(boolean sameLayer) {
        Project p=Project.blank("Layer crossing");
        Component a=part(p,"header_1x02","J1",10,10),b=part(p,"header_1x02","J2",30,30),c=part(p,"header_1x02","J3",30,10),d=part(p,"header_1x02","J4",10,30);
        wire(p,a,"1",b,"1","A");wire(p,c,"1",d,"1","B");
        route(p,a,b,"A",0);route(p,c,d,"B",sameLayer?0:1);return p;
    }
    @Test public void bundledDemoHasNoCriticalRuleFailures() {
        List<Issue> issues=RulesChecker.check(Project.demo());
        assertFalse(issues.toString(),issues.stream().anyMatch(Issue::isError));
    }
    @Test public void sameLayerCrossingsShortButOppositeLayersDoNot() {
        assertTrue(has(crossing(true),"COPPER_SHORT"));
        assertFalse(RulesChecker.check(crossing(false)).toString(),has(crossing(false),"COPPER_SHORT"));
        assertFalse(has(crossing(false),"UNROUTED"));
    }
    @Test public void viaConnectsBothLayersAndCannotCrossAnotherNet() {
        Project p=crossing(false);Via v=new Via();v.net="A";v.x=20;v.y=18.73;p.vias.add(v);
        assertTrue(has(p,"COPPER_SHORT"));
    }
    @Test public void differentSidesSmdPadsRemainIsolated() {
        Project p=Project.blank("SMD sides");part(p,"resistor_0805","R1",20,20);
        Component bottom=part(p,"resistor_0805","R2",20,20);bottom.bottom=true;
        assertFalse(has(p,"COPPER_SHORT"));assertFalse(has(p,"COPPER_CLEARANCE"));
    }
    @Test public void trackNearRectangularPadCornerUsesActualRotatedOutline() {
        Component c=new Component();c.x=20;c.y=20;c.rotation=45;
        Pad pad=new Pad("1",0,0,4,1,0,false);
        CopperGeometry.Shape shape=CopperGeometry.pad(c,pad,0,0);
        Point outside=CopperGeometry.local(c,new Point(20,20),0,1);
        CopperGeometry.Shape circle=CopperGeometry.stroke("test","different",0,outside,outside,.2);
        assertEquals(.4,CopperGeometry.distance(shape,circle),1e-8);
        Point corner=CopperGeometry.local(c,new Point(20,20),2,.5);
        assertTrue(CopperGeometry.distance(shape,CopperGeometry.stroke("touch","",0,corner,corner,.2))<0);
    }
    @Test public void boardEdgeAndNarrowTraceAreCritical() {
        Project p=Project.demo();Track t=p.tracks.get(0);t.width=.1;t.points.add(new Point(-1,15));
        assertTrue(has(p,"TRACK_WIDTH"));assertTrue(has(p,"BOARD_EDGE"));
    }
    @Test public void drillSizeAnnularRingAndHoleSpacingAreCheckedEvenOnSameNet() {
        Project p=Project.demo();Via a=new Via();a.net="GND";a.x=20;a.y=30;a.diameter=.5;a.drill=.29;p.vias.add(a);
        assertTrue(has(p,"DRILL_SIZE"));
        a.drill=.45;assertTrue(has(p,"ANNULAR_RING"));
        a.diameter=.8;a.drill=.4;Via b=a.copy();b.id="second-via";b.x=20.5;p.vias.add(b);
        assertTrue(has(p,"DRILL_CLEARANCE"));
    }
    @Test public void disconnectedPinsProduceUnroutedErrorAndNoFalseConnectivity() {
        Project p=Project.demo();p.tracks.clear();assertTrue(has(p,"UNROUTED"));
    }
    @Test public void conflictingPowerAndDrivenOutputsAreRejected() {
        Project p=Project.blank("Power conflict");Component a=part(p,"lm7805_to220","U1",20,20),b=part(p,"lm7805_to220","U2",40,20);
        wire(p,a,"3",b,"3","V5");assertTrue(has(p,"POWER_OUTPUT_CONFLICT"));
        p=Project.blank("Output conflict");a=part(p,"ne555_dip8","U1",20,20);b=part(p,"ne555_dip8","U2",40,20);
        wire(p,a,"3",b,"3","OUT");assertTrue(has(p,"OUTPUT_CONFLICT"));
    }
    @Test public void netNameConflictAndUnsupportedCopperBlockFabrication() {
        Project p=Project.blank("Named nets");Component a=part(p,"resistor_axial","R1",20,20),b=part(p,"resistor_axial","R2",40,20),c=part(p,"resistor_axial","R3",60,20);
        wire(p,a,"1",b,"1","A");wire(p,b,"1",c,"1","B");assertTrue(has(p,"NET_NAME_CONFLICT"));
        Zone z=new Zone();z.net="MISSING";z.points.add(new Point(2,2));z.points.add(new Point(8,2));z.points.add(new Point(8,8));p.zones.add(z);assertTrue(has(p,"UNKNOWN_ZONE_NET"));
        p.copperLayers=4;assertTrue(has(p,"INVALID_STACKUP"));
    }
    @Test public void silkscreenOffBoardIsCriticalAndMaskOverlapIsVisible() {
        Project p=Project.demo();Label l=new Label();l.text="PCB";l.x=59;l.y=5;p.labels.add(l);assertTrue(has(p,"SILK_OFF_BOARD"));
        l.x=12;l.y=19;assertTrue(has(p,"SILK_MASK_CLEARANCE"));
    }
    @Test public void padDiagnosticsSelectTheOwningComponent() {
        Project p=Project.blank("Edge pad");Component c=part(p,"header_1x02","J1",.1,10);c.id="component:header";
        Issue edge=RulesChecker.check(p).stream().filter(i->i.code.equals("BOARD_EDGE")).findFirst().orElseThrow(AssertionError::new);
        assertEquals(c.id,edge.objectId);
    }
    @Test public void checksDoNotMutateEditorSnapshot() {
        Project p=Project.demo();String before=ProjectCodec.encode(p);RulesChecker.check(p);assertEquals(before,ProjectCodec.encode(p));
    }
    @Test public void excessiveEngravingTextFailsBeforeAllocatingUnboundedGeometry() {
        Project p=Project.blank("Font bound");
        for(int i=0;i<5;i++){Label l=new Label();l.text="W".repeat(4000);l.x=10;l.y=10;p.labels.add(l);}
        assertTrue(has(p,"SILK_COMPLEXITY"));
    }
}
