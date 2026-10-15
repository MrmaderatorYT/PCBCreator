package com.ccs.pcbcreator.core;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public final class FabricationTextTest {
    @Test public void bottomPreviewIsTheSameTopViewMirrorAsManufacturingEngraving() {
        Label label = new Label(); label.text = "ПЛАТА Ω µ\nA"; label.x = 40; label.y = 20; label.size = 1.2;
        List<FabricationText.Segment> top = FabricationText.strokes(label); label.layer = 3;
        List<FabricationText.Segment> bottom = FabricationText.strokes(label);
        assertFalse(top.isEmpty()); assertEquals(top.size(), bottom.size());
        for (int i = 0; i < top.size(); i++) {
            assertEquals(80 - top.get(i).a.x, bottom.get(i).a.x, 1e-12);
            assertEquals(80 - top.get(i).b.x, bottom.get(i).b.x, 1e-12);
            assertEquals(top.get(i).a.y, bottom.get(i).a.y, 0);
            assertEquals(top.get(i).b.y, bottom.get(i).b.y, 0);
            assertEquals(top.get(i).width, bottom.get(i).width, 0);
        }
        try { bottom.clear(); fail("Mutable preview strokes"); } catch (UnsupportedOperationException expected) { }
    }
    @Test public void unknownGlyphsAndUnsupportedLayersFailExplicitly() {
        assertFalse(FabricationText.supports("板")); assertTrue(FabricationText.supports("ПЛАТА І Ґ"));
        Label label = new Label(); label.text = "板";
        try { FabricationText.strokes(label); fail(); } catch (IllegalArgumentException expected) { }
        label.text = "A"; label.layer = 0;
        try { FabricationText.strokes(label); fail(); } catch (IllegalArgumentException expected) { }
    }
}
