package com.ccs.pcbcreator.core;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

/** Verified polygon islands conduct; board voids, barriers and opposite-side SMD pads remain distinct. */
public final class ZoneConnectivityTest {
    @Test public void aVerifiedSameLayerPourConnectsRemotePortsAndAReusableFillHasTheSameResult() {
        Project p = board(false); ZoneFiller.FillResult fill = ZoneFiller.fill(p); assertTrue(fill.issues.toString(), fill.valid());
        assertTrue(Connectivity.ratsnest(p, fill).isEmpty()); assertEquals(Connectivity.ratsnest(p).size(), Connectivity.ratsnest(p, fill).size());
    }

    @Test public void oppositeLayerSmdNeedsAnActualViaEvenWhenInsideTheSamePourBounds() {
        Project p = board(true); assertEquals(1, Connectivity.ratsnest(p).size());
        Component bottom = p.components.get(1); Point at = Geometry.padPosition(bottom, p.part(bottom.libraryId).pad("1"));
        Via via = new Via(); via.net = "GND"; via.x = at.x; via.y = at.y; p.vias.add(via);
        assertTrue(Connectivity.ratsnest(p).isEmpty());
    }

    @Test public void foreignCopperBarrierSplitsThePourIntoElectricallySeparateIslands() {
        Project p = board(false); Track barrier = new Track(); barrier.net = "FOREIGN"; barrier.width = 2;
        barrier.points.add(new Point(50, 1)); barrier.points.add(new Point(50, 79)); p.tracks.add(barrier);
        ZoneFiller.FillResult fill = ZoneFiller.fill(p); assertTrue(fill.issues.toString(), fill.valid());
        assertEquals(2, fill.zones.get(0).polygons.size()); assertEquals(1, Connectivity.ratsnest(p, fill).size());
    }

    @Test public void aPinWhollyInsideMechanicalVoidDoesNotConnectThroughItsBoundingBox() {
        Project p = board(false); Component component = p.components.get(0);
        Point at = Geometry.padPosition(component, p.part(component.libraryId).pad("1"));
        Hole hole = new Hole(); hole.x = at.x; hole.y = at.y; hole.diameter = 8; p.holes.add(hole);
        ZoneFiller.FillResult fill = ZoneFiller.fill(p); assertTrue(fill.issues.toString(), fill.valid());
        assertEquals(1, Connectivity.ratsnest(p, fill).size());
        for (ZoneFiller.Polygon island : fill.zones.get(0).polygons) assertFalse(ZoneGeometry.touches(island, component, p.part(component.libraryId).pad("1")));
    }

    @Test public void staleMissingAndFailedFillsCannotCertifyCopperAsRouted() {
        Project p = board(false); ZoneFiller.FillResult fill = ZoneFiller.fill(p); assertTrue(fill.valid());
        p.components.get(0).rotation = 10;
        reject(() -> Connectivity.ratsnest(p, fill), "stale"); reject(() -> Connectivity.ratsnest(p, null), "missing");
        p.zones.get(0).net = "unknown";
        reject(() -> Connectivity.ratsnest(p), "fill failed");
    }

    @Test public void separateOverlappingSameNetPoursJoinOnlyAtRealCopperContact() {
        Project p = board(false); p.zones.clear();
        p.zones.add(zone(5, 5, 55, 75)); p.zones.add(zone(45, 5, 95, 75));
        assertTrue(Connectivity.ratsnest(p).isEmpty());
        p.zones.get(1).points.clear(); p.zones.get(1).points.addAll(zone(60, 5, 95, 75).points);
        assertEquals(1, Connectivity.ratsnest(p).size());
    }

    private static Project board(boolean secondBottom) {
        Project p = Project.blank("Zone connectivity");
        for (int i = 0; i < 2; i++) {
            Component c = new Component(); c.libraryId = "resistor_0805"; c.reference = "R" + (i + 1);
            c.x = 25 + 45 * i; c.y = 40; c.sx = c.x; c.sy = c.y; c.bottom = i == 1 && secondBottom; p.components.add(c);
            NetPort port = new NetPort(); port.componentId = c.id; port.pin = "1"; port.name = "GND"; p.ports.add(port);
        }
        p.zones.add(zone(5, 5, 95, 75)); Connectivity.rebuild(p); return p;
    }
    private static Zone zone(double left, double top, double right, double bottom) {
        Zone zone = new Zone(); zone.net = "GND"; zone.points.addAll(Arrays.asList(new Point(left, top), new Point(right, top), new Point(right, bottom), new Point(left, bottom))); return zone;
    }
    private static void reject(Runnable task, String expected) {
        try { task.run(); fail("Unverified fill was accepted"); } catch (IllegalArgumentException error) { assertTrue(error.getMessage(), error.getMessage().contains(expected)); }
    }
}
