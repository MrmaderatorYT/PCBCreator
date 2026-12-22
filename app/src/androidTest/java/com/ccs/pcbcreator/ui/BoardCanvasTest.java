package com.ccs.pcbcreator.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.SystemClock;
import android.view.MotionEvent;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.core.Component;
import com.ccs.pcbcreator.core.FabricationText;
import com.ccs.pcbcreator.core.Geometry;
import com.ccs.pcbcreator.core.Hole;
import com.ccs.pcbcreator.core.Label;
import com.ccs.pcbcreator.core.Library;
import com.ccs.pcbcreator.core.NetPort;
import com.ccs.pcbcreator.core.Pad;
import com.ccs.pcbcreator.core.Part;
import com.ccs.pcbcreator.core.Pin;
import com.ccs.pcbcreator.core.Point;
import com.ccs.pcbcreator.core.Project;
import com.ccs.pcbcreator.core.Wire;
import com.ccs.pcbcreator.core.Zone;
import com.ccs.pcbcreator.core.ZoneFiller;

import org.junit.Test;
import org.junit.runner.RunWith;

/** Exercises native input dispatch and the view/controller transaction boundary. */
@RunWith(AndroidJUnit4.class)
public final class BoardCanvasTest {
    @Test
    public void distantCustomPadRemainsVisibleAndSelectableWhenItsBodyIsOffScreen() {
        onMain(
                () -> {
                    Project project = Project.blank("Remote custom copper");
                    Part part =
                            new Part(
                                    "custom_distant_pad",
                                    "Remote terminal",
                                    "Custom",
                                    "J",
                                    "",
                                    2,
                                    2,
                                    java.util.Collections.singletonList(
                                            new com.ccs.pcbcreator.core.Pin(
                                                    "1", "", "passive", -3, 0)),
                                    java.util.Collections.singletonList(
                                            new com.ccs.pcbcreator.core.Pad(
                                                    "1", 30, 0, 3, 3, 0, false)));
                    project.customParts.add(part);
                    Component component = new Component();
                    component.libraryId = part.id;
                    component.reference = "J1";
                    component.x = 0;
                    component.y = 25;
                    component.sx = 20;
                    component.sy = 20;
                    project.components.add(component);
                    BoardCanvas canvas = canvas(project);
                    canvas.fit();
                    android.graphics.PointF fitted = canvas.screenPosition(30, 25);
                    assertTrue(fitted.x >= 0 && fitted.x <= canvas.getWidth());
                    float millimetre =
                            canvas.screenPosition(1, 0).x - canvas.screenPosition(0, 0).x;
                    canvas.focus(30, 25);
                    canvas.zoomBy(80 / millimetre);
                    int copper = pixelAt(canvas, 30.8, 25.8);
                    assertTrue(
                            "Real copper beyond the body must survive viewport culling",
                            Color.red(copper) > Color.green(copper) + 40);
                    RecordingListener listener = new RecordingListener();
                    canvas.setListener(listener);
                    canvas.setTool("select");
                    tap(canvas);
                    assertEquals(component.id, listener.id);
                });
    }

    private static final double EPSILON = .0001;

    @Test
    public void certifiedZoneUsesEvenOddClearanceVoidsAndPersistsBetweenModes() {
        Project project = withZone();
        ZoneFiller.FillResult certified =
                ZoneFiller.fill(project); // JTS stays off Android's UI thread.
        assertTrue(certified.valid());
        onMain(
                () -> {
                    BoardCanvas canvas = canvas(project);
                    canvas.focus(30, 25);
                    float millimetre =
                            canvas.screenPosition(1, 0).x - canvas.screenPosition(0, 0).x;
                    canvas.zoomBy(40 / millimetre);
                    int clearanceBefore = pixelAt(canvas, 31.76, 25),
                            copperBefore = pixelAt(canvas, 33.5, 25);
                    canvas.setZoneFill(certified);
                    assertEquals(
                            "Clearance void outside the physical drilled wall must remain clear",
                            clearanceBefore,
                            pixelAt(canvas, 31.76, 25));
                    int filled = pixelAt(canvas, 33.5, 25);
                    assertTrue("Certified copper must be visible", filled != copperBefore);
                    canvas.setSchematic(true);
                    canvas.setSchematic(false);
                    assertEquals(filled, pixelAt(canvas, 33.5, 25));
                    canvas.setLayer(1);
                    assertTrue(
                            "Inactive copper layer must be dimmed",
                            Color.red(pixelAt(canvas, 33.5, 25)) < Color.red(filled));
                });
    }

    @Test
    public void invalidAndStaleFillCannotRetainPreviouslyVisibleCopper() {
        Project project = withZone();
        ZoneFiller.FillResult certified = ZoneFiller.fill(project);
        Project invalid = project.copy();
        Zone outline = invalid.zones.get(0);
        outline.points.clear();
        outline.points.add(new Point(4, 4));
        outline.points.add(new Point(56, 36));
        outline.points.add(new Point(56, 4));
        outline.points.add(new Point(4, 36));
        ZoneFiller.FillResult rejected = ZoneFiller.fill(invalid);
        assertTrue(!rejected.valid());
        onMain(
                () -> {
                    BoardCanvas canvas = canvas(project);
                    canvas.focus(30, 25);
                    int empty = pixelAt(canvas, 33.5, 25);
                    canvas.setZoneFill(certified);
                    assertTrue(empty != pixelAt(canvas, 33.5, 25));
                    canvas.setZoneFill(rejected);
                    assertEquals(empty, pixelAt(canvas, 33.5, 25));
                    canvas.setZoneFill(certified);
                    Project changed = project.copy();
                    changed.rules.clearance = .4;
                    canvas.setProject(changed);
                    int currentEmpty = pixelAt(canvas, 33.5, 25);
                    canvas.setZoneFill(certified);
                    assertEquals(currentEmpty, pixelAt(canvas, 33.5, 25));
                });
    }

    @Test
    public void namedPortToolUsesPinIdentityAndSelectionFollowsRotation() {
        onMain(
                () -> {
                    Project project = withResistor();
                    Component component = project.components.get(0);
                    NetPort port = new NetPort();
                    port.componentId = component.id;
                    port.pin = "1";
                    port.name = "VCC";
                    project.ports.add(port);
                    BoardCanvas canvas = canvas(project);
                    canvas.setSchematic(true);
                    canvas.setTool("port");
                    RecordingListener listener = new RecordingListener();
                    canvas.setListener(listener);
                    Point anchor =
                            Geometry.pinPosition(
                                    component, project.part(component.libraryId).pin(port.pin));
                    canvas.focus(anchor.x, anchor.y);
                    tap(canvas);
                    assertEquals(1, listener.pins);
                    assertEquals(component.id, listener.id);
                    assertEquals("1", listener.pinNumber);
                    component.sx = 45;
                    component.sy = 35;
                    component.schematicRotation = 90;
                    canvas.setProject(project);
                    canvas.setTool("select");
                    Point moved =
                            Geometry.pinPosition(
                                    component, project.part(component.libraryId).pin(port.pin));
                    canvas.focus(moved.x, moved.y);
                    tap(canvas);
                    assertEquals(port.id, listener.id);
                });
    }

    @Test
    public void modeViewportsAndParcelRestorePreserveWorldCenterAcrossSizeChanges() {
        onMain(
                () -> {
                    Project project = Project.demo();
                    BoardCanvas canvas = canvas(project);
                    canvas.focus(12.5, 8.75);
                    canvas.zoomBy(1.8f);
                    float pcbMillimetre =
                            canvas.screenPosition(1, 0).x - canvas.screenPosition(0, 0).x;
                    canvas.setSchematic(true);
                    canvas.focus(80, 42);
                    canvas.zoomBy(2);
                    float schMillimetre =
                            canvas.screenPosition(1, 0).x - canvas.screenPosition(0, 0).x;
                    canvas.setSchematic(false);
                    assertEquals(12.5, canvas.center().x, EPSILON);
                    assertEquals(8.75, canvas.center().y, EPSILON);
                    assertEquals(
                            pcbMillimetre,
                            canvas.screenPosition(1, 0).x - canvas.screenPosition(0, 0).x,
                            EPSILON);
                    canvas.layout(0, 0, 800, 1000);
                    assertEquals(12.5, canvas.center().x, EPSILON);
                    assertEquals(8.75, canvas.center().y, EPSILON);
                    Parcel parcel = Parcel.obtain();
                    try {
                        canvas.onSaveInstanceState().writeToParcel(parcel, 0);
                        parcel.setDataPosition(0);
                        Parcelable saved = BoardCanvas.SavedState.CREATOR.createFromParcel(parcel);
                        BoardCanvas restored = new BoardCanvas(canvas.getContext());
                        restored.setProject(project);
                        restored.onRestoreInstanceState(saved);
                        restored.layout(0, 0, 1400, 600);
                        assertEquals(12.5, restored.center().x, EPSILON);
                        assertEquals(8.75, restored.center().y, EPSILON);
                        assertEquals(
                                pcbMillimetre,
                                restored.screenPosition(1, 0).x - restored.screenPosition(0, 0).x,
                                EPSILON);
                        restored.setSchematic(true);
                        assertEquals(80, restored.center().x, EPSILON);
                        assertEquals(42, restored.center().y, EPSILON);
                        assertEquals(
                                schMillimetre,
                                restored.screenPosition(1, 0).x - restored.screenPosition(0, 0).x,
                                EPSILON);
                    } finally {
                        parcel.recycle();
                    }
                });
    }

    @Test
    public void customDefinitionUsesAuthoredBodyAndPinGeometryAfterReplacement() {
        onMain(
                () -> {
                    Project project = Project.blank("Custom");
                    Part definition =
                            new Part(
                                    "custom_renderer",
                                    "Resistor diode",
                                    "Custom",
                                    "U",
                                    "",
                                    14,
                                    3,
                                    java.util.Arrays.asList(
                                            new Pin("1", "IN", "input", -9, 0),
                                            new Pin("2", "OUT", "output", 9, 0)),
                                    java.util.Arrays.asList(
                                            new Pad("1", -3, 0, 2, 2, .8, false),
                                            new Pad("2", 3, 0, 2, 2, .8, true)));
                    project.customParts.add(definition);
                    Component component = new Component();
                    component.libraryId = definition.id;
                    component.x = component.y = component.sx = component.sy = 20;
                    project.components.add(component);
                    BoardCanvas canvas = canvas(project);
                    canvas.setSchematic(true);
                    RecordingListener listener = new RecordingListener();
                    canvas.setListener(listener);
                    canvas.setTool("wire");
                    canvas.focus(11, 20);
                    tap(canvas);
                    assertEquals(component.id, listener.id);
                    assertEquals("1", listener.pinNumber);
                    // Editing an immutable definition keeps its ID but replaces its geometry cache.
                    project.customParts.set(
                            0,
                            new Part(
                                    definition.id,
                                    definition.name,
                                    definition.category,
                                    definition.prefix,
                                    definition.defaultValue,
                                    20,
                                    4,
                                    definition.pins,
                                    definition.pads));
                    canvas.setProject(project);
                    canvas.setTool("select");
                    canvas.focus(20, 20);
                    float millimetre =
                            canvas.screenPosition(1, 0).x - canvas.screenPosition(0, 0).x;
                    canvas.zoomBy(30 / millimetre);
                    Bitmap image = Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888);
                    try {
                        canvas.draw(new Canvas(image));
                        assertTrue(hasSymbolPixel(image, canvas.screenPosition(30, 22)));
                    } finally {
                        image.recycle();
                    }
                });
    }

    @Test
    public void bottomSilkscreenUsesMirroredManufacturingStrokesAndHitBounds() {
        onMain(
                () -> {
                    Project project = Project.blank("Silk");
                    Label label = new Label();
                    label.text = "LLLL";
                    label.x = label.y = 40;
                    label.size = 7;
                    label.layer = 3;
                    project.labels.add(label);
                    BoardCanvas canvas = canvas(project);
                    canvas.focus(40, 40);
                    RecordingListener listener = new RecordingListener();
                    canvas.setListener(listener);
                    FabricationText.Segment edge =
                            FabricationText.strokes(label)
                                    .get(FabricationText.strokes(label).size() - 1);
                    double x = (edge.a.x + edge.b.x) / 2, y = (edge.a.y + edge.b.y) / 2;
                    Bitmap image = Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888);
                    try {
                        canvas.draw(new Canvas(image));
                        android.graphics.PointF position = canvas.screenPosition(x, y);
                        assertTrue(
                                Color.blue(
                                                image.getPixel(
                                                        Math.round(position.x),
                                                        Math.round(position.y)))
                                        > 180);
                        android.graphics.PointF opposite =
                                canvas.screenPosition(2 * label.x - x, y);
                        assertTrue(
                                Color.blue(
                                                image.getPixel(
                                                        Math.round(opposite.x),
                                                        Math.round(opposite.y)))
                                        < 100);
                    } finally {
                        image.recycle();
                    }
                    canvas.focus(2 * label.x - x, y);
                    tap(canvas);
                    assertTrue(!label.id.equals(listener.id));
                    canvas.focus(x, y);
                    tap(canvas);
                    assertEquals(label.id, listener.id);
                });
    }

    @Test
    public void mechanicalHoleIsAnExactDrilledVoidAndSelectableInsideFootprint() {
        onMain(
                () -> {
                    Project project = withResistor();
                    Hole hole = new Hole();
                    hole.x = hole.y = 20;
                    hole.diameter = 3.2;
                    project.holes.add(hole);
                    BoardCanvas canvas = canvas(project);
                    canvas.focus(20, 20);
                    RecordingListener listener = new RecordingListener();
                    canvas.setListener(listener);
                    Bitmap image = Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888);
                    try {
                        canvas.draw(new Canvas(image));
                        assertEquals(Color.rgb(14, 23, 34), image.getPixel(500, 400));
                    } finally {
                        image.recycle();
                    }
                    tap(canvas);
                    assertEquals(hole.id, listener.id);
                });
    }

    @Test
    public void zoomKeepsViewportCenterAndFitIncludesBoard() {
        onMain(
                () -> {
                    BoardCanvas canvas = canvas(Project.blank("Viewport"));
                    canvas.fit();
                    assertEquals(50, canvas.center().x, EPSILON);
                    assertEquals(40, canvas.center().y, EPSILON);
                    canvas.focus(12.5, 8.75);
                    canvas.zoomBy(2);
                    assertEquals(12.5, canvas.center().x, EPSILON);
                    assertEquals(8.75, canvas.center().y, EPSILON);
                    canvas.zoomBy(.5f);
                    assertEquals(12.5, canvas.center().x, EPSILON);
                    assertEquals(8.75, canvas.center().y, EPSILON);
                });
    }

    @Test
    public void selectedDragCommitsOnceWithoutMutatingDocument() {
        onMain(
                () -> {
                    Project project = withResistor();
                    Component component = project.components.get(0);
                    BoardCanvas canvas = canvas(project);
                    RecordingListener listener = new RecordingListener();
                    canvas.setListener(listener);
                    canvas.setSelected(component.id);
                    canvas.focus(20, 20);
                    long down = SystemClock.uptimeMillis();
                    touch(canvas, down, down, MotionEvent.ACTION_DOWN, 500, 400);
                    touch(canvas, down, down + 30, MotionEvent.ACTION_MOVE, 560, 430);
                    touch(canvas, down, down + 60, MotionEvent.ACTION_MOVE, 590, 450);
                    assertEquals(0, listener.moves);
                    touch(canvas, down, down + 90, MotionEvent.ACTION_UP, 590, 450);
                    assertEquals(1, listener.moves);
                    assertEquals(component.id, listener.id);
                    assertTrue(listener.x > 20);
                    assertTrue(listener.y > 20);
                    assertEquals(Math.rint(listener.x), listener.x, EPSILON);
                    assertEquals(Math.rint(listener.y), listener.y, EPSILON);
                    assertEquals(20, component.x, EPSILON);
                    assertEquals(20, component.y, EPSILON);
                });
    }

    @Test
    public void cancelledDragDoesNotCommit() {
        onMain(
                () -> {
                    Project project = withResistor();
                    BoardCanvas canvas = canvas(project);
                    RecordingListener listener = new RecordingListener();
                    canvas.setListener(listener);
                    canvas.setSelected(project.components.get(0).id);
                    canvas.focus(20, 20);
                    long down = SystemClock.uptimeMillis();
                    touch(canvas, down, down, MotionEvent.ACTION_DOWN, 500, 400);
                    touch(canvas, down, down + 20, MotionEvent.ACTION_MOVE, 590, 450);
                    touch(canvas, down, down + 30, MotionEvent.ACTION_CANCEL, 590, 450);
                    assertEquals(0, listener.moves);
                    assertEquals(20, project.components.get(0).x, EPSILON);
                });
    }

    @Test
    public void wireTapDispatchesLogicalPinIdentity() {
        onMain(
                () -> {
                    Project project = withResistor();
                    Component component = project.components.get(0);
                    BoardCanvas canvas = canvas(project);
                    RecordingListener listener = new RecordingListener();
                    canvas.setListener(listener);
                    canvas.setSchematic(true);
                    canvas.setTool("wire");
                    Point pin =
                            Geometry.pinPosition(
                                    component, Library.get(component.libraryId).pins.get(0));
                    canvas.focus(pin.x, pin.y);
                    tap(canvas);
                    assertEquals(1, listener.pins);
                    assertEquals(component.id, listener.id);
                    assertEquals("1", listener.pinNumber);
                    assertEquals(0, listener.taps);
                });
    }

    @Test
    public void routeTapSnapsExactlyToRotatedBottomPad() {
        onMain(
                () -> {
                    Project project = withResistor();
                    Component component = project.components.get(0);
                    component.rotation = 90;
                    component.bottom = true;
                    BoardCanvas canvas = canvas(project);
                    RecordingListener listener = new RecordingListener();
                    canvas.setListener(listener);
                    canvas.setTool("route");
                    canvas.setLayer(1);
                    Point pad =
                            Geometry.padPosition(
                                    component, Library.get(component.libraryId).pads.get(0));
                    canvas.focus(pad.x + .15, pad.y + .15);
                    tap(canvas);
                    assertEquals(1, listener.taps);
                    assertEquals(pad.x, listener.x, EPSILON);
                    assertEquals(pad.y, listener.y, EPSILON);
                });
    }

    @Test
    public void placementTapUsesConfiguredGrid() {
        onMain(
                () -> {
                    BoardCanvas canvas = canvas(Project.blank("Grid"));
                    RecordingListener listener = new RecordingListener();
                    canvas.setListener(listener);
                    canvas.setTool("place");
                    canvas.setGrid(.5);
                    canvas.focus(20.28, 20.31);
                    tap(canvas);
                    assertEquals(1, listener.taps);
                    assertEquals(20.5, listener.x, EPSILON);
                    assertEquals(20.5, listener.y, EPSILON);
                });
    }

    @Test
    public void wireWithoutStoredPointsIsRenderedAndSelectable() {
        onMain(
                () -> {
                    Project project = withResistor();
                    Component first = project.components.get(0);
                    Component second = new Component();
                    second.reference = "R2";
                    second.sx = second.x = 60;
                    second.sy = second.y = 20;
                    project.components.add(second);
                    Wire wire = new Wire();
                    wire.fromComponent = first.id;
                    wire.fromPin = "2";
                    wire.toComponent = second.id;
                    wire.toPin = "1";
                    project.wires.add(wire);
                    BoardCanvas canvas = canvas(project);
                    RecordingListener listener = new RecordingListener();
                    canvas.setListener(listener);
                    canvas.setSchematic(true);
                    canvas.focus(40, 20);
                    tap(canvas);
                    assertEquals(wire.id, listener.id);
                    Bitmap image = Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888);
                    try {
                        canvas.draw(new Canvas(image));
                        int pixel = image.getPixel(500, 400);
                        assertTrue(Color.green(pixel) > Color.red(pixel));
                        assertTrue(Color.green(pixel) > Color.blue(pixel));
                    } finally {
                        image.recycle();
                    }
                });
    }

    @Test
    public void wireHitGeometryFollowsAuthoritativePinPositions() {
        onMain(
                () -> {
                    Project project = withResistor();
                    Component first = project.components.get(0);
                    Component second = new Component();
                    second.reference = "R2";
                    second.sx = second.x = 60;
                    second.sy = second.y = 40;
                    project.components.add(second);
                    Wire wire = new Wire();
                    wire.fromComponent = first.id;
                    wire.fromPin = "2";
                    wire.toComponent = second.id;
                    wire.toPin = "1";
                    // A caller may supply old endpoint coordinates after relocating a symbol.
                    wire.points.add(new Point(26, 20));
                    wire.points.add(new Point(54, 20));
                    project.wires.add(wire);
                    BoardCanvas canvas = canvas(project);
                    RecordingListener listener = new RecordingListener();
                    canvas.setListener(listener);
                    canvas.setSchematic(true);
                    canvas.focus(40, 30);
                    tap(canvas);
                    assertEquals(wire.id, listener.id);
                });
    }

    @Test
    public void pinchAndTwoFingerPanPreserveTheFocalPointWithoutEditing() {
        onMain(
                () -> {
                    BoardCanvas canvas = canvas(withResistor());
                    RecordingListener listener = new RecordingListener();
                    canvas.setListener(listener);
                    canvas.setTool("route");
                    canvas.focus(20, 20);
                    float originalMillimetre =
                            canvas.screenPosition(21, 20).x - canvas.screenPosition(20, 20).x;
                    long down = SystemClock.uptimeMillis();
                    touch(canvas, down, down, MotionEvent.ACTION_DOWN, 400, 400);
                    multiTouch(
                            canvas,
                            down,
                            down + 10,
                            MotionEvent.ACTION_POINTER_DOWN
                                    | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                            400,
                            600);
                    multiTouch(canvas, down, down + 40, MotionEvent.ACTION_MOVE, 300, 700);
                    // Continue expanding after the platform's minimum-span threshold begins
                    // scaling.
                    multiTouch(canvas, down, down + 70, MotionEvent.ACTION_MOVE, 200, 800);
                    multiTouch(canvas, down, down + 100, MotionEvent.ACTION_MOVE, 100, 900);
                    multiTouch(canvas, down, down + 130, MotionEvent.ACTION_MOVE, 150, 950);
                    assertEquals(550, canvas.screenPosition(20, 20).x, .5);
                    assertEquals(400, canvas.screenPosition(20, 20).y, .5);
                    float zoomedMillimetre =
                            canvas.screenPosition(21, 20).x - canvas.screenPosition(20, 20).x;
                    int minSpan =
                            android.os.Build.VERSION.SDK_INT >= 29
                                    ? android.view.ViewConfiguration.get(canvas.getContext())
                                            .getScaledMinimumScalingSpan()
                                    : -1;
                    assertTrue(
                            "Pinch must zoom: before="
                                    + originalMillimetre
                                    + " after="
                                    + zoomedMillimetre
                                    + " minSpan="
                                    + minSpan,
                            zoomedMillimetre > originalMillimetre * 1.2f);
                    multiTouch(
                            canvas,
                            down,
                            down + 150,
                            MotionEvent.ACTION_POINTER_UP
                                    | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                            150,
                            950);
                    touch(canvas, down, down + 160, MotionEvent.ACTION_UP, 150, 400);
                    assertEquals(0, listener.taps);
                    assertEquals(0, listener.moves);
                });
    }

    @Test
    public void diodeAndLedSymbolOrientTheirCathodeTowardTheCathodePin() {
        onMain(
                () -> {
                    for (String partId : new String[] {"diode_do41", "led_5mm"}) {
                        Project project = withResistor();
                        Component component = project.components.get(0);
                        component.libraryId = partId;
                        BoardCanvas canvas = canvas(project);
                        canvas.setSchematic(true);
                        canvas.focus(20, 20);
                        canvas.zoomBy(3);
                        assertEquals("K", Library.get(partId).pin("1").name);
                        assertTrue(Library.get(partId).pin("1").x < 0);
                        Bitmap image = Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888);
                        try {
                            canvas.draw(new Canvas(image));
                            // For a cathode at the left, the triangle converges leftward.
                            // Sampling its sloped edge distinguishes polarity from the two vertical
                            // strokes.
                            android.graphics.PointF cathodeSlope =
                                    canvas.screenPosition(19, 20 - 1.7 / 6);
                            android.graphics.PointF oppositeSlope =
                                    canvas.screenPosition(21, 20 - 1.7 / 6);
                            assertTrue(
                                    "Cathode slope must converge toward pin 1",
                                    hasSymbolPixel(image, cathodeSlope));
                            assertTrue(
                                    "Triangle must not point toward the anode",
                                    !hasSymbolPixel(image, oppositeSlope));
                        } finally {
                            image.recycle();
                        }
                    }
                });
    }

    private static BoardCanvas canvas(Project project) {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        BoardCanvas canvas = new BoardCanvas(context);
        canvas.layout(0, 0, 1000, 800);
        canvas.setProject(project);
        return canvas;
    }

    private static Project withResistor() {
        Project project = Project.blank("Input");
        Component component = new Component();
        component.x = component.y = component.sx = component.sy = 20;
        project.components.add(component);
        return project;
    }

    private static Project withZone() {
        Project project = Project.demo();
        Zone zone = new Zone();
        zone.net = "GND";
        zone.layer = 0;
        zone.points.add(new Point(4, 4));
        zone.points.add(new Point(56, 4));
        zone.points.add(new Point(56, 36));
        zone.points.add(new Point(4, 36));
        project.zones.add(zone);
        Hole hole = new Hole();
        hole.x = 30;
        hole.y = 25;
        hole.diameter = 3.2;
        project.holes.add(hole);
        return project;
    }

    private static int pixelAt(BoardCanvas canvas, double x, double y) {
        Bitmap image =
                Bitmap.createBitmap(canvas.getWidth(), canvas.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            canvas.draw(new Canvas(image));
            android.graphics.PointF position = canvas.screenPosition(x, y);
            return image.getPixel(Math.round(position.x), Math.round(position.y));
        } finally {
            image.recycle();
        }
    }

    private static void tap(BoardCanvas canvas) {
        long down = SystemClock.uptimeMillis();
        touch(canvas, down, down, MotionEvent.ACTION_DOWN, 500, 400);
        touch(canvas, down, down + 50, MotionEvent.ACTION_UP, 500, 400);
    }

    private static void touch(
            BoardCanvas canvas, long downTime, long time, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(downTime, time, action, x, y, 0);
        try {
            canvas.onTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static void multiTouch(
            BoardCanvas canvas, long downTime, long time, int action, float x1, float x2) {
        MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[2];
        MotionEvent.PointerCoords[] coordinates = new MotionEvent.PointerCoords[2];
        for (int i = 0; i < 2; i++) {
            properties[i] = new MotionEvent.PointerProperties();
            properties[i].id = i;
            properties[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coordinates[i] = new MotionEvent.PointerCoords();
            coordinates[i].x = i == 0 ? x1 : x2;
            coordinates[i].y = 400;
            coordinates[i].pressure = 1;
            coordinates[i].size = 1;
        }
        MotionEvent event =
                MotionEvent.obtain(
                        downTime,
                        time,
                        action,
                        2,
                        properties,
                        coordinates,
                        0,
                        0,
                        1,
                        1,
                        0,
                        0,
                        android.view.InputDevice.SOURCE_TOUCHSCREEN,
                        0);
        try {
            canvas.onTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static void onMain(Runnable test) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(test);
    }

    private static boolean hasSymbolPixel(Bitmap image, android.graphics.PointF point) {
        int x = Math.round(point.x), y = Math.round(point.y);
        // A symbol is light on the night sheet and dark on the day sheet. Exclude grid dots.
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        int symbol = context.getColor(com.ccs.pcbcreator.R.color.symbol);
        for (int dx = -1; dx <= 1; dx++)
            for (int dy = -1; dy <= 1; dy++) {
                int pixel = image.getPixel(x + dx, y + dy);
                if (Math.abs(Color.red(pixel) - Color.red(symbol)) < 64
                        && Math.abs(Color.green(pixel) - Color.green(symbol)) < 64
                        && Math.abs(Color.blue(pixel) - Color.blue(symbol)) < 64) return true;
            }
        return false;
    }

    private static final class RecordingListener implements BoardCanvas.Listener {
        int taps, moves, pins;
        double x, y;
        String id, pinNumber;

        @Override
        public void onTap(double x, double y) {
            taps++;
            this.x = x;
            this.y = y;
        }

        @Override
        public void onSelect(String id) {
            this.id = id;
        }

        @Override
        public void onMove(String id, double x, double y) {
            moves++;
            this.id = id;
            this.x = x;
            this.y = y;
        }

        @Override
        public void onPin(String id, String number) {
            pins++;
            this.id = id;
            pinNumber = number;
        }

        @Override
        public void onInspect(String id) {
            this.id = id;
        }

        @Override
        public void onStatus(String text) {}
    }
}
