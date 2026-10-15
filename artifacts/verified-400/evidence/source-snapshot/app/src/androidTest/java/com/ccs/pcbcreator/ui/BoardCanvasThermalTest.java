package com.ccs.pcbcreator.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PointF;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.core.Component;
import com.ccs.pcbcreator.core.Connectivity;
import com.ccs.pcbcreator.core.NetPort;
import com.ccs.pcbcreator.core.Pad;
import com.ccs.pcbcreator.core.Part;
import com.ccs.pcbcreator.core.Pin;
import com.ccs.pcbcreator.core.Point;
import com.ccs.pcbcreator.core.Project;
import com.ccs.pcbcreator.core.Zone;
import com.ccs.pcbcreator.core.ZoneFiller;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.Collections;

/** Native Path rasterization must retain thermal spokes and every clearance moat sector. */
@RunWith(AndroidJUnit4.class)
public final class BoardCanvasThermalTest {
    @Test
    public void circularThermalShowsFourCopperSpokesAndFourTransparentSectors() {
        checkThermal(0, false);
    }

    @Test
    public void arbitraryAngleBottomThermalKeepsItsHolesAfterModeAndLayerChanges() {
        checkThermal(17, true);
    }

    private static void checkThermal(double angle, boolean bottom) {
        Project project = fixture(angle, bottom);
        ZoneFiller.FillResult certified = ZoneFiller.fill(project);
        assertTrue(certified.issues.toString(), certified.valid());
        assertTrue(!certified.zones.get(0).polygons.isEmpty());
        InstrumentationRegistry.getInstrumentation()
                .runOnMainSync(
                        () -> {
                            BoardCanvas canvas =
                                    new BoardCanvas(
                                            InstrumentationRegistry.getInstrumentation()
                                                    .getTargetContext());
                            canvas.layout(0, 0, 1000, 800);
                            canvas.setProject(project);
                            canvas.setLayer(bottom ? 1 : 0);
                            canvas.focus(30, 30);
                            float millimetre =
                                    canvas.screenPosition(1, 0).x - canvas.screenPosition(0, 0).x;
                            canvas.zoomBy(100 / millimetre);
                            Bitmap before = draw(canvas);
                            canvas.setZoneFill(certified);
                            Bitmap filled = draw(canvas);
                            try {
                                for (int arm = 0; arm < 4; arm++) {
                                    double direction = Math.toRadians(angle + arm * 90);
                                    Point spoke = radial(direction);
                                    int emptySpoke = pixel(canvas, before, spoke),
                                            copperSpoke = pixel(canvas, filled, spoke);
                                    assertTrue(
                                            "Thermal spoke " + arm + " must render as real copper",
                                            copperSpoke != emptySpoke);
                                    assertTrue(
                                            "Active layer copper must have visible contrast",
                                            bottom
                                                    ? Color.blue(copperSpoke)
                                                            > Color.blue(emptySpoke) + 25
                                                    : Color.red(copperSpoke)
                                                            > Color.red(emptySpoke) + 25);
                                    Point moat = radial(direction + Math.PI / 4);
                                    assertEquals(
                                            "Moat sector " + arm + " must remain transparent",
                                            pixel(canvas, before, moat),
                                            pixel(canvas, filled, moat));
                                }
                                int spoke = pixel(canvas, filled, radial(Math.toRadians(angle)));
                                canvas.setSchematic(true);
                                canvas.setSchematic(false);
                                Bitmap restored = draw(canvas);
                                try {
                                    assertEquals(
                                            spoke,
                                            pixel(canvas, restored, radial(Math.toRadians(angle))));
                                } finally {
                                    restored.recycle();
                                }
                                canvas.setLayer(bottom ? 0 : 1);
                                Bitmap inactive = draw(canvas);
                                try {
                                    int dimmed =
                                            pixel(canvas, inactive, radial(Math.toRadians(angle)));
                                    assertTrue(
                                            "Inactive copper must be dimmer",
                                            bottom
                                                    ? Color.blue(dimmed) < Color.blue(spoke)
                                                    : Color.red(dimmed) < Color.red(spoke));
                                } finally {
                                    inactive.recycle();
                                }
                            } finally {
                                before.recycle();
                                filled.recycle();
                            }
                        });
    }

    private static Project fixture(double angle, boolean bottom) {
        Project project = Project.blank("Native thermals");
        project.boardWidth = 80;
        project.boardHeight = 60;
        Part terminal =
                new Part(
                        "custom_thermal_pixel",
                        "Round terminal",
                        "Connector",
                        "J",
                        "",
                        4,
                        4,
                        Collections.singletonList(new Pin("1", "GND", "passive", -6, 0)),
                        Collections.singletonList(new Pad("1", 0, 0, 1.8, 1.8, 1, true)));
        project.customParts.add(terminal);
        Component component = new Component();
        component.libraryId = terminal.id;
        component.reference = "J1";
        component.x = component.y = 30;
        component.bottom = bottom;
        project.components.add(component);
        NetPort port = new NetPort();
        port.componentId = component.id;
        port.pin = "1";
        port.name = "GND";
        project.ports.add(port);
        Zone zone = new Zone();
        zone.net = "GND";
        zone.layer = bottom ? 1 : 0;
        zone.connectionMode = Zone.ConnectionMode.THERMAL;
        zone.thermalGap = .4;
        zone.thermalSpokeWidth = .3;
        zone.thermalMinSpokes = 4;
        zone.thermalAngle = angle;
        zone.points.addAll(
                Arrays.asList(
                        new Point(1, 1), new Point(79, 1), new Point(79, 59), new Point(1, 59)));
        project.zones.add(zone);
        Connectivity.rebuild(project);
        return project;
    }

    /** Probe halfway through the gap, outside the physical pad and inside the thermal moat. */
    private static Point radial(double angle) {
        return new Point(30 + Math.cos(angle) * 1.1, 30 + Math.sin(angle) * 1.1);
    }

    private static Bitmap draw(BoardCanvas canvas) {
        Bitmap image =
                Bitmap.createBitmap(canvas.getWidth(), canvas.getHeight(), Bitmap.Config.ARGB_8888);
        canvas.draw(new Canvas(image));
        return image;
    }

    private static int pixel(BoardCanvas canvas, Bitmap image, Point point) {
        PointF screen = canvas.screenPosition(point.x, point.y);
        return image.getPixel(Math.round(screen.x), Math.round(screen.y));
    }
}
