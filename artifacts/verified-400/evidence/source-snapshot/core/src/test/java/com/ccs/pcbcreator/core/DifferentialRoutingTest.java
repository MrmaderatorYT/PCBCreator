package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.*;

/**
 * These regressions require final physical/spacing/length proofs, rather than shape generation
 * alone.
 */
public class DifferentialRoutingTest {
    static Project board() {
        Project p = Project.blank("Pair proof");
        p.boardWidth = 40;
        p.boardHeight = 35;
        p.customParts.add(
                new Part(
                        "custom_dp_terminal",
                        "Terminal",
                        "Connector",
                        "J",
                        "",
                        .5,
                        .5,
                        Arrays.asList(new Pin("1", "", "passive", 0, 0)),
                        Arrays.asList(new Pad("1", 0, 0, .3, .3, 0, true))));
        pin(p, "USB_P", 5, 15.3);
        pin(p, "USB_P", 30, 15.3);
        pin(p, "USB_N", 5, 14.7);
        pin(p, "USB_N", 30, 14.7);
        Connectivity.rebuild(p);
        DifferentialPair d = new DifferentialPair();
        d.id = "pair-usb";
        d.name = "USB";
        d.positiveNet = "USB_P";
        d.negativeNet = "USB_N";
        p.differentialPairs.add(d);
        ProjectValidator.validate(p);
        return p;
    }

    static Component pin(Project p, String net, double x, double y) {
        Component c = new Component();
        c.libraryId = "custom_dp_terminal";
        c.reference = "J" + (p.components.size() + 1);
        c.x = c.sx = x;
        c.y = c.sy = y;
        p.components.add(c);
        NetPort port = new NetPort();
        port.componentId = c.id;
        port.pin = "1";
        port.name = net;
        p.ports.add(port);
        return c;
    }

    static String terminal(Project p, int i) {
        return Connectivity.padTerminal(p.components.get(i).id, 0);
    }

    static PairRoutingRequest request(Project p, RoutingRequest.Posture posture, Point... spine) {
        return new PairRoutingRequest(
                "pair-usb",
                0,
                Arrays.asList(spine),
                terminal(p, 0),
                terminal(p, 1),
                terminal(p, 2),
                terminal(p, 3),
                posture,
                RoutingRequest.Elbow.FIRST,
                true,
                "track-positive",
                "track-negative",
                "route-usb");
    }

    static CopperEditResult straight(Project p) {
        return CoupledRouter.route(
                p, request(p, RoutingRequest.Posture.NINETY, new Point(5, 15), new Point(30, 15)));
    }

    static Project applied(Project p, CopperEditResult r) {
        assertEquals(r.issues.toString(), RoutingResult.Status.READY, r.status);
        Project q = p.copy();
        r.applyTo(q);
        return q;
    }

    static Track line(Project p, String net, int layer, Point... points) {
        Track t = new Track();
        t.net = net;
        t.layer = layer;
        t.width = .3;
        t.points.addAll(Arrays.asList(points));
        p.tracks.add(t);
        return t;
    }

    static void fail(Runnable r) {
        try {
            r.run();
            org.junit.Assert.fail("Expected strict rejection");
        } catch (IllegalArgumentException expected) {
        }
    }

    static void failed(CopperEditResult r) {
        assertFalse(r.issues.toString(), r.ready());
        assertTrue(r.addedTracks().isEmpty());
        assertTrue(r.replacementTracks().isEmpty());
        assertTrue(r.coupledRoutes().isEmpty());
    }

    @Test
    public void coupledStraightIsJointExactAndSourceUntouched() {
        Project p = board();
        String before = ProjectCodec.encode(p);
        CopperEditResult r = straight(p);
        Project q = applied(p, r);
        assertEquals(before, ProjectCodec.encode(p));
        assertEquals(2, q.tracks.size());
        assertEquals(1, q.coupledRoutes.size());
        assertEquals(.3, r.coupling.minimumGap, 1e-9);
        assertEquals(25, r.lengths.get(0).length, 1e-9);
        assertEquals(0, r.coupling.positiveFanout, 1e-9);
    }

    @Test
    public void directPairConvenienceStillUsesJointOffsets() {
        Project p = board();
        CopperEditResult r =
                CoupledRouter.direct(
                        p,
                        "pair-usb",
                        0,
                        terminal(p, 0),
                        terminal(p, 1),
                        terminal(p, 2),
                        terminal(p, 3),
                        RoutingRequest.Posture.FORTY_FIVE,
                        RoutingRequest.Elbow.FIRST,
                        true);
        applied(p, r);
        assertEquals(2, r.addedTracks().size());
    }

    @Test
    public void ninetyCornerProvesSweptGapAndMeasuredSkew() {
        Project p = corner(RoutingRequest.Posture.NINETY);
        CopperEditResult r =
                CoupledRouter.route(
                        p,
                        request(
                                p,
                                RoutingRequest.Posture.NINETY,
                                new Point(5, 10),
                                new Point(25, 10),
                                new Point(25, 25)));
        applied(p, r);
        assertEquals(.3, r.coupling.minimumGap, 1e-8);
        assertEquals(1.2, Math.abs(r.lengths.get(0).length - r.lengths.get(1).length), 1e-8);
    }

    @Test
    public void fortyFiveCornerIsExactParallelOffset() {
        Project p = corner(RoutingRequest.Posture.FORTY_FIVE);
        CopperEditResult r =
                CoupledRouter.route(
                        p,
                        request(
                                p,
                                RoutingRequest.Posture.FORTY_FIVE,
                                new Point(5, 10),
                                new Point(15, 20),
                                new Point(30, 20)));
        applied(p, r);
        assertEquals(.3, r.coupling.minimumGap, 1e-8);
        PairGeometry.posture(r.addedTracks().get(0).points, RoutingRequest.Posture.FORTY_FIVE);
    }

    static Project corner(RoutingRequest.Posture posture) {
        Project p = board();
        List<Point> spine =
                posture == RoutingRequest.Posture.NINETY
                        ? Arrays.asList(new Point(5, 10), new Point(25, 10), new Point(25, 25))
                        : Arrays.asList(new Point(5, 10), new Point(15, 20), new Point(30, 20));
        List<Point> a = CoupledRouter.offset(spine, .3), b = CoupledRouter.offset(spine, -.3);
        move(p.components.get(0), a.get(0));
        move(p.components.get(1), a.get(a.size() - 1));
        move(p.components.get(2), b.get(0));
        move(p.components.get(3), b.get(b.size() - 1));
        p.differentialPairs.get(0).skewTolerance = 2;
        return p;
    }

    static void move(Component c, Point p) {
        c.x = p.x;
        c.y = p.y;
    }

    @Test
    public void cornerSkewViolationNeverPublishes() {
        Project p = corner(RoutingRequest.Posture.NINETY);
        p.differentialPairs.get(0).skewTolerance = .1;
        failed(
                CoupledRouter.route(
                        p,
                        request(
                                p,
                                RoutingRequest.Posture.NINETY,
                                new Point(5, 10),
                                new Point(25, 10),
                                new Point(25, 25))));
        assertTrue(p.tracks.isEmpty());
    }

    @Test
    public void terminalFanoutIsPersistedAndIncludedInLengths() {
        Project p = board();
        for (Component c : p.components) c.y = c.pinNets.get("1").equals("USB_P") ? 16 : 14;
        CopperEditResult r =
                CoupledRouter.route(
                        p,
                        request(
                                p,
                                RoutingRequest.Posture.FORTY_FIVE,
                                new Point(7, 15),
                                new Point(28, 15)));
        Project q = applied(p, r);
        assertTrue(r.coupling.positiveFanout > 4);
        assertTrue(r.lengths.get(0).length > 25);
        CoupledRoute c = q.coupledRoutes.get(0);
        assertTrue(c.positiveFrom > 0);
        assertTrue(c.positiveTo < q.tracks.get(0).points.size() - 1);
        assertEquals(
                ProjectCodec.encode(q),
                ProjectCodec.encode(ProjectCodec.decode(ProjectCodec.encode(q))));
    }

    @Test
    public void maxUncoupledFanoutFailsClosed() {
        Project p = board();
        p.differentialPairs.get(0).maxFanoutLength = 1;
        failed(
                CoupledRouter.route(
                        p,
                        request(
                                p,
                                RoutingRequest.Posture.NINETY,
                                new Point(7, 15),
                                new Point(28, 15))));
    }

    @Test
    public void nearbyOppositePolarityObstacleRejectsBoth() {
        Project p = board();
        pin(p, "OTHER", 15, 15.3);
        Connectivity.rebuild(p);
        failed(straight(p));
        assertTrue(p.tracks.isEmpty());
    }

    @Test
    public void cutoutMaterialRejectsJointPath() {
        Project p = board();
        BoardCutout c = new BoardCutout();
        c.points.addAll(
                Arrays.asList(
                        new Point(14, 14),
                        new Point(16, 14),
                        new Point(16, 16),
                        new Point(14, 16)));
        p.cutouts.add(c);
        failed(straight(p));
    }

    @Test
    public void shortMiterCornerCannotReverseOffsets() {
        Project p = board();
        failed(
                CoupledRouter.route(
                        p,
                        request(
                                p,
                                RoutingRequest.Posture.NINETY,
                                new Point(5, 15),
                                new Point(5.1, 15),
                                new Point(5.1, 15.1),
                                new Point(30, 15.1))));
    }

    @Test
    public void foldedSpineCannotCrossOrShortcut() {
        Project p = board();
        failed(
                CoupledRouter.route(
                        p,
                        request(
                                p,
                                RoutingRequest.Posture.NINETY,
                                new Point(5, 15),
                                new Point(20, 15),
                                new Point(20, 15.4),
                                new Point(10, 15.4),
                                new Point(10, 15),
                                new Point(30, 15))));
    }

    @Test
    public void wrongPostureCannotSilentlyUseAngledSpine() {
        Project p = board();
        failed(
                CoupledRouter.route(
                        p,
                        request(
                                p,
                                RoutingRequest.Posture.NINETY,
                                new Point(5, 15),
                                new Point(15, 20),
                                new Point(30, 15))));
    }

    @Test
    public void cancellationReturnsNoPartialGeometry() {
        Project p = board();
        Thread.currentThread().interrupt();
        try {
            assertEquals(RoutingResult.Status.CANCELLED, straight(p).status);
        } finally {
            Thread.interrupted();
        }
        assertTrue(p.tracks.isEmpty());
    }

    @Test
    public void detachedPairResultAndStaleGuard() {
        Project p = board();
        CopperEditResult r = straight(p);
        r.addedTracks().get(0).points.clear();
        r.coupledRoutes().get(0).positiveTo = 999;
        Project q = applied(p, r);
        assertEquals(2, q.tracks.get(0).points.size());
        p.differentialPairs.get(0).skewTolerance = .2;
        fail(() -> r.applyTo(p));
        assertTrue(p.tracks.isEmpty());
    }

    @Test
    public void pairMetadataCopyUndoAndRedoAreComplete() {
        Project p = board();
        EditorSession e = new EditorSession(p);
        CopperEditResult r = straight(e.project());
        e.edit("Pair", r::applyTo);
        assertEquals(1, e.project().coupledRoutes.size());
        assertTrue(e.undo());
        assertTrue(e.project().tracks.isEmpty());
        assertTrue(e.redo());
        assertEquals(1, e.project().coupledRoutes.size());
        Project copy = e.project();
        copy.differentialPairs.get(0).gap = .8;
        assertEquals(.3, e.project().differentialPairs.get(0).gap, 0);
    }

    @Test
    public void pairFieldsHaveExactEqualityAndPositiveBudgets() {
        Project p = board(), q = p.copy();
        assertTrue(ProjectContent.same(p, q));
        long heap = ProjectContent.estimatedHeapBytes(p),
                bytes = ProjectContent.serializedUpperBoundBytes(p);
        q.differentialPairs.get(0).targetLength = 25;
        assertFalse(ProjectContent.same(p, q));
        q.differentialPairs.clear();
        assertTrue(heap > ProjectContent.estimatedHeapBytes(q));
        assertTrue(bytes > ProjectContent.serializedUpperBoundBytes(q));
    }

    @Test
    public void malformedAndUnknownPairCodecFieldsReject() {
        Project p = board();
        String json = ProjectCodec.encode(p);
        fail(
                () ->
                        ProjectCodec.decode(
                                json.replace(
                                        "\"gapTolerance\":0.01", "\"gapTolerance\":\"0.01\"")));
        fail(() -> ProjectCodec.decode(json.replace("\"gapTolerance\":0.01", "\"unknown\":0.01")));
    }

    @Test
    public void orphanDuplicateAndSharedPolarityReject() {
        Project p = board();
        p.differentialPairs.get(0).negativeNet = "missing";
        fail(() -> ProjectValidator.validate(p));
        Project q = board();
        q.differentialPairs.add(q.differentialPairs.get(0).copy());
        fail(() -> ProjectValidator.validate(q));
    }

    @Test
    public void pairPolicyMustRespectBothNetClasses() {
        Project p = board();
        NetClass c = new NetClass();
        c.id = "tight";
        c.name = "Tight";
        c.rules.clearance = .4;
        p.netClasses.add(c);
        p.netClassAssignments.put("USB_N", c.id);
        fail(() -> ProjectValidator.validate(p));
        p.differentialPairs.get(0).gap = .5;
        p.differentialPairs.get(0).width = .1;
        fail(() -> ProjectValidator.validate(p));
    }

    @Test
    public void pairRenamePreservesIdentityAndRejectsCollapseAtomically() {
        Project p = board();
        Connectivity.renameNet(p, "USB_P", "DATA_P");
        assertEquals("pair-usb", p.differentialPairs.get(0).id);
        assertEquals("DATA_P", p.differentialPairs.get(0).positiveNet);
        String before = ProjectCodec.encode(p);
        fail(() -> Connectivity.renameNet(p, "DATA_P", "USB_N"));
        assertEquals(before, ProjectCodec.encode(p));
    }

    @Test
    public void pairWidthAndGapLiveEditsInvalidateCoupling() {
        Project b = board();
        Project p = applied(b, straight(b));
        p.tracks.get(0).points.set(1, new Point(30, 15.4));
        fail(() -> PairGeometry.check(p, p.coupledRoutes.get(0)));
    }

    @Test
    public void measuredNinetyTuningReachesActualTarget() {
        Project p = single();
        Track t = p.tracks.get(0);
        CopperEditResult r =
                LengthTuner.tune(
                        p,
                        new LengthTuningRequest(
                                t.id,
                                0,
                                terminal(p, 0),
                                terminal(p, 1),
                                29,
                                .000001,
                                10,
                                RoutingRequest.Posture.NINETY,
                                true));
        Project q = applied(p, r);
        assertEquals(29, r.lengths.get(0).length, 1e-8);
        assertEquals(t.id, q.tracks.get(0).id);
        assertEquals(t.points.get(0), q.tracks.get(0).points.get(0));
    }

    @Test
    public void measuredFortyFiveTuningReachesActualTarget() {
        Project p = single();
        CopperEditResult r =
                LengthTuner.tune(
                        p,
                        new LengthTuningRequest(
                                p.tracks.get(0).id,
                                0,
                                terminal(p, 0),
                                terminal(p, 1),
                                27,
                                .000001,
                                10,
                                RoutingRequest.Posture.FORTY_FIVE,
                                true));
        applied(p, r);
        assertEquals(27, r.lengths.get(0).length, 1e-8);
    }

    @Test
    public void impossibleTargetAmplitudeAndShorteningReject() {
        Project p = single();
        failed(
                LengthTuner.tune(
                        p,
                        new LengthTuningRequest(
                                p.tracks.get(0).id,
                                0,
                                terminal(p, 0),
                                terminal(p, 1),
                                100,
                                .01,
                                1,
                                RoutingRequest.Posture.NINETY,
                                true)));
        failed(
                LengthTuner.tune(
                        p,
                        new LengthTuningRequest(
                                p.tracks.get(0).id,
                                0,
                                terminal(p, 0),
                                terminal(p, 1),
                                20,
                                .01,
                                10,
                                RoutingRequest.Posture.NINETY,
                                true)));
    }

    @Test
    public void pairedTuningUsesOneMeanderAndExactLengths() {
        Project p = board();
        p.differentialPairs.get(0).targetLength = 0;
        p = applied(p, straight(p));
        CopperEditResult r =
                LengthTuner.tunePair(
                        p,
                        "route-usb",
                        terminal(p, 0),
                        terminal(p, 1),
                        terminal(p, 2),
                        terminal(p, 3),
                        29,
                        .000001,
                        10,
                        RoutingRequest.Posture.NINETY,
                        true);
        Project q = applied(p, r);
        assertEquals(29, r.lengths.get(0).length, 1e-8);
        assertEquals(29, r.lengths.get(1).length, 1e-8);
        assertEquals(.3, r.coupling.minimumGap, 1e-8);
        assertEquals(6, q.tracks.get(0).points.size());
    }

    @Test
    public void independentCoupledPolarityTuningIsExplicitlyUnsupported() {
        Project p = board();
        p = applied(p, straight(p));
        failed(
                LengthTuner.tune(
                        p,
                        new LengthTuningRequest(
                                p.tracks.get(0).id,
                                0,
                                terminal(p, 0),
                                terminal(p, 1),
                                29,
                                .01,
                                10,
                                RoutingRequest.Posture.NINETY,
                                true)));
    }

    @Test
    public void tunedCopperShortcutIsRejectedDespiteConnectedRatsnest() {
        Project p = single();
        Track t = p.tracks.get(0);
        t.points.clear();
        t.points.addAll(
                Arrays.asList(
                        new Point(5, 15.3),
                        new Point(20, 15.3),
                        new Point(20, 15.5),
                        new Point(10, 15.5),
                        new Point(10, 20),
                        new Point(30, 20),
                        new Point(30, 15.3)));
        assertTrue(Connectivity.ratsnest(p).isEmpty());
        fail(() -> TrackLengths.measure(p, terminal(p, 0), terminal(p, 1), ZoneFiller.fill(p)));
    }

    @Test
    public void branchAndCycleDoNotHaveInventedMeasuredLength() {
        Project p = single();
        line(p, "USB_P", 0, new Point(15, 15.3), new Point(15, 20));
        fail(() -> TrackLengths.measure(p, terminal(p, 0), terminal(p, 1), ZoneFiller.fill(p)));
        Project q = single();
        line(
                q,
                "USB_P",
                0,
                new Point(5, 15.3),
                new Point(5, 20),
                new Point(30, 20),
                new Point(30, 15.3));
        fail(() -> TrackLengths.measure(q, terminal(q, 0), terminal(q, 1), ZoneFiller.fill(q)));
    }

    @Test
    public void interiorPadAttachmentCannotHideLengthAmbiguity() {
        Project p = single();
        pin(p, "USB_P", 15, 15.3);
        Connectivity.rebuild(p);
        assertTrue(Connectivity.ratsnest(p).isEmpty());
        fail(() -> TrackLengths.measure(p, terminal(p, 0), terminal(p, 1), ZoneFiller.fill(p)));
    }

    @Test
    public void throughViaUsesIngressEgressCopperCentreDistance() {
        Project p = single();
        p.tracks.clear();
        p.stackup = LayerStack.nominal(4, 1.6);
        p.copperLayers = 4;
        p.components.get(1).bottom = true;
        Via v = new Via();
        v.net = "USB_P";
        v.x = 15;
        v.y = 15.3;
        v.diameter = .7;
        v.drill = .3;
        p.vias.add(v);
        line(p, "USB_P", 0, new Point(5, 15.3), new Point(15, 15.3));
        line(p, "USB_P", 1, new Point(15, 15.3), new Point(30, 15.3));
        TrackLengths.Measurement m =
                TrackLengths.measure(p, terminal(p, 0), terminal(p, 1), ZoneFiller.fill(p));
        assertEquals(25, m.planarLength, 1e-9);
        assertEquals(
                TrackLengths.copperCentreZ(p, 1) - TrackLengths.copperCentreZ(p, 0),
                m.viaLength,
                1e-9);
    }

    @Test
    public void viaWithThreeUsedLayersRejectsAmbiguousHeight() {
        Project p = single();
        p.stackup = LayerStack.nominal(4, 1.6);
        p.copperLayers = 4;
        Via v = new Via();
        v.net = "USB_P";
        v.x = 15;
        v.y = 15.3;
        v.diameter = .7;
        v.drill = .3;
        p.vias.add(v);
        p.tracks.clear();
        line(p, "USB_P", 0, new Point(5, 15.3), new Point(15, 15.3));
        line(p, "USB_P", 1, new Point(15, 15.3), new Point(30, 15.3));
        line(p, "USB_P", 2, new Point(15, 15.3), new Point(15, 20));
        fail(() -> TrackLengths.measure(p, terminal(p, 0), terminal(p, 1), ZoneFiller.fill(p)));
    }

    @Test
    public void nativePairRoundtripRetainsRulesAndCoupledGrouping() {
        Project p = board();
        p = applied(p, straight(p));
        Map<String, String> files = KiCadExporter.pcbDocuments(p);
        Project q = KiCadImporter.readPcbDocuments(files).project;
        assertEquals("pair-usb", q.differentialPairs.get(0).id);
        assertEquals("route-usb", q.coupledRoutes.get(0).id);
        assertEquals(.3, PairGeometry.check(q, q.coupledRoutes.get(0)).minimumGap, 1e-8);
        assertEquals(2, q.tracks.size());
    }

    @Test
    public void nativeCopperEditCannotReuseStaleCouplingMetadata() {
        Project p = board();
        p = applied(p, straight(p));
        Map<String, String> files = new LinkedHashMap<>(KiCadExporter.pcbDocuments(p));
        files.put(
                "project.kicad_pcb",
                files.get("project.kicad_pcb").replace("(start 5 15.3)", "(start 5 15.4)"));
        fail(() -> KiCadImporter.readPcbDocuments(files));
    }

    @Test
    public void standaloneNativePairRulesCannotDisappear() {
        Project p = board();
        fail(() -> KiCadExporter.pcb(p));
    }

    @Test
    public void nativeNonSuffixPairsFailExplicitly() {
        Project p = board();
        Connectivity.renameNet(p, "USB_P", "POSITIVE");
        Connectivity.renameNet(p, "USB_N", "NEGATIVE");
        fail(() -> KiCadExporter.pcbDocuments(p));
    }

    @Test
    public void pairManufacturingManifestHasActualLengthsAndFanoutRanges() {
        Project p = board();
        p = applied(p, straight(p));
        Map<String, String> files = ManufacturingExporter.export(p);
        String manifest = files.get("differential-pairs.json");
        assertTrue(manifest.contains("positiveLength"));
        assertTrue(manifest.contains("positiveFrom"));
        assertTrue(manifest.contains("25.0"));
        assertFalse(PairAnalysis.check(p, ZoneFiller.fill(p)).stream().anyMatch(Issue::isError));
    }

    @Test
    public void existingUnclassifiedPairCopperIsNotCertified() {
        Project p = board();
        line(p, "USB_P", 0, new Point(5, 15.3), new Point(30, 15.3));
        line(p, "USB_N", 0, new Point(5, 14.7), new Point(30, 14.7));
        assertTrue(RulesChecker.check(p).stream().anyMatch(i -> i.code.equals("PAIR_CONSTRAINT")));
        fail(() -> ManufacturingExporter.export(p));
    }

    @Test
    public void targetEditRequiresTuningBeforeFabrication() {
        Project p = board();
        p = applied(p, straight(p));
        p.differentialPairs.get(0).targetLength = 29;
        assertFalse(PairAnalysis.check(p, ZoneFiller.fill(p)).isEmpty());
        CopperEditResult r =
                LengthTuner.tunePair(
                        p,
                        "route-usb",
                        terminal(p, 0),
                        terminal(p, 1),
                        terminal(p, 2),
                        terminal(p, 3),
                        29,
                        .000001,
                        10,
                        RoutingRequest.Posture.NINETY,
                        true);
        Project q = applied(p, r);
        assertTrue(PairAnalysis.check(q, ZoneFiller.fill(q)).isEmpty());
    }

    @Test
    public void aTuningObstacleCannotCausePartialTrackReplacement() {
        Project p = single();
        pin(p, "OTHER", 15, 17.3);
        Connectivity.rebuild(p);
        String before = ProjectCodec.encode(p);
        failed(
                LengthTuner.tune(
                        p,
                        new LengthTuningRequest(
                                p.tracks.get(0).id,
                                0,
                                terminal(p, 0),
                                terminal(p, 1),
                                29,
                                .000001,
                                10,
                                RoutingRequest.Posture.NINETY,
                                true)));
        assertEquals(before, ProjectCodec.encode(p));
    }

    @Test
    public void pairCannotSeverAnOldPouredTerminalPartition() {
        Project p = board();
        pin(p, "OTHER", 8, 10);
        pin(p, "OTHER", 8, 20);
        Connectivity.rebuild(p);
        Zone z = new Zone();
        z.net = "OTHER";
        z.points.addAll(
                Arrays.asList(
                        new Point(7.5, 9.5),
                        new Point(8.5, 9.5),
                        new Point(8.5, 20.5),
                        new Point(7.5, 20.5)));
        p.zones.add(z);
        ZoneFiller.FillResult fill = ZoneFiller.fill(p);
        assertTrue(fill.valid());
        Connectivity.PhysicalSnapshot old = Connectivity.physicalSnapshot(p, fill);
        assertEquals(
                old.terminals.get(terminal(p, 4)).group, old.terminals.get(terminal(p, 5)).group);
        CopperEditResult r = straight(p);
        failed(r);
        assertTrue(r.issues.toString(), r.issues.get(0).message.contains("disconnected"));
        assertTrue(p.tracks.isEmpty());
    }

    @Test
    public void innerLayerPairUsesStableConductivePadsAndActualLayer() {
        Project p = board();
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
                        Arrays.asList(new Pad("1", 0, 0, .3, .3, .1, true))));
        p.rules.minDrill = .1;
        p.stackup = LayerStack.nominal(4, 1.6);
        p.copperLayers = 4;
        PairRoutingRequest r =
                new PairRoutingRequest(
                        "pair-usb",
                        2,
                        Arrays.asList(new Point(5, 15), new Point(30, 15)),
                        terminal(p, 0),
                        terminal(p, 1),
                        terminal(p, 2),
                        terminal(p, 3),
                        RoutingRequest.Posture.NINETY,
                        RoutingRequest.Elbow.FIRST,
                        true);
        CopperEditResult result = CoupledRouter.route(p, r);
        applied(p, result);
        assertEquals(2, result.addedTracks().get(0).layer);
    }

    @Test
    public void nativeGroupMembershipCannotSilentlyDropOrSwap() {
        Project p = board();
        p = applied(p, straight(p));
        Map<String, String> files = new LinkedHashMap<>(KiCadExporter.pcbDocuments(p));
        String pcb = files.get("project.kicad_pcb"),
                member = KiCadExporter.uuid("track-positivesegment1");
        files.put(
                "project.kicad_pcb",
                pcb.replace("(members " + member, "(members " + KiCadExporter.uuid("missing")));
        if (files.get("project.kicad_pcb").equals(pcb))
            files.put(
                    "project.kicad_pcb",
                    pcb.replace(" " + member + "))", " " + KiCadExporter.uuid("missing") + "))"));
        fail(() -> KiCadImporter.readPcbDocuments(files));
    }

    @Test
    public void partialThroughViaCountsOnlyTopToUsedInnerCopperCentres() {
        Project p = single();
        Part d = p.customParts.get(0);
        p.customParts.set(
                0,
                new Part(
                        d.id,
                        d.name,
                        d.category,
                        d.prefix,
                        d.defaultValue,
                        d.width,
                        d.height,
                        d.pins,
                        Arrays.asList(new Pad("1", 0, 0, .3, .3, .1, true))));
        p.rules.minDrill = .1;
        p.stackup = LayerStack.nominal(4, 1.6);
        p.copperLayers = 4;
        p.tracks.clear();
        Via v = new Via();
        v.net = "USB_P";
        v.x = 15;
        v.y = 15.3;
        v.diameter = .7;
        v.drill = .3;
        p.vias.add(v);
        line(p, "USB_P", 0, new Point(5, 15.3), new Point(15, 15.3));
        line(p, "USB_P", 2, new Point(15, 15.3), new Point(30, 15.3));
        TrackLengths.Measurement m =
                TrackLengths.measure(p, terminal(p, 0), terminal(p, 1), ZoneFiller.fill(p));
        assertEquals(25, m.planarLength, 1e-9);
        assertEquals(
                TrackLengths.copperCentreZ(p, 2) - TrackLengths.copperCentreZ(p, 0),
                m.viaLength,
                1e-9);
        assertTrue(m.viaLength < Layers.of(p).thickness / 2);
    }

    @Test
    public void viaBearingAuthoredPairCannotLoseItsNativeLengthConvention() {
        Project p = board();
        Via v = new Via();
        v.net = "USB_P";
        v.x = 10;
        v.y = 15.3;
        v.diameter = .7;
        v.drill = .3;
        p.vias.add(v);
        fail(() -> KiCadExporter.pcbDocuments(p));
    }

    @Test
    public void nativeCoupledUuidCannotDetachFromItsPhysicalSegment() {
        Project p = board();
        p = applied(p, straight(p));
        Map<String, String> files = new LinkedHashMap<>(KiCadExporter.pcbDocuments(p));
        String pcb = files.get("project.kicad_pcb"),
                member = KiCadExporter.uuid("track-positivesegment1");
        files.put(
                "project.kicad_pcb",
                pcb.replace(
                        "(tstamp " + member + ")",
                        "(tstamp " + KiCadExporter.uuid("replacement-uuid") + ")"));
        fail(() -> KiCadImporter.readPcbDocuments(files));
    }

    @Test
    public void nativeCornerProjectionAllowanceDoesNotRelaxAuthoredFanout() {
        Project p = board();
        DifferentialPair d = p.differentialPairs.get(0);
        d.maxFanoutLength = 0;
        d.skewTolerance = 2;
        List<Point> spine = Arrays.asList(new Point(5, 10), new Point(25, 10), new Point(25, 25));
        List<Point> pos = CoupledRouter.offset(spine, .3), neg = CoupledRouter.offset(spine, -.3);
        for (int i = 0; i < 4; i++) {
            Point v = (i < 2 ? pos : neg).get(i % 2 == 0 ? 0 : 2);
            p.components.get(i).x = v.x;
            p.components.get(i).y = v.y;
        }
        p =
                applied(
                        p,
                        CoupledRouter.route(
                                p,
                                request(
                                        p,
                                        RoutingRequest.Posture.NINETY,
                                        spine.toArray(new Point[0]))));
        Map<String, String> files = KiCadExporter.pcbDocuments(p);
        assertTrue(
                files.get("project.kicad_dru")
                        .contains("(constraint diff_pair_uncoupled (max 1.2mm))"));
        assertEquals(
                0,
                KiCadImporter.readPcbDocuments(files)
                        .project
                        .differentialPairs
                        .get(0)
                        .maxFanoutLength,
                0);
        Map<String, String> changed = new LinkedHashMap<>(files);
        Map<String, Object> project =
                ProjectCodec.object(Json.parse(files.get("project.kicad_pro")), "project");
        Map<String, Object> metadata = ProjectCodec.object(project.get("pcbcreator"), "metadata");
        Map<String, Object> metric =
                ProjectCodec.object(
                        ProjectCodec.list(metadata, "nativeCouplingMetrics", 128).get(0), "metric");
        metric.put("nativeMaxUncoupled", 8d);
        changed.put("project.kicad_pro", Json.write(project));
        fail(() -> KiCadImporter.readPcbDocuments(changed));
    }

    @Test
    public void pairEffectiveClassCanBeBelowDefaultButMissingAssignmentRejects() {
        Project p = board();
        p.rules.minTrack = .8;
        p.rules.clearance = .8;
        NetClass fine = new NetClass();
        fine.id = "fine";
        fine.name = "Fine";
        fine.rules.minTrack = .2;
        fine.rules.clearance = .2;
        p.netClasses.add(fine);
        p.netClassAssignments.put("USB_P", fine.id);
        p.netClassAssignments.put("USB_N", fine.id);
        ProjectValidator.validate(p);
        Project q = applied(p, straight(p));
        assertTrue(
                RulesChecker.check(q).toString(),
                RulesChecker.check(q).stream().noneMatch(Issue::isError));
        p.netClassAssignments.remove("USB_N");
        Project invalid = p;
        fail(() -> ProjectValidator.validate(invalid));
    }

    @Test
    public void fullNetFanoutCannotAccumulateAcrossSeparateCoupledRecords() {
        Project p = board();
        p.differentialPairs.get(0).maxFanoutLength = 5;
        String[] nets = {"USB_P", "USB_N"};
        for (int i = 0; i < 2; i++) {
            double y = i == 0 ? 15.3 : 14.7;
            line(p, nets[i], 0, new Point(5, y), new Point(12, y), new Point(16, y));
            line(p, nets[i], 0, new Point(16, y), new Point(20, y), new Point(30, y));
        }
        for (int i = 0; i < 2; i++) {
            CoupledRoute c = new CoupledRoute();
            c.id = "split-" + i;
            c.pairId = "pair-usb";
            c.positiveTrack = p.tracks.get(i).id;
            c.negativeTrack = p.tracks.get(i + 2).id;
            c.positiveFrom = c.negativeFrom = i == 0 ? 0 : 1;
            c.positiveTo = c.negativeTo = i == 0 ? 1 : 2;
            p.coupledRoutes.add(c);
            assertEquals(4, PairGeometry.check(p, c).positiveFanout, 1e-9);
        }
        assertTrue(
                PairAnalysis.check(p, ZoneFiller.fill(p)).stream()
                        .anyMatch(x -> x.message.contains("Total uncoupled")));
    }

    static Project single() {
        Project p = board();
        p.differentialPairs.clear();
        p.components.remove(3);
        p.components.remove(2);
        p.ports.remove(3);
        p.ports.remove(2);
        Connectivity.rebuild(p);
        line(p, "USB_P", 0, new Point(5, 15.3), new Point(30, 15.3));
        return p;
    }
}
