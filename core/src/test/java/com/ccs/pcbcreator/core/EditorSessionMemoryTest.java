package com.ccs.pcbcreator.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import org.junit.Test;
import static org.junit.Assert.*;

public class EditorSessionMemoryTest {
    private static Project densePoints(int count) {
        Project p=Project.blank("Dense");Track t=new Track();
        for(int i=0;i<count;i++)t.points.add(new Point(i%100,(i/100)%100));p.tracks.add(t);return p;
    }
    @Test public void historyEvictsOldestSnapshotsByBytesAndRetainsRecentUndo() {
        EditorSession session=new EditorSession(densePoints(200_000));
        for(int i=1;i<=8;i++){int index=i;session.edit("Change",p->p.name="Step"+index);assertTrue(session.estimatedRetainedBytes()<=EditorSession.HISTORY_BUDGET_BYTES);}
        int retained=session.historySize();assertTrue(retained>0);assertTrue(retained<8);
        assertTrue(session.undo());assertEquals("Step7",session.project().name);
        int count=1;while(session.undo())count++;
        assertEquals(retained,count);assertEquals("Step"+(8-count),session.project().name);
    }
    @Test public void undoRedoMoveStatesWithoutGrowingTheCombinedRetainedBudget() {
        EditorSession session=new EditorSession(densePoints(50_000));
        session.edit("Remove geometry",p->p.tracks.clear());session.markSaved();session.edit("Name",p->p.name="Latest");
        long bytes=session.estimatedRetainedBytes();int states=session.historySize();
        while(session.undo()){assertEquals(bytes,session.estimatedRetainedBytes());assertEquals(states,session.historySize());}
        while(session.redo()){assertEquals(bytes,session.estimatedRetainedBytes());assertEquals(states,session.historySize());}
        assertEquals("Latest",session.project().name);assertTrue(session.isDirty());
    }
    @Test public void oversizedSerializedConstructorIsRejectedWithoutChangingItsSource() {
        Project p=Project.blank("Oversized");String text="W".repeat(4000);
        for(int i=0;i<6000;i++){Label l=new Label();l.text=text;p.labels.add(l);}
        assertTrue(ProjectContent.estimatedHeapBytes(p)>EditorSession.HISTORY_BUDGET_BYTES);
        try{new EditorSession(p);fail();}catch(IllegalArgumentException expected){assertTrue(expected.getMessage().contains("8 MiB"));}
        assertEquals("Oversized",p.name);assertEquals(6000,p.labels.size());
    }
    @Test public void modifiedOnlyNoOpDoesNotClearRedoOrChangeTheSavedToken() {
        EditorSession session=new EditorSession(Project.blank("Initial"));session.edit("Name",p->p.name="Next");session.undo();session.markSaved();
        long modified=session.project().modified;session.edit("Metadata only",p->p.modified=Long.MAX_VALUE);
        assertFalse(session.isDirty());assertEquals(modified,session.project().modified);assertTrue(session.canRedo());assertFalse(session.canUndo());
        assertTrue(session.redo());assertEquals("Next",session.project().name);
    }
    @Test public void hashCollisionNamesStillCreateDifferentUndoableStates() {
        assertEquals("Aa".hashCode(),"BB".hashCode());EditorSession session=new EditorSession(Project.blank("Aa"));
        session.edit("Collision",p->p.name="BB");assertTrue(session.isDirty());assertTrue(session.canUndo());session.undo();assertEquals("Aa",session.project().name);assertFalse(session.isDirty());
    }
    @Test public void exactComparisonCoversGeometryElectricalMetadataAndListOrdering() {
        Project original=Project.demo();Via via=new Via();via.net="GND";via.x=20;via.y=30;original.vias.add(via);
        Label label=new Label();label.text="PCB";original.labels.add(label);Zone zone=new Zone();zone.net="GND";zone.points.add(new Point(1,1));zone.points.add(new Point(2,1));zone.points.add(new Point(2,2));original.zones.add(zone);
        List<Consumer<Project>> changes=Arrays.asList(
                p->p.id="changed",p->p.rules.clearance+=.1,p->p.boardHeight+=1,p->p.copperLayers=4,
                p->p.components.get(0).locked=true,p->p.components.get(0).bottom=true,p->p.components.get(0).schematicRotation=45,
                p->p.components.get(0).pinNets.put("1","OTHER"),p->java.util.Collections.reverse(p.components),
                p->p.wires.get(0).toPin="2",p->p.wires.get(0).points.set(0,new Point(0,0)),
                p->p.tracks.get(0).width=.9,p->p.tracks.get(0).layer=1,p->p.tracks.get(0).points.add(new Point(40,40)),
                p->p.vias.get(0).drill=.4,p->p.vias.get(0).diameter=.9,p->p.labels.get(0).layer=3,p->p.labels.get(0).size=2,
                p->p.zones.get(0).net="OTHER",p->p.zones.get(0).points.set(1,new Point(4,4)),p->p.netConflicts.add("Conflict"));
        assertTrue(ProjectContent.same(original,original.copy()));
        for(Consumer<Project> change:changes){Project candidate=original.copy();change.accept(candidate);assertFalse(ProjectContent.same(original,candidate));}
    }
    @Test public void pinMapOrderIsNotAContentChangeButDifferentValuesAre() {
        Project p=Project.demo(),q=p.copy();Component c=q.components.get(0);List<String> keys=new ArrayList<>(c.pinNets.keySet());java.util.Collections.reverse(keys);
        java.util.Map<String,String> nets=new java.util.LinkedHashMap<>(c.pinNets);c.pinNets.clear();for(String key:keys)c.pinNets.put(key,nets.get(key));
        assertTrue(ProjectContent.same(p,q));c.pinNets.put(keys.get(0),"other");assertFalse(ProjectContent.same(p,q));
    }
    @Test public void rejectedMutationPreservesHistoryAndRetainedCallbackCannotEscapeIsolation() {
        EditorSession session=new EditorSession(Project.demo());session.edit("Name",p->p.name="After");session.undo();String before=ProjectCodec.encode(session.project());
        try{session.edit("Bad",p->{p.components.clear();throw new IllegalStateException("abort");});fail();}catch(IllegalStateException expected){}
        assertEquals(before,ProjectCodec.encode(session.project()));assertTrue(session.canRedo());
        Project[] held={null};session.edit("Move",p->{p.components.get(0).x+=1;held[0]=p;});
        String committed=ProjectCodec.encode(session.project());held[0].components.clear();held[0].tracks.clear();
        assertEquals(committed,ProjectCodec.encode(session.project()));assertFalse(session.canRedo());
    }
    @Test public void timestampSaturatesInsteadOfWrappingAtLongMaxValue() {
        Project p=Project.blank("Time");p.modified=Long.MAX_VALUE;EditorSession session=new EditorSession(p);session.edit("Name",q->q.name="Changed");assertEquals(Long.MAX_VALUE,session.project().modified);assertTrue(session.isDirty());
    }
    @Test public void nearLimitContentUsesExactGuardAndOversizeEditRollsBack() {
        Project p=Project.blank("Near persistence boundary");String text="A".repeat(4000);
        for(int i=0;i<2040;i++){Label l=new Label();l.text=text;p.labels.add(l);}
        byte[] encoded=ProjectCodec.encode(p).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(encoded.length>ProjectContent.MAX_SERIALIZED_BYTES-100_000);
        assertTrue(ProjectContent.serializedUpperBoundBytes(p)>ProjectContent.MAX_SERIALIZED_BYTES);
        EditorSession session=new EditorSession(p);session.edit("Within limit",q->q.labels.get(0).text+="B".repeat(96));
        assertEquals(4096,session.project().labels.get(0).text.length());session.markSaved();Project before=session.project();int states=session.historySize();long bytes=session.estimatedRetainedBytes();
        try{session.edit("Exceeds persistence",q->{for(int i=0;i<30;i++){Label l=new Label();l.text=text;q.labels.add(l);}});fail();}
        catch(IllegalArgumentException expected){assertTrue(expected.getMessage().contains("8 MiB"));}
        assertTrue(ProjectContent.same(before,session.project()));assertEquals(states,session.historySize());assertEquals(bytes,session.estimatedRetainedBytes());assertFalse(session.isDirty());
    }
    @Test public void conservativeSerializationBoundCoversEscapesUnicodeNumbersAndMaps() {
        Project p=Project.demo();p.name="Плата \"\\\n😀";
        for(Component c:p.components)c.value="\tΩ µ 😀";
        for(Track t:p.tracks)t.points.add(new Point(1e-300,-1e-300));
        long actual=ProjectCodec.encode(p).getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        assertTrue(ProjectContent.serializedUpperBoundBytes(p)>=actual);
        assertTrue(ProjectContent.serializedUpperBoundBytes(densePoints(200_000))>ProjectContent.MAX_SERIALIZED_BYTES);
        new EditorSession(densePoints(200_000)); // Large upper bound is not itself a rejection.
    }
    @Test public void immutableCustomPartsHaveDeepContentEqualityAndUndoableDefinitionChanges() {
        Part original=new Part("custom_test","Part","Custom","U","value",2,2,
                Arrays.asList(new Pin("1","Signal","passive",0,0)),Arrays.asList(new Pad("1",0,0,1,1,0,false)));
        Project p=Project.blank("Library");p.customParts.add(original);Project q=p.copy();
        q.customParts.set(0,PartCodec.decode(PartCodec.encode(original)));assertTrue(ProjectContent.same(p,q));
        long baseline=ProjectContent.estimatedHeapBytes(p);assertTrue(baseline>ProjectContent.estimatedHeapBytes(Project.blank("Library")));
        assertTrue(ProjectContent.serializedUpperBoundBytes(p)>=ProjectCodec.encode(p).getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        EditorSession session=new EditorSession(p);session.edit("Definition",candidate->candidate.customParts.set(0,new Part(original.id,original.name,original.category,original.prefix,original.defaultValue,original.width,original.height,original.pins,Arrays.asList(new Pad("1",0,0,1.2,1,0,false)))));
        assertTrue(session.isDirty());assertEquals(1.2,session.project().customParts.get(0).pads.get(0).width,0);assertTrue(session.undo());assertEquals(1,session.project().customParts.get(0).pads.get(0).width,0);
        session.markSaved();session.edit("Identical replacement",candidate->candidate.customParts.set(0,PartCodec.decode(PartCodec.encode(original))));assertFalse(session.isDirty());assertTrue(session.canRedo());
    }
    @Test public void namedNetPortsParticipateInExactComparisonRetentionAndTransactions() {
        Project p=Project.blank("Ports");Component c=new Component();c.libraryId="resistor_0805";c.reference="R1";p.components.add(c);NetPort port=new NetPort();port.componentId=c.id;port.pin="1";port.name="SIGNAL";p.ports.add(port);Connectivity.rebuild(p);
        assertTrue(ProjectContent.same(p,ProjectCodec.decode(ProjectCodec.encode(p))));assertTrue(ProjectContent.serializedUpperBoundBytes(p)>=ProjectCodec.encode(p).getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        Project changed=p.copy();changed.ports.get(0).name="OTHER";assertFalse(ProjectContent.same(p,changed));changed=p.copy();changed.ports.get(0).pin="2";assertFalse(ProjectContent.same(p,changed));
        EditorSession session=new EditorSession(p);session.edit("Move port",q->q.ports.get(0).pin="2");assertTrue(session.isDirty());assertTrue(session.undo());assertEquals("1",session.project().ports.get(0).pin);
    }
}
