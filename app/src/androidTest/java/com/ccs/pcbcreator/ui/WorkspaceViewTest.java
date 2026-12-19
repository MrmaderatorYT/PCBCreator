package com.ccs.pcbcreator.ui;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.R;
import com.ccs.pcbcreator.core.Project;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(AndroidJUnit4.class)
public class WorkspaceViewTest {
    @Test
    public void editorKeepsSpaceForTheDocumentAcrossWindowSizes() {
        InstrumentationRegistry.getInstrumentation()
                .runOnMainSync(
                        () -> {
                            checkLayout(320, 540, 1, "uk", false);
                            checkLayout(360, 740, 1, "en", false);
                            checkLayout(411, 840, 1.3f, "uk", true);
                            checkLayout(680, 300, 1, "uk", false);
                            checkLayout(800, 1200, 1, "uk", true);
                            checkLayout(1200, 740, 1, "en", false);
                        });
    }

    private static void checkLayout(int width, int height, float font, String lang, boolean dark) {
        Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.screenWidthDp = width;
        config.screenHeightDp = height;
        config.smallestScreenWidthDp = Math.min(width, height);
        config.orientation =
                width > height
                        ? Configuration.ORIENTATION_LANDSCAPE
                        : Configuration.ORIENTATION_PORTRAIT;
        config.fontScale = font;
        config.setLocale(Locale.forLanguageTag(lang));
        config.uiMode =
                (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                        | (dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        Context c =
                new ContextThemeWrapper(
                        base.createConfigurationContext(config), R.style.Theme_PCBCreator);
        AtomicReference<WorkspaceView.Control> action = new AtomicReference<>();
        WorkspaceView root = new WorkspaceView(c, action::set);
        // Supply direction explicitly, since there is no host window for this layout matrix.
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.setTextDirection(View.TEXT_DIRECTION_LTR);
        BoardCanvas canvas = new BoardCanvas(c);
        root.document.addView(canvas, new FrameLayout.LayoutParams(-1, -1));
        Project p = Project.demo();
        canvas.setProject(p);
        canvas.setSchematic(true);
        root.title.setText(p.name);
        root.hint.setText("Tap to select · Drag to move · Double-tap for properties");
        root.status.setText("SCH · 3 parts · 60 × 40 mm · F.Cu");
        root.assemblyStatus.setText("Base assembly");
        root.update(true, false, "select", false, false, "Root schematic", 1);
        int w = Ui.dp(c, width), h = Ui.dp(c, height);
        layout(root, w, h);
        root.getViewTreeObserver().dispatchOnPreDraw();
        String size = width + " × " + height;
        assertTrue(size, canvas.getWidth() > w * .65);
        assertTrue(size, canvas.getHeight() > h * .38);
        assertTrue(size, root.title.getWidth() > Ui.dp(c, 64));
        assertTrue(size, root.status.getWidth() > Ui.dp(c, 64));
        Button select = button(root, lang.equals("uk") ? "Вибір" : "Select");
        assertTrue(select.isSelected());
        assertTrue(select.getHeight() >= Ui.dp(c, 48));
        Button pcb = button(root, "PCB");
        pcb.performClick();
        assertEquals(WorkspaceView.Control.BOARD, action.get());
        assertFalse(pcb.isSelected());
        if ("true".equals(InstrumentationRegistry.getArguments().getString("screenshots"))) {
            Bitmap image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            root.draw(new Canvas(image));
            try (FileOutputStream out =
                    c.openFileOutput("workspace-" + width + ".png", Context.MODE_PRIVATE)) {
                image.compress(Bitmap.CompressFormat.PNG, 100, out);
            } catch (IOException failure) {
                throw new AssertionError(failure);
            } finally {
                image.recycle();
            }
        }
        canvas.setSelected(p.components.get(0).id);
        assertTrue(canvas.selectedPartLabel().contains(p.components.get(0).reference));
        root.showSelection(canvas.selectedPartLabel(), canvas.canRotateSelection());
        if (height >= 500) assertEquals(View.GONE, root.hint.getVisibility());
        root.showSelection(null, false);
        assertEquals(View.VISIBLE, root.hint.getVisibility());
        root.update(false, false, "route", true, false, "", .5);
        layout(root, w, h);
        assertTrue(pcb.isSelected());
        assertFalse(select.isSelected());
        assertTrue(button(root, lang.equals("uk") ? "Трасування" : "Route").isSelected());
        Button finish = button(root, lang.equals("uk") ? "Завершити" : "Finish");
        assertEquals(View.VISIBLE, finish.getVisibility());
        root.update(false, true, "route", true, false, "", .5);
        layout(root, w, h);
        assertTrue(button(root, "3D").isSelected());
        assertEquals(View.GONE, finish.getVisibility());
        assertEquals(View.GONE, select.getVisibility());
    }

    private static void layout(View root, int w, int h) {
        root.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, w, h);
    }

    private static Button button(ViewGroup root, String label) {
        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (child instanceof Button && label.contentEquals(((TextView) child).getText()))
                return (Button) child;
            if (child instanceof ViewGroup) {
                Button found = button((ViewGroup) child, label);
                if (found != null) return found;
            }
        }
        return null;
    }
}
