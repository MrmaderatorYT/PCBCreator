package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Assembly choices remain lossless and cannot silently alter physical manufacturing geometry. */
public final class AssemblyTest {
    @Test
    public void legacyDocumentsStayFittedAndOmitOptionalMetadata() {
        Project original = Project.demo();
        String json = ProjectCodec.encode(original);
        assertFalse(json.contains("assemblyVariants"));
        assertFalse(json.contains("\"fitted\""));
        Project restored = ProjectCodec.decode(json);
        for (Component c : restored.components) {
            assertTrue(c.fitted);
            assertEquals("", c.manufacturer);
            assertEquals("", c.mpn);
        }
        assertEquals(3, Assembly.resolve(restored, "").items.size());
    }

    @Test
    public void explicitClearDiffersFromInheritanceAndSnapshotIsDetached() {
        Project p = fixture();
        Component r = p.components.get(0);
        r.manufacturer = "Original";
        r.mpn = "BASE";
        r.fitted = false;
        AssemblyVariant variant = variant(p);
        AssemblyOverride o = new AssemblyOverride();
        o.manufacturer = "";
        o.fitted = true;
        variant.overrides.put(r.id, o);
        Assembly.Snapshot projection = Assembly.resolve(p, variant.id);
        Assembly.Item item = projection.items.get(0);
        assertEquals("", item.manufacturer);
        assertEquals("BASE", item.mpn);
        assertTrue(item.fitted);
        r.mpn = "CHANGED";
        o.fitted = false;
        assertEquals("BASE", item.mpn);
        assertTrue(item.fitted);
        assertThrows(UnsupportedOperationException.class, () -> projection.items.clear());
    }

    @Test
    public void wrongSelectionsOrReferencesNeverFallBackToBase() {
        Project p = fixture();
        assertThrows(IllegalArgumentException.class, () -> Assembly.resolve(p, "missing"));
        assertThrows(IllegalArgumentException.class, () -> Assembly.resolve(p, null));
        AssemblyVariant v = variant(p);
        AssemblyOverride o = new AssemblyOverride();
        o.fitted = false;
        v.overrides.put("missing", o);
        assertThrows(IllegalArgumentException.class, () -> ProjectValidator.validate(p));
        v.overrides.clear();
        v.overrides.put(p.components.get(0).id, new AssemblyOverride());
        assertThrows(IllegalArgumentException.class, () -> ProjectValidator.validate(p));
    }

    @Test
    public void variantNamesIdsAndGlobalObjectBudgetsAreValidated() {
        Project p = fixture();
        AssemblyVariant first = variant(p), second = variant(p);
        second.name = "  budget  ";
        assertThrows(IllegalArgumentException.class, () -> ProjectValidator.validate(p));
        second.name = "Other";
        second.id = p.components.get(0).id;
        assertThrows(IllegalArgumentException.class, () -> ProjectValidator.validate(p));
        p.variants.remove(second);
        first.name = "Base assembly";
        assertThrows(IllegalArgumentException.class, () -> ProjectValidator.validate(p));
        p.variants.clear();
        for (int i = 0; i < 65; i++) {
            AssemblyVariant v = new AssemblyVariant();
            v.name = "V" + i;
            p.variants.add(v);
        }
        assertThrows(IllegalArgumentException.class, () -> ProjectValidator.validate(p));
    }

    @Test
    public void strictCodecDistinguishesMissingEmptyFalseAndRejectsUnsupportedAlternates() {
        Project p = fixture();
        AssemblyVariant v = variant(p);
        AssemblyOverride o = new AssemblyOverride();
        o.value = "";
        o.fitted = false;
        v.overrides.put(p.components.get(0).id, o);
        String encoded = ProjectCodec.encode(p);
        AssemblyOverride decoded =
                ProjectCodec.decode(encoded).variants.get(0).overrides.values().iterator().next();
        assertEquals("", decoded.value);
        assertNull(decoded.manufacturer);
        assertEquals(Boolean.FALSE, decoded.fitted);
        assertThrows(
                IllegalArgumentException.class,
                () -> ProjectCodec.decode(encoded.replace("\"fitted\":false", "\"fitted\":null")));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        ProjectCodec.decode(
                                encoded.replace("\"fitted\":false", "\"fitted\":\"false\"")));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        ProjectCodec.decode(
                                encoded.replace(
                                        "\"fitted\":false",
                                        "\"fitted\":false,\"alternateFootprint\":\"other\"")));
    }

    @Test
    public void undoRedoAndCandidateIsolationIncludeAllProcurementFields() {
        Project p = fixture();
        AssemblyVariant v = variant(p);
        EditorSession editor = new EditorSession(p);
        AssemblyOverride o = new AssemblyOverride();
        o.mpn = "Aa";
        o.fitted = false;
        editor.edit(
                "Procurement",
                candidate -> {
                    candidate.components.get(0).manufacturer = "Manufacturer";
                    candidate.components.get(0).assemblyNotes = "Ω µ Ukrainian Україна";
                    candidate
                            .variants
                            .get(0)
                            .overrides
                            .put(candidate.components.get(0).id, o.copy());
                });
        assertEquals(1, editor.historySize());
        editor.edit(
                "Hash collision",
                candidate ->
                        candidate.variants.get(0).overrides.values().iterator().next().mpn = "BB");
        assertEquals(2, editor.historySize());
        Project detached = editor.project();
        detached.variants.get(0).overrides.clear();
        assertEquals("BB", Assembly.resolve(editor.project(), v.id).items.get(0).mpn);
        assertTrue(editor.undo());
        assertEquals("Aa", Assembly.resolve(editor.project(), v.id).items.get(0).mpn);
        assertTrue(editor.undo());
        assertEquals("", editor.project().components.get(0).manufacturer);
        assertTrue(editor.project().variants.get(0).overrides.isEmpty());
        assertTrue(editor.redo());
        assertEquals("Ω µ Ukrainian Україна", editor.project().components.get(0).assemblyNotes);
    }

    @Test
    public void overrideMapOrderIsNotAContentChangeAndFailedEditIsAtomic() {
        Project p = fixture();
        Component second = p.components.get(0).copy();
        second.id = "second";
        second.reference = "R2";
        p.components.add(second);
        AssemblyVariant v = variant(p);
        for (Component c : p.components) {
            AssemblyOverride o = new AssemblyOverride();
            o.mpn = c.reference;
            v.overrides.put(c.id, o);
        }
        EditorSession editor = new EditorSession(p);
        editor.edit(
                "Reorder",
                candidate -> {
                    Map<String, AssemblyOverride> rows = candidate.variants.get(0).overrides;
                    List<String> keys = new ArrayList<>(rows.keySet());
                    Collections.reverse(keys);
                    Map<String, AssemblyOverride> reordered = new LinkedHashMap<>();
                    for (String key : keys) reordered.put(key, rows.get(key));
                    rows.clear();
                    rows.putAll(reordered);
                });
        assertFalse(editor.canUndo());
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        editor.edit(
                                "Bad Unicode",
                                candidate -> candidate.components.get(0).mpn = "\ud800"));
        assertFalse(editor.canUndo());
        assertEquals("", editor.project().components.get(0).mpn);
    }

    @Test
    public void bomSeparatesProcurementChoicesAndNeutralizesSpreadsheetFormulas() {
        Project p = fixture();
        Component first = p.components.get(0), second = first.copy();
        second.id = "second";
        second.reference = "R2";
        p.components.add(second);
        first.mpn = "A";
        second.mpn = "B";
        second.assemblyNotes = " =HYPERLINK(\"x\")\nΩ";
        String bom = AssemblyExporter.bom(p, "");
        assertTrue(bom.contains("\"R1\""));
        assertTrue(bom.contains("\"R2\""));
        assertFalse(bom.contains("\"R1 R2\""));
        assertTrue(bom.contains("\"' =HYPERLINK(\"\"x\"\")\nΩ\""));
        assertTrue(bom.contains("\"FITTED\""));
    }

    @Test
    public void dnpIsExplicitInBomAndOmittedFromPlacementWithoutMovingCopper() {
        Project p = Project.demo();
        AssemblyVariant variant = variant(p);
        AssemblyOverride o = new AssemblyOverride();
        o.fitted = false;
        variant.overrides.put(p.components.get(1).id, o);
        String bom = AssemblyExporter.bom(p, variant.id),
                placement = AssemblyExporter.placement(p, variant.id);
        assertTrue(bom.contains("\"R1\""));
        assertTrue(bom.contains("\"DNP\""));
        assertFalse(placement.contains("\"R1\""));
        assertTrue(placement.contains("\"J1\""));
        Map<String, String> before = ManufacturingExporter.export(p);
        Project simulation = Assembly.simulationProject(p, variant.id);
        assertEquals(p.components.size(), simulation.components.size());
        assertEquals(p.wires.size(), simulation.wires.size());
        Map<String, String> after = ManufacturingExporter.export(simulation);
        for (String file : before.keySet())
            if (file.endsWith(".gtl")
                    || file.endsWith(".gbl")
                    || file.endsWith(".drl")
                    || file.endsWith(".gm1")) assertEquals(file, before.get(file), after.get(file));
    }

    @Test
    public void placementKeepsTopViewBottomCoordinatesAndRotationConvention() {
        Project p = fixture();
        Component c = p.components.get(0);
        c.x = 17;
        c.y = 9;
        c.rotation = 90;
        c.bottom = true;
        String placement = AssemblyExporter.placement(p, "");
        assertTrue(placement.contains("\"17.000000\",\"71.000000\",\"270.000000\",\"Bottom\""));
        assertEquals(
                "pcbcreator-assembly",
                ((Map<?, ?>)
                                Json.parse(
                                        AssemblyExporter.files(p, "")
                                                .get("assembly-manifest.json")))
                        .get("format"));
    }

    @Test
    public void simulationUsesSelectedValueAndOmitsUnfittedUnsupportedDevices() {
        Project p = Project.demo();
        AssemblyVariant v = variant(p);
        AssemblyOverride o = new AssemblyOverride();
        o.value = "2k";
        v.overrides.put(p.components.get(1).id, o);
        double original =
                CircuitSimulator.dc(p, new SimulationConfig()).componentCurrents.get("R1");
        double changed =
                CircuitSimulator.dc(Assembly.simulationProject(p, v.id), new SimulationConfig())
                        .componentCurrents
                        .get("R1");
        assertTrue(changed > 0 && changed < original * .7);
        Component module = new Component();
        module.libraryId = "arduino_nano";
        module.reference = "A1";
        module.fitted = false;
        p.components.add(module);
        assertEquals(
                original,
                CircuitSimulator.dc(p, new SimulationConfig()).componentCurrents.get("R1"),
                1e-12);
        module.fitted = true;
        assertThrows(
                IllegalArgumentException.class,
                () -> CircuitSimulator.dc(p, new SimulationConfig()));
    }

    @Test
    public void duplicationAndDeletionKeepVariantRowsConsistentAndDetached() {
        Project p = fixture();
        AssemblyVariant v = variant(p);
        AssemblyOverride o = new AssemblyOverride();
        o.fitted = false;
        v.overrides.put(p.components.get(0).id, o);
        Component clone = p.components.get(0).copy();
        clone.id = "clone";
        clone.reference = "R2";
        p.components.add(clone);
        Assembly.duplicateComponent(p, p.components.get(0).id, clone.id);
        assertNotSame(o, v.overrides.get(clone.id));
        assertEquals(Boolean.FALSE, v.overrides.get(clone.id).fitted);
        Assembly.removeComponent(p, p.components.get(0).id);
        p.components.remove(0);
        ProjectValidator.validate(p);
        assertEquals(1, v.overrides.size());
        assertEquals(clone.id, v.overrides.keySet().iterator().next());
    }

    private static Project fixture() {
        Project p = Project.blank("Assembly fixture");
        Component c = new Component();
        c.id = "resistor";
        c.reference = "R1";
        c.x = 10;
        c.y = 20;
        p.components.add(c);
        return p;
    }

    private static AssemblyVariant variant(Project p) {
        AssemblyVariant v = new AssemblyVariant();
        v.name = "Budget";
        p.variants.add(v);
        return v;
    }
}
