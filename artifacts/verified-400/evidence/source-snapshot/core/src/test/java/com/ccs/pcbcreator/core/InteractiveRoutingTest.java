package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.*;

/** Safety regressions inspect final copper, stable anchors and atomic publication. */
public class InteractiveRoutingTest {
    static Project board() {
        Project p = Project.blank("Interactive proof");
        p.boardWidth = 30;
        p.boardHeight = 30;
        p.customParts.add(
                new Part(
                        "custom_route_terminal",
                        "Terminal",
                        "Connector",
                        "J",
                        "",
                        2,
                        2,
                        Arrays.asList(new Pin("1", "Terminal", "passive", 0, 0)),
                        Arrays.asList(new Pad("1", 0, 0, 1, 1, .4, true))));
        pin(p, "A", 5, 15);
        pin(p, "A", 25, 15);
        pin(p, "B", 15, 5);
        pin(p, "B", 15, 25);
        Connectivity.rebuild(p);
        return p;
    }

    static Component pin(Project p, String net, double x, double y) {
        Component c = new Component();
        c.libraryId = "custom_route_terminal";
        c.reference = "J" + (p.components.size() + 1);
        c.x = c.sx = x;
        c.y = c.sy = y;
        p.components.add(c);
        NetPort n = new NetPort();
        n.componentId = c.id;
        n.pin = "1";
        n.name = net;
        p.ports.add(n);
        return c;
    }

    static Track line(Project p, String net, int layer, Point... points) {
        Track t = new Track();
        t.net = net;
        t.layer = layer;
        t.points.addAll(Arrays.asList(points));
        p.tracks.add(t);
        return t;
    }

    static Track barrier(Project p) {
        return line(p, "B", 0, new Point(15, 5), new Point(15, 25));
    }

    static RoutingRequest request(RoutingRequest.Mode mode) {
        return new RoutingRequest(
                "route-proof",
                "A",
                0,
                .3,
                .5,
                new Point(5, 15),
                new Point(25, 15),
                RoutingRequest.Posture.FORTY_FIVE,
                RoutingRequest.Elbow.FIRST,
                mode,
                "",
                2000000,
                200000,
                32);
    }

    static RoutingRequest custom(
            RoutingRequest.Posture posture, RoutingRequest.Elbow e, Point a, Point b) {
        return new RoutingRequest(
                "route-proof",
                "A",
                0,
                .3,
                .5,
                a,
                b,
                posture,
                e,
                RoutingRequest.Mode.WALK_AROUND,
                "",
                2000000,
                200000,
                32);
    }

    static Project applied(Project p, RoutingResult r) {
        assertEquals(r.issues.toString(), RoutingResult.Status.READY, r.status);
        Project next = p.copy();
        r.applyTo(next);
        return next;
    }

    static Connectivity.PhysicalSnapshot physical(Project p) {
        return Connectivity.physicalSnapshot(p, ZoneFiller.fill(p));
    }

    static void rejectsPreservation(Project after, Project before) {
        try {
            physical(after).requirePreserves(physical(before));
            fail("Lost physical group accepted");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("physical terminal"));
        }
    }

    @Test
    public void directRouteLeavesSourceAndClosesNet() {
        Project p = board(), old = p.copy();
        Project next =
                applied(p, InteractiveRouter.route(p, request(RoutingRequest.Mode.WALK_AROUND)));
        assertTrue(ProjectContent.same(p, old));
        assertEquals(1, next.tracks.size());
        assertEquals(1, Connectivity.ratsnest(next).size());
        assertTrue(RoutingGuard.validateTrack(next, next.tracks.get(0)).isEmpty());
    }

    @Test
    public void fortyFiveFlipUsesExactOffGridElbows() {
        Project p = board();
        Point a = new Point(5.17, 15.23), b = new Point(20.41, 20.62);
        Track first =
                applied(
                                p,
                                InteractiveRouter.route(
                                        p,
                                        custom(
                                                RoutingRequest.Posture.FORTY_FIVE,
                                                RoutingRequest.Elbow.FIRST,
                                                a,
                                                b)))
                        .tracks
                        .get(0);
        Track last =
                applied(
                                p,
                                InteractiveRouter.route(
                                        p,
                                        custom(
                                                RoutingRequest.Posture.FORTY_FIVE,
                                                RoutingRequest.Elbow.LAST,
                                                a,
                                                b)))
                        .tracks
                        .get(0);
        assertEquals(a, first.points.get(0));
        assertEquals(b, first.points.get(first.points.size() - 1));
        assertNotEquals(first.points, last.points);
        InteractiveRouter.posture(first.points, RoutingRequest.Posture.FORTY_FIVE);
        InteractiveRouter.posture(last.points, RoutingRequest.Posture.FORTY_FIVE);
    }

    @Test
    public void ninetyFlipIsOrthogonal() {
        Project p = board();
        Point a = new Point(5.13, 15.18), b = new Point(20.37, 20.71);
        Track first =
                applied(
                                p,
                                InteractiveRouter.route(
                                        p,
                                        custom(
                                                RoutingRequest.Posture.NINETY,
                                                RoutingRequest.Elbow.FIRST,
                                                a,
                                                b)))
                        .tracks
                        .get(0);
        Track last =
                applied(
                                p,
                                InteractiveRouter.route(
                                        p,
                                        custom(
                                                RoutingRequest.Posture.NINETY,
                                                RoutingRequest.Elbow.LAST,
                                                a,
                                                b)))
                        .tracks
                        .get(0);
        assertNotEquals(first.points, last.points);
        InteractiveRouter.posture(first.points, RoutingRequest.Posture.NINETY);
        InteractiveRouter.posture(last.points, RoutingRequest.Posture.NINETY);
    }

    @Test
    public void walkAroundRetainsExistingBarrier() {
        Project p = board();
        Track old = barrier(p);
        Project next =
                applied(p, InteractiveRouter.route(p, request(RoutingRequest.Mode.WALK_AROUND)));
        assertEquals(old.points, next.tracks.get(0).points);
        assertTrue(next.tracks.get(1).points.size() > 2);
        physical(next).requirePreserves(physical(p));
    }

    @Test
    public void shovePreservesPinsTrackIdWidthAndEndpoints() {
        Project p = board();
        Track old = barrier(p);
        RoutingResult r = InteractiveRouter.route(p, request(RoutingRequest.Mode.SHOVE));
        Project next = applied(p, r);
        assertEquals(1, r.replacementTracks().size());
        Track moved = next.tracks.get(0);
        assertEquals(old.id, moved.id);
        assertEquals(old.width, moved.width, 0);
        assertEquals(old.net, moved.net);
        assertEquals(old.points.get(0), moved.points.get(0));
        assertEquals(old.points.get(1), moved.points.get(moved.points.size() - 1));
        assertNotEquals(old.points, moved.points);
        assertEquals(0, Connectivity.ratsnest(next).size());
        physical(next).requirePreserves(physical(p));
    }

    @Test
    public void multipleShovesPreserveSeparateGroups() {
        Project p = board();
        pin(p, "B", 11, 5);
        pin(p, "B", 11, 25);
        pin(p, "B", 19, 5);
        pin(p, "B", 19, 25);
        Connectivity.rebuild(p);
        line(p, "B", 0, new Point(11, 5), new Point(11, 25));
        line(p, "B", 0, new Point(19, 5), new Point(19, 25));
        RoutingResult r = InteractiveRouter.route(p, request(RoutingRequest.Mode.SHOVE));
        Project next = applied(p, r);
        assertEquals(2, r.replacementTracks().size());
        physical(next).requirePreserves(physical(p));
        for (Track t : next.tracks)
            assertTrue(
                    RoutingGuard.validateTrack(next, t).toString(),
                    RoutingGuard.validateTrack(next, t).isEmpty());
    }

    @Test
    public void branchHasNoPartialPublication() {
        Project p = board();
        barrier(p);
        line(p, "B", 0, new Point(15, 15), new Point(20, 15));
        Project old = p.copy();
        RoutingResult r = InteractiveRouter.route(p, request(RoutingRequest.Mode.SHOVE));
        assertEquals(r.issues.toString(), RoutingResult.Status.UNSUPPORTED, r.status);
        assertTrue(r.addedTracks().isEmpty());
        assertTrue(r.replacementTracks().isEmpty());
        assertTrue(ProjectContent.same(old, p));
    }

    @Test
    public void cycleRejects() {
        Project p = board();
        barrier(p);
        line(p, "B", 0, new Point(15, 5), new Point(22, 15));
        line(p, "B", 0, new Point(22, 15), new Point(15, 25));
        assertEquals(
                RoutingResult.Status.UNSUPPORTED,
                InteractiveRouter.route(p, request(RoutingRequest.Mode.SHOVE)).status);
    }

    @Test
    public void interiorViaRejects() {
        Project p = board();
        barrier(p);
        Via v = new Via();
        v.net = "B";
        v.x = 15;
        v.y = 10;
        p.vias.add(v);
        assertEquals(
                RoutingResult.Status.UNSUPPORTED,
                InteractiveRouter.route(p, request(RoutingRequest.Mode.SHOVE)).status);
    }

    @Test
    public void interiorPadRejects() {
        Project p = board();
        barrier(p);
        pin(p, "B", 15, 10);
        Connectivity.rebuild(p);
        assertEquals(
                RoutingResult.Status.UNSUPPORTED,
                InteractiveRouter.route(p, request(RoutingRequest.Mode.SHOVE)).status);
    }

    @Test
    public void mixedWidthEndpointChainRejects() {
        Project p = board();
        barrier(p);
        line(p, "B", 0, new Point(15, 25), new Point(15, 28)).width = .5;
        assertEquals(
                RoutingResult.Status.UNSUPPORTED,
                InteractiveRouter.route(p, request(RoutingRequest.Mode.SHOVE)).status);
    }

    @Test
    public void ownPourAttachmentIsUnsupported() {
        Project p = board();
        barrier(p);
        Zone z = new Zone();
        z.net = "B";
        z.points.addAll(
                Arrays.asList(
                        new Point(10, 3), new Point(20, 3), new Point(20, 27), new Point(10, 27)));
        p.zones.add(z);
        assertEquals(
                RoutingResult.Status.UNSUPPORTED,
                InteractiveRouter.route(p, request(RoutingRequest.Mode.SHOVE)).status);
    }

    @Test
    public void assignedWidthBelowDefaultPasses() {
        Project p = board();
        p.rules.minTrack = .8;
        LayerStackTest.policy(p, "Fine", "A", .3, .2, .3, .25);
        Project next =
                applied(p, InteractiveRouter.route(p, request(RoutingRequest.Mode.WALK_AROUND)));
        assertEquals(.3, next.tracks.get(0).width, 0);
    }

    @Test
    public void ownClassWidthViolationHasNoFallback() {
        Project p = board();
        LayerStackTest.policy(p, "Wide", "A", .4, .2, .3, .25);
        assertEquals(
                RoutingResult.Status.INVALID,
                InteractiveRouter.route(p, request(RoutingRequest.Mode.WALK_AROUND)).status);
    }

    @Test
    public void foreignClassMaximumGapIsEnforced() {
        Project p = board();
        Track foreign = line(p, "B", 0, new Point(8, 15.7), new Point(22, 15.7));
        LayerStackTest.policy(p, "Clear", "B", .3, .8, .3, .25);
        Track routed =
                applied(p, InteractiveRouter.route(p, request(RoutingRequest.Mode.WALK_AROUND)))
                        .tracks
                        .get(1);
        for (int i = 1; i < routed.points.size(); i++)
            assertTrue(
                    Geometry.segmentDistance(
                                            routed.points.get(i - 1),
                                            routed.points.get(i),
                                            foreign.points.get(0),
                                            foreign.points.get(1))
                                    + .000001
                            >= 1.1);
    }

    @Test
    public void throughViaBlocksLastInnerOf32Layers() {
        Project p = board();
        Layers.setStack(p, LayerStack.nominal(32, 1.6));
        Via v = new Via();
        v.net = "B";
        v.x = 15;
        v.y = 15;
        p.vias.add(v);
        RoutingRequest r =
                new RoutingRequest(
                        "A",
                        31,
                        .3,
                        .5,
                        new Point(5, 15),
                        new Point(25, 15),
                        RoutingRequest.Posture.FORTY_FIVE,
                        RoutingRequest.Elbow.FIRST,
                        RoutingRequest.Mode.WALK_AROUND);
        Track routed = applied(p, InteractiveRouter.route(p, r)).tracks.get(0);
        assertEquals(31, routed.layer);
        assertTrue(routed.points.size() > 2);
        assertTrue(RoutingGuard.validateTrack(p, routed).isEmpty());
    }

    @Test
    public void npthAndCutoutNeedMaterialDetours() {
        Project p = board();
        Hole h = new Hole();
        h.x = 12;
        h.y = 15;
        h.diameter = 2;
        p.holes.add(h);
        BoardCutout c = new BoardCutout();
        c.points.addAll(
                Arrays.asList(
                        new Point(16, 12),
                        new Point(19, 12),
                        new Point(19, 18),
                        new Point(16, 18)));
        p.cutouts.add(c);
        Project next =
                applied(p, InteractiveRouter.route(p, request(RoutingRequest.Mode.WALK_AROUND)));
        assertTrue(next.tracks.get(0).points.size() > 2);
        assertTrue(RoutingGuard.validateTrack(next, next.tracks.get(0)).isEmpty());
    }

    @Test
    public void concaveMaterialDetourIsExact() {
        Project p = board();
        p.outline.addAll(
                Arrays.asList(
                        new Point(0, 0),
                        new Point(30, 0),
                        new Point(30, 30),
                        new Point(20, 30),
                        new Point(20, 12),
                        new Point(10, 12),
                        new Point(10, 30),
                        new Point(0, 30)));
        Track t =
                applied(p, InteractiveRouter.route(p, request(RoutingRequest.Mode.WALK_AROUND)))
                        .tracks
                        .get(0);
        assertTrue(RoutingGuard.validateTrack(p, t).isEmpty());
        assertTrue(t.points.stream().anyMatch(q -> q.y < 12));
    }

    @Test
    public void blockedCorridorHasNoDraft() {
        Project p = board();
        Hole h = new Hole();
        h.x = 15;
        h.y = 15;
        h.diameter = 29;
        p.holes.add(h);
        RoutingResult r = InteractiveRouter.route(p, request(RoutingRequest.Mode.WALK_AROUND));
        assertFalse(r.ready());
        assertTrue(r.addedTracks().isEmpty());
    }

    @Test
    public void tinyGeometryBudgetFailsAtomically() {
        Project p = board();
        RoutingRequest r =
                new RoutingRequest(
                        "budget",
                        "A",
                        0,
                        .3,
                        .5,
                        new Point(5, 15),
                        new Point(25, 15),
                        RoutingRequest.Posture.NINETY,
                        RoutingRequest.Elbow.FIRST,
                        RoutingRequest.Mode.SHOVE,
                        "",
                        1,
                        200000,
                        32);
        RoutingResult result = InteractiveRouter.route(p, r);
        assertEquals(RoutingResult.Status.LIMIT, result.status);
        assertTrue(result.addedTracks().isEmpty());
    }

    @Test
    public void gridBudgetIsExplicit() {
        Project p = board();
        barrier(p);
        RoutingRequest r =
                new RoutingRequest(
                        "grid",
                        "A",
                        0,
                        .3,
                        .05,
                        new Point(5, 15),
                        new Point(25, 15),
                        RoutingRequest.Posture.NINETY,
                        RoutingRequest.Elbow.FIRST,
                        RoutingRequest.Mode.WALK_AROUND,
                        "",
                        2000000,
                        100,
                        32);
        assertEquals(RoutingResult.Status.LIMIT, InteractiveRouter.route(p, r).status);
    }

    @Test
    public void zeroAffectedBudgetStopsShove() {
        Project p = board();
        barrier(p);
        RoutingRequest r =
                new RoutingRequest(
                        "budget",
                        "A",
                        0,
                        .3,
                        .5,
                        new Point(5, 15),
                        new Point(25, 15),
                        RoutingRequest.Posture.NINETY,
                        RoutingRequest.Elbow.FIRST,
                        RoutingRequest.Mode.SHOVE,
                        "",
                        2000000,
                        200000,
                        0);
        RoutingResult result = InteractiveRouter.route(p, r);
        assertEquals(RoutingResult.Status.LIMIT, result.status);
        assertTrue(result.replacementTracks().isEmpty());
    }

    @Test
    public void cancellationPreservesInterrupt() {
        Project p = board();
        try {
            Thread.currentThread().interrupt();
            RoutingResult r = InteractiveRouter.route(p, request(RoutingRequest.Mode.SHOVE));
            assertEquals(RoutingResult.Status.CANCELLED, r.status);
            assertTrue(Thread.currentThread().isInterrupted());
            assertTrue(r.addedTracks().isEmpty());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void staleSnapshotChecksBeforeMutation() {
        Project p = board();
        RoutingResult r = InteractiveRouter.route(p, request(RoutingRequest.Mode.WALK_AROUND));
        assertTrue(r.ready());
        p.rules.clearance = .31;
        Project before = p.copy();
        try {
            r.applyTo(p);
            fail("stale applied");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("stale"));
        }
        assertTrue(ProjectContent.same(before, p));
    }

    @Test
    public void returnedGeometryIsDetached() {
        Project p = board();
        RoutingResult r = InteractiveRouter.route(p, request(RoutingRequest.Mode.WALK_AROUND));
        assertTrue(r.ready());
        r.addedTracks().get(0).points.clear();
        Project next = p.copy();
        r.applyTo(next);
        assertEquals(2, next.tracks.get(0).points.size());
    }

    @Test
    public void shoveUndoRedoIsOneAction() {
        Project p = board();
        barrier(p);
        EditorSession session = new EditorSession(p);
        Project frozen = session.project();
        RoutingResult r = InteractiveRouter.route(frozen, request(RoutingRequest.Mode.SHOVE));
        assertTrue(r.issues.toString(), r.ready());
        session.edit("Shove route", r::applyTo);
        Project moved = session.project();
        assertEquals(2, moved.tracks.size());
        assertTrue(session.undo());
        assertTrue(ProjectContent.same(frozen, session.project()));
        assertTrue(session.redo());
        assertTrue(ProjectContent.same(moved, session.project()));
    }

    @Test
    public void namedTerminalMustMatchPosition() {
        Project p = board();
        String terminal = Connectivity.padTerminal(p.components.get(0).id, 0);
        RoutingRequest r =
                new RoutingRequest(
                        "named",
                        "A",
                        0,
                        .3,
                        .5,
                        new Point(6, 15),
                        new Point(25, 15),
                        RoutingRequest.Posture.NINETY,
                        RoutingRequest.Elbow.FIRST,
                        RoutingRequest.Mode.WALK_AROUND,
                        terminal,
                        2000000,
                        200000,
                        32);
        assertEquals(RoutingResult.Status.INVALID, InteractiveRouter.route(p, r).status);
    }

    @Test
    public void sameRatsnestCountCanConcealLostInteriorPad() {
        Project p = board();
        p.components.clear();
        p.ports.clear();
        for (int x = 5; x <= 20; x += 5) pin(p, "A", x, 5);
        Connectivity.rebuild(p);
        Track old = line(p, "A", 0, new Point(5, 5), new Point(15, 5));
        Project after = p.copy();
        Track moved = after.tracks.get(0);
        moved.points.clear();
        moved.points.addAll(
                Arrays.asList(
                        new Point(5, 5), new Point(5, 7), new Point(15, 7), new Point(15, 5)));
        line(after, "A", 0, new Point(15, 5), new Point(20, 5));
        assertEquals(Connectivity.ratsnest(p).size(), Connectivity.ratsnest(after).size());
        rejectsPreservation(after, p);
        assertEquals(old.points.get(0), moved.points.get(0));
    }

    @Test
    public void throughLayerGroupLossRejects() {
        Project p = board();
        Layers.setStack(p, LayerStack.nominal(4, 1.6));
        Via v = new Via();
        v.net = "A";
        v.x = 15;
        v.y = 15;
        p.vias.add(v);
        line(p, "A", 0, new Point(5, 15), new Point(15, 15));
        line(p, "A", 2, new Point(15, 15), new Point(25, 15));
        Project after = p.copy();
        after.vias.get(0).net = "B";
        rejectsPreservation(after, p);
        assertEquals(0, Connectivity.ratsnest(p).stream().filter(c -> c.net.equals("A")).count());
    }

    @Test
    public void repeatedPreviewIsDeterministic() {
        Project p = board();
        barrier(p);
        RoutingRequest request = request(RoutingRequest.Mode.SHOVE);
        RoutingResult a = InteractiveRouter.route(p, request),
                b = InteractiveRouter.route(p, request);
        assertEquals(a.status, b.status);
        assertEquals(a.exploredStates, b.exploredStates);
        assertEquals(a.geometryWork, b.geometryWork);
        assertEquals(a.replacementTracks().get(0).points, b.replacementTracks().get(0).points);
    }

    @Test
    public void filledZoneNeckLossIsDetected() {
        Project p = board();
        Zone z = new Zone();
        z.net = "A";
        z.points.addAll(
                Arrays.asList(
                        new Point(1, 1), new Point(29, 1), new Point(29, 29), new Point(1, 29)));
        p.zones.add(z);
        assertTrue(ZoneFiller.fill(p).valid());
        Project after = p.copy();
        Track barrier = line(after, "B", 0, new Point(15, .5), new Point(15, 29.5));
        barrier.width = 1;
        assertTrue(ZoneFiller.fill(after).valid());
        rejectsPreservation(after, p);
    }

    @Test
    public void offGridSearchStillPreservesPostureAndExactAnchors() {
        Project p = board();
        Hole h = new Hole();
        h.x = 15;
        h.y = 15;
        h.diameter = 4;
        p.holes.add(h);
        Point from = new Point(5.173, 15.231), to = new Point(25.413, 15.727);
        for (RoutingRequest.Posture posture : RoutingRequest.Posture.values()) {
            RoutingRequest r = custom(posture, RoutingRequest.Elbow.FIRST, from, to);
            Track routed = applied(p, InteractiveRouter.route(p, r)).tracks.get(0);
            assertEquals(from, routed.points.get(0));
            assertEquals(to, routed.points.get(routed.points.size() - 1));
            InteractiveRouter.posture(routed.points, posture);
        }
    }

    @Test
    public void selfIntersectingPolylineRejectsShove() {
        Project p = board();
        line(
                p,
                "B",
                0,
                new Point(15, 5),
                new Point(15, 20),
                new Point(20, 20),
                new Point(20, 10),
                new Point(10, 10),
                new Point(10, 25),
                new Point(15, 25));
        assertEquals(
                RoutingResult.Status.UNSUPPORTED,
                InteractiveRouter.route(p, request(RoutingRequest.Mode.SHOVE)).status);
    }

    @Test
    public void endpointViaWithAdditionalInteriorContactRejects() {
        Project p = board();
        line(
                p,
                "B",
                0,
                new Point(15, 5),
                new Point(17, 5),
                new Point(17, 6),
                new Point(15, 6),
                new Point(15, 25));
        Via v = new Via();
        v.net = "B";
        v.x = 14.5;
        v.y = 5;
        v.diameter = 2;
        p.vias.add(v);
        assertEquals(
                RoutingResult.Status.UNSUPPORTED,
                InteractiveRouter.route(p, request(RoutingRequest.Mode.SHOVE)).status);
    }

    @Test
    public void physicalSnapshotIncludesUnassignedPadsWithoutInventingLogicalRatsnest() {
        Project p = board();
        p.components.get(0).pinNets.clear();
        String terminal = Connectivity.padTerminal(p.components.get(0).id, 0);
        assertEquals("", physical(p).terminals.get(terminal).net);
        assertTrue(Connectivity.ratsnest(p).stream().noneMatch(c -> c.net.isEmpty()));
    }

    @Test
    public void terminalLookupUsesAuthoredNumberCentreAndConductivity() {
        Project p = board();
        Component c = p.components.get(0);
        Layers.setStack(p, LayerStack.nominal(32, 1.6));
        Point centre = new Point(c.x, c.y);
        String id = Connectivity.terminalKeyForPad(p, c.id, "1", centre, 31);
        assertEquals(Connectivity.padTerminal(c.id, 0), id);
        assertNotNull(physical(p).terminals.get(id));
        Part old = p.customParts.get(0);
        p.customParts.set(
                0,
                new Part(
                        old.id,
                        old.name,
                        old.category,
                        old.prefix,
                        old.defaultValue,
                        old.width,
                        old.height,
                        old.pins,
                        Arrays.asList(new Pad("1", 0, 0, 1, 1, 0, true))));
        try {
            Connectivity.terminalKeyForPad(p, c.id, "1", centre, 31);
            fail("SMD invented on inner copper");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("No physical pad"));
        }
        assertEquals(id, Connectivity.terminalKeyForPad(p, c.id, "1", centre, 0));
    }

    @Test
    public void repeatedFootprintsCannotExpandLowHeapSourceIntoUnboundedPhysicalGraph() {
        Project p = Project.blank("Expanded footprint budget");
        List<Pin> pins = new ArrayList<>();
        List<Pad> pads = new ArrayList<>();
        for (int i = 1; i <= 27; i++) {
            String number = "" + i;
            pins.add(new Pin(number, number, "passive", i, 0));
            pads.add(new Pad(number, i, 0, 1, 1, .4, true));
        }
        Part part =
                new Part(
                        "custom_expansion",
                        "Many terminals",
                        "Connector",
                        "J",
                        "",
                        30,
                        2,
                        pins,
                        pads);
        p.customParts.add(part);
        for (int i = 0; i < 2000; i++) {
            Component c = new Component();
            c.libraryId = part.id;
            c.reference = "J" + i;
            p.components.add(c);
        }
        assertTrue(ProjectContent.estimatedHeapBytes(p) < 32L * 1024 * 1024);
        try {
            Connectivity.physicalSnapshot(p, null);
            fail("Expanded physical graph exceeded memory budget");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("copper-object budget"));
        }
    }
}
