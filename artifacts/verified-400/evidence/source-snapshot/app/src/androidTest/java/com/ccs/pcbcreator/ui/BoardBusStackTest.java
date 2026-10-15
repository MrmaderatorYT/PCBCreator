package com.ccs.pcbcreator.ui;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PointF;
import android.os.SystemClock;
import android.view.MotionEvent;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.core.*;
import com.ccs.pcbcreator.core.Point;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.*;

/** Android raster and gesture regressions for explicit bundles and physical copper identity. */
@RunWith(AndroidJUnit4.class)
public final class BoardBusStackTest {
    @Test
    public void bundleAndItsExplicitTapHaveDifferentStableSelectionIds() {
        main(
                () -> {
                    Project p = buses();
                    BoardCanvas view = schematic(p);
                    Recording r = new Recording();
                    view.setListener(r);
                    view.focus(30, 30);
                    zoom(view, 18);
                    tap(view, 20, 20);
                    assertEquals(p.buses.get(0).id, r.selected);
                    tap(view, 30, 30);
                    assertEquals(p.busTaps.get(0).id, r.selected);
                    assertTrue(
                            Color.blue(at(view, 20.25, 20)) > Color.red(at(view, 20.25, 20)) + 40);
                    assertTrue(
                            Color.green(at(view, 30, 30.25)) > Color.red(at(view, 30, 30.25)) + 30);
                });
    }

    @Test
    public void tapToolUsesOneBusIdWithoutInventingScalarTerminalsAtCrossings() {
        main(
                () -> {
                    Project p = buses();
                    SchematicBus cross = BusTopology.range("X[0..1]", "", NetPort.LOCAL);
                    cross.points.addAll(Arrays.asList(new Point(20, 0), new Point(20, 40)));
                    p.buses.add(cross);
                    BoardCanvas view = schematic(p);
                    view.focus(20, 20);
                    zoom(view, 20);
                    Recording r = new Recording();
                    view.setListener(r);
                    view.setTool("bus-tap");
                    tap(view, 20, 20);
                    assertEquals(cross.id, r.bus);
                    assertEquals(1, r.buses);
                    assertEquals(0, r.pins);
                    assertEquals(0, r.junctions);
                    assertEquals(0, r.raw);
                    assertEquals(1, p.busTaps.size());
                    assertEquals("", cross.members.get(0).net);
                    view.setTool("wire");
                    tap(view, 20, 20);
                    assertEquals(0, r.pins);
                    assertEquals(0, r.junctions);
                    assertEquals(1, r.raw);
                    assertEquals(1, r.buses);
                    assertEquals(1, p.busTaps.size());
                });
    }

    @Test
    public void pageFilteringAffectsBundleTapSelectionAndFitButNotTheCommonPcb() {
        main(
                () -> {
                    Project p = buses();
                    SchematicSheet child = new SchematicSheet();
                    child.name = "Child";
                    p.sheets.add(child);
                    SchematicBus remote = BusTopology.range("C[0..1]", child.id, NetPort.LOCAL);
                    remote.points.addAll(
                            Arrays.asList(new Point(2000, 2000), new Point(2040, 2000)));
                    p.buses.add(remote);
                    BoardCanvas view = schematic(p);
                    view.fit();
                    assertTrue(view.center().x < 100);
                    view.setSheet(child.id);
                    view.fit();
                    assertTrue(view.center().x > 1900);
                    Recording r = new Recording();
                    view.setListener(r);
                    tap(view, 2020, 2000);
                    assertEquals(remote.id, r.selected);
                    view.focus(30, 30);
                    tap(view, 30, 30);
                    assertEquals("", r.selected);
                    view.setTool("bus-tap");
                    tap(view, 30, 20);
                    assertEquals(0, r.buses);
                    view.setSchematic(false);
                    view.setTool("select");
                    view.focus(30, 20);
                    zoom(view, 20);
                    assertTrue(Color.blue(at(view, 20.25, 20)) < 100);
                });
    }

    @Test
    public void replacingTheSnapshotRebuildsTapEndpointsAndDeletedBundleHits() {
        main(
                () -> {
                    Project p = buses();
                    BoardCanvas view = schematic(p);
                    view.focus(30, 30);
                    zoom(view, 24);
                    Recording r = new Recording();
                    view.setListener(r);
                    tap(view, 30, 30);
                    assertEquals(p.busTaps.get(0).id, r.selected);
                    Project next = p.copy();
                    next.junctions.get(0).x = 50;
                    view.setProject(next);
                    tap(view, 40, 30);
                    assertEquals(next.busTaps.get(0).id, r.selected);
                    assertEquals(30, p.junctions.get(0).x, 0);
                    next.buses.clear();
                    next.busTaps.clear();
                    view.setProject(next);
                    tap(view, 20, 20);
                    assertEquals("", r.selected);
                });
    }

    @Test
    public void innerCopperKeepsPlatedPadsButDoesNotPaintSurfacePadsAsInnerCopper() {
        main(
                () -> {
                    Project p = stack(4, 3.2);
                    addPad(p, "SMD", 20.25, 30.25, 0);
                    addPad(p, "PTH", 35.25, 30.25, 1);
                    BoardCanvas view = pcb(p);
                    view.focus(28, 30);
                    zoom(view, 32);
                    view.setLayer(0);
                    assertTrue(Color.red(at(view, 20.85, 30.95)) > 180);
                    view.setLayer(2);
                    assertTrue(Color.red(at(view, 20.85, 30.95)) < 100);
                    int plated = at(view, 35.95, 30.25);
                    assertTrue(Color.red(plated) > 180);
                    assertTrue(Color.green(plated) > 150);
                    Recording r = new Recording();
                    view.setListener(r);
                    view.setTool("route");
                    tap(view, 35.25, 30.25);
                    assertEquals(35.25, r.x, .00001);
                    assertEquals(30.25, r.y, .00001);
                    tap(view, 20.25, 30.25);
                    assertEquals(20, r.x, .00001);
                    assertEquals(30, r.y, .00001);
                });
    }

    @Test
    public void allThirtyTwoConfiguredLayersHaveUsableDistinctLongRangeColors() {
        main(
                () -> {
                    Project p = stack(32, 3.2);
                    Track a = track(2, 20.25), b = track(8, 40.25);
                    p.tracks.add(a);
                    p.tracks.add(b);
                    BoardCanvas view = pcb(p);
                    zoom(view, 20);
                    view.setLayer(2);
                    view.focus(15.25, 20.25);
                    int first = at(view, 15.25, 20.25);
                    view.setLayer(8);
                    view.focus(15.25, 40.25);
                    int distant = at(view, 15.25, 40.25);
                    assertNotEquals(first, distant);
                    view.setLayer(31);
                    assertEquals(31, view.getLayer());
                    assertThrows(IllegalArgumentException.class, () -> view.setLayer(32));
                });
    }

    @Test
    public void stackShrinkDropsStaleSelectionAndRejectsInactiveLayerWithoutMutation() {
        main(
                () -> {
                    Project p = stack(4, 3.2);
                    BoardCanvas view = pcb(p);
                    view.setLayer(3);
                    Project legacy = Project.blank("Legacy");
                    view.setProject(legacy);
                    assertEquals(0, view.getLayer());
                    assertThrows(IllegalArgumentException.class, () -> view.setLayer(3));
                    assertEquals(0, view.getLayer());
                    assertEquals(2, legacy.copperLayers);
                });
    }

    @Test
    public void legacySilkLayerThreeStillUsesItsTextNamespaceOnARealInnerLayerThree() {
        main(
                () -> {
                    Project p = stack(4, 3.2);
                    Label label = new Label();
                    label.layer = 3;
                    label.text = "SILK";
                    label.x = 30;
                    label.y = 30;
                    label.size = 3;
                    p.labels.add(label);
                    BoardCanvas view = pcb(p);
                    view.setLayer(3);
                    view.focus(32, 30);
                    zoom(view, 25);
                    Recording r = new Recording();
                    view.setListener(r);
                    tap(view, 28, 29);
                    assertEquals(label.id, r.selected);
                    assertEquals(3, label.layer);
                    Bitmap image = draw(view);
                    image.recycle();
                });
    }

    @Test
    public void topPreviewUsesTheActualEightMillimetreCutoutWall() {
        thickWall(false);
    }

    @Test
    public void bottomPreviewMirrorsTheSameAuthoredEightMillimetreWall() {
        thickWall(true);
    }

    private static void thickWall(boolean bottom) {
        main(
                () -> {
                    Project p = stack(4, 8);
                    p.boardWidth = p.boardHeight = 80;
                    BoardCutout cut = new BoardCutout();
                    cut.points.addAll(
                            Arrays.asList(
                                    new Point(20, 20),
                                    new Point(60, 20),
                                    new Point(60, 60),
                                    new Point(20, 60)));
                    p.cutouts.add(cut);
                    BoardPreview3D view =
                            new BoardPreview3D(
                                    InstrumentationRegistry.getInstrumentation()
                                            .getTargetContext());
                    view.layout(0, 0, 1000, 800);
                    view.setProject(p);
                    view.setBottom(bottom);
                    Bitmap image = draw(view);
                    try {
                        PointF wall = view.screenPosition(40, 20, -4);
                        assertEquals(Color.rgb(18, 63, 47), pixel(image, wall));
                        assertEquals(8, Layers.of(p).thickness, .000001);
                    } finally {
                        image.recycle();
                    }
                });
    }

    private static Project buses() {
        Project p = Project.blank("Bundles");
        SchematicBus bus = BusTopology.range("D[0..1]", "", NetPort.LOCAL);
        bus.points.addAll(Arrays.asList(new Point(10, 20), new Point(50, 20)));
        p.buses.add(bus);
        Junction junction = new Junction();
        junction.x = 30;
        junction.y = 40;
        p.junctions.add(junction);
        BusTap tap = new BusTap();
        tap.busId = bus.id;
        tap.memberId = bus.members.get(0).id;
        tap.junctionId = junction.id;
        tap.x = 30;
        tap.y = 20;
        p.busTaps.add(tap);
        return p;
    }

    private static Project stack(int layers, double thickness) {
        Project p = Project.blank("Stack");
        p.copperLayers = layers;
        p.stackup = LayerStack.nominal(layers, thickness);
        return p;
    }

    private static Track track(int layer, double y) {
        Track t = new Track();
        t.layer = layer;
        t.width = 1;
        t.net = "TEST";
        t.points.addAll(Arrays.asList(new Point(10, y), new Point(20, y)));
        return t;
    }

    private static void addPad(Project p, String name, double x, double y, double drill) {
        Part part =
                new Part(
                        "custom_" + name,
                        name,
                        "Connector",
                        "J",
                        "",
                        4,
                        4,
                        Arrays.asList(new Pin("1", "P", "passive", 0, 0)),
                        Arrays.asList(new Pad("1", 0, 0, 2, 2, drill, false)));
        p.customParts.add(part);
        Component c = new Component();
        c.libraryId = part.id;
        c.reference = "J" + p.components.size();
        c.x = c.sx = x;
        c.y = c.sy = y;
        p.components.add(c);
    }

    private static BoardCanvas pcb(Project p) {
        BoardCanvas v =
                new BoardCanvas(InstrumentationRegistry.getInstrumentation().getTargetContext());
        v.layout(0, 0, 1000, 800);
        v.setProject(p);
        v.setRatsnest(false);
        return v;
    }

    private static BoardCanvas schematic(Project p) {
        BoardCanvas v = pcb(p);
        v.setSchematic(true);
        return v;
    }

    private static void zoom(BoardCanvas v, float pixels) {
        float mm = v.screenPosition(1, 0).x - v.screenPosition(0, 0).x;
        v.zoomBy(pixels / mm);
    }

    private static Bitmap draw(android.view.View v) {
        Bitmap b = Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(b));
        return b;
    }

    private static int pixel(Bitmap image, PointF p) {
        return image.getPixel(Math.round(p.x), Math.round(p.y));
    }

    private static int at(BoardCanvas v, double x, double y) {
        Bitmap b = draw(v);
        try {
            return pixel(b, v.screenPosition(x, y));
        } finally {
            b.recycle();
        }
    }

    private static void main(Runnable r) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(r);
    }

    private static void tap(BoardCanvas v, double x, double y) {
        PointF p = v.screenPosition(x, y);
        long t = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, p.x, p.y, 0),
                up = MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, p.x, p.y, 0);
        try {
            v.onTouchEvent(down);
            v.onTouchEvent(up);
        } finally {
            down.recycle();
            up.recycle();
        }
    }

    private static final class Recording implements BoardCanvas.Listener {
        String selected = "", bus = "";
        int pins, junctions, buses, raw;
        double x, y;

        public void onTap(double x, double y) {
            raw++;
            this.x = x;
            this.y = y;
        }

        public void onSelect(String id) {
            selected = id;
        }

        public void onBus(String id) {
            bus = id;
            buses++;
        }

        public void onPin(String id, String pin) {
            pins++;
        }

        public void onJunction(String id) {
            junctions++;
        }

        public void onMove(String id, double x, double y) {}

        public void onInspect(String id) {}

        public void onStatus(String text) {}
    }
}
