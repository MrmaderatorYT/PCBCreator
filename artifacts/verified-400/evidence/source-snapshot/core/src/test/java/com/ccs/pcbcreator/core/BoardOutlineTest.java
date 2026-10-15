package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Physical-board regression proofs: topology, exact edges, transactional history and interchange.
 */
public final class BoardOutlineTest {
    @Test
    public void legacyRectangleAndOptionalCodecStayCompatible() {
        Project p = Project.blank("Rectangle");
        p.boardWidth = 60;
        p.boardHeight = 40;
        BoardGeometry.Snapshot board = BoardGeometry.of(p);
        assertEquals(2400, board.area(), 0);
        assertEquals(4, board.vertices);
        assertEquals(1, board.contours.size());
        assertEquals(.7, board.circleClearance(new Point(1, 20), .6), 1e-12);
        String json = ProjectCodec.encode(p);
        assertFalse(json.contains("\"outline\""));
        assertFalse(json.contains("\"cutouts\""));
        assertEquals(json, ProjectCodec.encode(ProjectCodec.decode(json)));
    }

    @Test
    public void concaveMaterialAndCutoutSnapshotsAreDetachedAndImmutable() {
        Project p = concave();
        p.cutouts.add(cut(5, 30, 15, 40));
        BoardGeometry.Snapshot board = BoardGeometry.of(p);
        assertEquals(1900, board.area(), 0);
        assertTrue(board.contains(new Point(10, 20)));
        assertFalse(board.contains(new Point(30, 30)));
        assertFalse(board.contains(new Point(10, 35)));
        p.outline.set(0, new Point(1, 1));
        p.cutouts.get(0).points.clear();
        assertEquals(1900, board.area(), 0);
        try {
            board.contours.clear();
            fail();
        } catch (UnsupportedOperationException expected) {
        }
        try {
            board.contours.get(0).clear();
            fail();
        } catch (UnsupportedOperationException expected) {
        }
    }

    @Test
    public void malformedContoursRejectCrossingsDuplicatesNonfiniteBoundsAndTinyEdges() {
        Project p = Project.blank("Bad contour");
        rejectOutline(p, points(0, 0, 20, 20, 0, 20, 20, 0));
        rejectOutline(p, points(0, 0, 20, 0, 20, 20, 0, 0));
        rejectOutline(p, points(0, 0, .0005, 0, 20, 20));
        rejectOutline(p, points(0, 0, Double.NaN, 0, 20, 20));
        rejectOutline(p, points(0, 0, 101, 0, 20, 20));
        rejectOutline(p, points(0, 0, -1, 0, 20, 20));
        rejectOutline(p, points(0, 0, 20, 0, 40, 0));
        rejectOutline(p, points(0, 0, 20, 0));
    }

    @Test
    public void cutoutsRejectOutsideTouchingOverlappingNestedAndInsufficientWalls() {
        Project p = rectangle(60, 40);
        p.cutouts.add(cut(10, 10, 20, 20));
        ProjectValidator.validate(p);
        for (BoardCutout bad :
                Arrays.asList(
                        cut(0, 10, 5, 20),
                        cut(-1, 10, 5, 20),
                        cut(15, 15, 25, 25),
                        cut(11, 11, 19, 19),
                        cut(20.0005, 10, 25, 20))) {
            Project trial = p.copy();
            trial.cutouts.add(bad);
            reject(trial);
        }
        Project valid = p.copy();
        valid.cutouts.add(cut(20.001, 10, 25, 20));
        ProjectValidator.validate(valid);
    }

    @Test
    public void contourAndGlobalObjectBudgetsRejectBeforeCommit() {
        Project p = rectangle(100, 100);
        for (int i = 0; i < 65; i++) p.cutouts.add(cut(1, 1, 2, 2));
        reject(p);
        p = rectangle(100, 100);
        for (int i = 0; i < 1025; i++) {
            double a = i * 2 * Math.PI / 1025;
            p.outline.add(new Point(50 + 40 * Math.cos(a), 50 + 40 * Math.sin(a)));
        }
        reject(p);
        p = rectangle(100, 100);
        for (int i = 0; i < 5; i++) {
            BoardCutout cut = new BoardCutout();
            for (int j = 0; j < 820; j++) {
                double a = j * 2 * Math.PI / 820;
                cut.points.add(new Point(10 + 18 * i + 3 * Math.cos(a), 10 + 3 * Math.sin(a)));
            }
            p.cutouts.add(cut);
        }
        reject(p);
        p = rectangle(60, 40);
        BoardCutout c = cut(10, 10, 20, 20);
        p.cutouts.add(c);
        BoardCutout twin = cut(30, 10, 40, 20);
        twin.id = c.id;
        p.cutouts.add(twin);
        reject(p);
    }

    @Test
    public void copyJsonUndoRedoDirtyAndRetainedBudgetsIncludeEveryContour() {
        Project p = concave();
        p.cutouts.add(cut(5, 30, 15, 40));
        Project copy = p.copy();
        copy.cutouts.get(0).points.set(0, new Point(6, 30));
        assertEquals(new Point(5, 30), p.cutouts.get(0).points.get(0));
        String encoded = ProjectCodec.encode(p);
        assertEquals(encoded, ProjectCodec.encode(ProjectCodec.decode(encoded)));
        EditorSession editor = new EditorSession(p);
        editor.markSaved();
        long before = ProjectContent.estimatedHeapBytes(editor.project());
        String fingerprint = ZoneFiller.fingerprint(editor.project());
        editor.edit("Board notch", q -> q.outline.set(3, new Point(21, 20)));
        assertTrue(editor.isDirty());
        assertNotEquals(fingerprint, ZoneFiller.fingerprint(editor.project()));
        assertTrue(editor.undo());
        assertFalse(editor.isDirty());
        assertEquals(encoded, ProjectCodec.encode(editor.project()));
        assertTrue(editor.redo());
        editor.edit("Second cutout", q -> q.cutouts.add(cut(5, 45, 15, 55)));
        assertTrue(ProjectContent.estimatedHeapBytes(editor.project()) > before);
        Project q = editor.project();
        assertTrue(
                ProjectContent.serializedUpperBoundBytes(q)
                        >= ProjectCodec.encode(q)
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8)
                                .length);
        assertNotEquals(ZoneFiller.fingerprint(q), fingerprint);
    }

    @Test
    public void contourReplacementIsAtomicAndParticipatesInSessionUndo() {
        Project p = rectangle(60, 40);
        List<Point> good = points(0, 0, 60, 0, 60, 20, 20, 20, 20, 40, 0, 40);
        List<BoardCutout> cuts = Collections.singletonList(cut(5, 25, 15, 35));
        BoardGeometry.setContours(p, good, cuts);
        String before = ProjectCodec.encode(p);
        try {
            BoardGeometry.setContours(p, points(0, 0, 60, 40, 0, 40, 60, 0), cuts);
            fail();
        } catch (IllegalArgumentException expected) {
        }
        assertEquals(before, ProjectCodec.encode(p));
        cuts.get(0).points.clear();
        assertEquals(4, p.cutouts.get(0).points.size());
        EditorSession session = new EditorSession(p);
        session.edit(
                "Rectangle",
                q ->
                        BoardGeometry.setContours(
                                q, Collections.emptyList(), Collections.emptyList()));
        assertEquals(2400, BoardGeometry.of(session.project()).area(), 0);
        assertTrue(session.undo());
        assertEquals(1600 - 100, BoardGeometry.of(session.project()).area(), 0);
    }

    @Test
    public void diagonalClearanceUsesRealRotatedPadAndCircularWalls() {
        Project p = rectangle(60, 60);
        p.outline.addAll(points(0, 0, 60, 0, 0, 60));
        BoardGeometry.Snapshot b = BoardGeometry.of(p);
        assertEquals(20 / Math.sqrt(2) - .5, b.circleClearance(new Point(20, 20), 1), 1e-10);
        Component c = new Component();
        c.x = 20;
        c.y = 20;
        c.rotation = 37;
        c.bottom = true;
        Pad pad = new Pad("1", 0, 0, 6, 2, 0, false);
        double theta = Math.toRadians(37),
                support =
                        3 * Math.abs(Math.cos(theta) + Math.sin(theta))
                                + Math.abs(Math.cos(theta) - Math.sin(theta));
        assertEquals((20 - support) / Math.sqrt(2), b.padClearance(c, pad), 1e-10);
        assertTrue(b.circleClearance(new Point(40, 40), 1) < 0);
    }

    @Test
    public void trackAcrossConcaveExteriorFailsDrcAndManualGuardWithInsideEndpoints() {
        Project p = concave();
        terminal(p, 10, 50, "A");
        terminal(p, 50, 10, "B");
        Connectivity.rebuild(p);
        Track t = track(new Point(10, 50), new Point(50, 10));
        assertTrue(BoardGeometry.of(p).contains(t.points.get(0)));
        assertTrue(BoardGeometry.of(p).contains(t.points.get(1)));
        assertTrue(
                RoutingGuard.validateTrack(p, t).stream()
                        .anyMatch(i -> i.code.equals("BOARD_EDGE")));
        p.tracks.add(t);
        assertTrue(
                RulesChecker.check(p).stream()
                        .anyMatch(i -> i.code.equals("BOARD_EDGE") && i.objectId.equals(t.id)));
    }

    @Test
    public void cutoutBlocksFullTracksViasAndNpthWallsOnEitherCopperLayer() {
        Project p = rectangle(60, 60);
        p.cutouts.add(cut(25, 20, 35, 40));
        terminal(p, 15, 30, "A");
        Connectivity.rebuild(p);
        Track t = track(new Point(20, 30), new Point(40, 30));
        t.layer = 1;
        assertTrue(
                RoutingGuard.validateTrack(p, t).stream()
                        .anyMatch(i -> i.code.equals("BOARD_EDGE")));
        Via v = new Via();
        v.net = "GND";
        v.x = 30;
        v.y = 30;
        assertTrue(
                RoutingGuard.validateVia(p, v).stream().anyMatch(i -> i.code.equals("BOARD_EDGE")));
        Hole h = new Hole();
        h.x = 24.3;
        h.y = 30;
        h.diameter = 1;
        assertTrue(
                RoutingGuard.validateHole(p, h).stream()
                        .anyMatch(i -> i.code.equals("HOLE_BOARD_EDGE")));
        h.x = 24;
        assertFalse(RoutingGuard.validateHole(p, h).stream().anyMatch(Issue::isError));
        h.x = 24.3;
        p.holes.add(h);
        assertTrue(RulesChecker.check(p).stream().anyMatch(i -> i.code.equals("HOLE_BOARD_EDGE")));
    }

    @Test
    public void fillIsClippedToConcaveMaterialAndMillingVoidsWithExactEdgeMargins() {
        Project p = concave();
        p.cutouts.add(cut(5, 30, 15, 40));
        terminal(p, 10, 15, "A");
        Connectivity.rebuild(p);
        Zone z = new Zone();
        z.net = "GND";
        z.points.addAll(points(0, 0, 60, 0, 60, 60, 0, 60));
        p.zones.add(z);
        ZoneFiller.FillResult fill = ZoneFiller.fill(p);
        assertTrue(fill.issues.toString(), fill.valid());
        assertTrue(filledAt(fill, 10, 20));
        assertFalse(filledAt(fill, 30, 30));
        assertFalse(filledAt(fill, 10, 35));
        assertFalse(filledAt(fill, 15.2, 35));
        assertTrue(filledAt(fill, 15.4, 35));
        assertFalse(filledAt(fill, 20.1, 19.8));
        BoardGeometry.Snapshot board = BoardGeometry.of(p);
        for (ZoneFiller.FilledZone zone : fill.zones)
            for (ZoneFiller.Polygon polygon : zone.polygons)
                assertTrue(board.clearance(polygon) + 1e-8 >= p.rules.edgeClearance);
        assertFalse(
                RulesChecker.check(p, fill).stream()
                        .anyMatch(i -> i.code.equals("ZONE_BOARD_EDGE")));
        p.cutouts.get(0).points.set(0, new Point(6, 30));
        assertTrue(
                RulesChecker.check(p, fill).stream()
                        .anyMatch(i -> i.code.equals("STALE_ZONE_FILL")));
    }

    @Test
    public void routerFindsLegalDetourAroundMillingCutoutAndNeverCrossesItsVoid() {
        Project p = rectangle(60, 40);
        p.cutouts.add(cut(25, 10, 35, 30));
        terminal(p, 15, 20, "A");
        terminal(p, 45, 20, "B");
        Connectivity.rebuild(p);
        AutoRouter.Result routed = AutoRouter.route(p, 0, .3, .5);
        assertEquals(routed.notes.toString(), 1, routed.routed);
        assertEquals(0, routed.remaining);
        BoardGeometry.Snapshot board = BoardGeometry.of(routed.project);
        assertTrue(routed.project.tracks.get(0).points.size() > 2);
        for (Track track : routed.project.tracks)
            for (int i = 1; i < track.points.size(); i++)
                assertTrue(
                        board.strokeClearance(
                                                track.points.get(i - 1),
                                                track.points.get(i),
                                                track.width)
                                        + 1e-8
                                >= p.rules.edgeClearance);
        assertFalse(
                RulesChecker.check(routed.project).stream()
                        .anyMatch(i -> i.code.equals("BOARD_EDGE")));
    }

    @Test
    public void svgAndGerberContoursUseAllMaterialLoopsWithoutBoundingBoxSimplification() {
        Project p = concave();
        p.cutouts.add(cut(5, 30, 15, 40));
        Map<String, String> files = ManufacturingExporter.export(p);
        String svg = files.get("pcb.svg");
        assertTrue(svg.contains("data-board-material=\"true\""));
        assertTrue(svg.contains("fill-rule=\"evenodd\""));
        assertTrue(svg.contains("L60.000000 20.000000L20.000000 20.000000"));
        assertTrue(svg.contains("M5.000000 30.000000"));
        String gerber = files.get("board-outline.gm1");
        assertEquals(10, occurrences(gerber, "D01*"));
        assertTrue(gerber.contains("X20000000Y40000000D01*"));
        assertTrue(gerber.contains("X5000000Y30000000D02*"));
        assertTrue(files.get("README.txt").contains("1 unplated milled cutout"));
        assertTrue(files.get("nonplated-drill.drl").contains("M30"));
    }

    @Test
    public void pcbRoundtripPreservesConcavityCutoutsAndEveryPhysicalObject() {
        Project p = concave();
        p.cutouts.add(cut(5, 30, 15, 40));
        terminal(p, 10, 15, "A");
        Connectivity.rebuild(p);
        Track t = track(new Point(10, 15), new Point(40, 15));
        p.tracks.add(t);
        Via v = new Via();
        v.x = 40;
        v.y = 15;
        v.net = "GND";
        p.vias.add(v);
        Hole h = new Hole();
        h.x = 10;
        h.y = 45;
        p.holes.add(h);
        String text = KiCadExporter.pcb(p);
        assertEquals(10, SExpression.read(text).children("gr_line").size());
        assertTrue(SExpression.read(text).children("gr_rect").isEmpty());
        Project q = KiCadImporter.readPcb(text).project;
        assertEquals(p.outline, q.outline);
        assertEquals(p.cutouts.get(0).points, q.cutouts.get(0).points);
        assertEquals(BoardGeometry.of(p).area(), BoardGeometry.of(q).area(), 0);
        assertEquals(p.components.get(0).x, q.components.get(0).x, 0);
        assertEquals(t.points, q.tracks.get(0).points);
        assertEquals(v.x, q.vias.get(0).x, 0);
        assertEquals(h.y, q.holes.get(0).y, 0);
        Project twice = KiCadImporter.readPcb(KiCadExporter.pcb(q)).project;
        assertEquals(q.outline, twice.outline);
        assertEquals(q.cutouts.get(0).points, twice.cutouts.get(0).points);
    }

    @Test
    public void nonzeroPolygonOriginTranslatesContoursPadsTracksViasAndNpthTogether() {
        String source =
                prefix()
                        + "(gr_poly (pts (xy 100 200)(xy 160 200)(xy 160 220)(xy 120 220)(xy 120"
                        + " 260)(xy 100 260)) (fill none) (layer \"Edge.Cuts\"))(gr_rect (start 105"
                        + " 230)(end 115 240)(layer \"Edge.Cuts\"))(footprint \"Pin\" (layer"
                        + " \"F.Cu\")(at 110 215)(fp_text reference \"J1\" (layer \"F.SilkS\"))(pad"
                        + " \"1\" smd circle(at 0 0)(size 1 1)(layers \"F.Cu\")(net 1"
                        + " \"GND\")))(footprint \"Hole\" (layer \"F.Cu\")(at 110 245)(pad \"\""
                        + " np_thru_hole circle(at 0 0)(size 3 3)(drill 3)(layers \"*.Cu\""
                        + " \"*.Mask\")))(segment (start 110 215)(end 140 215)(width .3)(layer"
                        + " \"F.Cu\")(net 1))(via(at 140 215)(size .7)(drill .3)(layers \"F.Cu\""
                        + " \"B.Cu\")(net 1)))";
        KiCadImporter.ImportResult result = KiCadImporter.readPcb(source);
        Project p = result.project;
        assertEquals(60, p.boardWidth, 0);
        assertEquals(60, p.boardHeight, 0);
        assertEquals(new Point(20, 20), p.outline.get(3));
        assertEquals(new Point(5, 30), p.cutouts.get(0).points.get(0));
        assertEquals(10, p.components.get(0).x, 0);
        assertEquals(15, p.components.get(0).y, 0);
        assertEquals(new Point(40, 15), p.tracks.get(0).points.get(1));
        assertEquals(40, p.vias.get(0).x, 0);
        assertEquals(45, p.holes.get(0).y, 0);
        assertTrue(result.notes.stream().anyMatch(s -> s.contains("translated")));
    }

    @Test
    public void importerRejectsCrossedTouchingNestedDisconnectedAndCurvedContours() {
        String outer = "(gr_rect(start 0 0)(end 60 40)(layer \"Edge.Cuts\"))";
        for (String bad :
                Arrays.asList(
                        "(gr_rect(start 0 10)(end 10 20)(layer \"Edge.Cuts\"))",
                        "(gr_rect(start 70 10)(end 80 20)(layer \"Edge.Cuts\"))",
                        "(gr_poly(pts(xy 10 10)(xy 20 20)(xy 10 20)(xy 20 10))(layer"
                                + " \"Edge.Cuts\"))",
                        "(gr_line(start 10 10)(end 20 20)(layer \"Edge.Cuts\"))",
                        "(gr_arc(start 10 10)(mid 20 20)(end 30 10)(layer \"Edge.Cuts\"))"))
            rejectImport(prefix() + outer + bad + ")");
        rejectImport(
                prefix()
                        + outer
                        + "(gr_rect(start 10 10)(end 30 30)(layer \"Edge.Cuts\"))(gr_rect(start 15"
                        + " 15)(end 20 20)(layer \"Edge.Cuts\")))");
    }

    @Test
    public void silkOutsideConcaveMaterialOrInsideCutoutBlocksManufacturing() {
        Project p = concave();
        Label l = new Label();
        l.text = "A";
        l.x = 35;
        l.y = 35;
        p.labels.add(l);
        assertTrue(RulesChecker.check(p).stream().anyMatch(i -> i.code.equals("SILK_OFF_BOARD")));
        try {
            ManufacturingExporter.export(p);
            fail();
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("SILK_OFF_BOARD"));
        }
        p.labels.clear();
        p.cutouts.add(cut(5, 30, 15, 40));
        l.x = 8;
        l.y = 35;
        p.labels.add(l);
        assertTrue(RulesChecker.check(p).stream().anyMatch(i -> i.code.equals("SILK_OFF_BOARD")));
    }

    @Test
    public void exactThreadCacheReusesComplexUnchangedGeometryAndRejectsEveryChangedKey()
            throws Exception {
        BoardGeometry.clearThreadCache();
        Project p = rectangle(100, 100);
        for (int i = 0; i < 512; i++) {
            double a = i * 2 * Math.PI / 512;
            p.outline.add(new Point(50 + 45 * Math.cos(a), 50 + 45 * Math.sin(a)));
        }
        p.cutouts.add(cut(40, 40, 60, 60));
        BoardGeometry.Snapshot first = BoardGeometry.of(p);
        Project copy = p.copy();
        assertSame(first, BoardGeometry.of(copy));
        copy.name = "A harmless rename";
        copy.modified++;
        assertSame(first, BoardGeometry.of(copy));
        copy.cutouts.get(0).id = "changed-id";
        assertNotSame(first, BoardGeometry.of(copy));
        BoardGeometry.Snapshot idChanged = BoardGeometry.of(copy);
        copy.boardWidth = 101;
        assertNotSame(idChanged, BoardGeometry.of(copy));
        BoardGeometry.Snapshot extentChanged = BoardGeometry.of(copy);
        copy.cutouts.get(0).points.set(0, new Point(41, 40));
        assertNotSame(extentChanged, BoardGeometry.of(copy));
        Project invalid = p.copy();
        invalid.outline.set(0, new Point(Double.NaN, 0));
        reject(invalid);
        assertNotSame(first, BoardGeometry.of(p));
        invalid = p.copy();
        invalid.cutouts.get(0).points.set(0, new Point(100, 100));
        reject(invalid);
        invalid = p.copy();
        invalid.cutouts.get(0).id = "bad id";
        reject(invalid);
        invalid = p.copy();
        invalid.cutouts.add(invalid.cutouts.get(0).copy());
        reject(invalid);
        BoardGeometry.Snapshot current = BoardGeometry.of(p);
        java.util.concurrent.atomic.AtomicReference<BoardGeometry.Snapshot> foreign =
                new java.util.concurrent.atomic.AtomicReference<>();
        Thread worker =
                new Thread(
                        () -> {
                            foreign.set(BoardGeometry.of(p));
                            BoardGeometry.clearThreadCache();
                        });
        worker.start();
        worker.join();
        assertNotSame(current, foreign.get());
        assertEquals(current.area(), foreign.get().area(), 0);
        BoardGeometry.clearThreadCache();
        assertNotSame(current, BoardGeometry.of(p));
    }

    @Test
    public void repeatedStructuralValidationOfUnchangedComplexOutlineAvoidsJtsRebuild() {
        Project p = rectangle(100, 100);
        for (int i = 0; i < 768; i++) {
            double a = i * 2 * Math.PI / 768;
            p.outline.add(new Point(50 + 45 * Math.cos(a), 50 + 45 * Math.sin(a)));
        }
        p.cutouts.add(cut(40, 40, 60, 60));
        BoardGeometry.clearThreadCache();
        long coldStarted = System.nanoTime();
        ProjectValidator.validate(p);
        long cold = System.nanoTime() - coldStarted;
        BoardGeometry.Snapshot expected = BoardGeometry.of(p);
        Project detached = p.copy();
        long warmStarted = System.nanoTime();
        for (int i = 0; i < 2000; i++) {
            detached.name = "Rename " + i;
            ProjectValidator.validate(detached);
            assertSame(expected, BoardGeometry.of(detached));
        }
        long warm = System.nanoTime() - warmStarted;
        System.out.println(
                "Board outline exact-cache benchmark: 768 outer + 4 cutout vertices; cold"
                        + " validation="
                        + cold / 1e6
                        + " ms; warm 2000 validations="
                        + warm / 1e6
                        + " ms; mean="
                        + warm / 2_000_000.0
                        + " us; same JTS snapshot on every unchanged edit");
        detached.outline.set(20, detached.outline.get(200));
        reject(detached);
        assertEquals(p.outline.get(20), expected.contours.get(0).get(20));
        BoardGeometry.clearThreadCache();
    }

    @Test
    public void diagonalMillingContourAndOppositeWindingSurvivePcbRoundtrip() {
        Project p = concave();
        BoardCutout cutout = new BoardCutout();
        cutout.points.addAll(points(5, 30, 15, 30, 10, 40));
        p.cutouts.add(cutout);
        Collections.reverse(p.outline);
        Collections.reverse(cutout.points);
        Project imported = KiCadImporter.readPcb(KiCadExporter.pcb(p)).project;
        assertEquals(p.outline, imported.outline);
        assertEquals(cutout.points, imported.cutouts.get(0).points);
        assertEquals(1950, BoardGeometry.of(imported).area(), 0);
        assertFalse(BoardGeometry.of(imported).contains(new Point(10, 35)));
        assertTrue(BoardGeometry.of(imported).contains(new Point(5, 39)));
    }

    @Test
    public void exactBoardAnalysisExhaustionNeverCertifiesAnUncheckedRouteOrDesign() {
        Project p = rectangle(100, 100);
        for (int i = 0; i < 1024; i++) {
            double angle = i * 2 * Math.PI / 1024;
            p.outline.add(new Point(50 + 45 * Math.cos(angle), 50 + 45 * Math.sin(angle)));
        }
        terminal(p, 50, 50, "J1");
        Connectivity.rebuild(p);
        Track track = new Track();
        track.net = "GND";
        for (int i = 0; i < 1100; i++) track.points.add(new Point(50 + i % 2, 50 + i % 2));
        assertTrue(
                RoutingGuard.validateTrack(p, track).stream()
                        .anyMatch(
                                i ->
                                        i.code.equals("ROUTING_LIMIT")
                                                && i.message.contains(
                                                        "Board-edge operation budget")));
        p.tracks.add(track);
        assertTrue(
                RulesChecker.check(p).stream()
                        .anyMatch(
                                i ->
                                        i.code.equals("DRC_LIMIT")
                                                && i.message.contains(
                                                        "Board-edge operation budget")));
    }

    private static Project rectangle(double width, double height) {
        Project p = Project.blank("Outline proof");
        p.boardWidth = width;
        p.boardHeight = height;
        return p;
    }

    static Project concave() {
        Project p = rectangle(60, 60);
        p.outline.addAll(points(0, 0, 60, 0, 60, 20, 20, 20, 20, 60, 0, 60));
        return p;
    }

    static BoardCutout cut(double x1, double y1, double x2, double y2) {
        BoardCutout c = new BoardCutout();
        c.points.addAll(points(x1, y1, x2, y1, x2, y2, x1, y2));
        return c;
    }

    static List<Point> points(double... xy) {
        List<Point> result = new ArrayList<>();
        for (int i = 0; i < xy.length; i += 2) result.add(new Point(xy[i], xy[i + 1]));
        return result;
    }

    static void terminal(Project p, double x, double y, String ref) {
        String id = "custom_outline_terminal";
        if (p.part(id) == null)
            p.customParts.add(
                    new Part(
                            id,
                            "Terminal",
                            "Mechanical proof",
                            "J",
                            "GND",
                            2,
                            2,
                            Collections.singletonList(new Pin("1", "GND", "passive", -4, 0)),
                            Collections.singletonList(new Pad("1", 0, 0, 1, 1, 0, true))));
        Component c = new Component();
        c.libraryId = id;
        c.reference = ref;
        c.x = x;
        c.y = y;
        c.sx = x;
        c.sy = y;
        p.components.add(c);
        NetPort port = new NetPort();
        port.componentId = c.id;
        port.pin = "1";
        port.name = "GND";
        p.ports.add(port);
    }

    private static Track track(Point a, Point b) {
        Track t = new Track();
        t.net = "GND";
        t.points.add(a);
        t.points.add(b);
        return t;
    }

    private static boolean filledAt(ZoneFiller.FillResult f, double x, double y) {
        for (ZoneFiller.FilledZone z : f.zones)
            for (ZoneFiller.Polygon polygon : z.polygons)
                if (ZoneGeometry.contains(polygon, new Point(x, y))) return true;
        return false;
    }

    private static void rejectOutline(Project p, List<Point> points) {
        p.outline.clear();
        p.outline.addAll(points);
        reject(p);
    }

    private static void reject(Project p) {
        try {
            ProjectValidator.validate(p);
            fail("Invalid geometry accepted");
        } catch (IllegalArgumentException expected) {
            assertFalse(expected.getMessage().isEmpty());
        }
    }

    private static void rejectImport(String source) {
        try {
            KiCadImporter.readPcb(source);
            fail("Invalid outline imported");
        } catch (IllegalArgumentException expected) {
            assertFalse(expected.getMessage().isEmpty());
        }
    }

    private static String prefix() {
        return "(kicad_pcb(version 20221018)(layers(0 \"F.Cu\" signal)(31 \"B.Cu\" signal))(net 0"
                + " \"\")(net 1 \"GND\")";
    }

    private static int occurrences(String haystack, String needle) {
        int count = 0, at = 0;
        while ((at = haystack.indexOf(needle, at)) >= 0) {
            count++;
            at += needle.length();
        }
        return count;
    }
}
