package com.ccs.pcbcreator.core;

import java.util.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.Test;
import static org.junit.Assert.*;

/** Electrical identity, page scope and transactional graph edits are independent of drawing overlap. */
public final class SchematicTopologyTest {
    @Test public void sameCoordinatesAndLocalTextOnDifferentSheetsNeverShort() {
        Project p = twoSheets(); Component root=p.components.get(0), child=p.components.get(1);
        local(p,root,"DATA");local(p,child,"DATA");Connectivity.rebuild(p);ProjectValidator.validate(p);
        assertEquals(root.sx,child.sx,0);assertEquals(root.sy,child.sy,0);
        assertNotEquals(root.pinNets.get("1"),child.pinNets.get("1"));assertTrue(root.pinNets.get("1").startsWith("N$L"));assertTrue(p.netConflicts.isEmpty());
        Project decoded=ProjectCodec.decode(ProjectCodec.encode(p));assertEquals(p.components.get(0).pinNets,decoded.components.get(0).pinNets);assertNotEquals(decoded.components.get(0).pinNets,decoded.components.get(1).pinNets);
    }
    @Test public void globalPortsConnectAllPagesIncludingExplicitNamesWithNPrefix() {
        Project p=twoSheets();global(p,p.components.get(0),"N$POWER");global(p,p.components.get(1),"N$POWER");Connectivity.rebuild(p);ProjectValidator.validate(p);
        assertEquals("N$POWER",p.components.get(0).pinNets.get("1"));assertEquals(p.components.get(0).pinNets,p.components.get(1).pinNets);
    }
    @Test public void onlyAnExplicitParentChildBindingConnectsLocalAliasesAcrossPages() {
        Project p=twoSheets();Component root=p.components.get(0),child=p.components.get(1);local(p,root,"TOP_DATA");local(p,child,"CHILD_DATA");Connectivity.rebuild(p);
        String before=child.pinNets.get("1");assertNotEquals(root.pinNets.get("1"),before);
        HierarchicalPort port=binding(root,child);p.hierarchicalPorts.add(port);Connectivity.rebuild(p);ProjectValidator.validate(p);
        assertEquals(root.pinNets.get("1"),child.pinNets.get("1"));assertTrue(p.netConflicts.isEmpty());
        p.hierarchicalPorts.clear();Connectivity.rebuild(p);assertEquals(before,child.pinNets.get("1"));assertNotEquals(root.pinNets.get("1"),before);
    }
    @Test public void equalHierarchicalInterfaceNamesOnSiblingPagesDoNotInventAnElectricalJoin() {
        Project p=twoSheets();Component root=p.components.get(0),first=p.components.get(1);
        SchematicSheet s=new SchematicSheet();s.id="child2";s.name="Second";p.sheets.add(s);Component second=component("c","R3",s.id,20,20);p.components.add(second);
        NetPort one=local(p,first,"DATA"),two=local(p,second,"DATA");global(p,root,"ROOT");
        p.hierarchicalPorts.add(binding(root,first));Connectivity.rebuild(p);assertEquals("ROOT",first.pinNets.get("1"));assertNotEquals(first.pinNets.get("1"),second.pinNets.get("1"));
        assertEquals(one.name,two.name);
    }
    @Test public void explicitJunctionSplitKeepsAnonymousNetAndCopperWhileCrossingRemainsSeparate() {
        Project p=crossing();String a=p.components.get(0).pinNets.get("1"),b=p.components.get(2).pinNets.get("1");
        Track copper=new Track();copper.net=a;copper.points.add(new Point(10,10));copper.points.add(new Point(20,10));p.tracks.add(copper);
        Junction junction=SchematicTopology.splitWire(p,"horizontal",new Point(30,20),0);
        assertEquals(1,p.junctions.size());assertEquals(3,p.wires.size());assertEquals(a,junction.net);assertEquals(a,p.components.get(0).pinNets.get("1"));assertEquals(a,copper.net);
        assertEquals(b,p.components.get(2).pinNets.get("1"));assertNotEquals(a,b);
        SchematicTopology.joinWires(p,Arrays.asList("horizontal","vertical"),new Point(30,20),0);
        assertEquals(1,p.junctions.size());assertEquals(4,p.wires.size());assertEquals(a,p.components.get(2).pinNets.get("1"));assertEquals(a,p.components.get(3).pinNets.get("1"));
        assertTrue(SchematicTopology.diagnostics(p).isEmpty());
    }
    @Test public void joiningSelectedDifferentlyNamedNetsReportsPersistentConflictInsteadOfRelabellingSilently() {
        Project p=crossing();p.wires.get(0).net="ONE";p.wires.get(1).net="TWO";Connectivity.rebuild(p);
        SchematicTopology.joinWires(p,Arrays.asList("horizontal","vertical"),new Point(30,20),0);
        assertFalse(p.netConflicts.isEmpty());assertTrue(RulesChecker.check(p).stream().anyMatch(i->i.code.equals("NET_NAME_CONFLICT")));
        Project restored=ProjectCodec.decode(ProjectCodec.encode(p));assertFalse(restored.netConflicts.isEmpty());
    }
    @Test public void failedJoinIsAtomicAndSuccessfulJoinHasOneUndoStepIncludingNetRemap() {
        Project p=crossing();String encoded=ProjectCodec.encode(p);
        invalid(()->SchematicTopology.joinWires(p,Arrays.asList("horizontal","missing"),new Point(30,20),0),"Missing");assertEquals(encoded,ProjectCodec.encode(p));
        invalid(()->SchematicTopology.joinWires(p,Arrays.asList("horizontal","vertical"),new Point(5,5),0),"outside");assertEquals(encoded,ProjectCodec.encode(p));
        EditorSession session=new EditorSession(p);session.edit("Join selected wires",draft->SchematicTopology.joinWires(draft,Arrays.asList("horizontal","vertical"),new Point(30,20),0));
        assertEquals(1,session.project().junctions.size());assertTrue(session.canUndo());assertTrue(session.undo());assertEquals(encoded,ProjectCodec.encode(session.project()));assertTrue(session.redo());assertEquals(1,session.project().junctions.size());
    }
    @Test public void junctionAtPinKeepsNumberedTerminalIdentityAndMovesWithDrawingEndpoints() {
        Project p=crossing();Wire horizontal=p.wires.get(0);Point endpoint=horizontal.points.get(0);
        Junction j=SchematicTopology.splitWire(p,horizontal.id,endpoint,0);assertEquals(3,p.wires.size());assertEquals(1,p.junctions.size());
        assertEquals(horizontal.fromComponent,p.wires.get(0).fromComponent);assertEquals(horizontal.fromPin,p.wires.get(0).fromPin);
        assertEquals(p.components.get(0).pinNets.get("1"),j.net);
        Wire bridge=p.wires.get(2);assertEquals(p.components.get(0).id,bridge.fromComponent);assertEquals(j.id,bridge.toJunction);
        p.components.get(0).sx+=4;Connectivity.rebuild(p);assertEquals(endpoint.x+4,bridge.points.get(0).x,1e-9);assertEquals(endpoint,bridge.points.get(1));
    }
    @Test public void malformedTreeCrossSheetWireMixedEndpointsAndDuplicateInterfacesAreRejected() {
        Project p=twoSheets();p.sheets.get(0).parentId="child";invalid(()->ProjectValidator.validate(p),"cycle");p.sheets.get(0).parentId="";
        Wire wire=wire(p,p.components.get(0),p.components.get(1),"cross");p.wires.add(wire);invalid(()->ProjectValidator.validate(p),"same sheet");p.wires.clear();
        Junction j=new Junction();j.id="node";p.junctions.add(j);Wire mixed=new Wire();mixed.fromComponent="a";mixed.fromPin="1";mixed.fromJunction=j.id;mixed.toComponent="a";mixed.toPin="2";p.wires.add(mixed);invalid(()->ProjectValidator.validate(p),"both");p.wires.clear();
        HierarchicalPort h=binding(p.components.get(0),p.components.get(1));p.hierarchicalPorts.add(h);HierarchicalPort duplicate=h.copy();duplicate.id="duplicate";p.hierarchicalPorts.add(duplicate);invalid(()->ProjectValidator.validate(p),"Duplicate hierarchical");
        p.hierarchicalPorts.remove(1);p.sheets.get(0).parentId="missing";invalid(()->ProjectValidator.validate(p),"Unknown");
    }
    @Test public void hierarchyLimitsFailBeforeUnboundedTraversal() {
        Project p=Project.blank("Depth");String parent="";
        for(int i=0;i<17;i++){SchematicSheet s=new SchematicSheet();s.id="s"+i;s.name="Sheet"+i;s.parentId=parent;p.sheets.add(s);parent=s.id;}
        invalid(()->ProjectValidator.validate(p),"16 levels");p.sheets.clear();
        for(int i=0;i<65;i++){SchematicSheet s=new SchematicSheet();s.id="s"+i;s.name="Sheet"+i;p.sheets.add(s);}invalid(()->ProjectValidator.validate(p),"64 child");
    }
    @Test public void localRenamePreservesScopeAndGlobalRenameDoesNotPartiallyMutateLocalDocument() {
        Project p=twoSheets();NetPort root=local(p,p.components.get(0),"DATA"),child=local(p,p.components.get(1),"DATA");Connectivity.rebuild(p);
        String localNet=p.components.get(0).pinNets.get("1"),encoded=ProjectCodec.encode(p);
        invalid(()->Connectivity.renameNet(p,localNet,"BAD"),"local");assertEquals(encoded,ProjectCodec.encode(p));
        Connectivity.renamePortNet(p,root.id,"RENAMED");assertEquals("RENAMED",root.name);assertEquals("DATA",child.name);assertNotEquals(localNet,p.components.get(0).pinNets.get("1"));
    }
    @Test public void newModelFieldsParticipateInSnapshotIsolationNoOpEqualityDirtyStateAndBounds() {
        Project p=twoSheets();local(p,p.components.get(0),"DATA");local(p,p.components.get(1),"DATA");p.hierarchicalPorts.add(binding(p.components.get(0),p.components.get(1)));Connectivity.rebuild(p);
        EditorSession session=new EditorSession(p);session.edit("No change",draft->{});assertFalse(session.canUndo());
        session.edit("Rename page",draft->draft.sheets.get(0).name="Renamed");assertTrue(session.isDirty());assertTrue(session.undo());assertFalse(session.isDirty());
        session.edit("Direction",draft->draft.hierarchicalPorts.get(0).direction="input");assertEquals("input",session.project().hierarchicalPorts.get(0).direction);
        Project snapshot=session.project();snapshot.hierarchicalPorts.get(0).name="Outside";assertNotEquals("Outside",session.project().hierarchicalPorts.get(0).name);
        Project current=session.project();assertTrue(ProjectContent.serializedUpperBoundBytes(current)>=ProjectCodec.encode(current).getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        assertTrue(ProjectContent.estimatedHeapBytes(current)>ProjectContent.estimatedHeapBytes(Project.blank("Empty")));
        String json=ProjectCodec.encode(current);assertEquals(json,ProjectCodec.encode(ProjectCodec.decode(json)));
    }
    @Test public void svgSeparatesPagesIncludesPortsAndJunctionsAndKiCadRejectsUnsupportedHierarchy() throws Exception {
        Project p=twoSheets();local(p,p.components.get(0),"A<&");local(p,p.components.get(1),"B");p.hierarchicalPorts.add(binding(p.components.get(0),p.components.get(1)));Connectivity.rebuild(p);
        String svg=ManufacturingExporter.svg(p,true);DocumentBuilderFactory factory=DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);
        org.w3c.dom.Document doc=factory.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(svg.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        org.w3c.dom.NodeList groups=doc.getElementsByTagNameNS("http://www.w3.org/2000/svg","g");List<String> transforms=new ArrayList<>();int pages=0,ports=0,interfaces=0;
        for(int i=0;i<groups.getLength();i++){org.w3c.dom.Element g=(org.w3c.dom.Element)groups.item(i);if(g.hasAttribute("data-sheet-id")){pages++;transforms.add(g.getAttribute("transform"));}if(g.hasAttribute("data-port-id"))ports++;if(g.hasAttribute("data-hierarchical-port-id"))interfaces++;}
        assertEquals(2,pages);assertNotEquals(transforms.get(0),transforms.get(1));assertEquals(2,ports);assertEquals(2,interfaces);assertTrue(svg.contains("A&lt;&amp;"));
        invalid(()->KiCadExporter.schematic(p),"hierarchical");assertTrue(KiCadExporter.pcb(p).startsWith("(kicad_pcb"));
        Project one=crossing();SchematicTopology.splitWire(one,"horizontal",new Point(30,20),0);String junctionSvg=ManufacturingExporter.svg(one,true);assertTrue(junctionSvg.contains("data-junction-id"));
    }
    @Test public void kicadJunctionExportPreservesExplicitGraphOrRejectsSeparateCrossing() {
        Project p=crossing();SchematicTopology.splitWire(p,"horizontal",new Point(30,20),0);
        invalid(()->KiCadExporter.schematic(p),"junction overlaps");
        SchematicTopology.joinWires(p,Arrays.asList("horizontal","vertical"),new Point(30,20),0);
        SExpression.Node exported=SExpression.read(KiCadExporter.schematic(p));assertEquals(1,exported.children("junction").size());assertEquals(4,exported.children("wire").size());
    }
    @Test public void orphanNodesAndUnattachedHierarchyHaveSchematicErcWarnings() {
        Project p=twoSheets();Junction j=new Junction();j.id="orphan";p.junctions.add(j);p.hierarchicalPorts.add(binding(p.components.get(0),p.components.get(1)));Connectivity.rebuild(p);ProjectValidator.validate(p);
        List<Issue> issues=SchematicTopology.diagnostics(p);assertTrue(issues.stream().anyMatch(i->i.code.equals("DANGLING_JUNCTION")));assertTrue(issues.stream().anyMatch(i->i.code.equals("DANGLING_HIERARCHICAL_PORT")));
    }

    private static Project twoSheets(){Project p=Project.blank("Hierarchy");SchematicSheet sheet=new SchematicSheet();sheet.id="child";sheet.name="Power";p.sheets.add(sheet);p.components.add(component("a","R1","",20,20));p.components.add(component("b","R2",sheet.id,20,20));return p;}
    private static Component component(String id,String reference,String sheet,double x,double y){Component c=new Component();c.id=id;c.reference=reference;c.libraryId="resistor_0805";c.sheetId=sheet;c.sx=x;c.sy=y;c.x=10+reference.charAt(1)*1.5;c.y=30;return c;}
    private static NetPort local(Project p,Component c,String name){NetPort port=global(p,c,name);port.scope=NetPort.LOCAL;return port;}
    private static NetPort global(Project p,Component c,String name){NetPort port=new NetPort();port.componentId=c.id;port.pin="1";port.sheetId=c.sheetId;port.name=name;p.ports.add(port);return port;}
    private static HierarchicalPort binding(Component parent,Component child){HierarchicalPort h=new HierarchicalPort();h.parentSheetId=parent.sheetId;h.childSheetId=child.sheetId;h.parentComponent=parent.id;h.parentPin="1";h.childComponent=child.id;h.childPin="1";h.name="DATA";return h;}
    private static Wire wire(Project p,Component a,Component b,String id){Wire w=new Wire();w.id=id;w.sheetId=a.sheetId;w.fromComponent=a.id;w.fromPin="1";w.toComponent=b.id;w.toPin="1";w.points.add(Geometry.pinPosition(a,p.part(a.libraryId).pin("1")));w.points.add(Geometry.pinPosition(b,p.part(b.libraryId).pin("1")));return w;}
    private static Project crossing(){Project p=Project.blank("Crossing");Component a=component("a","R1","",6,20),b=component("b","R2","",66,20),c=component("c","R3","",30,6),d=component("d","R4","",30,46);a.sx=-6;a.schematicRotation=180;c.sy=-6;c.schematicRotation=270;d.schematicRotation=90;p.components.addAll(Arrays.asList(a,b,c,d));p.wires.add(wire(p,a,b,"horizontal"));p.wires.add(wire(p,c,d,"vertical"));Connectivity.rebuild(p);return p;}
    private static void invalid(Runnable action,String fragment){try{action.run();fail("Invalid input accepted: "+fragment);}catch(IllegalArgumentException error){assertTrue(error.getMessage(),error.getMessage().contains(fragment));}}
}
