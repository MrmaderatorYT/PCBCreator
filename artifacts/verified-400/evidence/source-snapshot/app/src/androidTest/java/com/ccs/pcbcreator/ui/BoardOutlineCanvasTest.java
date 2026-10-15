package com.ccs.pcbcreator.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PointF;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.core.BoardCutout;
import com.ccs.pcbcreator.core.BoardGeometry;
import com.ccs.pcbcreator.core.Point;
import com.ccs.pcbcreator.core.Project;
import com.ccs.pcbcreator.core.Track;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;

/** Real Android rasterization of concave material, routed cutouts and physical laminate walls. */
@RunWith(AndroidJUnit4.class)
public final class BoardOutlineCanvasTest {
    @Test
    public void pcbMaterialExcludesTheConcaveNotchAndMechanicalCutout() {
        main(
                () -> {
                    Project project = fixture();
                    BoardCanvas canvas = pcb(project);
                    Bitmap image = draw(canvas);
                    try {
                        int material = pixel(image, canvas.screenPosition(15.25, 15.25));
                        int outside = pixel(image, canvas.screenPosition(55.25, 55.25));
                        assertTrue(material != outside);
                        assertEquals(outside, pixel(image, canvas.screenPosition(55.25, 40.25)));
                        assertEquals(outside, pixel(image, canvas.screenPosition(25.25, 25.25)));
                    } finally {
                        image.recycle();
                    }
                });
    }

    @Test
    public void pcbFitUsesActualMaterialAndRetainsInvalidCopperForRepair() {
        main(
                () -> {
                    Project project = fixture();
                    BoardCanvas canvas = pcb(project);
                    canvas.fit();
                    assertEquals(40, canvas.center().x, .0001);
                    assertEquals(30, canvas.center().y, .0001);
                    Track outside = new Track();
                    outside.net = "UNROUTED";
                    outside.width = .5;
                    outside.points.addAll(Arrays.asList(new Point(120, 20), new Point(130, 20)));
                    project.tracks.add(outside);
                    canvas.setProject(project);
                    canvas.fit();
                    assertTrue(canvas.center().x > 60);
                    PointF endpoint = canvas.screenPosition(130, 20);
                    assertTrue(endpoint.x >= 0 && endpoint.x <= canvas.getWidth());
                    canvas.focus(125, 20);
                    float mm = canvas.screenPosition(1, 0).x - canvas.screenPosition(0, 0).x;
                    canvas.zoomBy(40 / mm);
                    Bitmap image = draw(canvas);
                    try {
                        int copper = pixel(image, canvas.screenPosition(125.25, 20));
                        assertTrue(Color.red(copper) > Color.green(copper) + 40);
                    } finally {
                        image.recycle();
                    }
                    assertEquals(6, project.outline.size());
                });
    }

    @Test
    public void snapshotReplacementRebuildsTheCachedMaterialAndLegacyRectangle() {
        main(
                () -> {
                    Project original = fixture();
                    BoardCanvas canvas = pcb(original);
                    int clear = at(canvas, 25.25, 25.25);
                    Project rectangular = original.copy();
                    rectangular.outline.clear();
                    rectangular.cutouts.clear();
                    canvas.setProject(rectangular);
                    assertTrue(clear != at(canvas, 25.25, 25.25));
                    canvas.setProject(original);
                    assertEquals(clear, at(canvas, 25.25, 25.25));
                    assertEquals(6, original.outline.size());
                    assertEquals(4, original.cutouts.get(0).points.size());
                });
    }

    @Test
    public void topPreviewKeepsBothMilledVoidsTransparent() {
        checkPreview(false);
    }

    @Test
    public void bottomPreviewMirrorsMaterialAndRetainsTheSamePhysicalVoids() {
        checkPreview(true);
    }

    @Test
    public void previewCutoutHasARealLaminateWallRatherThanAPaintedSurfaceMark() {
        main(
                () -> {
                    BoardPreview3D preview = preview(fixture());
                    Bitmap image = draw(preview);
                    try {
                        int wall = pixel(image, preview.screenPosition(25, 20, -.8));
                        assertEquals(Color.rgb(18, 63, 47), wall);
                        assertEquals(
                                Ui.BACKGROUND, pixel(image, preview.screenPosition(25, 25, 0)));
                    } finally {
                        image.recycle();
                    }
                });
    }

    private static void checkPreview(boolean bottom) {
        main(
                () -> {
                    BoardPreview3D preview = preview(fixture());
                    preview.setBottom(bottom);
                    Bitmap image = draw(preview);
                    double surface = bottom ? -1.6 : 0;
                    try {
                        int material = pixel(image, preview.screenPosition(15.25, 15.25, surface));
                        assertEquals(Color.rgb(28, 97, 73), material);
                        assertEquals(
                                Ui.BACKGROUND,
                                pixel(image, preview.screenPosition(55.25, 40.25, surface)));
                        assertEquals(
                                Ui.BACKGROUND,
                                pixel(image, preview.screenPosition(25.25, 25.25, surface)));
                        PointF left = preview.screenPosition(10, 10, surface),
                                right = preview.screenPosition(70, 10, surface);
                        assertTrue(bottom ? left.x > right.x : left.x < right.x);
                    } finally {
                        image.recycle();
                    }
                });
    }

    private static Project fixture() {
        Project project = Project.blank("Concave material");
        project.boardWidth = 100;
        project.boardHeight = 80;
        project.outline.addAll(
                Arrays.asList(
                        new Point(10, 10),
                        new Point(70, 10),
                        new Point(70, 30),
                        new Point(40, 30),
                        new Point(40, 50),
                        new Point(10, 50)));
        BoardCutout cutout = new BoardCutout();
        cutout.points.addAll(
                Arrays.asList(
                        new Point(20, 20),
                        new Point(30, 20),
                        new Point(30, 30),
                        new Point(20, 30)));
        project.cutouts.add(cutout);
        BoardGeometry.of(project);
        return project;
    }

    private static BoardCanvas pcb(Project project) {
        BoardCanvas canvas =
                new BoardCanvas(InstrumentationRegistry.getInstrumentation().getTargetContext());
        canvas.layout(0, 0, 1000, 800);
        canvas.setProject(project);
        canvas.focus(40, 30);
        float mm = canvas.screenPosition(1, 0).x - canvas.screenPosition(0, 0).x;
        canvas.zoomBy(10 / mm);
        return canvas;
    }

    private static BoardPreview3D preview(Project project) {
        BoardPreview3D preview =
                new BoardPreview3D(InstrumentationRegistry.getInstrumentation().getTargetContext());
        preview.layout(0, 0, 1000, 800);
        preview.setProject(project);
        return preview;
    }

    private static Bitmap draw(android.view.View view) {
        Bitmap image =
                Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(image));
        return image;
    }

    private static int at(BoardCanvas canvas, double x, double y) {
        Bitmap image = draw(canvas);
        try {
            return pixel(image, canvas.screenPosition(x, y));
        } finally {
            image.recycle();
        }
    }

    private static int pixel(Bitmap image, PointF point) {
        return image.getPixel(Math.round(point.x), Math.round(point.y));
    }

    private static void main(Runnable operation) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(operation);
    }
}
