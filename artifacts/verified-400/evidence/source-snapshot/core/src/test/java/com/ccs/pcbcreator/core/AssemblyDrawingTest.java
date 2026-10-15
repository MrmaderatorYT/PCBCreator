package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import java.io.StringReader;
import java.util.Arrays;

import javax.xml.parsers.DocumentBuilderFactory;

/** Standard XML parsing checks side mapping, exact finished contours, DNP and unusual text. */
public final class AssemblyDrawingTest {
    @Test
    public void actualMaterialCutoutsAndSideMirroringRemainExplicit() throws Exception {
        Project p = Project.blank("Assembly Ω");
        p.boardWidth = 60;
        p.boardHeight = 40;
        BoardCutout cutout = new BoardCutout();
        cutout.points.addAll(
                Arrays.asList(new Point(3, 3), new Point(9, 3), new Point(9, 9), new Point(3, 9)));
        BoardGeometry.setContours(
                p,
                Arrays.asList(
                        new Point(0, 0),
                        new Point(60, 0),
                        new Point(60, 20),
                        new Point(30, 20),
                        new Point(30, 40),
                        new Point(0, 40)),
                Arrays.asList(cutout));
        Component top = new Component();
        top.id = "top";
        top.reference = "R1";
        top.x = 10;
        top.y = 15;
        p.components.add(top);
        Component bottom = new Component();
        bottom.id = "bottom";
        bottom.reference = "R2";
        bottom.bottom = true;
        bottom.x = 20;
        bottom.y = 10;
        bottom.fitted = false;
        p.components.add(bottom);
        Document a = parse(AssemblyExporter.files(p, "").get("assembly-top.svg"));
        Document b = parse(AssemblyExporter.files(p, "").get("assembly-bottom.svg"));
        assertEquals(
                "R1",
                ((Element) a.getElementsByTagName("g").item(0)).getAttribute("data-reference"));
        Element group = (Element) b.getElementsByTagName("g").item(0);
        assertEquals("R2", group.getAttribute("data-reference"));
        assertEquals("DNP", group.getAttribute("data-fit"));
        Element material = (Element) b.getElementsByTagName("path").item(0);
        assertEquals("evenodd", material.getAttribute("fill-rule"));
        assertTrue(material.getAttribute("d").contains("M57.000000 3.000000"));
        assertTrue(material.getAttribute("d").contains("L30.000000 40.000000"));
        NodeList labels = b.getElementsByTagName("text");
        boolean found = false;
        for (int i = 0; i < labels.getLength(); i++)
            if (labels.item(i).getTextContent().equals("R2 · DNP")) {
                found = true;
                assertEquals("41.000000", ((Element) labels.item(i)).getAttribute("x"));
            }
        assertTrue(found);
    }

    @Test
    public void quotesSupplementaryUnicodeAndAttributeNewlinesRoundTrip() throws Exception {
        Project p = Project.blank("<Project> & \"Ω😀\"");
        Component c = new Component();
        c.reference = "R\n1";
        c.value = "Ω😀 <value> & \"quoted\"";
        p.components.add(c);
        Document document = parse(AssemblyExporter.files(p, "").get("assembly-top.svg"));
        assertEquals(
                c.reference,
                ((Element) document.getElementsByTagName("g").item(0))
                        .getAttribute("data-reference"));
        assertTrue(document.getDocumentElement().getTextContent().contains(c.value));
        c.value = "invalid\ufffe";
        assertThrows(IllegalArgumentException.class, () -> AssemblyExporter.files(p, ""));
    }

    @Test
    public void offBoardDraftPadsAndLongLabelsRemainInsideBothSideViewBoxes() throws Exception {
        Project p = Project.blank("Assembly bounds");
        Component c = new Component();
        c.reference = "R1";
        c.value = "long value outside the board field";
        c.x = -25;
        c.y = 80;
        p.components.add(c);
        for (boolean bottom : new boolean[] {false, true}) {
            c.bottom = bottom;
            Document doc =
                    parse(
                            AssemblyExporter.files(p, "")
                                    .get(bottom ? "assembly-bottom.svg" : "assembly-top.svg"));
            String[] raw = doc.getDocumentElement().getAttribute("viewBox").split(" ");
            double minX = Double.parseDouble(raw[0]),
                    minY = Double.parseDouble(raw[1]),
                    maxX = minX + Double.parseDouble(raw[2]),
                    maxY = minY + Double.parseDouble(raw[3]);
            NodeList text = doc.getElementsByTagName("text");
            for (int i = 0; i < text.getLength(); i++) {
                Element label = (Element) text.item(i);
                double x = Double.parseDouble(label.getAttribute("x")),
                        y = Double.parseDouble(label.getAttribute("y"));
                assertTrue(x >= minX);
                assertTrue(y >= minY);
                assertTrue(x + Double.parseDouble(label.getAttribute("textLength")) <= maxX);
                assertTrue(y <= maxY);
            }
            assertTrue(minX <= (bottom ? p.boardWidth - c.x - 2 : c.x - 2));
            assertTrue(maxY > c.y + 2);
        }
    }

    @Test
    public void excessiveRepeatedPadGeometryFailsBeforeUnboundedRendering() {
        Project p = Project.blank("Large drawing");
        for (int i = 0; i < 2000; i++) {
            Component c = new Component();
            c.reference = "A" + i;
            c.libraryId = "dip40";
            p.components.add(c);
        }
        // Use an authored dense footprint so the guard is independent of built-in library names.
        java.util.List<Pin> pins = new java.util.ArrayList<>();
        java.util.List<Pad> pads = new java.util.ArrayList<>();
        for (int i = 0; i < 64; i++) {
            String n = Integer.toString(i + 1);
            pins.add(new Pin(n, n, "passive", i, 0));
            pads.add(new Pad(n, i, 0, 1, 1, 0, false));
        }
        Part dense = new Part("custom_dense", "Dense", "User", "U", "Dense", 64, 4, pins, pads);
        p.customParts.add(dense);
        for (Component c : p.components) c.libraryId = dense.id;
        IllegalArgumentException rejected =
                assertThrows(IllegalArgumentException.class, () -> AssemblyExporter.files(p, ""));
        assertTrue(rejected.getMessage(), rejected.getMessage().contains("100000 pads"));
    }

    private static Document parse(String source) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(source)));
    }
}
