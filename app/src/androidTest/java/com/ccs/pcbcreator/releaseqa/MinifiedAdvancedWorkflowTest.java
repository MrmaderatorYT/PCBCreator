package com.ccs.pcbcreator.releaseqa;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isEnabled;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withHint;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.CoreMatchers.anything;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.CoreMatchers.startsWith;
import static org.junit.Assert.*;

import android.app.Activity;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.espresso.action.GeneralClickAction;
import androidx.test.espresso.action.Press;
import androidx.test.espresso.action.Tap;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.hamcrest.Matcher;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Source-bound advanced release workflows: no app/core class, model, private field or reflection
 * dependency. Launch resolves the manifest launcher. All evidence comes from public native UI and
 * Android accessibility, so this exact test APK can run after the target's classes have been
 * renamed by R8.
 */
@RunWith(AndroidJUnit4.class)
public final class MinifiedAdvancedWorkflowTest {
  private static final String PACKAGE = "com.ccs.pcbcreator";
  private static final long TIMEOUT = 15000;
  private ActivityScenario<Activity> scenario;
  private final List<String> announcements = new CopyOnWriteArrayList<>();
  private boolean ukrainian;
  private int originalOrientation;

  @Before
  public void launchManifestActivityFromTheInstalledReleaseApk() {
    cancelStaleInjectedTouch();
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    assertEquals(PACKAGE, context.getPackageName());
    bindToFrozenRelease(context);
    assertEquals(
        "This suite requires a release target, not the debug app",
        0,
        context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE);
    ui().setOnAccessibilityEventListener(
            event -> {
              if (event.getEventType() == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED)
                for (CharSequence text : event.getText())
                  if (text != null) announcements.add(text.toString());
            });
    Intent launcher = context.getPackageManager().getLaunchIntentForPackage(PACKAGE);
    assertNotNull("A manifest launcher must survive R8", launcher);
    launcher.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
    scenario = ActivityScenario.launch(launcher);
    scenario.onActivity(
        activity -> {
          originalOrientation = activity.getRequestedOrientation();
          ukrainian =
              "uk"
                  .equals(
                      activity.getResources().getConfiguration().getLocales().get(0).getLanguage());
        });
    awaitAppFocus();
    await(() -> hasText(containsString(" mm · ")), "Loaded workspace status");
  }

  @After
  public void restoreActivityOrientationAndCloseOwnedWindows() {
    try {
      retainWindowEvidence("test-final-window");
    } finally {
      cancelStaleInjectedTouch();
      ui().setOnAccessibilityEventListener(null);
      if (documentsUiVisible(null)) back();
      if (scenario != null) {
        scenario.onActivity(activity -> activity.setRequestedOrientation(originalOrientation));
        scenario.close();
      }
      // Reordering keeps earlier picker activities in the same task. They are external windows;
      // dismiss them only while their own package is active, never Back the resumed app.
      SystemClock.sleep(250);
      for (int i = 0; i < 4 && documentsUiVisible(null); i++) back();
    }
  }

  private static final String VARIANT = "Release procurement";
  private static final String MPN = "QA-µΩ-42";
  private static final String CLASS = "Release fine";
  private static final String BEFORE_ZIP = "PCBCreator-minified-advanced-before.zip";
  private static final String AFTER_ZIP = "PCBCreator-minified-advanced-after.zip";
  private static final String TAG = "PCBCreatorReleaseQA";

  @Test
  public void fourLayerStackSelectionAndOneUndoSurviveRecreation() {
    demo();
    nominalFourLayerStack();
    layers(4, "In1.Cu · Inner 1");
    await(() -> hasText(containsString(" mm · In1.Cu")), "Selected inner copper layer");
    scenario.recreate();
    awaitAppFocus();
    await(() -> hasText(containsString(" mm · In1.Cu")), "Inner layer after recreation");
    layers(4, null);
    command("Undo", "Скасувати");
    layers(2, null);
    await(() -> hasText(containsString(" mm · F.Cu")), "Removed inner layer resets selection");
    command("Redo", "Повторити");
    layers(4, null);
    command("Physical layer stack", "Фізичний стек шарів");
    onView(withText("In1.Cu")).inRoot(isDialog()).perform(revealControl());
    onView(withText("In1.Cu")).inRoot(isDialog()).check(matches(isDisplayed()));
    onView(withText(t("Cancel", "Скасувати"))).inRoot(isDialog()).perform(click());
  }

  @Test
  public void namedNetClassAssignmentDeleteAndUndoRemainAtomic() {
    demo();
    createNetClass();
    assignment("Default", true);
    scenario.recreate();
    awaitAppFocus();
    assignment(CLASS, false);
    command("Net classes", "Класи мереж");
    onData(org.hamcrest.CoreMatchers.equalTo(CLASS))
        .inRoot(isDialog())
        .inAdapterView(isAssignableFrom(ListView.class))
        .perform(click());
    onData(
            org.hamcrest.CoreMatchers.equalTo(
                t(
                    "Delete and return assigned nets to Default",
                    "Видалити та повернути призначені мережі до Default")))
        .inRoot(isDialog())
        .inAdapterView(isAssignableFrom(ListView.class))
        .perform(click());
    onView(withText(t("Delete", "Видалити"))).inRoot(isDialog()).perform(click());
    assignment("Default", false);
    command("Undo", "Скасувати");
    assignment(CLASS, false);
    command("Net classes", "Класи мереж");
    onData(org.hamcrest.CoreMatchers.equalTo(CLASS))
        .inRoot(isDialog())
        .inAdapterView(isAssignableFrom(ListView.class))
        .check(matches(isDisplayed()));
    closeDialog();
  }

  @Test
  public void authoredProcurementDnpAndBaseInheritanceSurviveRecreation() {
    demo();
    createVariant();
    assertVariantAssembly();
    selectVariant(false);
    assertAssemblyRow("R1 · 1k · " + t("Fitted", "Монтується"));
    command("Bill of materials", "Перелік матеріалів");
    String base = text(containsString("References,"));
    assertFalse(
        "Base assembly must not inherit a variant procurement override", base.contains(MPN));
    assertEquals("1k", bomComponent(base, "R1").get("Value"));
    closeDialog();
    selectVariant(true);
    scenario.recreate();
    awaitAppFocus();
    assertVariantAssembly();
    componentCount(3);
  }

  @Test
  public void actualProviderZipSaveIndependentBytesAndAuthoredRestoreAreExact() throws Exception {
    demo();
    nominalFourLayerStack();
    createNetClass();
    assignment("Default", true);
    createVariant();
    assertVariantAssembly();
    SavedKiCadZipEvidence before = saveZipAndRead(BEFORE_ZIP);
    before.requireAuthoredDemo(VARIANT, MPN, CLASS);
    // A different bundled demo is authored through the public command. This proves that
    // subsequent visible variant data comes from the chosen file rather than retained state.
    demo();
    command("Assembly variants", "Варіанти складання");
    nativeRows(1);
    closeDialog();
    command("Restore KiCad project ZIP", "Відновити проєкт KiCad із ZIP");
    await(() -> documentsUiVisible(null), "Actual OPEN_DOCUMENT platform window");
    chooseDownloads();
    clickPickerFile(BEFORE_ZIP);
    await(
        () ->
            hasText(
                org.hamcrest.CoreMatchers.anyOf(
                    equal("Open restored project", "Відкрити відновлений проєкт"),
                    org.hamcrest.CoreMatchers.equalTo(
                        t("Open restored project", "Відкрити відновлений проєкт")
                            .toUpperCase(java.util.Locale.ROOT)))),
        "Verified bundle review before opening");
    String review =
        text(
            containsString(
                t(
                    "3 components · 1 assembly variants.",
                    "3 компонентів · 1 варіантів складання.")));
    assertTrue(
        review,
        review.contains(
            t("Complete unchanged bundle verified.", "Повний незмінений пакет перевірено.")));
    onView(withText(t("Open restored project", "Відкрити відновлений проєкт")))
        .inRoot(isDialog())
        .perform(click());
    awaitAppFocus();
    componentCount(3);
    layers(4, null);
    assignment(CLASS, false);
    selectVariant(true);
    assertVariantAssembly();
    scenario.recreate();
    awaitAppFocus();
    assertVariantAssembly();
    SavedKiCadZipEvidence after = saveZipAndRead(AFTER_ZIP);
    after.requireAuthoredDemo(VARIANT, MPN, CLASS);
    before.requireSameAuthoredObjectsAfterLocalRestore(after);
    android.util.Log.i(
        TAG,
        "SAF_ROUND_TRIP_PASS before="
            + before.zipSha256
            + " after="
            + after.zipSha256
            + " files="
            + before.names());
  }

  @Test
  public void publicFreeEndpointRoutePreviewsWithoutHistoryThenSavesOneUndoableEdit() {
    demo();
    onView(withText(t("Undo", "Скасувати")))
        .check(matches(org.hamcrest.CoreMatchers.not(isEnabled())));
    command("PCB document", "Документ PCB");
    command("Fit board / sheet", "Вписати плату / аркуш");
    command("Interactive copper route", "Інтерактивна мідна траса");
    awaitAppFocus();
    onView(withContentDescription(startsWith("PCB for LED current limiter")))
        .perform(fractionClick(.25f, .57f));
    await(() -> hasText(equal("Choose net", "Виберіть мережу")), "Explicit free-start net choice");
    onData(org.hamcrest.CoreMatchers.equalTo("GND"))
        .inRoot(isDialog())
        .inAdapterView(isAssignableFrom(ListView.class))
        .perform(click());
    awaitAppFocus();
    onView(withContentDescription(startsWith("PCB for LED current limiter")))
        .perform(fractionClick(.4f, .57f));
    await(
        () -> hasText(equal("Interactive route", "Інтерактивне трасування")),
        "Actual routing draft");
    onView(withHint(t("Track width (mm)", "Ширина доріжки (мм)")))
        .inRoot(isDialog())
        .check(
            (v, e) -> {
              if (e != null) throw e;
              double width =
                  Double.parseDouble(((EditText) v).getText().toString().replace(',', '.'));
              assertTrue(
                  "Initial width must be a finite numeric draft",
                  Double.isFinite(width) && width > 0);
            });
    onView(withContentDescription(t("Route angles", "Кути траси")))
        .inRoot(isDialog())
        .perform(revealControl(), click());
    onData(anything())
        .inRoot(androidx.test.espresso.matcher.RootMatchers.isPlatformPopup())
        .atPosition(1)
        .perform(click());
    previewRoute();
    historyState(false, false);
    input("Track width (mm)", "Ширина доріжки (мм)", "0.6");
    onView(withText(t("Apply route", "Зберегти трасу")))
        .inRoot(isDialog())
        .check(matches(org.hamcrest.CoreMatchers.not(isEnabled())));
    previewRoute();
    onView(withText(t("Apply route", "Зберегти трасу"))).inRoot(isDialog()).perform(click());
    awaitAppFocus();
    onView(withText(t("Undo", "Скасувати"))).check(matches(isEnabled()));
    scenario.recreate();
    awaitAppFocus();
    command("Undo", "Скасувати");
    onView(withText(t("Undo", "Скасувати")))
        .check(matches(org.hamcrest.CoreMatchers.not(isEnabled())));
    onView(withText(t("Redo", "Повторити"))).check(matches(isEnabled()));
    command("Redo", "Повторити");
    onView(withText(t("Undo", "Скасувати"))).check(matches(isEnabled()));
    componentCount(3);
  }

  private void nominalFourLayerStack() {
    command("Replace with nominal stack", "Замінити номінальним стеком");
    input("Even copper count (2..32)", "Парна кількість мідних шарів (2..32)", "4");
    input("Total thickness (mm)", "Загальна товщина (мм)", "1.8");
    onView(withText(t("Apply", "Застосувати"))).inRoot(isDialog()).perform(click());
    awaitAppFocus();
  }

  private void layers(int count, String select) {
    awaitAppFocus();
    onView(withText(t("Layers", "Шари"))).perform(revealControl(), click());
    nativeRows(count);
    if (select == null) closeDialog();
    else
      onData(org.hamcrest.CoreMatchers.equalTo(select))
          .inRoot(isDialog())
          .inAdapterView(isAssignableFrom(ListView.class))
          .perform(click());
    awaitAppFocus();
  }

  private static void nativeRows(int expected) {
    onView(isAssignableFrom(ListView.class))
        .inRoot(isDialog())
        .check(
            (v, e) -> {
              if (e != null) throw e;
              assertEquals(
                  "Public native row count", expected, ((ListView) v).getAdapter().getCount());
            });
  }

  private void createNetClass() {
    command("Net classes", "Класи мереж");
    onView(withText(t("Add class", "Додати клас"))).inRoot(isDialog()).perform(click());
    input("Class name", "Назва класу", CLASS);
    input("Minimum track (mm)", "Мінімальна доріжка (мм)", "0.35");
    input("Clearance (mm)", "Зазор (мм)", "0.3");
    onView(withText(t("Apply", "Застосувати"))).inRoot(isDialog()).perform(click());
    awaitAppFocus();
  }

  private void assignment(String expected, boolean assign) {
    command("Net classes", "Класи мереж");
    onView(withText(t("Assign nets", "Призначити мережі"))).inRoot(isDialog()).perform(click());
    String row = "GND · " + expected;
    onData(org.hamcrest.CoreMatchers.equalTo(row))
        .inRoot(isDialog())
        .inAdapterView(isAssignableFrom(ListView.class))
        .check(matches(isDisplayed()));
    if (!assign) {
      closeDialog();
      return;
    }
    onData(org.hamcrest.CoreMatchers.equalTo(row))
        .inRoot(isDialog())
        .inAdapterView(isAssignableFrom(ListView.class))
        .perform(click());
    onData(org.hamcrest.CoreMatchers.equalTo(CLASS))
        .inRoot(isDialog())
        .inAdapterView(isAssignableFrom(ListView.class))
        .perform(click());
    awaitAppFocus();
  }

  private void createVariant() {
    command("Assembly variants", "Варіанти складання");
    onView(withText(t("Add variant", "Додати варіант"))).inRoot(isDialog()).perform(click());
    input("Variant name", "Назва варіанта", VARIANT);
    input("Variant description", "Опис варіанта", "Україна · µΩ · exact provider round trip");
    onView(withText(t("Apply", "Застосувати"))).inRoot(isDialog()).perform(click());
    command("Assembly component data", "Дані компонента для складання");
    onData(startsWith("R1 · "))
        .inRoot(isDialog())
        .inAdapterView(isAssignableFrom(ListView.class))
        .perform(click());
    onView(withContentDescription(t("Fit choice", "Монтаж компонента")))
        .inRoot(isDialog())
        .perform(revealControl(), click());
    onData(org.hamcrest.CoreMatchers.equalTo("DNP"))
        .inRoot(androidx.test.espresso.matcher.RootMatchers.isPlatformPopup())
        .perform(click());
    overrideField("Value", "Номінал", "2k");
    overrideField("MPN", "Артикул виробника", MPN);
    onView(withText(t("Apply", "Застосувати"))).inRoot(isDialog()).perform(click());
    awaitAppFocus();
  }

  private void overrideField(String en, String uk, String value) {
    String description = t("Override " + en, "Перевизначити " + uk);
    onView(withContentDescription(description))
        .inRoot(isDialog())
        .perform(revealControl(), click());
    input(en, uk, value);
  }

  private void selectVariant(boolean variant) {
    command("Assembly variants", "Варіанти складання");
    onData(
            org.hamcrest.CoreMatchers.equalTo(
                variant ? VARIANT : t("Base assembly", "Базове складання")))
        .inRoot(isDialog())
        .inAdapterView(isAssignableFrom(ListView.class))
        .perform(click());
    awaitAppFocus();
  }

  private void assertAssemblyRow(String expected) {
    command("Assembly component data", "Дані компонента для складання");
    onData(org.hamcrest.CoreMatchers.equalTo(expected))
        .inRoot(isDialog())
        .inAdapterView(isAssignableFrom(ListView.class))
        .check(matches(isDisplayed()));
    closeDialog();
  }

  private void assertVariantAssembly() {
    assertAssemblyRow("R1 · 2k · DNP");
    command("Bill of materials", "Перелік матеріалів");
    String bom = text(containsString("References,"));
    java.util.Map<String, String> row = bomComponent(bom, "R1");
    assertEquals("2k", row.get("Value"));
    assertEquals(MPN, row.get("MPN"));
    assertEquals("DNP", row.get("Fit"));
    assertEquals(VARIANT, row.get("Variant"));
    closeDialog();
  }

  private void historyState(boolean canUndo, boolean canRedo) {
    scenario.onActivity(
        activity -> {
          android.view.ViewGroup root =
              (android.view.ViewGroup) activity.getWindow().getDecorView();
          assertButtonEnabled(root, t("Undo", "Скасувати"), canUndo);
          assertButtonEnabled(root, t("Redo", "Повторити"), canRedo);
        });
  }

  private static void assertButtonEnabled(View view, String label, boolean enabled) {
    View found = findButton(view, label);
    assertNotNull("Public toolbar button " + label, found);
    assertEquals("Public toolbar state " + label, enabled, found.isEnabled());
  }

  private static View findButton(View view, String label) {
    if (view instanceof android.widget.Button && label.contentEquals(((TextView) view).getText()))
      return view;
    if (view instanceof android.view.ViewGroup) {
      android.view.ViewGroup group = (android.view.ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = findButton(group.getChildAt(i), label);
        if (found != null) return found;
      }
    }
    return null;
  }

  /** Header-based CSV assertion tolerates new evidence columns and respects escaped quotes. */
  private static java.util.Map<String, String> bomComponent(String csv, String reference) {
    java.util.List<java.util.List<String>> records = new java.util.ArrayList<>();
    java.util.List<String> row = new java.util.ArrayList<>();
    StringBuilder field = new StringBuilder();
    boolean quoted = false;
    for (int i = 0; i < csv.length(); i++) {
      char c = csv.charAt(i);
      if (c == '"') {
        if (quoted && i + 1 < csv.length() && csv.charAt(i + 1) == '"') {
          field.append('"');
          i++;
        } else quoted = !quoted;
      } else if (!quoted && (c == ',' || c == '\r' || c == '\n')) {
        row.add(field.toString());
        field.setLength(0);
        if (c != ',') {
          records.add(row);
          row = new java.util.ArrayList<>();
          if (c == '\r' && i + 1 < csv.length() && csv.charAt(i + 1) == '\n') i++;
        }
      } else field.append(c);
    }
    assertFalse("Balanced CSV quoting", quoted);
    if (field.length() > 0 || !row.isEmpty()) {
      row.add(field.toString());
      records.add(row);
    }
    assertTrue("BOM must have header and rows", records.size() >= 2);
    java.util.List<String> header = records.get(0);
    assertEquals("Unique BOM columns", header.size(), new java.util.HashSet<>(header).size());
    int references = header.indexOf("References");
    assertTrue("Human-readable References column", references >= 0);
    java.util.Map<String, String> found = null;
    for (int i = 1; i < records.size(); i++) {
      row = records.get(i);
      assertEquals("CSV row width", header.size(), row.size());
      if (!reference.equals(row.get(references))) continue;
      assertNull("Unique demo reference row", found);
      found = new java.util.LinkedHashMap<>();
      for (int j = 0; j < header.size(); j++) found.put(header.get(j), row.get(j));
    }
    assertNotNull("BOM row " + reference, found);
    return found;
  }

  private void previewRoute() {
    onView(withText(t("Preview route", "Переглянути трасу"))).inRoot(isDialog()).perform(click());
    await(
        () -> hasText(startsWith(t("Checked preview · ", "Перевірений перегляд · "))),
        "Actual engine checked proposal");
    onView(withText(t("Apply route", "Зберегти трасу")))
        .inRoot(isDialog())
        .check(matches(isEnabled()));
  }

  /** A caller must name the frozen artifact; a passing older release cannot qualify these flows. */
  private static void bindToFrozenRelease(Context target) {
    try {
      String expected = InstrumentationRegistry.getArguments().getString("expected_release_sha256");
      assertNotNull(
          "Supply the frozen universal release APK SHA-256 using expected_release_sha256",
          expected);
      assertTrue("Expected release hash must be canonical", expected.matches("[0-9a-f]{64}"));
      byte[] bytes;
      try (java.io.InputStream input =
          new java.io.FileInputStream(target.getApplicationInfo().sourceDir)) {
        bytes = SavedKiCadZipEvidence.readBounded(input, 64 * 1024 * 1024);
      }
      String actual = SavedKiCadZipEvidence.sha256(bytes);
      assertEquals(
          "Installed public sourceDir bytes must match the frozen release artifact",
          expected,
          actual);
      android.util.Log.i(TAG, "BOUND_RELEASE_SHA256=" + actual + " bytes=" + bytes.length);
    } catch (Exception error) {
      throw new AssertionError("Cannot bind test to frozen release APK bytes", error);
    }
  }

  private SavedKiCadZipEvidence saveZipAndRead(String filename) throws Exception {
    String path = ownedDownloadPath(filename);
    // Keep previous test-owned provider bytes before replacing the fixed probe. A repair/rerun
    // must not silently discard the failed run's downloadable file.
    long priorSize = shellFileSize(path);
    if (priorSize > 0) {
      byte[] prior = shellBytes("cat " + path);
      writeProof(filename + ".previous-" + System.currentTimeMillis(), prior);
    }
    String remove = shellText("rm -f " + path).trim();
    assertEquals("Only the named test-owned Download probe may be replaced", "", remove);
    command("KiCad project ZIP", "Проєкт KiCad у ZIP");
    await(
        () -> documentsUiVisible("LED current limiter-kicad.zip"),
        "Actual CREATE_DOCUMENT filename/window");
    chooseDownloads();
    AccessibilityNodeInfo field =
        pickerNode(node -> "android.widget.EditText".contentEquals(node.getClassName()));
    assertNotNull("Observed system save filename field", field);
    try {
      android.os.Bundle arguments = new android.os.Bundle();
      arguments.putCharSequence(
          AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, filename);
      assertTrue(
          "Public filename ACTION_SET_TEXT",
          field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments));
    } finally {
      field.recycle();
    }
    await(() -> documentsUiVisible(filename), "Edited system filename visible");
    clickPicker(
        node -> node.isEnabled() && textIs(node, "Save", "SAVE", "Зберегти", "ЗБЕРЕГТИ"),
        "Enabled public Save control");
    await(() -> !documentsUiVisible(null), "Provider completed save and returned to app");
    awaitAppFocus();
    await(() -> shellFileSize(path) > 0, "Actual nonempty Download provider bytes");
    byte[] bytes = shellBytes("cat " + path);
    assertTrue(
        "ZIP local-header signature",
        bytes.length >= 4 && bytes[0] == 'P' && bytes[1] == 'K' && bytes[2] == 3 && bytes[3] == 4);
    java.io.File captured = writeProof(filename, bytes);
    SavedKiCadZipEvidence evidence = new SavedKiCadZipEvidence(captured, bytes);
    android.util.Log.i(
        TAG,
        "SAVED_PROVIDER_ZIP="
            + filename
            + " bytes="
            + bytes.length
            + " SHA256="
            + evidence.zipSha256
            + " files="
            + evidence.names());
    return evidence;
  }

  /** Navigate real platform roots by observed accessibility text/description, never coordinates. */
  private void chooseDownloads() {
    await(() -> documentsUiVisible(null), "DocumentsUI package is active before root navigation");
    clickPicker(
        node -> {
          CharSequence description = node.getContentDescription();
          if (description == null) return false;
          String text = description.toString().toLowerCase(java.util.Locale.ROOT);
          return text.equals("show roots")
              || text.equals("показати корені")
              || text.equals("показати місця")
              || text.equals("показати розташування");
        },
        "Observed platform Show roots control");
    await(
        () -> pickerHas(MinifiedAdvancedWorkflowTest::downloadsRootEntry),
        "Public Downloads entry inside the observed root drawer");
    clickPicker(MinifiedAdvancedWorkflowTest::downloadsRootEntry, "Public Downloads root entry");
    await(
        () ->
            documentsUiVisible(null)
                && !pickerHas(
                    node ->
                        "com.android.documentsui:id/roots_list"
                            .equals(node.getViewIdResourceName()))
                && pickerHas(node -> textIs(node, "Downloads", "Завантаження")),
        "Downloads directory window");
    try {
      ui().waitForIdle(300, TIMEOUT);
    } catch (java.util.concurrent.TimeoutException error) {
      retainWindowEvidence("downloads-not-idle");
      throw new AssertionError("System Downloads root did not settle", error);
    }
  }

  /** The observed DocumentsUI drawer entry is distinct from its same-named breadcrumb/title. */
  private static boolean downloadsRootEntry(AccessibilityNodeInfo node) {
    if (!textIs(node, "Downloads", "Завантаження")) return false;
    AccessibilityNodeInfo ancestor = node.getParent();
    try {
      for (int depth = 0; depth < 12 && ancestor != null; depth++) {
        if ("com.android.documentsui:id/roots_list".equals(ancestor.getViewIdResourceName()))
          return true;
        AccessibilityNodeInfo next = ancestor.getParent();
        ancestor.recycle();
        ancestor = next;
      }
      return false;
    } finally {
      if (ancestor != null) ancestor.recycle();
    }
  }

  private void clickPickerFile(String filename) {
    for (int page = 0; page < 8; page++) {
      if (pickerHas(node -> textIs(node, filename))) {
        clickPicker(node -> textIs(node, filename), "Actual saved file in platform picker");
        return;
      }
      AccessibilityNodeInfo scroll = pickerNode(AccessibilityNodeInfo::isScrollable);
      assertNotNull("Saved file not visible and picker has no public scrollable list", scroll);
      boolean moved;
      try {
        moved = scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
      } finally {
        scroll.recycle();
      }
      if (!moved) break;
      SystemClock.sleep(200);
    }
    retainWindowEvidence("saved-file-not-visible");
    fail("The saved test-owned ZIP is not visible in platform Downloads: " + filename);
  }

  private static boolean textIs(AccessibilityNodeInfo node, String... values) {
    if (!node.isVisibleToUser() || node.getText() == null) return false;
    for (String value : values) if (value.contentEquals(node.getText())) return true;
    return false;
  }

  private interface NodeCondition {
    boolean matches(AccessibilityNodeInfo node);
  }

  private static boolean pickerHas(NodeCondition condition) {
    AccessibilityNodeInfo node = pickerNode(condition);
    if (node == null) return false;
    node.recycle();
    return true;
  }

  private static AccessibilityNodeInfo pickerNode(NodeCondition condition) {
    AccessibilityNodeInfo root = ui().getRootInActiveWindow();
    if (root == null) return null;
    try {
      CharSequence packageName = root.getPackageName();
      if (packageName == null || !packageName.toString().endsWith("documentsui")) return null;
      return findNode(root, condition);
    } finally {
      root.recycle();
    }
  }

  private static AccessibilityNodeInfo findNode(
      AccessibilityNodeInfo root, NodeCondition condition) {
    if (root.isVisibleToUser() && condition.matches(root))
      return AccessibilityNodeInfo.obtain(root);
    for (int i = 0; i < root.getChildCount(); i++) {
      AccessibilityNodeInfo child = root.getChild(i);
      if (child == null) continue;
      try {
        AccessibilityNodeInfo found = findNode(child, condition);
        if (found != null) return found;
      } finally {
        child.recycle();
      }
    }
    return null;
  }

  private static void clickPicker(NodeCondition condition, String evidence) {
    await(() -> pickerHas(condition), evidence);
    AccessibilityNodeInfo node = pickerNode(condition);
    assertNotNull(evidence, node);
    try {
      for (int depth = 0; depth < 6; depth++) {
        if (node.isClickable() && node.isEnabled()) {
          assertTrue(
              evidence + " public ACTION_CLICK",
              node.performAction(AccessibilityNodeInfo.ACTION_CLICK));
          return;
        }
        AccessibilityNodeInfo parent = node.getParent();
        if (parent == null) break;
        node.recycle();
        node = parent;
      }
    } finally {
      node.recycle();
    }
    retainWindowEvidence("picker-control-not-clickable");
    fail("Observed platform node has no enabled clickable ancestor: " + evidence);
  }

  private static String ownedDownloadPath(String filename) {
    assertTrue(
        "Shell file access is confined to the two fixed test-owned probes",
        BEFORE_ZIP.equals(filename) || AFTER_ZIP.equals(filename));
    return "/sdcard/Download/" + filename;
  }

  private static long shellFileSize(String path) {
    try {
      String output = shellText("stat -c %s " + path).trim();
      return output.matches("[0-9]+") ? Long.parseLong(output) : -1;
    } catch (Exception error) {
      throw new AssertionError("Cannot inspect test-owned provider file", error);
    }
  }

  private static String shellText(String command) throws Exception {
    return new String(shellBytes(command), java.nio.charset.StandardCharsets.UTF_8);
  }

  private static byte[] shellBytes(String command) throws Exception {
    android.os.ParcelFileDescriptor descriptor = ui().executeShellCommand(command);
    assertNotNull("Public UiAutomation shell file stream", descriptor);
    try (java.io.InputStream input =
        new android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor)) {
      return SavedKiCadZipEvidence.readBounded(input, 32 * 1024 * 1024);
    }
  }

  private static java.io.File writeProof(String name, byte[] bytes) throws Exception {
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    java.io.File root =
        new java.io.File(context.getExternalFilesDir(null), "minified-advanced-proof");
    assertTrue("Create test-owned evidence directory", root.isDirectory() || root.mkdirs());
    java.io.File output = new java.io.File(root, System.currentTimeMillis() + "-" + name);
    try (java.io.OutputStream stream = new java.io.FileOutputStream(output)) {
      stream.write(bytes);
    }
    return output;
  }

  private static void retainWindowEvidence(String reason) {
    try {
      StringBuilder dump = new StringBuilder("Evidence: ").append(reason).append('\n');
      AccessibilityNodeInfo root = ui().getRootInActiveWindow();
      if (root == null) dump.append("No active accessibility window\n");
      else {
        try {
          dumpNode(root, 0, dump);
        } finally {
          root.recycle();
        }
      }
      java.io.File file =
          writeProof(
              "window-" + reason + ".txt",
              dump.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
      android.util.Log.e(TAG, "RETAINED_WINDOW=" + file + "\n" + dump);
    } catch (Exception error) {
      android.util.Log.e(TAG, "Could not retain window evidence", error);
    }
  }

  private static void dumpNode(AccessibilityNodeInfo node, int depth, StringBuilder out) {
    if (depth > 24 || out.length() > 128 * 1024) return;
    Rect bounds = new Rect();
    node.getBoundsInScreen(bounds);
    for (int i = 0; i < depth; i++) out.append("  ");
    out.append(node.getPackageName())
        .append(' ')
        .append(node.getClassName())
        .append(" text=")
        .append(node.getText())
        .append(" desc=")
        .append(node.getContentDescription())
        .append(" id=")
        .append(node.getViewIdResourceName())
        .append(" visible=")
        .append(node.isVisibleToUser())
        .append(" enabled=")
        .append(node.isEnabled())
        .append(" clickable=")
        .append(node.isClickable())
        .append(" scrollable=")
        .append(node.isScrollable())
        .append(" bounds=")
        .append(bounds)
        .append('\n');
    for (int i = 0; i < node.getChildCount(); i++) {
      AccessibilityNodeInfo child = node.getChild(i);
      if (child == null) continue;
      try {
        dumpNode(child, depth + 1, out);
      } finally {
        child.recycle();
      }
    }
  }

  private void demo() {
    command("LED demo project", "Демонстраційний проєкт LED");
    await(() -> hasText(startsWith("LED current limiter")), "Bundled demo title");
    componentCount(3);
  }

  private void componentCount(int expected) {
    command("Components / cross-probe", "Компоненти / перехресний вибір");
    onView(isAssignableFrom(ListView.class))
        .inRoot(isDialog())
        .check(
            (view, error) -> {
              if (error != null) throw error;
              assertEquals(
                  "Native component list", expected, ((ListView) view).getAdapter().getCount());
            });
    back();
    awaitAppFocus();
  }

  private void command(String en, String uk) {
    awaitAppFocus();
    onView(withText(t("Commands", "Команди"))).perform(revealControl(), click());
    input("Search commands", "Пошук команд", t(en, uk));
    onData(org.hamcrest.CoreMatchers.endsWith(" · " + t(en, uk)))
        .inRoot(isDialog())
        .inAdapterView(isAssignableFrom(ListView.class))
        .perform(click());
  }

  private void input(String en, String uk, String value) {
    onView(withHint(t(en, uk)))
        .inRoot(isDialog())
        .perform(revealInput(), replaceText(value), closeSoftKeyboard());
  }

  private void closeDialog() {
    onView(withText(t("Close", "Закрити"))).inRoot(isDialog()).perform(click());
  }

  private String t(String en, String uk) {
    return ukrainian ? uk : en;
  }

  private Matcher<String> equal(String en, String uk) {
    return org.hamcrest.CoreMatchers.equalTo(t(en, uk));
  }

  private static boolean hasText(Matcher<String> matcher) {
    AccessibilityNodeInfo root = ui().getRootInActiveWindow();
    if (root == null) return false;
    try {
      return nodeMatchesText(root, matcher);
    } finally {
      root.recycle();
    }
  }

  private static boolean nodeMatchesText(AccessibilityNodeInfo node, Matcher<String> matcher) {
    if (node.isVisibleToUser()
        && node.getText() != null
        && matcher.matches(node.getText().toString())) return true;
    for (int i = 0; i < node.getChildCount(); i++) {
      AccessibilityNodeInfo child = node.getChild(i);
      if (child == null) continue;
      try {
        if (nodeMatchesText(child, matcher)) return true;
      } finally {
        child.recycle();
      }
    }
    return false;
  }

  private static String text(Matcher<String> matcher) {
    String[] value = new String[1];
    onView(withText(matcher))
        .inRoot(isDialog())
        .check(
            (view, error) -> {
              if (error != null) throw error;
              value[0] = ((TextView) view).getText().toString();
            });
    return value[0];
  }

  private void awaitAppFocus() {
    await(
        () -> {
          boolean[] focused = new boolean[1];
          scenario.onActivity(
              activity -> focused[0] = activity.getWindow().getDecorView().hasWindowFocus());
          return focused[0];
        },
        "Launcher activity window focus");
    try {
      ui().waitForIdle(500, TIMEOUT);
    } catch (java.util.concurrent.TimeoutException interrupted) {
      throw new AssertionError("Native window accessibility did not settle", interrupted);
    }
  }

  private static ViewAction fractionClick(float x, float y) {
    return new GeneralClickAction(
        Tap.SINGLE,
        view -> {
          int[] position = new int[2];
          view.getLocationOnScreen(position);
          return new float[] {
            position[0] + view.getWidth() * x, position[1] + view.getHeight() * y
          };
        },
        Press.FINGER,
        0,
        0);
  }

  /** Works in both plain native dialogs and scrollable property forms without private view APIs. */
  private static ViewAction revealInput() {
    return reveal(EditText.class);
  }

  private static ViewAction revealControl() {
    return reveal(View.class);
  }

  private static ViewAction reveal(Class<? extends View> type) {
    return new ViewAction() {
      @Override
      public Matcher<View> getConstraints() {
        return isAssignableFrom(type);
      }

      @Override
      public String getDescription() {
        return "Reveal native input through its public parent scrolling API";
      }

      @Override
      public void perform(UiController controller, View view) {
        Rect rectangle = new Rect();
        view.getDrawingRect(rectangle);
        view.requestRectangleOnScreen(rectangle, true);
        controller.loopMainThreadUntilIdle();
      }
    };
  }

  private interface Condition {
    boolean ready();
  }

  private static void await(Condition condition, String evidence) {
    long deadline = SystemClock.uptimeMillis() + TIMEOUT;
    do {
      if (condition.ready()) return;
      SystemClock.sleep(100);
    } while (SystemClock.uptimeMillis() < deadline);
    retainWindowEvidence("timeout-" + evidence.replaceAll("[^A-Za-z0-9]", "-"));
    fail("Timed out waiting for UI evidence: " + evidence);
  }

  private static UiAutomation ui() {
    return InstrumentationRegistry.getInstrumentation().getUiAutomation();
  }

  /** A failed Espresso DOWN must not poison the next test's platform input stream. */
  private static void cancelStaleInjectedTouch() {
    long now = SystemClock.uptimeMillis();
    MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0, 0, 0);
    cancel.setSource(InputDevice.SOURCE_TOUCHSCREEN);
    try {
      ui().injectInputEvent(cancel, true);
    } finally {
      cancel.recycle();
    }
  }

  /** The platform DocumentsUI window and visible filename prove an actual SAF handoff. */
  private static boolean documentsUiVisible(String filename) {
    AccessibilityNodeInfo root = ui().getRootInActiveWindow();
    if (root == null) return false;
    try {
      CharSequence name = root.getPackageName();
      return name != null
          && name.toString().endsWith("documentsui")
          && (filename == null || nodeHasText(root, filename));
    } finally {
      root.recycle();
    }
  }

  private static boolean nodeHasText(AccessibilityNodeInfo node, String expected) {
    if (node.getText() != null && node.getText().toString().contains(expected)) return true;
    for (int i = 0; i < node.getChildCount(); i++) {
      AccessibilityNodeInfo child = node.getChild(i);
      if (child == null) continue;
      try {
        if (nodeHasText(child, expected)) return true;
      } finally {
        child.recycle();
      }
    }
    return false;
  }

  private static void back() {
    if (documentsUiVisible(null)) {
      // Espresso owns the app's view roots; the external picker needs a platform key event.
      for (int i = 0; i < 3 && documentsUiVisible(null); i++) {
        long down = SystemClock.uptimeMillis();
        int flags = KeyEvent.FLAG_FROM_SYSTEM | KeyEvent.FLAG_VIRTUAL_HARD_KEY;
        assertTrue(
            ui().injectInputEvent(
                    new KeyEvent(
                        down,
                        down,
                        KeyEvent.ACTION_DOWN,
                        KeyEvent.KEYCODE_BACK,
                        0,
                        0,
                        KeyCharacterMap.VIRTUAL_KEYBOARD,
                        0,
                        flags,
                        InputDevice.SOURCE_KEYBOARD),
                    true));
        assertTrue(
            ui().injectInputEvent(
                    new KeyEvent(
                        down,
                        SystemClock.uptimeMillis(),
                        KeyEvent.ACTION_UP,
                        KeyEvent.KEYCODE_BACK,
                        0,
                        0,
                        KeyCharacterMap.VIRTUAL_KEYBOARD,
                        0,
                        flags,
                        InputDevice.SOURCE_KEYBOARD),
                    true));
        SystemClock.sleep(250);
      }
      await(() -> !documentsUiVisible(null), "External picker dismissal, including its IME");
    } else androidx.test.espresso.Espresso.pressBackUnconditionally();
  }
}
