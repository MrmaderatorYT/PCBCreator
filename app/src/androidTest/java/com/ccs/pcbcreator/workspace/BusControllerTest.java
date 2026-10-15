package com.ccs.pcbcreator.workspace;

import static androidx.test.espresso.Espresso.*;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.RootMatchers.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.CoreMatchers.*;
import static org.junit.Assert.*;

import android.app.Activity;
import android.os.SystemClock;
import android.widget.ListView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.ccs.pcbcreator.MainActivity;
import com.ccs.pcbcreator.core.*;
import java.util.*;
import java.util.function.Consumer;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Native bus dialog/controller tests isolate the existing Host boundary from MainActivity state.
 */
@RunWith(AndroidJUnit4.class)
public final class BusControllerTest {
  @Test
  public void invalidRangeDraftStaysEditableAndCorrectionCreatesOneUndoableBus() throws Exception {
    RecordingHost host = new RecordingHost(new Project());
    String[] apply = new String[1], field = new String[1];
    try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
      focus(scenario);
      scenario.onActivity(
          a -> {
            apply[0] = t(a, "Apply", "Застосувати");
            field[0] = t(a, "Range or comma-separated members", "Діапазон або сигнали через кому");
            new BusController(a, host).createBus();
          });
      onView(withContentDescription(field[0]))
          .inRoot(isDialog())
          .perform(scrollTo(), replaceText("DATA[-1..2]"));
      onView(withText(apply[0])).inRoot(isDialog()).perform(click());
      scenario.onActivity(
          a -> {
            assertNotNull(host.error);
            assertEquals(0, host.edits);
            assertTrue(host.project().buses.isEmpty());
            assertFalse(host.session.canUndo());
          });
      onView(withContentDescription(field[0]))
          .inRoot(isDialog())
          .check(matches(withText("DATA[-1..2]")))
          .perform(scrollTo(), replaceText("DATA[1..0]"));
      onView(withText(apply[0])).inRoot(isDialog()).perform(click());
      scenario.onActivity(
          a -> {
            assertEquals(1, host.edits);
            assertEquals(1, host.session.historySize());
            SchematicBus b = host.project().buses.get(0);
            assertEquals(2, b.members.size());
            assertEquals("DATA1", b.members.get(0).name);
            assertEquals("DATA0", b.members.get(1).name);
            assertEquals(NetPort.LOCAL, b.members.get(0).scope);
            assertTrue(host.session.undo());
            assertTrue(host.project().buses.isEmpty());
          });
    }
  }

  @Test
  public void explicitAliasCreationPreservesOrderAndGlobalScope() throws Exception {
    RecordingHost host = new RecordingHost(new Project());
    String[] fields = new String[4];
    try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
      focus(scenario);
      scenario.onActivity(
          a -> {
            fields[0] = t(a, "Member form", "Форма членів");
            fields[1] = t(a, "Range or comma-separated members", "Діапазон або сигнали через кому");
            fields[2] = t(a, "Member scope", "Область видимості члена");
            fields[3] = t(a, "Apply", "Застосувати");
            new BusController(a, host).createBus();
          });
      onView(withContentDescription(fields[0])).inRoot(isDialog()).perform(scrollTo(), click());
      onData(anything()).inRoot(isPlatformPopup()).atPosition(1).perform(click());
      onView(withContentDescription(fields[1]))
          .inRoot(isDialog())
          .perform(scrollTo(), replaceText("MOSI, MISO, SCK"));
      onView(withContentDescription(fields[2])).inRoot(isDialog()).perform(scrollTo(), click());
      onData(is("GLOBAL")).inRoot(isPlatformPopup()).perform(click());
      onView(withText(fields[3])).inRoot(isDialog()).perform(click());
      scenario.onActivity(
          a -> {
            assertEquals(1, host.edits);
            SchematicBus b = host.project().buses.get(0);
            assertEquals(3, b.members.size());
            assertEquals("MOSI", b.members.get(0).name);
            assertEquals("MISO", b.members.get(1).name);
            assertEquals("SCK", b.members.get(2).name);
            for (BusMember m : b.members) {
              assertEquals(NetPort.GLOBAL, m.scope);
              assertEquals(m.name, m.net);
            }
            assertEquals(1, host.session.historySize());
          });
    }
  }

  @Test
  public void localMemberAndWireRenameCarryClassAndCopperWithoutChangingAnotherPage()
      throws Exception {
    RecordingHost host = new RecordingHost(policyFixture(false));
    Project original = host.project();
    String before = ProjectCodec.encode(original);
    String oldNet = original.buses.get(0).members.get(0).net;
    String childNet = original.buses.get(1).members.get(0).net;
    try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
      focus(scenario);
      String[] fields = openMemberDraft(scenario, host, 0);
      onView(withContentDescription(fields[0]))
          .inRoot(isDialog())
          .perform(scrollTo(), replaceText("LOCAL_SYNC"));
      onView(withText(fields[1])).inRoot(isDialog()).perform(click());
      scenario.onActivity(
          a -> {
            Project changed = host.project();
            String net = changed.buses.get(0).members.get(0).net;
            assertNotEquals(oldNet, net);
            assertEquals("LOCAL_SYNC", changed.buses.get(0).members.get(0).name);
            assertEquals("SIGNAL", changed.buses.get(1).members.get(0).name);
            assertEquals(childNet, changed.components.get(1).pinNets.get("1"));
            assertClassAndCopper(changed, net);
            assertFalse(changed.netClassAssignments.containsKey(oldNet));
            assertEquals(1, host.edits);
            assertEquals(1, host.session.historySize());
            assertTrue(host.session.undo());
            assertEquals(before, ProjectCodec.encode(host.project()));
            assertTrue(
                host.edit(
                    "Wire inspector alias rename",
                    candidate ->
                        Connectivity.renameWireNet(candidate, "rename-wire", "WIRE_SYNC")));
            changed = host.project();
            net = changed.buses.get(0).members.get(0).net;
            assertEquals("WIRE_SYNC", changed.buses.get(0).members.get(0).name);
            assertEquals("SIGNAL", changed.buses.get(1).members.get(0).name);
            assertEquals(childNet, changed.components.get(1).pinNets.get("1"));
            assertClassAndCopper(changed, net);
            assertTrue(host.session.undo());
            assertEquals(before, ProjectCodec.encode(host.project()));
          });
    }
  }

  @Test
  public void globalAliasAndUntappedMemberRenameRetainExactPolicyOwnership() throws Exception {
    RecordingHost host = new RecordingHost(policyFixture(true));
    String before = ProjectCodec.encode(host.project());
    try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
      focus(scenario);
      String[] fields = openMemberDraft(scenario, host, 0);
      onView(withContentDescription(fields[0]))
          .inRoot(isDialog())
          .perform(scrollTo(), replaceText("GLOBAL_SYNC"));
      onView(withText(fields[1])).inRoot(isDialog()).perform(click());
      scenario.onActivity(
          a -> {
            Project changed = host.project();
            assertEquals("GLOBAL_SYNC", changed.buses.get(0).members.get(0).name);
            assertEquals("GLOBAL_SYNC", changed.buses.get(1).members.get(0).name);
            assertEquals("GLOBAL_SYNC", changed.components.get(1).pinNets.get("1"));
            assertClassAndCopper(changed, "GLOBAL_SYNC");
            assertFalse(changed.netClassAssignments.containsKey("SIGNAL"));
            assertTrue(host.session.undo());
            assertEquals(before, ProjectCodec.encode(host.project()));
          });
      fields = openMemberDraft(scenario, host, 1);
      onView(withContentDescription(fields[0]))
          .inRoot(isDialog())
          .perform(scrollTo(), replaceText("UNUSED_SYNC"));
      onView(withText(fields[1])).inRoot(isDialog()).perform(click());
      scenario.onActivity(
          a -> {
            Project changed = host.project();
            assertEquals("UNUSED_SYNC", changed.buses.get(0).members.get(1).net);
            assertEquals("idle-class", changed.netClassAssignments.get("UNUSED_SYNC"));
            assertFalse(changed.netClassAssignments.containsKey("PARENT1"));
            for (Component c : changed.components)
              assertFalse(c.pinNets.containsValue("UNUSED_SYNC"));
            assertEquals(.9, NetRules.of(changed).forNet("UNUSED_SYNC").clearance, 1e-9);
            assertEquals(2, host.edits);
            assertTrue(host.session.undo());
            assertEquals(before, ProjectCodec.encode(host.project()));
          });
    }
  }

  @Test
  public void untappedDefaultTargetRejectsClassMergeAndKeepsRenameDraftForCorrection()
      throws Exception {
    RecordingHost host = new RecordingHost(untappedConflictFixture());
    String before = ProjectCodec.encode(host.project());
    try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
      focus(scenario);
      String[] fields = openMemberDraft(scenario, host, 0);
      onView(withContentDescription(fields[0]))
          .inRoot(isDialog())
          .perform(scrollTo(), replaceText("TARGET"));
      onView(withText(fields[1])).inRoot(isDialog()).perform(click());
      onView(withContentDescription(fields[0]))
          .inRoot(isDialog())
          .check(matches(withText("TARGET")));
      scenario.onActivity(
          a -> {
            assertNotNull(host.error);
            assertTrue(host.error.getMessage().contains("different net classes"));
            assertEquals(0, host.edits);
            assertEquals(0, host.session.historySize());
            assertEquals(before, ProjectCodec.encode(host.project()));
          });
      onView(withContentDescription(fields[0]))
          .inRoot(isDialog())
          .perform(scrollTo(), replaceText("CORRECTED"));
      onView(withText(fields[1])).inRoot(isDialog()).perform(click());
      scenario.onActivity(
          a -> {
            Project changed = host.project();
            assertEquals("CORRECTED", changed.buses.get(0).members.get(0).net);
            assertEquals("TARGET", changed.buses.get(1).members.get(0).net);
            assertEquals("signal-class", changed.netClassAssignments.get("CORRECTED"));
            assertFalse(changed.netClassAssignments.containsKey("TARGET"));
            assertFalse(changed.netClassAssignments.containsKey("SOURCE"));
            assertEquals(1, host.edits);
            assertEquals(1, host.session.historySize());
            assertTrue(host.session.undo());
            assertEquals(before, ProjectCodec.encode(host.project()));
          });
    }
  }

  @Test
  public void cancellingCreationChangesNoDocumentOrViewState() throws Exception {
    RecordingHost host = new RecordingHost(fixture(false));
    String before = ProjectCodec.encode(host.project());
    String[] cancel = new String[1];
    try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
      focus(scenario);
      scenario.onActivity(
          a -> {
            cancel[0] = t(a, "Cancel", "Скасувати");
            new BusController(a, host).createBus();
          });
      onView(withText(cancel[0])).inRoot(isDialog()).perform(click());
      scenario.onActivity(
          a -> {
            assertEquals(0, host.edits);
            assertEquals(0, host.activations);
            assertEquals(before, ProjectCodec.encode(host.project()));
          });
    }
  }

  @Test
  public void typedPinTapAndRejectedAnchorRetainActualIdsAndDraft() throws Exception {
    RecordingHost host = new RecordingHost(fixture(false));
    String[] apply = new String[1], anchor = new String[1];
    try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
      focus(scenario);
      scenario.onActivity(
          a -> {
            apply[0] = t(a, "Apply", "Застосувати");
            anchor[0] = t(a, "Bus anchor X (mm)", "Якір шини X (мм)");
            new BusController(a, host).createTap("parent-bus");
          });
      select(0);
      select(0);
      select(0);
      select(0);
      onView(withContentDescription(anchor[0]))
          .inRoot(isDialog())
          .perform(scrollTo(), replaceText("200"));
      onView(withText(apply[0])).inRoot(isDialog()).perform(click());
      scenario.onActivity(
          a -> {
            assertNotNull(host.error);
            assertEquals(0, host.edits);
            assertTrue(host.project().busTaps.isEmpty());
          });
      onView(withContentDescription(anchor[0]))
          .inRoot(isDialog())
          .check(matches(withText("200")))
          .perform(scrollTo(), replaceText("80"));
      onView(withText(apply[0])).inRoot(isDialog()).perform(click());
      scenario.onActivity(
          a -> {
            assertEquals(1, host.edits);
            Project p = host.project();
            BusTap tap = p.busTaps.get(0);
            assertEquals("parent-member-0", tap.memberId);
            assertEquals("parent-component", tap.componentId);
            assertEquals("1", tap.pin);
            assertEquals("", tap.junctionId);
            assertEquals(p.buses.get(0).members.get(0).net, p.components.get(0).pinNets.get("1"));
            assertNull(p.components.get(0).pinNets.get("2"));
            assertEquals(1, host.session.historySize());
          });
    }
  }

  @Test
  public void staleSelectedPinReportsErrorAndPreservesFinalDraftWithoutCommitting()
      throws Exception {
    RecordingHost host = new RecordingHost(fixture(false));
    String[] apply = new String[1], title = new String[1];
    try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
      focus(scenario);
      scenario.onActivity(
          a -> {
            apply[0] = t(a, "Apply", "Застосувати");
            title[0] = t(a, "Review explicit bus tap", "Перевірте явний відвід шини");
            new BusController(a, host).createTap("parent-bus");
          });
      select(0);
      select(0);
      select(0);
      select(0);
      scenario.onActivity(
          a ->
              host.session.edit(
                  "Concurrent removal",
                  p -> p.components.removeIf(c -> c.id.equals("parent-component"))));
      String before = ProjectCodec.encode(host.project());
      onView(withText(apply[0])).inRoot(isDialog()).perform(click());
      onView(withText(title[0])).inRoot(isDialog()).check(matches(isDisplayed()));
      scenario.onActivity(
          a -> {
            assertNotNull(host.error);
            assertEquals(0, host.edits);
            assertEquals(before, ProjectCodec.encode(host.project()));
            assertTrue(host.project().busTaps.isEmpty());
          });
    }
  }

  @Test
  public void typedJunctionTapSelectsActualNodeRatherThanNearestGeometry() throws Exception {
    RecordingHost host = new RecordingHost(fixture(false));
    String[] apply = new String[1];
    try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
      focus(scenario);
      scenario.onActivity(
          a -> {
            apply[0] = t(a, "Apply", "Застосувати");
            new BusController(a, host).createTap("parent-bus");
          });
      select(1);
      select(1);
      select(1);
      onView(withText(apply[0])).inRoot(isDialog()).perform(click());
      scenario.onActivity(
          a -> {
            assertEquals(1, host.edits);
            BusTap tap = host.project().busTaps.get(0);
            assertEquals("node-b", tap.junctionId);
            assertEquals("", tap.componentId);
            assertEquals("parent-member-1", tap.memberId);
            assertEquals("", tap.pin);
          });
    }
  }

  @Test
  public void completeExplicitMappingUsesSelectedIdsAndCommitsOnlyAfterReview() throws Exception {
    RecordingHost host = new RecordingHost(fixture(false));
    String[] apply = new String[1], review = new String[1];
    try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
      focus(scenario);
      scenario.onActivity(
          a -> {
            apply[0] = t(a, "Apply", "Застосувати");
            review[0] = t(a, "Review complete bus mapping", "Перевірте повне зіставлення шин");
            new BusController(a, host).createBinding("parent-bus");
          });
      select(0);
      onView(withText(apply[0])).inRoot(isDialog()).perform(click());
      select(1);
      select(0);
      onView(withText(review[0])).inRoot(isDialog()).check(matches(isDisplayed()));
      scenario.onActivity(
          a -> {
            assertEquals(0, host.edits);
            assertTrue(host.project().busBindings.isEmpty());
          });
      onView(withText(apply[0])).inRoot(isDialog()).perform(click());
      scenario.onActivity(
          a -> {
            assertEquals(1, host.edits);
            BusBinding b = host.project().busBindings.get(0);
            assertEquals("parent-member-0", b.pairs.get(0).parentMemberId);
            assertEquals("child-member-1", b.pairs.get(0).childMemberId);
            assertEquals("parent-member-1", b.pairs.get(1).parentMemberId);
            assertEquals("child-member-0", b.pairs.get(1).childMemberId);
            assertEquals(1, host.session.historySize());
            assertTrue(host.session.undo());
            assertTrue(host.project().busBindings.isEmpty());
          });
    }
  }

  @Test
  public void bindingReviewCancellationAndNoChildFailureDoNotCallHostEdit() throws Exception {
    RecordingHost host = new RecordingHost(fixture(false));
    String before = ProjectCodec.encode(host.project());
    String[] apply = new String[1], cancel = new String[1];
    try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
      focus(scenario);
      scenario.onActivity(
          a -> {
            apply[0] = t(a, "Apply", "Застосувати");
            cancel[0] = t(a, "Cancel", "Скасувати");
            new BusController(a, host).createBinding("parent-bus");
          });
      select(0);
      onView(withText(apply[0])).inRoot(isDialog()).perform(click());
      select(0);
      select(0);
      onView(withText(cancel[0])).inRoot(isDialog()).perform(click());
      scenario.onActivity(
          a -> {
            assertEquals(0, host.edits);
            assertEquals(before, ProjectCodec.encode(host.project()));
            new BusController(a, host).createBinding("child-bus");
            assertNotNull(host.error);
            assertEquals(0, host.edits);
          });
    }
  }

  @Test
  public void deletingBusRemovesAllDependentTapsAndBindingsInOneUndoStep() throws Exception {
    RecordingHost host = new RecordingHost(fixture(true));
    String before = ProjectCodec.encode(host.project());
    String[] apply = new String[1];
    try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
      focus(scenario);
      scenario.onActivity(
          a -> {
            apply[0] = t(a, "Apply", "Застосувати");
            new BusController(a, host).deleteBus("parent-bus");
          });
      scenario.onActivity(a -> assertEquals(0, host.edits));
      onView(withText(apply[0])).inRoot(isDialog()).perform(click());
      scenario.onActivity(
          a -> {
            assertEquals(1, host.edits);
            Project p = host.project();
            assertEquals(1, p.buses.size());
            assertEquals("child-bus", p.buses.get(0).id);
            assertTrue(p.busBindings.isEmpty());
            assertTrue(p.busTaps.isEmpty());
            assertEquals(1, host.session.historySize());
            assertTrue(host.session.undo());
            assertEquals(before, ProjectCodec.encode(host.project()));
          });
    }
  }

  @Test
  public void memberRemovalDeletesCompleteWidthDependentBindingAndUndoRestoresIds()
      throws Exception {
    RecordingHost host = new RecordingHost(fixture(true));
    String before = ProjectCodec.encode(host.project());
    String[] apply = new String[1];
    try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
      focus(scenario);
      scenario.onActivity(
          a -> {
            apply[0] = t(a, "Apply", "Застосувати");
            new BusController(a, host).showMembers("parent-bus");
          });
      select(1);
      select(3);
      onView(withText(apply[0])).inRoot(isDialog()).perform(click());
      scenario.onActivity(
          a -> {
            assertEquals(1, host.edits);
            assertEquals(1, host.project().buses.get(0).members.size());
            assertEquals("parent-member-1", host.project().buses.get(0).members.get(0).id);
            assertTrue(host.project().busBindings.isEmpty());
            assertTrue(host.project().busTaps.isEmpty());
            assertTrue(host.session.undo());
            assertEquals(before, ProjectCodec.encode(host.project()));
          });
    }
  }

  @Test
  public void movingMemberOrderRetainsTappedIdentityAndOneHistoryEntry() throws Exception {
    RecordingHost host = new RecordingHost(fixture(true));
    try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
      focus(scenario);
      scenario.onActivity(a -> new BusController(a, host).showMembers("parent-bus"));
      select(1);
      select(2);
      scenario.onActivity(
          a -> {
            assertEquals(1, host.edits);
            assertEquals("parent-member-0", host.project().buses.get(0).members.get(1).id);
            assertEquals("parent-member-0", host.project().busTaps.get(0).memberId);
            assertEquals(1, host.session.historySize());
          });
    }
  }

  private static void select(int index) {
    onData(anything())
        .inRoot(isDialog())
        .inAdapterView(isAssignableFrom(ListView.class))
        .atPosition(index)
        .perform(click());
  }

  private static void focus(ActivityScenario<MainActivity> scenario) throws Exception {
    boolean[] focused = new boolean[1];
    long until = SystemClock.uptimeMillis() + 10000;
    do {
      scenario.onActivity(a -> focused[0] = a.hasWindowFocus());
      if (focused[0]) return;
      Thread.sleep(25);
    } while (SystemClock.uptimeMillis() < until);
    fail("Main activity did not receive focus");
  }

  private static String t(Activity a, String en, String uk) {
    return "uk".equals(a.getResources().getConfiguration().getLocales().get(0).getLanguage())
        ? uk
        : en;
  }

  private static String[] openMemberDraft(
      ActivityScenario<MainActivity> scenario, RecordingHost host, int index) {
    String[] fields = new String[2];
    scenario.onActivity(
        a -> {
          fields[0] = t(a, "Scalar member name", "Назва скалярного сигналу");
          fields[1] = t(a, "Apply", "Застосувати");
          new BusController(a, host).showMembers("parent-bus");
        });
    select(index + 1);
    select(0);
    return fields;
  }

  private static void assertClassAndCopper(Project p, String net) {
    assertEquals(net, p.components.get(0).pinNets.get("1"));
    assertEquals(net, p.wires.get(0).net);
    assertEquals(net, p.tracks.get(0).net);
    assertEquals(net, p.vias.get(0).net);
    assertEquals(net, p.zones.get(0).net);
    assertEquals("signal-class", p.netClassAssignments.get(net));
    assertEquals(.6, NetRules.of(p).forNet(net).clearance, 1e-9);
    assertEquals("policy-track", p.tracks.get(0).id);
    assertEquals("policy-via", p.vias.get(0).id);
    assertEquals("policy-zone", p.zones.get(0).id);
    assertEquals(10, p.tracks.get(0).points.get(0).x, 0);
    assertEquals(20, p.vias.get(0).x, 0);
  }

  private static Project policyFixture(boolean global) {
    Project p = fixture(false);
    for (int side = 0; side < 2; side++) {
      SchematicBus bus = p.buses.get(side);
      bus.members.get(0).name = "SIGNAL";
      if (global) for (BusMember member : bus.members) member.scope = NetPort.GLOBAL;
      BusTap tap = new BusTap();
      tap.id = "policy-tap-" + side;
      tap.busId = bus.id;
      tap.memberId = bus.members.get(0).id;
      tap.componentId = side == 0 ? "parent-component" : "child-component";
      tap.pin = "1";
      tap.x = 80;
      tap.y = 20;
      p.busTaps.add(tap);
    }
    Wire wire = new Wire();
    wire.id = "rename-wire";
    wire.fromComponent = "parent-component";
    wire.fromPin = "1";
    wire.toJunction = "node-a";
    SchematicTopology.Index index = new SchematicTopology.Index(p);
    wire.points.add(index.position(SchematicTopology.start(wire)));
    wire.points.add(index.position(SchematicTopology.end(wire)));
    p.wires.add(wire);
    Connectivity.rebuild(p);
    addClass(p, "signal-class", "Signal policy", .6, p.buses.get(0).members.get(0).net);
    addClass(p, "idle-class", "Untapped policy", .9, p.buses.get(0).members.get(1).net);
    addCopper(p, p.buses.get(0).members.get(0).net);
    ProjectValidator.validate(p);
    return p;
  }

  private static Project untappedConflictFixture() {
    Project p = Project.blank("Native untapped policy conflict");
    for (int side = 0; side < 2; side++) {
      SchematicBus bus =
          BusTopology.alias(
              "Policy bus",
              "",
              NetPort.GLOBAL,
              Collections.singletonList(side == 0 ? "SOURCE" : "TARGET"));
      bus.id = side == 0 ? "parent-bus" : "target-bus";
      bus.members.get(0).id = bus.id + "-member";
      bus.points.add(new Point(10, 10 + side * 10));
      bus.points.add(new Point(20, 10 + side * 10));
      p.buses.add(bus);
    }
    Connectivity.rebuild(p);
    addClass(p, "signal-class", "Signal policy", .6, "SOURCE");
    addCopper(p, "SOURCE");
    ProjectValidator.validate(p);
    return p;
  }

  private static void addClass(Project p, String id, String name, double clearance, String net) {
    NetClass cls = new NetClass();
    cls.id = id;
    cls.name = name;
    cls.rules.clearance = clearance;
    p.netClasses.add(cls);
    p.netClassAssignments.put(net, id);
  }

  private static void addCopper(Project p, String net) {
    Track track = new Track();
    track.id = "policy-track";
    track.net = net;
    track.points.add(new Point(10, 30));
    track.points.add(new Point(20, 30));
    p.tracks.add(track);
    Via via = new Via();
    via.id = "policy-via";
    via.net = net;
    via.x = 20;
    via.y = 30;
    p.vias.add(via);
    Zone zone = new Zone();
    zone.id = "policy-zone";
    zone.net = net;
    zone.points.add(new Point(5, 35));
    zone.points.add(new Point(25, 35));
    zone.points.add(new Point(25, 45));
    zone.points.add(new Point(5, 45));
    p.zones.add(zone);
  }

  private static Project fixture(boolean bound) {
    Project p = Project.blank("Native buses");
    SchematicSheet sheet = new SchematicSheet();
    sheet.id = "child";
    sheet.name = "Child";
    p.sheets.add(sheet);
    for (int side = 0; side < 2; side++) {
      String prefix = side == 0 ? "parent" : "child";
      String page = side == 0 ? "" : "child";
      Component c = new Component();
      c.id = prefix + "-component";
      c.reference = "R" + (side + 1);
      c.sheetId = page;
      c.sx = 30;
      c.sy = 30;
      c.x = 30;
      c.y = 30;
      p.components.add(c);
      SchematicBus b =
          BusTopology.alias(
              prefix + " bus",
              page,
              NetPort.LOCAL,
              Arrays.asList(
                  prefix.toUpperCase(Locale.ROOT) + "0", prefix.toUpperCase(Locale.ROOT) + "1"));
      b.id = prefix + "-bus";
      for (int i = 0; i < 2; i++) b.members.get(i).id = prefix + "-member-" + i;
      b.points.add(new Point(80, 20));
      b.points.add(new Point(80, 60));
      p.buses.add(b);
    }
    for (String id : Arrays.asList("node-a", "node-b")) {
      Junction j = new Junction();
      j.id = id;
      j.x = 65;
      j.y = 65;
      p.junctions.add(j);
    }
    if (bound) {
      BusBinding h = new BusBinding();
      h.id = "existing-binding";
      h.name = "EXISTING";
      h.parentBusId = "parent-bus";
      h.childBusId = "child-bus";
      h.pairs.add(new BusBinding.MemberPair("parent-member-0", "child-member-0"));
      h.pairs.add(new BusBinding.MemberPair("parent-member-1", "child-member-1"));
      p.busBindings.add(h);
      BusTap tap = new BusTap();
      tap.id = "existing-tap";
      tap.busId = "parent-bus";
      tap.memberId = "parent-member-0";
      tap.componentId = "parent-component";
      tap.pin = "1";
      tap.x = 80;
      tap.y = 20;
      p.busTaps.add(tap);
    }
    Connectivity.rebuild(p);
    return p;
  }

  private static final class RecordingHost implements SchematicController.Host {
    final EditorSession session;
    int edits, activations;
    String sheet = "";
    Exception error;

    RecordingHost(Project p) {
      session = new EditorSession(p);
    }

    public Project project() {
      return session.project();
    }

    public String sheetId() {
      return sheet;
    }

    public boolean edit(String label, Consumer<Project> change) {
      try {
        session.edit(label, change);
        edits++;
        return true;
      } catch (Exception e) {
        error(e);
        return false;
      }
    }

    public void activateSheet(String id) {
      sheet = id;
      activations++;
    }

    public void error(Exception e) {
      error = e;
    }
  }
}
