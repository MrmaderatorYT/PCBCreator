package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.Map;

/** Assembly choice must not change fabricated material or hide an unknown variant selection. */
public final class AssemblyManufacturingTest {
    @Test
    public void passiveSpiceProjectionSkipsUnfittedUnsupportedDevicesButKeepsWiring() {
        Project p = Project.demo();
        for (Component c : p.components)
            if (!c.libraryId.startsWith("resistor_")
                    && !"Connector".equals(p.part(c.libraryId).category)) c.fitted = false;
        String before = ProjectCodec.encode(p), spice = ManufacturingExporter.spice(p);
        assertTrue(spice.contains("R1 "));
        assertTrue(spice.contains(".end"));
        assertEquals(before, ProjectCodec.encode(p));
        for (Component c : p.components) c.fitted = true;
        assertThrows(IllegalArgumentException.class, () -> ManufacturingExporter.spice(p));
    }

    @Test
    public void productionVariantChangesAssemblyOutputsButEveryCamByteStaysIdentical() {
        Project p = Project.demo();
        Component led =
                p.components.stream()
                        .filter(c -> c.reference.startsWith("D"))
                        .findFirst()
                        .orElse(p.components.get(2));
        Component resistor =
                p.components.stream().filter(c -> c.reference.startsWith("R")).findFirst().get();
        AssemblyVariant variant = new AssemblyVariant();
        variant.id = "economy";
        variant.name = "Economy";
        AssemblyOverride dnp = new AssemblyOverride();
        dnp.fitted = false;
        variant.overrides.put(led.id, dnp);
        AssemblyOverride alternate = new AssemblyOverride();
        alternate.manufacturer = "Vendor Ω";
        alternate.mpn = "ALT-1";
        alternate.value = "2k";
        variant.overrides.put(resistor.id, alternate);
        p.variants.add(variant);
        String before = ProjectCodec.encode(p);
        Map<String, String> base = ManufacturingExporter.export(p),
                selected = ManufacturingExporter.export(p, variant.id);
        for (Map.Entry<String, String> file : base.entrySet())
            if (file.getKey().matches(".*\\.(gtl|gbl|gts|gbs|gto|gbo|gm1|drl)"))
                assertEquals(file.getKey(), file.getValue(), selected.get(file.getKey()));
        assertTrue(selected.get("BOM.csv").contains("ALT-1"));
        assertTrue(selected.get("BOM.csv").contains("DNP"));
        assertTrue(selected.get("BOM.csv").contains("Economy"));
        assertFalse(selected.get("placement.csv").contains('"' + led.reference + '"'));
        assertTrue(base.get("placement.csv").contains('"' + led.reference + '"'));
        assertTrue(selected.get("assembly-top.svg").contains("DNP"));
        assertTrue(selected.get("assembly-manifest.json").contains("economy"));
        assertEquals(base.get("netlist.json"), selected.get("netlist.json"));
        assertEquals(before, ProjectCodec.encode(p));
    }

    @Test
    public void unknownAssemblyNeverFallsBackToBaseFabricationOutput() {
        Project p = Project.demo();
        String before = ProjectCodec.encode(p);
        IllegalArgumentException e =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> ManufacturingExporter.export(p, "deleted-variant"));
        assertTrue(e.getMessage().contains("Unknown assembly variant"));
        assertEquals(before, ProjectCodec.encode(p));
    }
}
