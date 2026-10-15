package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.*;

public class ThermalReliefTest {
    private static Project roundBoard() {
        Project p = Project.blank("Thermal checks");
        p.boardWidth = 80;
        p.boardHeight = 60;
        Part part =
                new Part(
                        "custom_thermal_circle",
                        "Round terminal",
                        "Connector",
                        "J",
                        "Terminal",
                        4,
                        4,
                        Arrays.asList(new Pin("1", "GND", "passive", -6, 0)),
                        Arrays.asList(new Pad("1", 0, 0, 1.8, 1.8, 1, true)));
        p.customParts.add(part);
        Component c = new Component();
        c.libraryId = part.id;
        c.reference = "J1";
        c.x = 30;
        c.y = 30;
        p.components.add(c);
        port(p, c, "1", "GND");
        p.zones.add(zone());
        Connectivity.rebuild(p);
        return p;
    }

    private static Zone zone() {
        Zone z = new Zone();
        z.net = "GND";
        z.connectionMode = Zone.ConnectionMode.THERMAL;
        z.thermalAngle = 0;
        z.thermalMinSpokes = 4;
        z.points.addAll(
                Arrays.asList(
                        new Point(1, 1), new Point(79, 1), new Point(79, 59), new Point(1, 59)));
        return z;
    }

    private static void port(Project p, Component c, String pin, String net) {
        NetPort n = new NetPort();
        n.componentId = c.id;
        n.pin = pin;
        n.name = net;
        p.ports.add(n);
    }

    private static ZoneFiller.FillResult valid(Project p) {
        ZoneFiller.FillResult r = ZoneFiller.fill(p);
        assertTrue(r.issues.toString(), r.valid());
        return r;
    }

    private static boolean at(ZoneFiller.FilledZone z, double x, double y) {
        for (ZoneFiller.Polygon polygon : z.polygons)
            if (ZoneGeometry.contains(polygon, new Point(x, y))) return true;
        return false;
    }

    private static double boundary(CopperGeometry.Shape shape, double angle) {
        double dx = Math.cos(angle),
                dy = Math.sin(angle),
                cx = (shape.minX + shape.maxX) / 2,
                cy = (shape.minY + shape.maxY) / 2,
                lo = 0,
                hi = Math.hypot(shape.maxX - shape.minX, shape.maxY - shape.minY);
        for (int i = 0; i < 60; i++) {
            double mid = (lo + hi) / 2;
            Point at = new Point(cx + dx * mid, cy + dy * mid);
            if (CopperGeometry.distance(
                            shape, CopperGeometry.stroke("probe", "", shape.layer, at, at, 0))
                    > 0) hi = mid;
            else lo = mid;
        }
        return (lo + hi) / 2;
    }

    private static void samples(
            ZoneFiller.FilledZone fill, CopperGeometry.Shape pad, Zone settings) {
        double x = (pad.minX + pad.maxX) / 2, y = (pad.minY + pad.maxY) / 2;
        for (int arm = 0; arm < 4; arm++) {
            double a = Math.toRadians(settings.thermalAngle + 90 * arm),
                    r = boundary(pad, a) + settings.thermalGap / 2;
            assertTrue("spoke " + arm, at(fill, x + Math.cos(a) * r, y + Math.sin(a) * r));
            a += Math.PI / 4;
            r = boundary(pad, a) + settings.thermalGap / 2;
            assertFalse("moat sector " + arm, at(fill, x + Math.cos(a) * r, y + Math.sin(a) * r));
        }
    }

    @Test
    public void fourCircularSpokesHaveRealMoatSectorsAndRetainPhysicalConnectivity() {
        Project p = roundBoard();
        ZoneFiller.FillResult fill = valid(p);
        Component c = p.components.get(0);
        samples(
                fill.zones.get(0),
                CopperGeometry.pad(c, p.part(c.libraryId).pad("1"), 0, 0),
                p.zones.get(0));
        assertTrue(Connectivity.ratsnest(p, fill).isEmpty());
        assertTrue(
                ZoneGeometry.touches(
                        fill.zones.get(0).polygons.get(0), c, p.part(c.libraryId).pad("1")));
    }

    @Test
    public void rotatedMirroredRectangularAndObroundPadsUseActualGeometry() {
        for (boolean bottom : new boolean[] {false, true}) {
            Project p = roundBoard();
            p.components.clear();
            p.customParts.clear();
            p.ports.clear();
            Part part =
                    new Part(
                            "custom_shapes",
                            "Three terminals",
                            "Connector",
                            "J",
                            "Terminals",
                            30,
                            8,
                            Arrays.asList(
                                    new Pin("1", "A", "passive", -6, -5),
                                    new Pin("2", "B", "passive", -6, 0),
                                    new Pin("3", "C", "passive", -6, 5)),
                            Arrays.asList(
                                    new Pad("1", -10, 0, 2, 1.2, 0, false),
                                    new Pad("2", 0, 0, 1.8, 1.8, 1, true),
                                    new Pad("3", 10, 0, 2.6, 1.2, 0, true)));
            p.customParts.add(part);
            Component c = new Component();
            c.libraryId = part.id;
            c.reference = "J1";
            c.x = 40;
            c.y = 30;
            c.rotation = 37;
            c.bottom = bottom;
            p.components.add(c);
            for (Pin pin : part.pins) port(p, c, pin.number, "GND");
            Zone z = p.zones.get(0);
            z.layer = bottom ? 1 : 0;
            z.thermalAngle = 17;
            Connectivity.rebuild(p);
            ZoneFiller.FilledZone fill = valid(p).zones.get(0);
            for (Pad pad : part.pads) samples(fill, CopperGeometry.pad(c, pad, z.layer, 0), z);
        }
    }

    @Test
    public void viasHaveFourSpokesOnEachLayerWithNoNpthRestoration() {
        Project p = roundBoard();
        Via via = new Via();
        via.net = "GND";
        via.x = 50;
        via.y = 30;
        p.vias.add(via);
        Hole hole = new Hole();
        hole.x = 60;
        hole.y = 40;
        p.holes.add(hole);
        for (int layer = 0; layer < 2; layer++) {
            p.zones.get(0).layer = layer;
            ZoneFiller.FilledZone fill = valid(p).zones.get(0);
            Point center = new Point(via.x, via.y);
            samples(
                    fill,
                    CopperGeometry.stroke(via.id, via.net, layer, center, center, via.diameter),
                    p.zones.get(0));
            assertFalse(at(fill, hole.x, hole.y));
        }
    }

    @Test
    public void clippedArmsAreRemovedAndExplicitMinimumCountIsRespected() {
        Project p = roundBoard();
        Zone z = p.zones.get(0);
        z.points.clear();
        z.points.addAll(
                Arrays.asList(
                        new Point(29.2, 1),
                        new Point(79, 1),
                        new Point(79, 59),
                        new Point(29.2, 59)));
        z.thermalMinSpokes = 3;
        valid(p);
        z.thermalMinSpokes = 4;
        ZoneFiller.FillResult failed = ZoneFiller.fill(p);
        assertFalse(failed.valid());
        assertTrue(
                failed.issues.toString(),
                failed.issues.stream().anyMatch(i -> i.code.equals("THERMAL_STARVED")));
        assertTrue(failed.zones.isEmpty());
    }

    @Test
    public void foreignCopperNeverGetsAddedByThermalSpokes() {
        Project p = roundBoard();
        Component c = p.components.get(0).copy();
        c.id = Ids.newId();
        c.reference = "J2";
        c.x = 31.95;
        p.components.add(c);
        port(p, c, "1", "VCC");
        Connectivity.rebuild(p);
        p.zones.get(0).thermalMinSpokes = 3;
        ZoneFiller.FillResult fill = valid(p);
        assertFalse(at(fill.zones.get(0), 31.2, 30));
        assertTrue(
                ZoneGeometry.distance(
                                fill.zones.get(0).polygons.get(0),
                                CopperGeometry.pad(c, p.part(c.libraryId).pad("1"), 0, 0))
                        >= p.rules.clearance);
    }

    @Test
    public void invalidWidthsAndOverlappingMoatsFailInsteadOfFallingBackSolid() {
        Project p = roundBoard();
        p.zones.get(0).thermalSpokeWidth = .1;
        assertTrue(
                ZoneFiller.fill(p).issues.stream().anyMatch(i -> i.code.equals("THERMAL_WIDTH")));
        p.zones.get(0).thermalSpokeWidth = 2;
        assertTrue(
                ZoneFiller.fill(p).issues.stream().anyMatch(i -> i.code.equals("THERMAL_WIDTH")));
        p.zones.get(0).thermalSpokeWidth = .3;
        Component c = p.components.get(0).copy();
        c.id = Ids.newId();
        c.reference = "J2";
        c.x = 32;
        p.components.add(c);
        port(p, c, "1", "GND");
        Connectivity.rebuild(p);
        assertTrue(
                ZoneFiller.fill(p).issues.stream().anyMatch(i -> i.code.equals("THERMAL_OVERLAP")));
    }

    @Test
    public void settingsAreLosslessCopiedUndoableAndFingerprintRelevant() {
        Project p = roundBoard();
        Zone z = p.zones.get(0);
        z.thermalGap = .41;
        z.thermalSpokeWidth = .27;
        z.thermalAngle = -17;
        z.thermalMinSpokes = 3;
        Project decoded = ProjectCodec.decode(ProjectCodec.encode(p));
        assertEquals(ProjectCodec.encode(p), ProjectCodec.encode(decoded));
        Zone copied = decoded.copy().zones.get(0);
        assertEquals(z.thermalGap, copied.thermalGap, 0);
        assertEquals(z.thermalSpokeWidth, copied.thermalSpokeWidth, 0);
        assertEquals(z.thermalAngle, copied.thermalAngle, 0);
        assertEquals(z.thermalMinSpokes, copied.thermalMinSpokes);
        EditorSession editor = new EditorSession(p);
        String before = ZoneFiller.fingerprint(editor.project());
        editor.edit("Spokes", candidate -> candidate.zones.get(0).thermalMinSpokes = 2);
        assertTrue(editor.isDirty());
        assertNotEquals(before, ZoneFiller.fingerprint(editor.project()));
        assertTrue(editor.undo());
        assertEquals(before, ZoneFiller.fingerprint(editor.project()));
        assertTrue(editor.redo());
        assertEquals(2, editor.project().zones.get(0).thermalMinSpokes);
    }

    @Test
    public void legacyModeAndParameterChangesMeetValidatorAndRetentionBounds() {
        Project p = roundBoard();
        p.zones.get(0).connectionMode = Zone.ConnectionMode.SOLID;
        p.zones.get(0).thermalAngle = Zone.DEFAULT_THERMAL_ANGLE;
        p.zones.get(0).thermalMinSpokes = Zone.DEFAULT_THERMAL_MIN_SPOKES;
        String legacy = ProjectCodec.encode(p);
        assertFalse(legacy.contains("thermalGap"));
        Zone decoded = ProjectCodec.decode(legacy).zones.get(0);
        assertEquals(Zone.ConnectionMode.SOLID, decoded.connectionMode);
        assertEquals(.25, decoded.thermalGap, 0);
        p.zones.get(0).thermalGap = .4;
        assertTrue(ProjectCodec.encode(p).contains("thermalGap"));
        assertTrue(
                ProjectContent.serializedUpperBoundBytes(p)
                        >= ProjectCodec.encode(p)
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8)
                                .length);
        for (double value : new double[] {Double.NaN, Double.POSITIVE_INFINITY, 0, -1, 11}) {
            p.zones.get(0).thermalGap = value;
            try {
                ProjectValidator.validate(p);
                fail();
            } catch (IllegalArgumentException expected) {
            }
        }
    }

    @Test
    public void manufacturingUsesTheVerifiedThermalGeometryAndRemainsDrcGated() {
        Project p = roundBoard();
        ZoneFiller.FillResult fill = valid(p);
        List<Issue> issues = RulesChecker.check(p, fill);
        assertFalse(issues.toString(), issues.stream().anyMatch(Issue::isError));
        Map<String, String> files = ManufacturingExporter.export(p);
        assertTrue(files.get("top-copper.gtl").contains("%LPC*%"));
        assertTrue(files.get("pcb.svg").contains("fill-rule=\"evenodd\""));
        p.zones.get(0).thermalSpokeWidth = .1;
        try {
            ManufacturingExporter.export(p);
            fail();
        } catch (IllegalArgumentException expected) {
        }
    }

    @Test
    public void kicadNativeCachedTrianglesPreserveEveryVoidAndSpokeWithoutInflatingEdges() {
        Project p = roundBoard();
        p.zones.get(0).thermalAngle = 17;
        ZoneFiller.FillResult fill = valid(p);
        SExpression.Node board = SExpression.read(KiCadExporter.pcb(p)),
                zone = board.required("zone");
        assertFalse(zone.required("connect_pads").hasAtom("yes"));
        assertEquals("no", zone.required("filled_areas_thickness").atom(1));
        assertEquals(.25, zone.required("fill").required("thermal_gap").number(1), 0);
        assertEquals(.3, zone.required("fill").required("thermal_bridge_width").number(1), 0);
        List<org.locationtech.jts.geom.Geometry> triangles = new ArrayList<>();
        org.locationtech.jts.geom.GeometryFactory factory =
                new org.locationtech.jts.geom.GeometryFactory();
        for (SExpression.Node triangle : zone.children("filled_polygon")) {
            List<SExpression.Node> points = triangle.required("pts").children("xy");
            assertEquals(3, points.size());
            org.locationtech.jts.geom.Coordinate[] ring =
                    new org.locationtech.jts.geom.Coordinate[4];
            for (int i = 0; i < 3; i++)
                ring[i] =
                        new org.locationtech.jts.geom.Coordinate(
                                points.get(i).number(1), points.get(i).number(2));
            ring[3] = new org.locationtech.jts.geom.Coordinate(ring[0]);
            triangles.add(factory.createPolygon(ring));
        }
        assertFalse(triangles.isEmpty());
        org.locationtech.jts.geom.Geometry nativeCopper =
                org.locationtech.jts.operation.overlayng.UnaryUnionNG.union(
                        triangles, factory, new org.locationtech.jts.geom.PrecisionModel(1000));
        assertEquals(
                0,
                nativeCopper.symDifference(fill.zones.get(0).polygons.get(0).geometry).getArea(),
                1e-8);
    }

    @Test
    public void eachSettingChangesContentAndOldFillsCannotOutliveMinimumWidthRules() {
        Project p = roundBoard();
        ZoneFiller.FillResult fill = valid(p);
        String hash = fill.fingerprint;
        p.rules.minTrack = .31;
        assertNotEquals(hash, ZoneFiller.fingerprint(p));
        assertTrue(
                ZoneFiller.fill(p).issues.stream().anyMatch(i -> i.code.equals("THERMAL_WIDTH")));
        for (int field = 0; field < 5; field++) {
            EditorSession editor = new EditorSession(roundBoard());
            final int f = field;
            editor.edit(
                    "Thermal parameter",
                    candidate -> {
                        Zone z = candidate.zones.get(0);
                        switch (f) {
                            case 0:
                                z.thermalGap += .1;
                                break;
                            case 1:
                                z.thermalSpokeWidth += .01;
                                break;
                            case 2:
                                z.thermalAngle += 1;
                                break;
                            case 3:
                                z.thermalMinSpokes = 3;
                                break;
                            default:
                                z.connectionMode = Zone.ConnectionMode.SOLID;
                        }
                    });
            assertTrue(editor.isDirty());
            assertTrue(editor.undo());
            assertFalse(editor.isDirty());
        }
    }

    @Test
    public void solidNativeZonesRemainExplicitlyUnfilledRatherThanCertifiedEmpty() {
        Project p = roundBoard();
        p.zones.get(0).connectionMode = Zone.ConnectionMode.SOLID;
        SExpression.Node zone = SExpression.read(KiCadExporter.pcb(p)).required("zone");
        assertTrue(zone.required("connect_pads").hasAtom("yes"));
        assertFalse(zone.required("fill").hasAtom("yes"));
        assertTrue(zone.children("filled_polygon").isEmpty());
    }
}
