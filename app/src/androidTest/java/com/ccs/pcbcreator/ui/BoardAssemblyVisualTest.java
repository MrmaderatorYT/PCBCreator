package com.ccs.pcbcreator.ui;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PointF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.core.*;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;

/** Fitting/value projection changes presentation while physical material and terminals survive. */
@RunWith(AndroidJUnit4.class)
public final class BoardAssemblyVisualTest {
    @Test
    public void dnpPcbKeepsGoldPadsSelectionAndExactRouteCoordinates() {
        main(
                () -> {
                    Project p = fixture(false);
                    Component c = p.components.get(0);
                    BoardCanvas view = canvas(p, false);
                    Recording r = new Recording();
                    view.setListener(r);
                    int pad = at(view, 41.0, 40.25), body = at(view, 40.25, 37.25);
                    view.setAssembly(variant(p, false, null));
                    assertEquals(pad, at(view, 41.0, 40.25));
                    assertNotEquals(body, at(view, 40.25, 37.25));
                    tap(view, 40.25, 40.25);
                    assertEquals(c.id, r.selected);
                    view.setTool("route");
                    tap(view, 40.25, 40.25);
                    assertEquals(40.25, r.x, .00001);
                    assertEquals(40.25, r.y, .00001);
                    assertTrue(c.fitted);
                    assertEquals(1, p.components.size());
                });
    }

    @Test
    public void dnpSymbolHasAnExplicitGrayCrossButItsScalarPinStillStartsAWire() {
        main(
                () -> {
                    Project p = fixture(false);
                    Component c = p.components.get(0);
                    BoardCanvas view = canvas(p, true);
                    Recording r = new Recording();
                    view.setListener(r);
                    view.setAssembly(variant(p, false, null));
                    int cross = at(view, 40.25, 40.25);
                    assertEquals(Color.red(cross), Color.green(cross), 12);
                    assertTrue(Color.red(cross) > 100 && Color.red(cross) < 190);
                    tap(view, 40.25, 40.25);
                    assertEquals(c.id, r.selected);
                    view.setTool("wire");
                    tap(view, 35.25, 40.25);
                    assertEquals(c.id, r.pinComponent);
                    assertEquals("1", r.pin);
                    assertTrue(p.wires.isEmpty());
                    assertTrue(c.fitted);
                });
    }

    @Test
    public void topDnpPreviewOmitsOnlyTheBodyAndKeepsThroughPadsAndMechanicalDrill() {
        previewDnp(false);
    }

    @Test
    public void bottomDnpPreviewOmitsOnlyTheBodyOnTheActualEightMillimetreStack() {
        previewDnp(true);
    }

    @Test
    public void effectiveValueUsesTheDetachedSnapshotOnBothDrawingModesAndPreview() {
        main(
                () -> {
                    Project p = fixture(false);
                    Assembly.Snapshot selected = variant(p, true, "47k variant");
                    Project materialized = p.copy();
                    materialized.components.get(0).value = "47k variant";
                    for (boolean schematic : new boolean[] {false, true}) {
                        BoardCanvas actual = canvas(p, schematic),
                                expected = canvas(materialized, schematic);
                        int[] base = pixels(actual);
                        actual.setAssembly(selected);
                        assertFalse(Arrays.equals(base, pixels(actual)));
                        assertArrayEquals(pixels(expected), pixels(actual));
                        p.variants.get(0).overrides.get(p.components.get(0).id).value =
                                "changed authored row";
                        assertArrayEquals(pixels(expected), pixels(actual));
                        actual.setAssembly(null);
                        assertArrayEquals(base, pixels(actual));
                    }
                    BoardPreview3D actual = preview(p, false),
                            expected = preview(materialized, false);
                    actual.setAssembly(selected);
                    assertArrayEquals(pixels(expected), pixels(actual));
                    assertEquals("10k", p.components.get(0).value);
                    assertTrue(p.components.get(0).fitted);
                });
    }

    @Test
    public void
            foreignAndStaleAssemblySnapshotsRejectAtomicallyWithoutLosingTheCurrentProjection() {
        main(
                () -> {
                    Project p = fixture(false);
                    Assembly.Snapshot chosen = variant(p, false, "DNP variant");
                    BoardCanvas drawing = canvas(p, false);
                    BoardPreview3D solid = preview(p, false);
                    drawing.setAssembly(chosen);
                    solid.setAssembly(chosen);
                    int[] drawingBefore = pixels(drawing), solidBefore = pixels(solid);
                    Project foreign = p.copy();
                    foreign.id = "foreign-assembly-project";
                    Assembly.Snapshot foreignSnapshot = Assembly.resolve(foreign, "");
                    assertThrows(
                            IllegalArgumentException.class,
                            () -> drawing.setAssembly(foreignSnapshot));
                    assertThrows(
                            IllegalArgumentException.class,
                            () -> solid.setAssembly(foreignSnapshot));
                    Project stale = p.copy();
                    stale.components.clear();
                    stale.variants.clear();
                    Assembly.Snapshot staleSnapshot = Assembly.resolve(stale, "");
                    assertThrows(
                            IllegalArgumentException.class,
                            () -> drawing.setAssembly(staleSnapshot));
                    assertThrows(
                            IllegalArgumentException.class, () -> solid.setAssembly(staleSnapshot));
                    assertArrayEquals(drawingBefore, pixels(drawing));
                    assertArrayEquals(solidBefore, pixels(solid));
                });
    }

    @Test
    public void replacementClearsTransientOverridesAndBaseHonorsItsAuthoredFitFlag() {
        main(
                () -> {
                    Project p = fixture(false);
                    Assembly.Snapshot chosen = variant(p, false, "variant");
                    BoardCanvas drawing = canvas(p, false);
                    BoardPreview3D solid = preview(p, false);
                    int[] baseDrawing = pixels(drawing), baseSolid = pixels(solid);
                    drawing.setAssembly(chosen);
                    solid.setAssembly(chosen);
                    Project updated = p.copy();
                    drawing.setProject(updated);
                    solid.setProject(updated);
                    assertArrayEquals(baseDrawing, pixels(drawing));
                    assertArrayEquals(baseSolid, pixels(solid));
                    updated.components.get(0).fitted = false;
                    drawing.setProject(updated);
                    solid.setProject(updated);
                    int[] authoredDrawing = pixels(drawing), authoredSolid = pixels(solid);
                    assertFalse(Arrays.equals(baseDrawing, authoredDrawing));
                    assertFalse(Arrays.equals(baseSolid, authoredSolid));
                    drawing.setAssembly(null);
                    solid.setAssembly(null);
                    assertArrayEquals(authoredDrawing, pixels(drawing));
                    assertArrayEquals(authoredSolid, pixels(solid));
                });
    }

    private static void previewDnp(boolean bottom) {
        main(
                () -> {
                    Project p = fixture(bottom);
                    Component c = p.components.get(0);
                    BoardPreview3D view = preview(p, bottom);
                    double surface = bottom ? -8.01 : .01, roof = bottom ? -13.1 : 5.1;
                    assertEquals(Color.rgb(55, 60, 67), at(view, 40.25, 40.25, roof));
                    view.setAssembly(variant(p, false, null));
                    assertEquals(Color.rgb(28, 97, 73), at(view, 40.25, 40.25, roof));
                    assertEquals(Color.rgb(213, 175, 79), at(view, 41.0, 40.25, surface));
                    assertEquals(Ui.BACKGROUND, at(view, 40.25, 40.25, surface));
                    assertEquals(Ui.BACKGROUND, at(view, 55, 40.25, surface));
                    assertTrue(c.fitted);
                    assertEquals(1, p.holes.size());
                    view.setAssembly(null);
                    assertEquals(Color.rgb(55, 60, 67), at(view, 40.25, 40.25, roof));
                });
    }

    private static Project fixture(boolean bottom) {
        Project p = Project.blank("Assembly visual");
        p.boardWidth = p.boardHeight = 80;
        p.copperLayers = 4;
        p.stackup = LayerStack.nominal(4, 8);
        Part part =
                new Part(
                        "custom_assembly_visual",
                        "Assembly visual connector",
                        "Connector",
                        "J",
                        "",
                        8,
                        6,
                        Arrays.asList(new Pin("1", "P", "passive", -5, 0)),
                        Arrays.asList(new Pad("1", 0, 0, 2, 2, 1, false)));
        p.customParts.add(part);
        Component c = new Component();
        c.libraryId = part.id;
        c.reference = "J1";
        c.value = "10k";
        c.x = c.sx = 40.25;
        c.y = c.sy = 40.25;
        c.bottom = bottom;
        p.components.add(c);
        Hole hole = new Hole();
        hole.x = 55;
        hole.y = 40.25;
        hole.diameter = 2;
        p.holes.add(hole);
        return p;
    }

    private static Assembly.Snapshot variant(Project p, boolean fit, String value) {
        AssemblyVariant v = new AssemblyVariant();
        v.name = "Test choice";
        AssemblyOverride o = new AssemblyOverride();
        o.fitted = fit;
        o.value = value;
        v.overrides.put(p.components.get(0).id, o);
        p.variants.add(v);
        return Assembly.resolve(p, v.id);
    }

    private static BoardCanvas canvas(Project p, boolean schematic) {
        BoardCanvas v =
                new BoardCanvas(InstrumentationRegistry.getInstrumentation().getTargetContext());
        v.layout(0, 0, 1000, 800);
        v.setProject(p);
        v.setRatsnest(false);
        v.setSchematic(schematic);
        v.focus(40, 40);
        float mm = v.screenPosition(1, 0).x - v.screenPosition(0, 0).x;
        v.zoomBy(28 / mm);
        return v;
    }

    private static BoardPreview3D preview(Project p, boolean bottom) {
        BoardPreview3D v =
                new BoardPreview3D(InstrumentationRegistry.getInstrumentation().getTargetContext());
        v.layout(0, 0, 1000, 800);
        v.setProject(p);
        v.setBottom(bottom);
        return v;
    }

    private static Bitmap draw(View v) {
        Bitmap b = Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(b));
        return b;
    }

    private static int[] pixels(View v) {
        Bitmap b = draw(v);
        try {
            int[] colors = new int[800000];
            b.getPixels(colors, 0, 1000, 0, 0, 1000, 800);
            return colors;
        } finally {
            b.recycle();
        }
    }

    private static int at(BoardCanvas v, double x, double y) {
        Bitmap b = draw(v);
        try {
            return pixel(b, v.screenPosition(x, y));
        } finally {
            b.recycle();
        }
    }

    private static int at(BoardPreview3D v, double x, double y, double z) {
        Bitmap b = draw(v);
        try {
            return pixel(b, v.screenPosition(x, y, z));
        } finally {
            b.recycle();
        }
    }

    private static int pixel(Bitmap b, PointF p) {
        return b.getPixel(Math.round(p.x), Math.round(p.y));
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
        String selected = "", pinComponent = "", pin = "";
        double x, y;

        public void onTap(double x, double y) {
            this.x = x;
            this.y = y;
        }

        public void onSelect(String id) {
            selected = id;
        }

        public void onPin(String id, String pin) {
            pinComponent = id;
            this.pin = pin;
        }

        public void onMove(String id, double x, double y) {}

        public void onInspect(String id) {}

        public void onStatus(String text) {}
    }
}
