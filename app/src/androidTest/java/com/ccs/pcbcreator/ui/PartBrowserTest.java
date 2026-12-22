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
import android.widget.EditText;
import android.widget.ListView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.R;
import com.ccs.pcbcreator.core.Library;
import com.ccs.pcbcreator.core.Part;
import com.ccs.pcbcreator.core.Project;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.EnumSet;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(AndroidJUnit4.class)
public class PartBrowserTest {
    @Test
    public void sectionsFilterTheVisibleRowsAndKeepSelectionBoundToTheRightPart() {
        InstrumentationRegistry.getInstrumentation()
                .runOnMainSync(
                        () -> {
                            Context c = context(840, 650);
                            Project p = Project.demo();
                            Part source = Library.get("resistor_0805");
                            Part custom =
                                    new Part(
                                            "custom_demo",
                                            "My custom resistor",
                                            "Passive",
                                            "R",
                                            "22k",
                                            2,
                                            1.25,
                                            source.pins,
                                            source.pads);
                            p.customParts.add(custom);
                            AtomicReference<Part> selected = new AtomicReference<>();
                            PartBrowser browser =
                                    new PartBrowser(c, p, true, e -> selected.set(e.part), null);
                            layout(browser, 800, 600);
                            EditText query = find(browser, EditText.class, "");
                            ListView list = find(browser, ListView.class, "");
                            assertEquals(Library.all().size() + 1, list.getCount());
                            find(browser, Button.class, "Мої компоненти").performClick();
                            assertEquals(1, list.getCount());
                            assertTrue(list.getItemAtPosition(0).toString().contains(custom.name));
                            find(browser, Button.class, "Мікроконтролери").performClick();
                            assertTrue(list.getCount() >= 4);
                            query.setText("SOIC");
                            assertEquals(0, list.getCount());
                            query.setText("AVR 85");
                            assertEquals(1, list.getCount());
                            layout(browser, 800, 600);
                            list.performItemClick(list.getChildAt(0), 0, 0);
                            assertEquals("attiny85_dip8", selected.get().id);
                        });
    }

    @Test
    public void compactListsSearchByReferenceAndKeepSpaceForResults() {
        InstrumentationRegistry.getInstrumentation()
                .runOnMainSync(
                        () -> {
                            for (int[] size : new int[][] {{320, 520}, {680, 300}, {800, 640}}) {
                                Context c = context(size[0], size[1]);
                                Project project = Project.demo();
                                PartBrowser browser =
                                        new PartBrowser(c, project, false, e -> {}, null);
                                layout(browser, size[0] - 40, size[1] - 48);
                                ListView list = find(browser, ListView.class, "");
                                assertTrue(list.getHeight() >= Ui.dp(c, 80));
                                assertEquals(3, list.getCount());
                                find(browser, EditText.class, "").setText("r1");
                                assertEquals(1, list.getCount());
                                assertTrue(list.getItemAtPosition(0).toString().startsWith("R1"));
                            }
                        });
    }

    @Test
    public void recycledPreviewRendersAllPackagesAndFootprints() {
        InstrumentationRegistry.getInstrumentation()
                .runOnMainSync(
                        () -> {
                            Context c = context(840, 650);
                            EnumSet<PartSection> sections = EnumSet.noneOf(PartSection.class);
                            for (boolean footprint : new boolean[] {false, true}) {
                                PartPreview preview = new PartPreview(c, footprint);
                                layout(preview, 120, 108);
                                Bitmap bitmap =
                                        Bitmap.createBitmap(
                                                preview.getWidth(),
                                                preview.getHeight(),
                                                Bitmap.Config.ARGB_8888);
                                Canvas canvas = new Canvas(bitmap);
                                for (Part part : Library.all()) {
                                    sections.add(PartSection.of(part));
                                    preview.bind(part, part.defaultValue);
                                    bitmap.eraseColor(c.getColor(R.color.container));
                                    preview.draw(canvas);
                                    boolean drawn = false;
                                    for (int y = bitmap.getHeight() / 12;
                                            y < bitmap.getHeight() * 11 / 12 && !drawn;
                                            y += 2)
                                        for (int x = bitmap.getWidth() / 12;
                                                x < bitmap.getWidth() * 11 / 12;
                                                x += 2)
                                            if (bitmap.getPixel(x, y)
                                                    != c.getColor(R.color.container)) {
                                                drawn = true;
                                                break;
                                            }
                                    assertTrue(part.id, drawn);
                                }
                                bitmap.recycle();
                            }
                            assertEquals(16, sections.size());
                        });
    }

    private static Context context(int w, int h) {
        Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.screenWidthDp = w;
        config.screenHeightDp = h;
        config.smallestScreenWidthDp = Math.min(w, h);
        config.setLocale(Locale.forLanguageTag("uk"));
        return new ContextThemeWrapper(
                base.createConfigurationContext(config), R.style.Theme_PCBCreator);
    }

    private static void layout(View view, int w, int h) {
        view.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        view.setTextDirection(View.TEXT_DIRECTION_LTR);
        int width = Ui.dp(view.getContext(), w), height = Ui.dp(view.getContext(), h);
        view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
    }

    private static <T extends View> T find(View view, Class<T> type, String label) {
        if (type.isInstance(view)
                && (label.isEmpty() || ((Button) view).getText().toString().startsWith(label)))
            return type.cast(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                T result = find(group.getChildAt(i), type, label);
                if (result != null) return result;
            }
        }
        return null;
    }
}
