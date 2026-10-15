package com.ccs.pcbcreator.core;

import java.io.StringReader;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.xml.sax.InputSource;
import org.junit.Test;
import static org.junit.Assert.*;

public class ManufacturingExporterTest {
    @Test public void completeDemoPackageUsesAlignedMetricCoordinatesAndLayerAttributes() {
        Project p=Project.demo();Map<String,String> files=ManufacturingExporter.export(p);
        assertEquals(19,files.size());
        assertTrue(files.containsKey("assembly-manifest.json"));
        assertTrue(files.get("assembly-top.svg").contains("viewBox"));
        assertTrue(files.get("assembly-bottom.svg").contains("BOTTOM"));
        assertTrue(files.get("top-copper.gtl").contains("%FSLAX46Y46*%"));
        assertTrue(files.get("top-copper.gtl").contains("%TF.FileFunction,Copper,L1,Top*%"));
        assertTrue(files.get("bottom-copper.gbl").contains("%TF.FileFunction,Copper,L2,Bot*%"));
        assertTrue(files.get("top-copper.gtl").contains("X33080000Y22000000D03*"));
        assertTrue(files.get("plated-drill.drl").contains("X33.080000Y22.000000"));
        assertTrue(files.get("top-mask.gts").contains("%TF.FilePolarity,Negative*%"));
        assertTrue(files.get("board-outline.gm1").contains("%TF.FileFunction,Profile,NP*%"));
        assertTrue(files.get("nonplated-drill.drl").endsWith("M30\n"));
        assertFalse(files.get("nonplated-drill.drl").contains("T01"));
    }
    @Test public void rectangularPadsUseRotatedRegionsOnTheCorrectSmdSide() {
        Project p=Project.blank("Rotated SMD");Component c=new Component();c.libraryId="resistor_0805";c.reference="R1";c.x=20;c.y=20;c.bottom=true;c.rotation=37;p.components.add(c);
        Map<String,String> files=ManufacturingExporter.export(p);
        assertFalse(files.get("top-copper.gtl").contains("G36*"));
        assertTrue(files.get("bottom-copper.gbl").contains("G36*"));
        assertTrue(files.get("bottom-mask.gbs").contains("G36*"));
        assertFalse(files.get("top-silk.gto").contains("D01*"));
        assertTrue(files.get("bottom-silk.gbo").contains("D01*"));
    }
    @Test public void missingRoutesAndUnnamedZonesCannotBeSilentlyExported() {
        Project p=Project.demo();p.tracks.clear();
        try{ManufacturingExporter.export(p);fail();}catch(IllegalArgumentException expected){assertTrue(expected.getMessage().contains("UNROUTED"));}
        p=Project.demo();Zone z=new Zone();z.points.add(new Point(2,2));z.points.add(new Point(3,2));z.points.add(new Point(3,3));p.zones.add(z);
        try{ManufacturingExporter.export(p);fail();}catch(IllegalArgumentException expected){assertTrue(expected.getMessage().contains("UNKNOWN_ZONE_NET"));}
    }
    @Test public void fabricationFontPreservesUkrainianTextAndRejectsUnknownGlyphs() {
        Project p=Project.demo();Label label=new Label();label.text="ПЛАТА І Ґ Ω µ";label.x=10;label.y=7;label.size=1.2;p.labels.add(label);
        assertTrue(ManufacturingExporter.export(p).get("top-silk.gto").contains("D01*"));
        label.text="板";
        try{ManufacturingExporter.export(p);fail();}catch(IllegalArgumentException expected){assertTrue(expected.getMessage().contains("UNSUPPORTED_SILK_TEXT"));}
    }
    @Test public void csvQuotesUserDataAndNeutralizesSpreadsheetFormulas() {
        Project p=Project.demo();p.components.get(0).value="=HYPERLINK(\"https://example.com\")";
        String csv=ManufacturingExporter.bom(p);assertTrue(csv.contains("\"'=HYPERLINK(\"\"https://example.com\"\")\""));
    }
    @Test public void svgIsWellFormedAndEscapesProjectAndLabelText() throws Exception {
        Project p=Project.demo();p.name="<board & test>";Label label=new Label();label.text="A&B <C>";label.x=10;label.y=7;p.labels.add(label);
        DocumentBuilderFactory factory=DocumentBuilderFactory.newInstance();factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        for(boolean schematic:new boolean[]{true,false}) {
            String svg=ManufacturingExporter.svg(p,schematic);
            assertTrue(svg.contains("&lt;board &amp; test&gt;"));
            assertEquals("svg",factory.newDocumentBuilder().parse(new InputSource(new StringReader(svg))).getDocumentElement().getTagName());
        }
    }
    @Test public void exportHasNoSideEffectsAndIsDeterministic() {
        Project p=Project.demo();String before=ProjectCodec.encode(p);
        assertEquals(ManufacturingExporter.export(p),ManufacturingExporter.export(p));
        assertEquals(before,ProjectCodec.encode(p));
    }
    @Test public void unsupportedSpiceDeviceModelsAreExplicitlyRejected() {
        try{ManufacturingExporter.spice(Project.demo());fail();}catch(IllegalArgumentException expected){assertTrue(expected.getMessage().contains("No validated SPICE model"));}
    }
    @Test public void pcbPreviewMirrorsBottomEngravingInTheCommonTopView() {
        Project p=Project.blank("Bottom legend");Label l=new Label();l.text="A";l.layer=3;l.x=40;l.y=10;p.labels.add(l);
        assertTrue(ManufacturingExporter.svg(p,false).contains("M39.742857 8.885714 L39.400000 8.885714"));
    }
}
