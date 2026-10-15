package com.ccs.pcbcreator.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PointF;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.SystemClock;
import android.view.MotionEvent;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.core.Component;
import com.ccs.pcbcreator.core.Junction;
import com.ccs.pcbcreator.core.NetPort;
import com.ccs.pcbcreator.core.Point;
import com.ccs.pcbcreator.core.Project;
import com.ccs.pcbcreator.core.SchematicSheet;
import com.ccs.pcbcreator.core.Wire;

import org.junit.Test;
import org.junit.runner.RunWith;

/** Sheet projection and explicit junction gestures preserve controller-owned graph transactions. */
@RunWith(AndroidJUnit4.class)
public final class BoardCanvasSheetTest {
    @Test
    public void schematicSelectsOnlyTheCurrentPageWhilePcbIncludesEveryPage() {
        main(
                () -> {
                    Project project = fixture();
                    BoardCanvas canvas = canvas(project);
                    Recording listener = new Recording();
                    canvas.setListener(listener);
                    canvas.setSchematic(true);
                    canvas.focus(20, 20);
                    tap(canvas, 20, 20);
                    assertEquals(project.components.get(0).id, listener.id);
                    canvas.setSheet(project.sheets.get(0).id);
                    canvas.focus(20, 20);
                    tap(canvas, 20, 20);
                    assertEquals(project.components.get(1).id, listener.id);
                    canvas.setSheet("");
                    canvas.setSchematic(false);
                    canvas.focus(70, 20);
                    tap(canvas, 70, 20);
                    assertEquals(
                            "A child page's physical component remains on the common PCB",
                            project.components.get(1).id,
                            listener.id);
                });
    }

    @Test
    public void fitExcludesRemoteSymbolsFromAnotherPage() {
        main(
                () -> {
                    Project project = fixture();
                    project.components.get(1).sx = 2000;
                    project.components.get(1).sy = 2000;
                    BoardCanvas canvas = canvas(project);
                    canvas.setSchematic(true);
                    canvas.fit();
                    assertTrue(canvas.center().x < 100);
                    assertTrue(canvas.center().y < 100);
                    canvas.setSheet(project.sheets.get(0).id);
                    canvas.fit();
                    assertTrue(canvas.center().x > 1900);
                    assertTrue(canvas.center().y > 1900);
                });
    }

    @Test
    public void junctionTerminalOwnsItsWireAndPortGesturesAndDrawnEndpoint() {
        main(
                () -> {
                    Project project = fixture();
                    Junction node = junction(project, "", 50, 20);
                    Wire wire = new Wire();
                    wire.fromComponent = project.components.get(0).id;
                    wire.fromPin = "2";
                    wire.toJunction = node.id;
                    wire.points.add(new Point(26, 20));
                    wire.points.add(new Point(12, 12));
                    project.wires.add(wire);
                    BoardCanvas canvas = canvas(project);
                    canvas.setSchematic(true);
                    canvas.focus(43, 20);
                    float mm = canvas.screenPosition(1, 0).x - canvas.screenPosition(0, 0).x;
                    canvas.zoomBy(25 / mm);
                    int copper = pixel(canvas, 43, 20);
                    assertTrue(Color.green(copper) > Color.red(copper) + 30);
                    Recording listener = new Recording();
                    canvas.setListener(listener);
                    canvas.setTool("wire");
                    tap(canvas, 50, 20);
                    assertEquals(node.id, listener.junction);
                    assertEquals(0, listener.pins);
                    listener.junction = "";
                    canvas.setTool("port");
                    tap(canvas, 50, 20);
                    assertEquals(node.id, listener.junction);
                });
    }

    @Test
    public void aJunctionAnchoredLocalPortIsRenderedAndSelectable() {
        main(
                () -> {
                    Project project = fixture();
                    Junction node = junction(project, "", 45, 35);
                    NetPort port = new NetPort();
                    port.junctionId = node.id;
                    port.scope = NetPort.LOCAL;
                    port.name = "SIGNAL";
                    project.ports.add(port);
                    BoardCanvas canvas = canvas(project);
                    canvas.setSchematic(true);
                    canvas.focus(45, 35);
                    Recording listener = new Recording();
                    canvas.setListener(listener);
                    tap(canvas, 49, 35);
                    assertEquals(port.id, listener.id);
                    Bitmap image = Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888);
                    try {
                        canvas.draw(new Canvas(image));
                    } finally {
                        image.recycle();
                    }
                });
    }

    @Test
    public void draggingASelectedJunctionEmitsOneMoveWithoutChangingTheProjection() {
        main(
                () -> {
                    Project project = fixture();
                    Junction node = junction(project, "", 50, 30);
                    BoardCanvas canvas = canvas(project);
                    canvas.setSchematic(true);
                    canvas.focus(50, 30);
                    canvas.setSelected(node.id);
                    Recording listener = new Recording();
                    canvas.setListener(listener);
                    PointF from = canvas.screenPosition(50, 30), to = canvas.screenPosition(54, 32);
                    long time = SystemClock.uptimeMillis();
                    event(canvas, time, time, MotionEvent.ACTION_DOWN, from.x, from.y);
                    event(canvas, time, time + 60, MotionEvent.ACTION_MOVE, to.x, to.y);
                    event(canvas, time, time + 100, MotionEvent.ACTION_UP, to.x, to.y);
                    assertEquals(1, listener.moves);
                    assertEquals(node.id, listener.id);
                    assertEquals(54, listener.x, .0001);
                    assertEquals(32, listener.y, .0001);
                    assertEquals(50, node.x, .0001);
                    assertEquals(30, node.y, .0001);
                });
    }

    @Test
    public void everyPageViewportSurvivesPcbModeAndParcelableRecreation() {
        main(
                () -> {
                    Project project = fixture();
                    String child = project.sheets.get(0).id;
                    BoardCanvas canvas = canvas(project);
                    canvas.setSchematic(true);
                    canvas.focus(10, 20);
                    canvas.zoomBy(1.8f);
                    float rootScale = mm(canvas);
                    canvas.setSheet(child);
                    canvas.focus(99, 88);
                    canvas.zoomBy(1.3f);
                    float childScale = mm(canvas);
                    canvas.setSheet("");
                    assertEquals(10, canvas.center().x, .0001);
                    assertEquals(rootScale, mm(canvas), .0001);
                    canvas.setSchematic(false);
                    canvas.focus(70, 60);
                    canvas.setSheet(child);
                    assertEquals(70, canvas.center().x, .0001);
                    canvas.setSchematic(true);
                    assertEquals(99, canvas.center().x, .0001);
                    assertEquals(childScale, mm(canvas), .0001);
                    Parcelable saved = canvas.onSaveInstanceState();
                    Parcel parcel = Parcel.obtain();
                    try {
                        saved.writeToParcel(parcel, 0);
                        parcel.setDataPosition(0);
                        BoardCanvas restored = canvas(project);
                        restored.layout(0, 0, 1200, 900);
                        restored.onRestoreInstanceState(
                                BoardCanvas.SavedState.CREATOR.createFromParcel(parcel));
                        assertEquals(child, restored.getSheet());
                        assertEquals(99, restored.center().x, .0001);
                        assertEquals(88, restored.center().y, .0001);
                        restored.setSheet("");
                        assertEquals(10, restored.center().x, .0001);
                        assertEquals(20, restored.center().y, .0001);
                    } finally {
                        parcel.recycle();
                    }
                });
    }

    private static float mm(BoardCanvas canvas) {
        return canvas.screenPosition(1, 0).x - canvas.screenPosition(0, 0).x;
    }

    private static Project fixture() {
        Project project = Project.blank("Sheets");
        SchematicSheet child = new SchematicSheet();
        child.name = "Child";
        project.sheets.add(child);
        Component root = new Component();
        root.reference = "R1";
        root.sx = root.x = 20;
        root.sy = root.y = 20;
        project.components.add(root);
        Component nested = new Component();
        nested.reference = "R2";
        nested.sheetId = child.id;
        nested.sx = 20;
        nested.sy = nested.y = 20;
        nested.x = 70;
        project.components.add(nested);
        return project;
    }

    private static Junction junction(Project project, String sheet, double x, double y) {
        Junction node = new Junction();
        node.sheetId = sheet;
        node.x = x;
        node.y = y;
        project.junctions.add(node);
        return node;
    }

    private static BoardCanvas canvas(Project project) {
        BoardCanvas canvas =
                new BoardCanvas(InstrumentationRegistry.getInstrumentation().getTargetContext());
        canvas.layout(0, 0, 1000, 800);
        canvas.setProject(project);
        return canvas;
    }

    private static void tap(BoardCanvas canvas, double x, double y) {
        PointF point = canvas.screenPosition(x, y);
        long time = SystemClock.uptimeMillis();
        event(canvas, time, time, MotionEvent.ACTION_DOWN, point.x, point.y);
        event(canvas, time, time + 40, MotionEvent.ACTION_UP, point.x, point.y);
    }

    private static void event(
            BoardCanvas canvas, long down, long time, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, time, action, x, y, 0);
        try {
            canvas.onTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static int pixel(BoardCanvas canvas, double x, double y) {
        Bitmap image = Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888);
        try {
            canvas.draw(new Canvas(image));
            PointF point = canvas.screenPosition(x, y);
            return image.getPixel(Math.round(point.x), Math.round(point.y));
        } finally {
            image.recycle();
        }
    }

    private static void main(Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }

    private static final class Recording implements BoardCanvas.Listener {
        String id = "", junction = "";
        int pins, moves;
        double x, y;

        public void onTap(double x, double y) {}

        public void onSelect(String id) {
            this.id = id;
        }

        public void onMove(String id, double x, double y) {
            this.id = id;
            this.x = x;
            this.y = y;
            moves++;
        }

        public void onPin(String id, String number) {
            pins++;
        }

        public void onJunction(String id) {
            junction = id;
        }

        public void onInspect(String id) {}

        public void onStatus(String text) {}
    }
}
