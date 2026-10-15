package com.ccs.pcbcreator.releaseqa;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.pm.ApplicationInfo;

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
import com.ccs.pcbcreator.core.ProjectValidator;
import com.ccs.pcbcreator.core.Zone;
import com.ccs.pcbcreator.data.ProjectRepository;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.Collections;

/**
 * Run by its exact class filter with the debug app installed, then replace only that app APK with
 * the equally signed minified APK. Never run or discover this helper against the minified app.
 * Fixture persistence uses the normal repository and introduces no production QA entry point.
 */
@RunWith(AndroidJUnit4.class)
public final class DebugReleaseFixtureSeed {
    @Test
    public void writeThermalFixtureBeforeInstallingMinifiedApp() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue(
                "Seed helper requires the debug app",
                (context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0);
        Project project = Project.blank("Release thermal fixture");
        project.id = "qa_minified_thermal";
        project.boardWidth = 80;
        project.boardHeight = 60;
        Part part =
                new Part(
                        "custom_release_terminal",
                        "Release round terminal",
                        "Connector",
                        "J",
                        "",
                        4,
                        4,
                        Collections.singletonList(new Pin("1", "GND", "passive", -6, 0)),
                        Collections.singletonList(new Pad("1", 0, 0, 1.8, 1.8, 1, true)));
        project.customParts.add(part);
        Component component = new Component();
        component.libraryId = part.id;
        component.reference = "J1";
        component.x = component.y = component.sx = component.sy = 30;
        project.components.add(component);
        NetPort port = new NetPort();
        port.componentId = component.id;
        port.pin = "1";
        port.name = "GND";
        project.ports.add(port);
        Zone zone = new Zone();
        zone.net = "GND";
        zone.thermalGap = .4;
        zone.thermalSpokeWidth = .3;
        zone.thermalAngle = 0;
        zone.thermalMinSpokes = 4;
        zone.points.addAll(
                Arrays.asList(
                        new Point(1, 1), new Point(79, 1), new Point(79, 59), new Point(1, 59)));
        project.zones.add(zone);
        Connectivity.rebuild(project);
        ProjectValidator.validate(project);
        ProjectRepository repository = new ProjectRepository(context);
        repository.save(project);
        assertEquals("Release thermal fixture", repository.load(project.id).name);
    }
}
