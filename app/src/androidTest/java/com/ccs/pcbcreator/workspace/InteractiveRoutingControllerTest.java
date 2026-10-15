package com.ccs.pcbcreator.workspace;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.RootMatchers.isPlatformPopup;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.ccs.pcbcreator.MainActivity;
import com.ccs.pcbcreator.core.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Native dialogs consume real off-thread router results and publish only through EditorSession. */
@RunWith(AndroidJUnit4.class)
public final class InteractiveRoutingControllerTest {
  @Test
  public void realAsyncPreviewCommitsOneEditAndUndoRedoRestoresPhysicalCopper() throws Exception {
    try (Host h = new Host(board(false));
        ActivityScenario<MainActivity> s = open()) {
      Project before = h.project();
      show(s, h, .3);
      preview();
      Job job = await(h, s);
      s.onActivity(
          a -> {
            assertTrue(job.workerWasOffMain);
            assertTrue(job.result.ready());
            assertEquals(0, h.session.historySize());
            assertNotNull(h.preview);
            assertEquals(1, h.preview.tracks.size());
            assertEquals(1, Connectivity.ratsnest(h.preview).size());
            assertTrue(ProjectContent.matches(before, h.project()));
          });
      apply();
      s.onActivity(
          a -> {
            assertEquals(1, h.applyCalls);
            assertEquals(1, h.session.historySize());
            assertEquals(1, h.project().tracks.size());
            assertEquals(job.request.trackId, h.project().tracks.get(0).id);
            assertNull(h.preview);
            assertNull(h.error);
            assertTrue(h.session.undo());
            assertTrue(ProjectContent.matches(before, h.project()));
            assertTrue(h.session.redo());
            assertEquals(1, h.project().tracks.size());
          });
    }
  }

  @Test
  public void changingWidthClearsReadyPreviewAndRequiresFreshEngineResult() throws Exception {
    try (Host h = new Host(board(false));
        ActivityScenario<MainActivity> s = open()) {
      show(s, h, .3);
      preview();
      await(h, s);
      width("0.4");
      onView(withText("Apply route")).inRoot(isDialog()).check(matches(not(isEnabled())));
      s.onActivity(
          a -> {
            assertNull(h.preview);
            assertEquals(0, h.applyCalls);
            assertEquals(0, h.session.historySize());
          });
      preview();
      Job j = await(h, s);
      apply();
      s.onActivity(
          a -> {
            assertEquals(.4, j.request.width, 1e-9);
            assertEquals(.4, h.project().tracks.get(0).width, 1e-9);
            assertEquals(1, h.session.historySize());
          });
    }
  }

  @Test
  public void allNativeOptionSelectionsInvalidatePreviewAndReachImmutableRequest()
      throws Exception {
    try (Host h = new Host(board(false));
        ActivityScenario<MainActivity> s = open()) {
      show(s, h, .3);
      preview();
      await(h, s);
      select("Route angles", "90°");
      onView(withText("Apply route")).inRoot(isDialog()).check(matches(not(isEnabled())));
      s.onActivity(a -> assertNull(h.preview));
      preview();
      await(h, s);
      select("First bend", "Horizontal first");
      onView(withText("Apply route")).inRoot(isDialog()).check(matches(not(isEnabled())));
      s.onActivity(a -> assertNull(h.preview));
      preview();
      await(h, s);
      select("Obstacle strategy", "Shove tracks");
      onView(withText("Apply route")).inRoot(isDialog()).check(matches(not(isEnabled())));
      s.onActivity(a -> assertNull(h.preview));
      preview();
      Job j = await(h, s);
      s.onActivity(
          a -> {
            assertEquals(RoutingRequest.Posture.NINETY, j.request.posture);
            assertEquals(RoutingRequest.Elbow.LAST, j.request.elbow);
            assertEquals(RoutingRequest.Mode.SHOVE, j.request.mode);
            assertNotNull(h.preview);
            assertEquals(0, h.applyCalls);
          });
      cancel();
      s.onActivity(
          a -> {
            assertNull(h.preview);
            assertEquals(0, h.session.historySize());
          });
    }
  }

  @Test
  public void ninetyHorizontalFirstUsesOrthogonalActualGeometry() throws Exception {
    try (Host h = new Host(board(false));
        ActivityScenario<MainActivity> s = open()) {
      Point begin = new Point(5, 10), end = new Point(25, 20);
      show(s, h, .3, begin, end, "");
      select("Route angles", "90°");
      select("First bend", "Horizontal first");
      preview();
      Job j = await(h, s);
      apply();
      s.onActivity(
          a -> {
            Track t = h.project().tracks.get(0);
            assertEquals(begin, t.points.get(0));
            assertEquals(end, t.points.get(t.points.size() - 1));
            for (int i = 1; i < t.points.size(); i++) {
              Point p = t.points.get(i - 1), q = t.points.get(i);
              assertTrue(p.x == q.x || p.y == q.y);
            }
            assertEquals(RoutingRequest.Posture.NINETY, j.request.posture);
            assertEquals(1, h.session.historySize());
          });
    }
  }

  @Test
  public void realShovePreservesForeignTrackIdWidthEndpointsAndPhysicalGroups() throws Exception {
    Project p = board(true);
    Track original = p.tracks.get(0).copy();
    Connectivity.PhysicalSnapshot before = physical(p);
    try (Host h = new Host(p);
        ActivityScenario<MainActivity> s = open()) {
      show(s, h, .3);
      select("Obstacle strategy", "Shove tracks");
      preview();
      Job j = await(h, s);
      s.onActivity(
          a -> {
            assertTrue(j.result.issues.toString(), j.result.ready());
            assertEquals(1, j.result.replacementTracks().size());
            assertEquals(0, h.session.historySize());
            physical(h.preview).requirePreserves(before);
          });
      apply();
      s.onActivity(
          a -> {
            Track displaced =
                h.project().tracks.stream().filter(t -> t.id.equals(original.id)).findFirst().get();
            assertEquals(original.net, displaced.net);
            assertEquals(original.width, displaced.width, 1e-9);
            assertEquals(original.points.get(0), displaced.points.get(0));
            assertEquals(
                original.points.get(original.points.size() - 1),
                displaced.points.get(displaced.points.size() - 1));
            assertNotEquals(original.points, displaced.points);
            physical(h.project()).requirePreserves(before);
            assertEquals(1, h.session.historySize());
            assertTrue(h.session.undo());
            assertTrue(ProjectContent.matches(p, h.project()));
          });
    }
  }

  @Test
  public void cancelSuppressesManuallyDeliveredRealLateReadyCallback() throws Exception {
    try (Host h = new Host(board(false));
        ActivityScenario<MainActivity> s = open()) {
      h.holdCallbacks = true;
      show(s, h, .3);
      preview();
      Job j = awaitEngine(h);
      assertTrue(j.result.ready());
      onView(withHint("Track width (mm)")).inRoot(isDialog()).check(matches(not(isEnabled())));
      onView(withText("Preview route")).inRoot(isDialog()).check(matches(not(isEnabled())));
      cancel();
      s.onActivity(
          a -> {
            assertEquals(1, h.cancelCalls);
            j.deliver();
            assertEquals(0, h.readyPreviews);
            assertNull(h.preview);
            assertEquals(0, h.applyCalls);
            assertEquals(0, h.session.historySize());
            assertNull(h.error);
          });
    }
  }

  @Test
  public void dismissingReadyPreviewNeverCreatesAnEdit() throws Exception {
    try (Host h = new Host(board(false));
        ActivityScenario<MainActivity> s = open()) {
      Project before = h.project();
      show(s, h, .3);
      preview();
      await(h, s);
      cancel();
      s.onActivity(
          a -> {
            assertEquals(1, h.readyPreviews);
            assertNull(h.preview);
            assertEquals(0, h.applyCalls);
            assertTrue(ProjectContent.matches(before, h.project()));
            assertEquals(0, h.session.historySize());
          });
    }
  }

  @Test
  public void staleRevisionCompletionNeverDisplaysOrCommitsProposal() throws Exception {
    try (Host h = new Host(board(false));
        ActivityScenario<MainActivity> s = open()) {
      h.holdCallbacks = true;
      show(s, h, .3);
      preview();
      Job j = awaitEngine(h);
      s.onActivity(
          a -> {
            h.revision++;
            j.deliver();
            assertEquals(0, h.readyPreviews);
            assertEquals(0, h.applyCalls);
            assertEquals(0, h.session.historySize());
            assertChangedError(h);
          });
      cancel();
    }
  }

  @Test
  public void sameRevisionChangedContentCompletionNeverDisplaysOrCommitsProposal()
      throws Exception {
    try (Host h = new Host(board(false));
        ActivityScenario<MainActivity> s = open()) {
      h.holdCallbacks = true;
      show(s, h, .3);
      preview();
      Job j = awaitEngine(h);
      s.onActivity(
          a -> {
            h.session.edit("External source edit", p -> p.boardWidth = 31);
            Project changed = h.project();
            j.deliver();
            assertEquals(0, h.readyPreviews);
            assertEquals(0, h.applyCalls);
            assertTrue(ProjectContent.matches(changed, h.project()));
            assertEquals(1, h.session.historySize());
            assertChangedError(h);
          });
      cancel();
    }
  }

  @Test
  public void staleRevisionApplyCannotPublishPreviouslyReadyGeometry() throws Exception {
    try (Host h = new Host(board(false));
        ActivityScenario<MainActivity> s = open()) {
      Project before = h.project();
      show(s, h, .3);
      preview();
      await(h, s);
      s.onActivity(a -> h.revision++);
      apply();
      s.onActivity(
          a -> {
            assertEquals(0, h.applyCalls);
            assertEquals(0, h.session.historySize());
            assertTrue(ProjectContent.matches(before, h.project()));
            assertChangedError(h);
          });
      cancel();
    }
  }

  @Test
  public void sameRevisionChangedSourceApplyCannotPublishPreviouslyReadyGeometry()
      throws Exception {
    try (Host h = new Host(board(false));
        ActivityScenario<MainActivity> s = open()) {
      show(s, h, .3);
      preview();
      await(h, s);
      s.onActivity(a -> h.session.edit("External geometry edit", p -> p.boardHeight = 31));
      Project changed = h.project();
      apply();
      s.onActivity(
          a -> {
            assertEquals(0, h.applyCalls);
            assertEquals(1, h.session.historySize());
            assertTrue(ProjectContent.matches(changed, h.project()));
            assertChangedError(h);
          });
      cancel();
    }
  }

  @Test
  public void rejectedBelowMinimumResultRetainsDraftForSuccessfulRepair() throws Exception {
    try (Host h = new Host(board(false));
        ActivityScenario<MainActivity> s = open()) {
      show(s, h, .05);
      preview();
      Job bad = await(h, s);
      assertEquals(RoutingResult.Status.INVALID, bad.result.status);
      onView(withHint("Track width (mm)")).inRoot(isDialog()).check(matches(withText("0.05")));
      onView(withText("Apply route")).inRoot(isDialog()).check(matches(not(isEnabled())));
      s.onActivity(
          a -> {
            assertNull(h.preview);
            assertEquals(0, h.session.historySize());
            assertEquals(0, h.applyCalls);
          });
      width("0.3");
      preview();
      Job good = await(h, s);
      apply();
      s.onActivity(
          a -> {
            assertTrue(good.result.ready());
            assertEquals(1, h.session.historySize());
            assertEquals(.3, h.project().tracks.get(0).width, 1e-9);
            assertNull(h.error);
          });
    }
  }

  @Test
  public void nonfiniteWidthRejectedBeforeWorkerRetainsRepairableNativeDraft() throws Exception {
    try (Host h = new Host(board(false));
        ActivityScenario<MainActivity> s = open()) {
      show(s, h, .3);
      width("NaN");
      preview();
      s.onActivity(
          a -> {
            assertNotNull(h.error);
            assertTrue(h.jobs.isEmpty());
            assertEquals(0, h.session.historySize());
            h.error = null;
          });
      onView(withHint("Track width (mm)")).inRoot(isDialog()).check(matches(withText("NaN")));
      width("0.3");
      preview();
      await(h, s);
      apply();
      s.onActivity(
          a -> {
            assertNull(h.error);
            assertEquals(1, h.session.historySize());
          });
    }
  }

  @Test
  public void selectedPhysicalPadIdentityReachesEngineAndIsNotInferredByProximity()
      throws Exception {
    Project p = board(false);
    String terminal =
        Connectivity.terminalKeyForPad(p, p.components.get(0).id, "1", new Point(5, 15), 0);
    try (Host h = new Host(p);
        ActivityScenario<MainActivity> s = open()) {
      show(s, h, .3, new Point(5, 15), new Point(25, 15), terminal);
      preview();
      Job j = await(h, s);
      s.onActivity(
          a -> {
            assertEquals(terminal, j.request.startTerminal);
            assertTrue(j.result.ready());
          });
      apply();
      s.onActivity(
          a -> {
            assertEquals(1, h.session.historySize());
            physical(h.project()).requirePreserves(physical(p));
          });
    }
  }

  private static ActivityScenario<MainActivity> open() throws Exception {
    ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class);
    long deadline = SystemClock.uptimeMillis() + 15000;
    boolean[] focus = {false};
    while (SystemClock.uptimeMillis() < deadline) {
      s.onActivity(a -> focus[0] = a.hasWindowFocus());
      if (focus[0]) return s;
      SystemClock.sleep(50);
    }
    s.close();
    throw new AssertionError("Native Activity did not gain window focus");
  }

  private static void show(ActivityScenario<MainActivity> s, Host h, double width) {
    show(s, h, width, new Point(5, 15), new Point(25, 15), "");
  }

  private static void show(
      ActivityScenario<MainActivity> s,
      Host h,
      double width,
      Point begin,
      Point end,
      String terminal) {
    s.onActivity(
        a -> new InteractiveRoutingController(a, h).show(begin, end, "A", 0, terminal, width, .5));
    onView(withHint("Track width (mm)"))
        .inRoot(isDialog()).check(matches(withText(Double.toString(width))));
  }

  private static void width(String value) {
    onView(withHint("Track width (mm)"))
        .inRoot(isDialog())
        .perform(scrollTo(), replaceText(value), closeSoftKeyboard());
  }

  private static void select(String description, String value) {
    onView(withContentDescription(description)).inRoot(isDialog()).perform(scrollTo(), click());
    onView(withText(value)).inRoot(isPlatformPopup()).perform(click());
  }

  private static void preview() {
    onView(withText("Preview route")).inRoot(isDialog()).perform(click());
  }

  private static void apply() {
    onView(withText("Apply route")).inRoot(isDialog()).perform(click());
  }

  private static void cancel() {
    onView(withText("Cancel")).inRoot(isDialog()).perform(click());
  }

  private static Job awaitEngine(Host h) throws Exception {
    assertFalse("Preview did not submit a worker; Host error: " + h.error, h.jobs.isEmpty());
    Job job = h.jobs.get(h.jobs.size() - 1);
    assertTrue("Actual router worker timed out", job.engineDone.await(20, TimeUnit.SECONDS));
    assertNotNull(job.result);
    return job;
  }

  private static Job await(Host h, ActivityScenario<MainActivity> s) throws Exception {
    Job job = awaitEngine(h);
    long deadline = SystemClock.uptimeMillis() + 15000;
    boolean[] delivered = {false};
    while (SystemClock.uptimeMillis() < deadline) {
      s.onActivity(a -> delivered[0] = job.delivered);
      if (delivered[0]) return job;
      SystemClock.sleep(20);
    }
    throw new AssertionError("Native router callback timed out");
  }

  private static void assertChangedError(Host h) {
    assertNotNull(h.error);
    assertTrue(h.error.getMessage(), h.error.getMessage().contains("Design changed"));
  }

  private static Connectivity.PhysicalSnapshot physical(Project p) {
    return Connectivity.physicalSnapshot(p, ZoneFiller.fill(p));
  }

  private static Project board(boolean barrier) {
    Project p = Project.blank("Native interactive routing");
    p.id = "native-routing-proof";
    p.boardWidth = p.boardHeight = 30;
    p.customParts.add(
        new Part(
            "custom_native_route",
            "Terminal",
            "Connector",
            "J",
            "",
            2,
            2,
            Arrays.asList(new Pin("1", "Terminal", "passive", 0, 0)),
            Arrays.asList(new Pad("1", 0, 0, 1, 1, .4, true))));
    pin(p, "A", 5, 15);
    pin(p, "A", 25, 15);
    pin(p, "B", 15, 5);
    pin(p, "B", 15, 25);
    Connectivity.rebuild(p);
    if (barrier) {
      Track tr = new Track();
      tr.id = "fixed-barrier";
      tr.net = "B";
      tr.width = .3;
      tr.points.add(new Point(15, 5));
      tr.points.add(new Point(15, 25));
      p.tracks.add(tr);
    }
    return p;
  }

  private static void pin(Project p, String net, double x, double y) {
    Component c = new Component();
    c.id = "terminal" + p.components.size();
    c.libraryId = "custom_native_route";
    c.reference = "J" + (p.components.size() + 1);
    c.sx = c.x = x;
    c.sy = c.y = y;
    p.components.add(c);
    NetPort label = new NetPort();
    label.id = "port" + p.ports.size();
    label.componentId = c.id;
    label.pin = "1";
    label.name = net;
    p.ports.add(label);
  }

  private static final class Job {
    final RoutingRequest request;
    final Consumer<RoutingResult> completed;
    final Consumer<Exception> failed;
    final CountDownLatch engineDone = new CountDownLatch(1);
    volatile RoutingResult result;
    volatile Exception failure;
    volatile boolean workerWasOffMain;
    boolean delivered;
    Future<?> future;

    Job(RoutingRequest request, Consumer<RoutingResult> completed, Consumer<Exception> failed) {
      this.request = request;
      this.completed = completed;
      this.failed = failed;
    }

    /**
     * Intentionally may deliver after cancellation: proves the controller independently rejects
     * lateness.
     */
    void deliver() {
      assertSame(Looper.getMainLooper(), Looper.myLooper());
      delivered = true;
      if (failure != null) failed.accept(failure);
      else completed.accept(result);
    }
  }

  private static final class Host implements InteractiveRoutingController.Host, AutoCloseable {
    final EditorSession session;
    final ExecutorService executor = Executors.newSingleThreadExecutor();
    final Handler main = new Handler(Looper.getMainLooper());
    final List<Job> jobs = new ArrayList<>();
    long revision;
    volatile boolean holdCallbacks;
    Exception error;
    Project preview;
    int readyPreviews, applyCalls, cancelCalls;

    Host(Project p) {
      session = new EditorSession(p);
    }

    public Project project() {
      return session.project();
    }

    public long revision() {
      return revision;
    }

    public Runnable solve(
        Project source,
        RoutingRequest request,
        Consumer<RoutingResult> completed,
        Consumer<Exception> failed) {
      assertSame(Looper.getMainLooper(), Looper.myLooper());
      Job j = new Job(request, completed, failed);
      jobs.add(j);
      j.future =
          executor.submit(
              () -> {
                j.workerWasOffMain = Looper.myLooper() != Looper.getMainLooper();
                try {
                  j.result = InteractiveRouter.route(source, request);
                } catch (Exception e) {
                  j.failure = e;
                } finally {
                  j.engineDone.countDown();
                }
                if (!holdCallbacks) main.post(j::deliver);
              });
      return () -> {
        assertSame(Looper.getMainLooper(), Looper.myLooper());
        cancelCalls++;
        j.future.cancel(true);
      };
    }

    public void preview(Project p) {
      assertSame(Looper.getMainLooper(), Looper.myLooper());
      preview = p == null ? null : p.copy();
      if (p != null) readyPreviews++;
    }

    public boolean apply(long expectedRevision, RoutingResult result) {
      applyCalls++;
      try {
        if (expectedRevision != revision) throw new IllegalArgumentException("Stale host revision");
        session.edit("Interactive route", result::applyTo);
        revision++;
        return true;
      } catch (Exception e) {
        error = e;
        return false;
      }
    }

    public void error(Exception e) {
      error = e;
    }

    public void close() {
      main.removeCallbacksAndMessages(null);
      executor.shutdownNow();
    }
  }
}
