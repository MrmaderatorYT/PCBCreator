package com.ccs.pcbcreator;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;

import com.ccs.pcbcreator.core.*;
import com.ccs.pcbcreator.core.Point;
import com.ccs.pcbcreator.data.ProjectRepository;
import com.ccs.pcbcreator.data.ProjectStore;
import com.ccs.pcbcreator.ui.BoardCanvas;
import com.ccs.pcbcreator.ui.BoardPreview3D;
import com.ccs.pcbcreator.ui.LibraryEditorDialog;
import com.ccs.pcbcreator.ui.Ui;
import com.ccs.pcbcreator.ui.WaveformView;
import com.ccs.pcbcreator.workspace.AssemblyController;
import com.ccs.pcbcreator.workspace.BoardContourController;
import com.ccs.pcbcreator.workspace.BoardPolicyController;
import com.ccs.pcbcreator.workspace.BusController;
import com.ccs.pcbcreator.workspace.DifferentialRoutingController;
import com.ccs.pcbcreator.workspace.InteractiveRoutingController;
import com.ccs.pcbcreator.workspace.SchematicController;

import java.io.*;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.zip.*;

/**
 * Native workspace coordinator. Domain edits go through EditorSession; document IO stays off UI.
 */
public final class MainActivity extends Activity implements BoardCanvas.Listener {
    private static final int OPEN_PROJECT = 101,
            WRITE_DOCUMENT = 102,
            OPEN_PART = 103,
            OPEN_KICAD = 104,
            OPEN_KICAD_PROJECT = 105;
    private final ThreadPoolExecutor io =
            new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
    private final ThreadPoolExecutor calculations =
            new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1));
    private final ThreadLocal<Long> calculationTicket = new ThreadLocal<>();
    private Future<?> calculationTask;
    private long calculationGeneration;
    private boolean calculating;

    /**
     * One active fill and one replaceable queued revision; rapid edits cannot retain unbounded
     * boards.
     */
    private final ThreadPoolExecutor fillWorker =
            new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1));

    private Future<?> fillTask;
    private long fillGeneration;
    private ZoneFiller.FillResult latestFill;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Action> actions = new ArrayList<>();
    private final List<Point> draft = new ArrayList<>();
    private EditorSession session;
    private ProjectRepository repository;
    private ProjectStore storage;
    private NavigationRequest pendingNavigation;
    private BoardCanvas canvas;
    private BoardPreview3D preview;
    private FrameLayout document;
    private TextView title, status, assemblyStatus, hint;
    private Button undo, redo, sheetButton;
    private SchematicController schematicController;
    private BusController busController;
    private AssemblyController assemblyController;
    private InteractiveRoutingController interactiveRoutingController;
    private DifferentialRoutingController differentialRoutingController;
    private RouteAnchor interactiveStart;
    private long interactiveRevision;
    private String activeVariant = "";
    private BoardPolicyController boardPolicyController;
    private BoardContourController boardContourController;
    private String activeSheet = "";
    private SchematicTopology.Endpoint wireStart;
    private SharedPreferences preferences;
    private boolean schematic = true,
            destroyed,
            previewing,
            preparingExport,
            validatingCopper,
            writingExport;
    private String selected, tool = "select", placingPart, routeNet;
    private int activeLayer, labelLayer = 2;
    private double grid = 1, trackWidth = .3, viaDiameter = .7, viaDrill = .3;
    private long revision, draftGeneration;
    private File pendingExport;
    private final Runnable checkpoint = this::save;

    private static final class Action {
        final String group, label;
        final Runnable run;

        Action(String group, String label, Runnable run) {
            this.group = group;
            this.label = label;
            this.run = run;
        }
    }

    /**
     * Keeps document history through a configuration change without storing a large Binder bundle.
     */
    private static final class WorkspaceState {
        EditorSession session;
        boolean schematic;
        String selected;
        int layer;
        String sheetId;
        String variantId;
        long revision;
        NavigationRequest navigation;
    }

    /** Data-only navigation survives recreation while its source-save barrier completes. */
    private static final class NavigationRequest {
        final EditorSession source;
        final EditorSession.SavePoint sourcePoint, target;
        final String targetId, deleteId;
        final boolean pcbAfterOpen;
        CompletableFuture<Project> result;

        NavigationRequest(
                EditorSession source,
                EditorSession.SavePoint target,
                String targetId,
                String deleteId,
                boolean pcbAfterOpen) {
            this.source = source;
            sourcePoint = source.checkpoint();
            this.target = target;
            this.targetId = targetId;
            this.deleteId = deleteId;
            this.pcbAfterOpen = pcbAfterOpen;
        }
    }

    private static final class StorageStartup {
        final ProjectRepository repository;
        final Project project;

        StorageStartup(ProjectRepository repository, Project project) {
            this.repository = repository;
            this.project = project;
        }
    }

    private String t(String en, String uk) {
        return getResources().getConfiguration().getLocales().get(0).getLanguage().equals("uk")
                ? uk
                : en;
    }

    /** Native per-app locales on API 33+, with a scoped context fallback on API 24..32. */
    @Override
    protected void attachBaseContext(Context base) {
        if (Build.VERSION.SDK_INT < 33) {
            String language =
                    base.getSharedPreferences("workspace", MODE_PRIVATE).getString("language", "");
            if (!language.isEmpty()) {
                Configuration config = new Configuration(base.getResources().getConfiguration());
                config.setLocales(new LocaleList(Locale.forLanguageTag(language)));
                base = base.createConfigurationContext(config);
            }
        }
        super.attachBaseContext(base);
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        preferences = getSharedPreferences("workspace", MODE_PRIVATE);
        storage = ProjectStore.get(this);
        String exportPath = preferences.getString("pendingExport", null);
        if (exportPath != null && exportPath.matches("export-[A-Za-z0-9-]+\\.bin")) {
            File candidate = new File(new File(getFilesDir(), "prepared-exports"), exportPath);
            if (!candidate.isFile()) candidate = new File(getCacheDir(), exportPath);
            if (candidate.isFile()) pendingExport = candidate;
        }
        grid = preferences.getFloat("grid", 1);
        trackWidth = preferences.getFloat("trackWidth", .3f);
        viaDiameter = preferences.getFloat("viaDiameter", .7f);
        viaDrill = preferences.getFloat("viaDrill", .3f);
        SchematicController.Host schematicHost =
                new SchematicController.Host() {
                    @Override
                    public Project project() {
                        return session.project();
                    }

                    @Override
                    public String sheetId() {
                        return activeSheet;
                    }

                    @Override
                    public boolean edit(String label, Consumer<Project> mutation) {
                        return MainActivity.this.edit(label, mutation);
                    }

                    @Override
                    public void activateSheet(String id) {
                        MainActivity.this.activateSheet(id);
                    }

                    @Override
                    public void error(Exception error) {
                        MainActivity.this.error(error);
                    }
                };
        schematicController = new SchematicController(this, schematicHost);
        busController = new BusController(this, schematicHost);
        boardPolicyController =
                new BoardPolicyController(
                        this,
                        new BoardPolicyController.Host() {
                            @Override
                            public Project project() {
                                return session.project();
                            }

                            @Override
                            public long revision() {
                                return MainActivity.this.revision;
                            }

                            @Override
                            public boolean edit(String label, Consumer<Project> mutation) {
                                return MainActivity.this.edit(label, mutation);
                            }

                            @Override
                            public void error(Exception error) {
                                MainActivity.this.error(error);
                            }
                        });
        assemblyController =
                new AssemblyController(
                        this,
                        new AssemblyController.Host() {
                            @Override
                            public Project project() {
                                return session.project();
                            }

                            @Override
                            public long revision() {
                                return MainActivity.this.revision;
                            }

                            @Override
                            public String selectedVariant() {
                                return activeVariant;
                            }

                            @Override
                            public void selectVariant(String id) {
                                MainActivity.this.selectVariant(id);
                            }

                            @Override
                            public boolean edit(String label, Consumer<Project> mutation) {
                                return MainActivity.this.edit(label, mutation);
                            }

                            @Override
                            public void error(Exception e) {
                                MainActivity.this.error(e);
                            }
                        });
        interactiveRoutingController =
                new InteractiveRoutingController(
                        this,
                        new InteractiveRoutingController.Host() {
                            public Project project() {
                                return session.project();
                            }

                            public long revision() {
                                return MainActivity.this.revision;
                            }

                            public Runnable solve(
                                    Project source,
                                    RoutingRequest request,
                                    Consumer<RoutingResult> completed,
                                    Consumer<Exception> failed) {
                                if (calculating)
                                    throw new IllegalStateException(
                                            t(
                                                    "A calculation is running; retry the preview"
                                                            + " after it finishes.",
                                                    "Триває обчислення; повторіть перегляд після"
                                                            + " його завершення."));
                                executeAnalysis(
                                        () -> {
                                            try {
                                                RoutingResult result =
                                                        InteractiveRouter.route(source, request);
                                                post(() -> completed.accept(result));
                                            } catch (Exception error) {
                                                post(() -> failed.accept(error));
                                            }
                                        });
                                long ticket = calculationGeneration;
                                return () -> {
                                    if (calculating && ticket == calculationGeneration)
                                        cancelCalculation();
                                };
                            }

                            public void preview(Project proposal) {
                                displayRoutingPreview(proposal);
                            }

                            public boolean apply(long sourceRevision, RoutingResult result) {
                                if (revision != sourceRevision)
                                    throw new IllegalArgumentException(
                                            t(
                                                    "Routing preview is stale",
                                                    "Перегляд траси застарів"));
                                return edit(
                                        t("Interactive route", "Інтерактивне трасування"),
                                        result::applyTo);
                            }

                            public void error(Exception error) {
                                MainActivity.this.error(error);
                            }
                        });
        differentialRoutingController =
                new DifferentialRoutingController(
                        this,
                        new DifferentialRoutingController.Host() {
                            public Project project() {
                                return session.project();
                            }

                            public long revision() {
                                return MainActivity.this.revision;
                            }

                            public Runnable analyze(
                                    Supplier<DifferentialRoutingController.Outcome> work,
                                    Consumer<DifferentialRoutingController.Outcome> completed,
                                    Consumer<Exception> failed) {
                                if (calculating)
                                    throw new IllegalStateException(
                                            t(
                                                    "A calculation is running; retry after it"
                                                            + " finishes.",
                                                    "Триває обчислення; повторіть після його"
                                                            + " завершення."));
                                executeAnalysis(
                                        () -> {
                                            try {
                                                DifferentialRoutingController.Outcome result =
                                                        work.get();
                                                post(() -> completed.accept(result));
                                            } catch (Exception error) {
                                                post(() -> failed.accept(error));
                                            }
                                        });
                                long ticket = calculationGeneration;
                                return () -> {
                                    if (calculating && ticket == calculationGeneration)
                                        cancelCalculation();
                                };
                            }

                            public void preview(Project proposal) {
                                if (!destroyed) displayRoutingPreview(proposal);
                            }

                            public boolean apply(
                                    String label,
                                    long sourceRevision,
                                    Project source,
                                    Consumer<Project> mutation) {
                                if (revision != sourceRevision
                                        || !ProjectContent.matches(source, session.project()))
                                    throw new IllegalArgumentException(
                                            t(
                                                    "Pair/length preview is stale",
                                                    "Перегляд пари/довжини застарів"));
                                return edit(label, mutation);
                            }

                            public void error(Exception error) {
                                MainActivity.this.error(error);
                            }
                        });
        boardContourController =
                new BoardContourController(
                        this,
                        new BoardContourController.Host() {
                            @Override
                            public Project project() {
                                return session.project();
                            }

                            @Override
                            public long revision() {
                                return MainActivity.this.revision;
                            }

                            @Override
                            public void submit(
                                    String label,
                                    long sourceRevision,
                                    List<Point> outline,
                                    List<BoardCutout> cutouts,
                                    BooleanSupplier stillOpen,
                                    Consumer<Exception> completed) {
                                submitBoardContours(
                                        label,
                                        sourceRevision,
                                        outline,
                                        cutouts,
                                        stillOpen,
                                        completed);
                            }

                            @Override
                            public void error(Exception error) {
                                MainActivity.this.error(error);
                            }
                        });
        buildWorkspace();
        registerActions();
        WorkspaceState retained = (WorkspaceState) getLastNonConfigurationInstance();
        if (retained != null) {
            session = retained.session;
            revision = retained.revision;
            pendingNavigation = retained.navigation;
            retained.session = null;
            retained.navigation = null;
            storage.register(session);
            schematic = retained.schematic;
            selected = retained.selected;
            activeLayer = Layers.of(session.project()).active(retained.layer) ? retained.layer : 0;
            activeSheet = retained.sheetId == null ? "" : retained.sheetId;
            activeVariant = retained.variantId == null ? "" : retained.variantId;
            ensureActiveVariant(session.project());
            canvas.setProject(session.project());
            canvas.setSheet(activeSheet);
            canvas.setSchematic(schematic);
            canvas.setLayer(activeLayer);
            canvas.setSelected(selected);
            canvas.setRatsnest(preferences.getBoolean("ratsnest", true));
            refresh();
            queueFill(session.project());
            if (pendingNavigation != null) observeNavigation();
        }
        boolean restoring = retained != null;
        String last = preferences.getString("lastProject", null);
        try {
            observeStorage(
                    storage.submit(
                            repo ->
                                    new StorageStartup(
                                            repo,
                                            restoring
                                                    ? null
                                                    : last == null
                                                            ? Project.demo()
                                                            : repo.load(last))),
                    (activity, opened) -> {
                        activity.repository = opened.repository;
                        if (!restoring) activity.load(opened.project);
                        else if (activity.pendingNavigation == null) activity.scheduleSave();
                    },
                    (activity, failure) -> {
                        if (!activity.ready()) activity.load(Project.demo());
                        activity.error(failure);
                    });
        } catch (Exception failure) {
            if (!ready()) load(Project.demo());
            error(failure);
        }
    }

    private void buildWorkspace() {
        boolean compact = getResources().getConfiguration().screenHeightDp < 500;
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BACKGROUND);
        if (Build.VERSION.SDK_INT >= 30)
            root.setOnApplyWindowInsetsListener(
                    (v, insets) -> {
                        android.graphics.Insets bars =
                                insets.getInsets(
                                        WindowInsets.Type.systemBars()
                                                | WindowInsets.Type.displayCutout());
                        v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                        return insets;
                    });
        // API 24 supports the legacy inset values; API 30+ uses typed system insets.
        if (Build.VERSION.SDK_INT < 30)
            root.setOnApplyWindowInsetsListener(
                    (v, insets) -> {
                        v.setPadding(
                                insets.getSystemWindowInsetLeft(),
                                insets.getSystemWindowInsetTop(),
                                insets.getSystemWindowInsetRight(),
                                insets.getSystemWindowInsetBottom());
                        return insets;
                    });
        LinearLayout header = Ui.row(this);
        header.setBackgroundColor(Ui.PANEL);
        title = Ui.text(this, "PCBCreator", 18, Ui.TEXT);
        title.setId(R.id.workspace_title);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, Ui.dp(this, compact ? 48 : 56), 1));
        Ui.addButton(header, t("Commands", "Команди"), this::palette);
        root.addView(header);
        LinearLayout menus = Ui.row(this);
        for (String group :
                new String[] {
                    t("File", "Файл"),
                    t("Edit", "Редагування"),
                    t("Place", "Розмістити"),
                    t("Design", "Проєкт"),
                    t("View", "Вигляд"),
                    t("Export", "Експорт"),
                    t("Help", "Довідка")
                }) Ui.addButton(menus, group, () -> showGroup(group));
        if (!compact) root.addView(scrollRow(menus));
        LinearLayout tabs = Ui.row(this);
        Ui.addButton(tabs, t("Schematic", "Схема"), () -> mode(true));
        Ui.addButton(tabs, "PCB", () -> mode(false));
        Ui.addButton(tabs, "3D", this::show3D);
        Ui.addButton(tabs, t("Components", "Компоненти"), this::components);
        Ui.addButton(tabs, t("Nets", "Мережі"), this::nets);
        Ui.addButton(tabs, "ERC / DRC", this::check);
        if (!compact) root.addView(scrollRow(tabs));
        LinearLayout toolbar = Ui.row(this);
        if (compact) {
            Ui.addButton(toolbar, t("SCH", "Схема"), () -> mode(true));
            Ui.addButton(toolbar, "PCB", () -> mode(false));
            Ui.addButton(toolbar, "3D", this::show3D);
        }
        undo =
                Ui.button(
                        this,
                        t("Undo", "Скасувати"),
                        () -> {
                            if (history(false)) changed();
                        });
        toolbar.addView(undo);
        redo =
                Ui.button(
                        this,
                        t("Redo", "Повторити"),
                        () -> {
                            if (history(true)) changed();
                        });
        toolbar.addView(redo);
        Ui.addButton(toolbar, t("Select", "Вибір"), () -> changeTool("select"));
        Ui.addButton(toolbar, t("Pan", "Панорама"), () -> changeTool("pan"));
        Ui.addButton(toolbar, t("Library +", "Бібліотека +"), this::library);
        Ui.addButton(
                toolbar,
                t("Wire", "Провід"),
                () -> {
                    mode(true);
                    changeTool("wire");
                });
        Ui.addButton(
                toolbar,
                t("Route", "Трасування"),
                () -> {
                    mode(false);
                    changeTool("interactive-route");
                });
        Ui.addButton(toolbar, t("Finish", "Завершити"), this::finishRoute);
        Ui.addButton(toolbar, t("Properties", "Властивості"), () -> inspect(selected));
        Ui.addButton(toolbar, t("Fit", "Вписати"), () -> canvas.fit());
        sheetButton =
                Ui.button(
                        this,
                        t("Sheets", "Сторінки"),
                        () -> {
                            if (ready()) schematicController.showSheets();
                        });
        toolbar.addView(sheetButton);
        root.addView(scrollRow(toolbar));
        hint =
                Ui.text(
                        this,
                        t("Opening workspace…", "Відкриття робочого простору…"),
                        12,
                        Ui.ACCENT);
        if (compact) {
            hint.setSingleLine(true);
            hint.setEllipsize(android.text.TextUtils.TruncateAt.END);
            hint.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
        }
        root.addView(hint);
        document = new FrameLayout(this);
        canvas = new BoardCanvas(this);
        canvas.setId(R.id.pcb_canvas);
        canvas.setListener(this);
        canvas.setGrid(grid);
        document.addView(canvas, new FrameLayout.LayoutParams(-1, -1));
        root.addView(document, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout footer = Ui.row(this);
        footer.setBackgroundColor(Ui.PANEL);
        LinearLayout footerText = new LinearLayout(this);
        footerText.setOrientation(LinearLayout.VERTICAL);
        footerText.setGravity(Gravity.CENTER_VERTICAL);
        footerText.setMinimumHeight(Ui.dp(this, 48));
        status = Ui.text(this, "", 12, Ui.MUTED);
        status.setSingleLine(true);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        status.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), 0);
        assemblyStatus = Ui.text(this, "", 12, Ui.MUTED);
        assemblyStatus.setSingleLine(true);
        assemblyStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        assemblyStatus.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 4));
        footerText.addView(status);
        footerText.addView(assemblyStatus);
        footer.addView(footerText, new LinearLayout.LayoutParams(0, -2, 1));
        Ui.addButton(footer, "−", () -> canvas.zoomBy(.8f));
        Ui.addButton(footer, "+", () -> canvas.zoomBy(1.25f));
        Ui.addButton(footer, t("Layers", "Шари"), this::layers);
        root.addView(footer);
        setContentView(root);
    }

    private HorizontalScrollView scrollRow(LinearLayout row) {
        HorizontalScrollView s = new HorizontalScrollView(this);
        s.setHorizontalScrollBarEnabled(false);
        s.addView(row);
        return s;
    }

    private void action(String group, String name, Runnable run) {
        actions.add(new Action(group, name, run));
    }

    private void registerActions() {
        String file = t("File", "Файл"),
                edit = t("Edit", "Редагування"),
                place = t("Place", "Розмістити"),
                design = t("Design", "Проєкт"),
                view = t("View", "Вигляд"),
                export = t("Export", "Експорт"),
                help = t("Help", "Довідка");
        action(file, t("New project", "Новий проєкт"), this::newProject);
        action(file, t("Open local project", "Відкрити локальний проєкт"), this::openLocal);
        action(
                file,
                t("Import PCBCreator project", "Імпортувати проєкт PCBCreator"),
                this::openDocument);
        action(file, t("Import KiCad PCB", "Імпортувати PCB KiCad"), this::openKiCad);
        action(
                file,
                t("Restore KiCad project ZIP", "Відновити проєкт KiCad із ZIP"),
                this::openKiCadProject);
        action(file, t("Save", "Зберегти"), this::save);
        action(
                file,
                t("Save copy", "Зберегти копію"),
                () -> {
                    if (ready())
                        ask(
                                t("Copy name", "Назва копії"),
                                session.project().name + " copy",
                                name -> {
                                    Project p = session.project();
                                    p.id = UUID.randomUUID().toString();
                                    p.name = name;
                                    switchAfterSave(p);
                                });
                });
        action(
                file,
                t("Resume prepared export", "Продовжити підготовлений експорт"),
                this::resumeExport);
        action(
                file,
                t("Discard prepared export", "Прибрати підготовлений експорт"),
                this::clearExport);
        action(
                file,
                t("LED demo project", "Демонстраційний проєкт LED"),
                () -> switchAfterSave(Project.demo()));
        action(
                edit,
                t("Undo", "Скасувати"),
                () -> {
                    if (history(false)) changed();
                });
        action(
                edit,
                t("Redo", "Повторити"),
                () -> {
                    if (history(true)) changed();
                });
        action(
                edit,
                t("Selected object properties", "Властивості вибраного об'єкта"),
                () -> inspect(selected));
        action(edit, t("Delete selected", "Видалити вибране"), this::deleteSelected);
        action(edit, t("Rotate selected 90°", "Повернути вибране на 90°"), this::rotate);
        action(edit, t("Duplicate component", "Дублювати компонент"), this::duplicate);
        action(
                edit,
                t("Move schematic group to sheet", "Перенести групу схеми на сторінку"),
                () -> {
                    if (ready()) schematicController.moveSelection(selected);
                });
        action(place, t("Component library", "Бібліотека компонентів"), this::library);
        action(
                place,
                t("Create symbol and footprint", "Створити символ і корпус"),
                () -> libraryEditor(null, false));
        action(
                place,
                t("Import symbol and footprint", "Імпортувати символ і корпус"),
                this::importPart);
        action(
                place,
                t("Wire between pins", "Провід між виводами"),
                () -> {
                    mode(true);
                    changeTool("wire");
                });
        action(
                place,
                t("Explicit wire junction", "Явний вузол з'єднання"),
                () -> {
                    mode(true);
                    changeTool("junction");
                });
        action(
                place,
                t("Sheet-local net port", "Локальний порт сторінки"),
                () -> {
                    mode(true);
                    changeTool("local_port");
                });
        action(
                place,
                t("Schematic sheets", "Сторінки схем"),
                () -> schematicController.showSheets());
        action(
                place,
                t("Sheet interfaces", "Міжсторінкові порти"),
                () -> schematicController.showInterfaces());
        action(
                place,
                t("Named net / power port", "Названа мережа / порт живлення"),
                () -> {
                    mode(true);
                    changeTool("port");
                });
        action(
                place,
                t("Copper track", "Мідна доріжка"),
                () -> {
                    mode(false);
                    changeTool("route");
                });
        action(
                place,
                t("Interactive copper route", "Інтерактивна мідна траса"),
                () -> {
                    mode(false);
                    changeTool("interactive-route");
                });
        action(
                place,
                t("Copper pour polygon", "Полігон заливки міді"),
                () -> {
                    mode(false);
                    chooseNet(
                            net -> {
                                routeNet = net;
                                changeToolKeepNet("zone");
                            });
                });
        action(
                place,
                t("Through via", "Наскрізний перехід"),
                () -> {
                    mode(false);
                    chooseNet(
                            net -> {
                                routeNet = net;
                                changeToolKeepNet("via");
                            });
                });
        action(
                place,
                t("Mechanical mounting hole", "Механічний монтажний отвір"),
                () -> {
                    mode(false);
                    changeTool("hole");
                });
        action(
                place,
                t("Silkscreen text", "Текст шовкографії"),
                () -> {
                    mode(false);
                    new AlertDialog.Builder(this)
                            .setTitle(t("Silkscreen side", "Бік шовкографії"))
                            .setItems(
                                    new String[] {t("Top", "Верхній"), t("Bottom", "Нижній")},
                                    (dialog, side) -> {
                                        changeLayer(side);
                                        labelLayer = side + 2;
                                        changeTool("text");
                                    })
                            .setNegativeButton(t("Cancel", "Скасувати"), null)
                            .show();
                });
        action(
                design,
                t("Board size and design rules", "Розмір плати та правила"),
                this::boardSettings);

        action(
                design,
                t("Board outline", "Контур плати"),
                () -> {
                    if (ready()) {
                        mode(false);
                        boardContourController.showOutline();
                    }
                });
        action(
                design,
                t("Mechanical cutouts", "Механічні вирізи"),
                () -> {
                    if (ready()) {
                        mode(false);
                        boardContourController.showCutouts();
                    }
                });
        action(
                place,
                t("Schematic buses", "Шини схеми"),
                () -> {
                    if (ready()) {
                        mode(true);
                        busController.showBuses();
                    }
                });
        action(
                design,
                t("Physical layer stack", "Фізичний стек шарів"),
                () -> {
                    if (ready()) boardPolicyController.showStack();
                });
        action(
                design,
                t("Replace with nominal stack", "Замінити номінальним стеком"),
                () -> {
                    if (ready()) boardPolicyController.showNominalStack();
                });
        action(
                design,
                t("Net classes", "Класи мереж"),
                () -> {
                    if (ready()) boardPolicyController.showClasses();
                });
        action(
                design,
                t("Differential pairs", "Диференціальні пари"),
                () -> {
                    if (ready()) {
                        mode(false);
                        differentialRoutingController.show();
                    }
                });
        action(
                design,
                t("Track lengths and tuning", "Довжини та підбір доріжок"),
                () -> {
                    try {
                        if (ready()) {
                            mode(false);
                            Project p = session.project();
                            if (p.tracks.stream().anyMatch(track -> track.id.equals(selected)))
                                differentialRoutingController.showLength(selected);
                            else differentialRoutingController.showLengths();
                        }
                    } catch (Exception e) {
                        error(e);
                    }
                });
        action(design, t("Run ERC and DRC", "Запустити ERC та DRC"), this::check);
        action(
                place,
                t("Bus tap", "Відвід шини"),
                () -> {
                    if (ready()) {
                        mode(true);
                        changeTool("bus-tap");
                    }
                });
        action(design, t("Cancel calculation", "Скасувати обчислення"), this::cancelCalculation);
        action(
                design,
                t("Route remaining connections", "Розвести решту з'єднань"),
                this::autoRoute);
        action(
                design,
                t("DC circuit analysis", "Аналіз кола постійного струму"),
                () -> simulation(false));
        action(
                design,
                t("Transient circuit analysis", "Аналіз перехідних процесів"),
                () -> simulation(true));
        action(
                design,
                t("Components / cross-probe", "Компоненти / перехресний вибір"),
                this::components);
        action(design, t("Net connections", "З'єднання мереж"), this::nets);
        action(
                design,
                t("Assembly variants", "Варіанти складання"),
                () -> {
                    if (ready()) assemblyController.showVariants();
                });
        action(
                design,
                t("Assembly component data", "Дані компонента для складання"),
                () -> {
                    if (ready()) assemblyController.showComponents();
                });
        action(
                design,
                t("Bill of materials", "Перелік матеріалів"),
                () -> {
                    if (ready())
                        textDocument("BOM", AssemblyExporter.bom(session.project(), activeVariant));
                });
        action(view, t("Fit board / sheet", "Вписати плату / аркуш"), () -> canvas.fit());
        action(view, t("Schematic document", "Документ схеми"), () -> mode(true));
        action(view, t("PCB document", "Документ PCB"), () -> mode(false));
        action(view, t("3D board preview", "3D-перегляд плати"), this::show3D);
        action(
                view,
                t("Flip 3D board side", "Перевернути плату в 3D"),
                () -> {
                    show3D();
                    if (preview != null) preview.setBottom(!preview.isBottom());
                });
        action(
                view,
                t("Reset 3D view", "Скинути 3D-вигляд"),
                () -> {
                    show3D();
                    if (preview != null) preview.resetView();
                });
        action(view, t("Grid and track width", "Сітка та ширина доріжки"), this::editorSettings);
        action(view, t("Copper layers", "Мідні шари"), this::layers);
        action(view, t("Measure distance", "Виміряти відстань"), () -> changeTool("measure"));
        action(export, t("Project JSON", "Проєкт JSON"), this::exportProject);
        action(export, t("Manufacturing ZIP", "Виробничий ZIP"), this::exportManufacturing);
        action(export, t("Assembly ZIP", "Складання ZIP"), this::exportAssembly);
        action(export, t("KiCad project ZIP", "Проєкт KiCad у ZIP"), this::exportKiCadProject);
        action(
                export,
                t("Drawing SVG", "Креслення SVG"),
                () -> {
                    if (ready()) {
                        Project p = session.project();
                        boolean s = schematic;
                        produce(
                                p.name + (s ? "-schematic" : "-pcb") + ".svg",
                                "image/svg+xml",
                                () ->
                                        ManufacturingExporter.svg(p, s)
                                                .getBytes(StandardCharsets.UTF_8));
                    }
                });
        action(
                export,
                t("KiCad PCB", "PCB KiCad"),
                () -> {
                    if (ready()) {
                        Project p = session.project();
                        produce(
                                p.name + ".kicad_pcb",
                                "application/octet-stream",
                                () -> KiCadExporter.pcb(p).getBytes(StandardCharsets.UTF_8));
                    }
                });
        action(
                export,
                t("KiCad schematic", "Схема KiCad"),
                () -> {
                    if (ready()) {
                        Project p = session.project();
                        produce(
                                p.name + ".kicad_sch",
                                "application/octet-stream",
                                () -> KiCadExporter.schematic(p).getBytes(StandardCharsets.UTF_8));
                    }
                });
        action(
                export,
                t("Bill of materials CSV", "Перелік матеріалів CSV"),
                () -> {
                    if (ready()) {
                        Project p = session.project();
                        String variant = activeVariant;
                        produce(
                                p.name + "-bom.csv",
                                "text/csv",
                                () ->
                                        AssemblyExporter.bom(p, variant)
                                                .getBytes(StandardCharsets.UTF_8));
                    }
                });
        action(help, t("Getting started", "Початок роботи"), this::help);
        action(help, t("Application language", "Мова додатка"), this::language);
        action(help, t("Privacy and licenses", "Приватність та ліцензії"), this::privacy);
    }

    private void showGroup(String group) {
        List<Action> list = new ArrayList<>();
        for (Action a : actions) if (a.group.equals(group)) list.add(a);
        String[] labels = new String[list.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = list.get(i).label;
        new AlertDialog.Builder(this)
                .setTitle(group)
                .setItems(labels, (d, i) -> list.get(i).run.run())
                .show();
    }

    private void palette() {
        LinearLayout layout = Ui.column(this);
        EditText query = Ui.input(this, "", t("Search commands", "Пошук команд"));
        layout.addView(query);
        ListView list = new ListView(this);
        layout.addView(list, new LinearLayout.LayoutParams(-1, Ui.dp(this, 380)));
        List<Action> filtered = new ArrayList<>(actions);
        List<String> names = new ArrayList<>();
        for (Action a : filtered) names.add(a.group + " · " + a.label);
        ArrayAdapter<String> adapter =
                new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, names);
        list.setAdapter(adapter);
        AlertDialog dialog =
                new AlertDialog.Builder(this)
                        .setTitle(t("Command palette", "Палітра команд"))
                        .setView(layout)
                        .setNegativeButton(t("Close", "Закрити"), null)
                        .create();
        query.addTextChangedListener(
                new android.text.TextWatcher() {
                    public void beforeTextChanged(
                            CharSequence s, int start, int count, int after) {}

                    public void onTextChanged(CharSequence s, int start, int before, int count) {
                        filtered.clear();
                        adapter.clear();
                        String q = s.toString().toLowerCase(Locale.ROOT);
                        for (Action a : actions)
                            if ((a.group + " " + a.label).toLowerCase(Locale.ROOT).contains(q)) {
                                filtered.add(a);
                                adapter.add(a.group + " · " + a.label);
                            }
                        adapter.notifyDataSetChanged();
                    }

                    public void afterTextChanged(android.text.Editable e) {}
                });
        list.setOnItemClickListener(
                (p, v, i, id) -> {
                    dialog.dismiss();
                    filtered.get(i).run.run();
                });
        dialog.show();
    }

    private boolean ready() {
        return session != null;
    }

    private void load(Project p) {
        session = new EditorSession(p);
        storage.register(session);
        revision++;
        selected = null;
        draft.clear();
        wireStart = null;
        routeNet = null;
        if (!Layers.of(session.project()).active(activeLayer)) activeLayer = 0;
        activeSheet = preferences.getString("lastSheet", "");
        ensureActiveSheet(session.project());
        activeVariant = preferences.getString("assembly." + p.id, "");
        ensureActiveVariant(session.project());
        canvas.setProject(session.project());
        canvas.setSheet(activeSheet);
        canvas.setSelected(null);
        canvas.setPreview(draft, null);
        canvas.setRatsnest(preferences.getBoolean("ratsnest", true));
        mode(true);
        canvas.post(canvas::fit);
        queueFill(session.project());
        refresh();
        preferences.edit().putString("lastProject", p.id).apply();
        scheduleSave();
    }

    private void switchAfterSave(Project p) {
        switchAfterSave(p, false);
    }

    private void switchAfterSave(Project p, boolean pcbAfterOpen) {
        if (!ready()) {
            load(p);
            if (pcbAfterOpen) mode(false);
            return;
        }
        beginNavigation(new EditorSession(p).checkpoint(), null, null, pcbAfterOpen);
    }

    private void openLocalProject(String id) {
        if (ready() && session.project().id.equals(id)) {
            refresh();
            return;
        }
        beginNavigation(null, id, null);
    }

    private void beginNavigation(EditorSession.SavePoint target, String targetId, String deleteId) {
        beginNavigation(target, targetId, deleteId, false);
    }

    private void beginNavigation(
            EditorSession.SavePoint target,
            String targetId,
            String deleteId,
            boolean pcbAfterOpen) {
        if (!ready() || pendingNavigation != null) {
            toast(t("A project switch is pending", "Триває перемикання проєкту"));
            return;
        }
        NavigationRequest request =
                new NavigationRequest(session, target, targetId, deleteId, pcbAfterOpen);
        ProjectStore store = storage;
        pendingNavigation = request;
        handler.removeCallbacks(checkpoint);
        refresh();
        hint.setText(t("Saving before opening project…", "Збереження перед відкриттям проєкту…"));
        try {
            String requestedDelete = request.deleteId;
            String requestedId = request.targetId;
            request.result =
                    store.barrier(
                            request.sourcePoint,
                            target == null ? 0 : target.estimatedBytes(),
                            repo -> {
                                if (requestedDelete != null) {
                                    repo.delete(requestedDelete);
                                    store.deleted(requestedDelete);
                                }
                                return target == null ? repo.load(requestedId) : target.project();
                            });
            observeNavigation();
        } catch (Exception failure) {
            pendingNavigation = null;
            refresh();
            error(failure);
            scheduleSave();
        }
    }

    private void observeNavigation() {
        NavigationRequest request = pendingNavigation;
        if (request == null || request.result == null) return;
        WeakReference<NavigationRequest> navigation = new WeakReference<>(request);
        observeStorage(
                request.result,
                (activity, project) -> {
                    NavigationRequest current = navigation.get();
                    if (current == null
                            || activity.pendingNavigation != current
                            || activity.session != current.source) return;
                    activity.pendingNavigation = null;
                    activity.load(project);
                    if (current.pcbAfterOpen) {
                        activity.mode(false);
                        activity.canvas.fit();
                    }
                    if (current.deleteId != null) activity.openLocal();
                },
                (activity, failure) -> {
                    NavigationRequest current = navigation.get();
                    if (current == null
                            || activity.pendingNavigation != current
                            || activity.session != current.source) return;
                    activity.pendingNavigation = null;
                    activity.refresh();
                    activity.error(failure);
                    activity.scheduleSave();
                });
    }

    private void newProject() {
        ask(
                t("Project name", "Назва проєкту"),
                t("Untitled board", "Нова плата"),
                name -> switchAfterSave(Project.blank(name)));
    }

    private void openLocal() {
        if (!ready()) return;
        try {
            observeStorage(
                    storage.submit(ProjectRepository::listSummaries),
                    (activity, projects) -> {
                        if (projects.isEmpty()) {
                            activity.toast(
                                    activity.t(
                                            "No saved projects yet",
                                            "Збережених проєктів поки немає"));
                            return;
                        }
                        List<String> names = new ArrayList<>();
                        for (ProjectRepository.Summary summary : projects)
                            names.add(
                                    summary.name
                                            + " · "
                                            + summary.componentCount
                                            + " "
                                            + activity.t("parts", "компонентів"));
                        ListView list = new ListView(activity);
                        list.setAdapter(
                                new ArrayAdapter<>(
                                        activity, android.R.layout.simple_list_item_1, names));
                        AlertDialog dialog =
                                new AlertDialog.Builder(activity)
                                        .setTitle(
                                                activity.t(
                                                        "Projects · hold for options",
                                                        "Проєкти · утримуйте для дій"))
                                        .setView(list)
                                        .setNegativeButton(activity.t("Close", "Закрити"), null)
                                        .create();
                        list.setOnItemClickListener(
                                (parent, view, index, id) -> {
                                    String selectedId = projects.get(index).id;
                                    dialog.dismiss();
                                    activity.openLocalProject(selectedId);
                                });
                        list.setOnItemLongClickListener(
                                (parent, view, index, id) -> {
                                    ProjectRepository.Summary summary = projects.get(index);
                                    dialog.dismiss();
                                    activity.projectActions(summary);
                                    return true;
                                });
                        dialog.show();
                    });
        } catch (Exception failure) {
            error(failure);
        }
    }

    private void projectActions(ProjectRepository.Summary summary) {
        new AlertDialog.Builder(this)
                .setTitle(summary.name)
                .setItems(
                        new String[] {
                            t("Rename", "Перейменувати"), t("Delete project", "Видалити проєкт")
                        },
                        (d, index) -> {
                            if (index == 0)
                                ask(
                                        t("Project name", "Назва проєкту"),
                                        summary.name,
                                        name -> {
                                            if (ready()
                                                    && session.project().id.equals(summary.id)) {
                                                edit("Rename project", p -> p.name = name);
                                                return;
                                            }
                                            observeStorage(
                                                    storage.submit(
                                                            repo -> {
                                                                Project p = repo.load(summary.id);
                                                                p.name = name;
                                                                p.modified =
                                                                        System.currentTimeMillis();
                                                                repo.save(p);
                                                                return null;
                                                            }),
                                                    (activity, ignored) -> activity.openLocal());
                                        });
                            else
                                new AlertDialog.Builder(this)
                                        .setTitle(t("Delete project?", "Видалити проєкт?"))
                                        .setMessage(
                                                summary.name
                                                        + "\n\n"
                                                        + t(
                                                                "This removes the local project."
                                                                    + " Export a backup first if"
                                                                    + " you need to keep it.",
                                                                "Ця дія видаляє локальний проєкт."
                                                                    + " Якщо він потрібен, спочатку"
                                                                    + " експортуйте резервну"
                                                                    + " копію."))
                                        .setNegativeButton(t("Cancel", "Скасувати"), null)
                                        .setPositiveButton(
                                                t("Delete", "Видалити"),
                                                (confirm, button) -> {
                                                    if (ready()
                                                            && session.project()
                                                                    .id
                                                                    .equals(summary.id)) {
                                                        Project replacement =
                                                                Project.blank(
                                                                        t(
                                                                                "Untitled board",
                                                                                "Нова плата"));
                                                        beginNavigation(
                                                                new EditorSession(replacement)
                                                                        .checkpoint(),
                                                                null,
                                                                summary.id);
                                                    } else
                                                        try {
                                                            observeStorage(
                                                                    storage.delete(summary.id),
                                                                    (activity, ignored) ->
                                                                            activity.openLocal());
                                                        } catch (Exception failure) {
                                                            error(failure);
                                                        }
                                                })
                                        .show();
                        })
                .show();
    }

    private boolean edit(String label, Consumer<Project> mutation) {
        if (!ready()) return false;
        try {
            commitEdit(label, mutation);
            return true;
        } catch (Exception e) {
            error(e);
            return false;
        }
    }

    /** Dialogs use this throwing form so a rejected edit keeps their draft available. */
    private void commitEdit(String label, Consumer<Project> mutation) {
        if (!ready())
            throw new IllegalStateException(
                    t("Workspace is opening", "Робочий простір відкривається"));
        if (pendingNavigation != null)
            throw new IllegalStateException(
                    t("A project switch is pending", "Триває перемикання проєкту"));
        String previousSelection = selected;
        try {
            session.edit(label, mutation);
            changed();
        } catch (RuntimeException e) {
            selected = previousSelection;
            throw e;
        }
    }

    private void changed() {
        revision++;
        Project snapshot = session.project();
        ensureActiveSheet(snapshot);
        canvas.setProject(snapshot);
        canvas.setSheet(activeSheet);
        if (preview != null) preview.setProject(snapshot);
        queueFill(snapshot);
        refresh(snapshot);
        scheduleSave();
    }

    /**
     * Derived copper is never reused for a different revision, including undo and recreated
     * activities.
     */
    private void queueFill(Project snapshot) {
        long generation = ++fillGeneration, basedOn = revision;
        if (fillTask != null) fillTask.cancel(true);
        fillWorker.purge();
        latestFill = null;
        canvas.setZoneFill(null);
        if (preview != null) preview.setZoneFill(null);
        if (snapshot.zones.isEmpty()) return;
        fillTask =
                fillWorker.submit(
                        () -> {
                            ZoneFiller.FillResult result = ZoneFiller.fill(snapshot);
                            post(
                                    () -> {
                                        if (generation != fillGeneration || basedOn != revision)
                                            return;
                                        latestFill = result;
                                        canvas.setZoneFill(result);
                                        if (preview != null) preview.setZoneFill(result);
                                        if (!result.valid())
                                            hint.setText(
                                                    t(
                                                                    "Copper fill needs attention: ",
                                                                    "Потрібно виправити заливку"
                                                                            + " міді: ")
                                                            + result.issues.get(0).code);
                                    });
                        });
    }

    private void refresh() {
        if (!ready()) return;
        refresh(session.project());
    }

    /** Reuse an existing detached revision when updating every workspace label after an edit. */
    private void refresh(Project p) {
        if (!ready()) return;
        if (sheetButton != null)
            sheetButton.setText(
                    t("Sheet: ", "Сторінка: ") + schematicController.sheetName(p, activeSheet));
        ensureActiveVariant(p);
        Assembly.Snapshot assembly = Assembly.resolve(p, activeVariant);
        canvas.setAssembly(assembly);
        if (preview != null) preview.setAssembly(assembly);
        if (!Layers.of(p).active(activeLayer)) {
            activeLayer = 0;
            canvas.setLayer(activeLayer);
        }
        title.setText(p.name + (session.isDirty() ? " •" : ""));
        undo.setEnabled(pendingNavigation == null && session.canUndo());
        redo.setEnabled(pendingNavigation == null && session.canRedo());
        status.setText(
                String.format(
                        Locale.getDefault(),
                        "%s · %d %s · %.1f × %.1f mm · %s",
                        schematic ? t("SCH", "Схема") : "PCB",
                        schematic
                                ? p.components.stream()
                                        .filter(c -> c.sheetId.equals(activeSheet))
                                        .count()
                                : p.components.size(),
                        t("parts", "комп."),
                        p.boardWidth,
                        p.boardHeight,
                        Layers.nativeName(activeLayer)));
        assemblyStatus.setText(
                t("Assembly: ", "Складання: ")
                        + (activeVariant.isEmpty()
                                ? t("Base assembly", "Базове складання")
                                : assembly.variantName));
        hint.setText(toolHint());
    }

    private String toolHint() {
        switch (tool) {
            case "place":
                return t("Tap to place ", "Торкніться для розміщення ")
                        + session.project().part(placingPart).name;
            case "wire":
                return wireStart == null
                        ? t(
                                "Wire: tap the first pin or junction, then the destination",
                                "Провід: торкніться першого виводу або вузла, потім кінцевого")
                        : t(
                                "Tap the destination pin or junction",
                                "Торкніться кінцевого виводу або вузла");
            case "port":
                return t(
                        "Tap a pin and enter a net name. Identical names connect across the"
                                + " schematic.",
                        "Торкніться виводу та задайте назву мережі. Однакові назви з'єднуються на"
                                + " схемі.");
            case "interactive-route":
                return interactiveStart == null
                        ? t(
                                "Route: choose the start pad, via, track end or point",
                                "Трасування: виберіть початковий майданчик, перехід, кінець доріжки"
                                        + " або точку")
                        : t(
                                "Choose the destination; then preview angles and obstacle strategy",
                                "Виберіть кінець; потім перегляньте кути й спосіб обходу перешкод");
            case "route":
                return t(
                        "Route: tap a pad, add corners; Finish commits the track",
                        "Трасування: торкніться майданчика, додайте кути; «Завершити» зберігає"
                                + " доріжку");
            case "via":
                return t(
                                "Tap to place a through via on ",
                                "Торкніться для розміщення переходу мережі ")
                        + routeNet;
            case "hole":
                return t(
                        "Tap to place a non-plated 3.2 mm mounting hole",
                        "Торкніться для розміщення неплакірованого монтажного отвору 3,2 мм");
            case "zone":
                return t(
                        "Copper zone: tap polygon corners, then Finish. Choose a net and active"
                                + " copper layer.",
                        "Заливка міді: задайте вершини полігона й натисніть «Завершити»."
                                + " Використовується вибрана мережа та активний шар міді.");
            case "junction":
                return t(
                        "Tap a wire or crossing to create an explicit electrical junction. Empty"
                                + " space places a node for future wires.",
                        "Торкніться проводу або перетину, щоб створити явне з'єднання. У порожньому"
                                + " місці буде вузол для майбутніх проводів.");
            case "local_port":
                return t(
                        "Tap a pin or junction to place a net name local to this sheet.",
                        "Торкніться виводу або вузла для назви мережі в межах цієї сторінки.");
            case "text":
                return t(
                        "Tap a position for silkscreen text",
                        "Торкніться позиції тексту шовкографії");
            case "measure":
                return t(
                        "Tap two points to measure distance",
                        "Торкніться двох точок для вимірювання");
            case "pan":
                return t(
                        "Drag to pan; pinch to zoom",
                        "Перетягуйте для панорамування; зводьте пальці для масштабу");
            default:
                return t(
                        "Tap to select · drag to move · double tap for properties · pinch to zoom",
                        "Торкніться для вибору · перетягуйте для переміщення · подвійний дотик"
                                + " відкриває властивості");
        }
    }

    private void mode(boolean s) {
        schematic = s;
        previewing = false;
        canvas.setVisibility(View.VISIBLE);
        if (preview != null) preview.setVisibility(View.GONE);
        canvas.setSchematic(s);
        changeTool("select");
    }

    private void changeTool(String next) {
        draftGeneration++;
        wireStart = null;
        interactiveStart = null;
        draft.clear();
        routeNet = null;
        changeToolKeepNet(next);
    }

    private void changeToolKeepNet(String next) {
        tool = next;
        canvas.setTool(next);
        canvas.clearPreview();
        refresh();
    }

    @Override
    public void onTap(double x, double y) {
        if (!ready()) return;
        if (validatingCopper && (tool.equals("route") || tool.equals("via"))) return;
        if (tool.equals("place")) {
            Part part = session.project().part(placingPart);
            edit(
                    t("Place ", "Розмістити ") + part.name,
                    p -> {
                        Component c = new Component();
                        c.id = UUID.randomUUID().toString();
                        c.libraryId = part.id;
                        c.reference = p.nextReference(part.prefix);
                        c.value = part.defaultValue;
                        c.sheetId = activeSheet;
                        c.sx = schematic ? x : 20 + p.components.size() * 10;
                        c.sy = schematic ? y : 20;
                        c.x =
                                schematic
                                        ? Math.min(p.boardWidth - 10, 15 + p.components.size() * 10)
                                        : x;
                        c.y = schematic ? 20 : y;
                        p.components.add(c);
                        selected = c.id;
                    });
            canvas.setSelected(selected);
            return;
        }
        if (tool.equals("junction")) {
            placeJunction(new Point(x, y));
            return;
        }
        if (tool.equals("interactive-route")) {
            interactiveRouteTap(new Point(x, y));
            return;
        }
        if (tool.equals("route")) {
            routeTap(new Point(x, y));
            return;
        }
        if (tool.equals("zone")) {
            if (draft.size() >= 3
                    && draft.get(0).distance(new Point(x, y)) < Math.max(.01, grid / 2)) {
                finishZone();
                return;
            }
            if (draft.size() >= 1024) {
                toast(t("Maximum 1024 zone corners", "Максимум 1024 вершини полігона"));
                return;
            }
            draft.add(new Point(x, y));
            canvas.setPreview(draft, routeNet);
            return;
        }
        if (tool.equals("wire") && wireStart != null) {
            appendOrthogonal(draft, new Point(x, y));
            canvas.setPreview(draft, null);
            return;
        }
        if (tool.equals("via")) {
            Via via = new Via();
            via.diameter = viaDiameter;
            via.drill = viaDrill;
            via.net = routeNet;
            via.x = x;
            via.y = y;
            commitCopper(
                    t("Place via", "Розмістити перехід"),
                    Collections.emptyList(),
                    Collections.singletonList(via),
                    () -> {});
            return;
        }
        if (tool.equals("hole")) {
            Hole hole = new Hole();
            hole.x = x;
            hole.y = y;
            placeHole(hole);
            return;
        }
        if (tool.equals("text")) {
            ask(
                    t("Silkscreen text", "Текст шовкографії"),
                    "PCBCreator",
                    text ->
                            edit(
                                    t("Place text", "Розмістити текст"),
                                    p -> {
                                        Label l = new Label();
                                        l.id = UUID.randomUUID().toString();
                                        l.text = text;
                                        l.x = x;
                                        l.y = y;
                                        l.layer = labelLayer;
                                        p.labels.add(l);
                                    }));
            return;
        }
        if (tool.equals("measure")) {
            draft.add(new Point(x, y));
            canvas.setPreview(draft, null);
            if (draft.size() == 2) {
                double distance = draft.get(0).distance(draft.get(1));
                toast(
                        String.format(
                                Locale.getDefault(),
                                "%.3f mm · %.3f mil",
                                distance,
                                distance / 0.0254));
                draft.clear();
            }
            return;
        }
    }

    @Override
    public void onBus(String busId) {
        if (!ready()) return;
        if (tool.equals("bus-tap")) busController.createTap(busId);
        else busController.manage(busId);
    }

    @Override
    public void onSelect(String id) {
        selected = id;
        canvas.setSelected(id);
    }

    @Override
    public void onMove(String id, double x, double y) {
        edit(
                t("Move component", "Перемістити компонент"),
                p -> {
                    for (Junction junction : p.junctions)
                        if (junction.id.equals(id) && schematic) {
                            junction.x = x;
                            junction.y = y;
                        }
                    Component c = p.component(id);
                    if (c != null && !c.locked) {
                        if (schematic) {
                            c.sx = x;
                            c.sy = y;
                        } else {
                            c.x = x;
                            c.y = y;
                        }
                    }
                });
    }

    @Override
    public void onPin(String componentId, String pin) {
        handleTerminal(SchematicTopology.Endpoint.pin(componentId, pin));
    }

    @Override
    public void onJunction(String id) {
        handleTerminal(SchematicTopology.Endpoint.junction(id));
    }

    private void handleTerminal(SchematicTopology.Endpoint endpoint) {
        if (!ready()) return;
        Project snapshot = session.project();
        SchematicTopology.Index index = new SchematicTopology.Index(snapshot);
        if (!activeSheet.equals(index.sheet(endpoint))) return;
        if (tool.equals("port") || tool.equals("local_port")) {
            String sheet = activeSheet,
                    scope = tool.equals("local_port") ? NetPort.LOCAL : NetPort.GLOBAL;
            ask(
                    t("Net / power name", "Назва мережі / живлення"),
                    "GND",
                    name ->
                            commitEdit(
                                    t("Place net port", "Розмістити порт мережі"),
                                    p -> {
                                        NetPort port = new NetPort();
                                        port.sheetId = sheet;
                                        port.scope = scope;
                                        port.componentId = endpoint.componentId;
                                        port.pin = endpoint.pin;
                                        port.junctionId = endpoint.junctionId;
                                        port.name = name;
                                        p.ports.add(port);
                                    }));
            return;
        }
        if (!tool.equals("wire")) return;
        if (wireStart == null) {
            wireStart = endpoint;
            draft.add(index.position(endpoint));
            canvas.setPreview(draft, null);
            refresh();
            return;
        }
        if (wireStart.key().equals(endpoint.key())) {
            changeTool("wire");
            return;
        }
        SchematicTopology.Endpoint from = wireStart;
        String sheet = activeSheet;
        List<Point> vertices = new ArrayList<>(draft);
        appendOrthogonal(vertices, index.position(endpoint));
        if (edit(
                t("Connect schematic terminals", "З'єднати виводи схеми"),
                p -> {
                    Wire wire = new Wire();
                    wire.sheetId = sheet;
                    SchematicTopology.setStart(wire, from);
                    SchematicTopology.setEnd(wire, endpoint);
                    wire.points.addAll(vertices);
                    p.wires.add(wire);
                })) changeTool("wire");
    }

    private void placeJunction(Point position) {
        Project snapshot = session.project();
        List<String> wires = new ArrayList<>();
        SchematicTopology.Index index = new SchematicTopology.Index(snapshot);
        double tolerance = Math.min(1, Math.max(.01, grid * .51));
        for (Wire wire : snapshot.wires)
            if (wire.sheetId.equals(activeSheet)) {
                List<Point> points = index.points(wire);
                for (int i = 1; i < points.size(); i++)
                    if (Geometry.pointSegmentDistance(position, points.get(i - 1), points.get(i))
                            <= tolerance) {
                        wires.add(wire.id);
                        break;
                    }
            }
        String sheet = activeSheet;
        edit(
                t("Place explicit junction", "Розмістити явний вузол"),
                p -> {
                    Junction junction;
                    if (wires.isEmpty()) {
                        junction = new Junction();
                        junction.sheetId = sheet;
                        junction.x = position.x;
                        junction.y = position.y;
                        p.junctions.add(junction);
                    } else junction = SchematicTopology.joinWires(p, wires, position, tolerance);
                    selected = junction.id;
                });
        canvas.setSelected(selected);
    }

    private void ensureActiveSheet(Project project) {
        if (!activeSheet.isEmpty()
                && project.sheets.stream().noneMatch(sheet -> sheet.id.equals(activeSheet)))
            activeSheet = "";
    }

    private void activateSheet(String id) {
        if (!ready()) return;
        activeSheet = id;
        ensureActiveSheet(session.project());
        changeTool("select");
        canvas.setSheet(activeSheet);
        mode(true);
        preferences.edit().putString("lastSheet", activeSheet).apply();
        refresh();
    }

    private void appendOrthogonal(List<Point> points, Point target) {
        if (points.isEmpty()) {
            points.add(target);
            return;
        }
        Point previous = points.get(points.size() - 1);
        if (previous.distance(target) < 1e-8) return;
        if (Math.abs(previous.x - target.x) > 1e-8 && Math.abs(previous.y - target.y) > 1e-8)
            points.add(new Point(target.x, previous.y));
        points.add(target);
    }

    private Pin pin(Component c, String number) {
        for (Pin p : session.project().part(c.libraryId).pins)
            if (p.number.equals(number)) return p;
        throw new IllegalArgumentException("Unknown pin " + number);
    }

    private static final class RouteAnchor {
        final Point position;
        final String net, terminal;

        RouteAnchor(Point position, String net, String terminal) {
            this.position = position;
            this.net = net == null ? "" : net;
            this.terminal = terminal;
        }
    }

    /** Resolves only the winning terminal identity, keeping dense-footprint picking linear. */
    private final class AnchorSearch {
        final Point point;
        Point nearest;
        String net = "";
        Supplier<String> terminal;
        double distance = Double.POSITIVE_INFINITY;
        boolean ambiguous;

        AnchorSearch(Point point) {
            this.point = point;
        }

        void consider(Point position, String assignedNet, Supplier<String> identity) {
            String candidateNet = assignedNet == null ? "" : assignedNet;
            double d = position.distance(point);
            if (d < distance - 1e-8) {
                nearest = position;
                net = candidateNet;
                terminal = identity;
                distance = d;
                ambiguous = false;
            } else if (Math.abs(d - distance) <= 1e-8 && !net.equals(candidateNet))
                ambiguous = true;
        }

        RouteAnchor result() {
            if (ambiguous)
                throw new IllegalArgumentException(
                        t(
                                "Several nets share this endpoint; choose another point",
                                "У цій точці є кілька мереж; виберіть іншу точку"));
            return nearest == null
                    ? new RouteAnchor(point, "", "")
                    : new RouteAnchor(nearest, net, terminal.get());
        }
    }

    /** Never guess a physical pad index or attach through an opposite-side SMD pad. */
    private RouteAnchor routingAnchor(Project p, Point point) {
        AnchorSearch search = new AnchorSearch(point);
        int layer = activeLayer;
        for (Component c : p.components)
            for (Pad pad : p.part(c.libraryId).pads) {
                if (pad.drill <= 0 && (c.bottom ? 1 : 0) != layer) continue;
                Point centre = Geometry.padPosition(c, pad);
                if (centre.distance(point)
                        <= Math.max(grid, Math.max(pad.width, pad.height) / 2 + .4))
                    search.consider(
                            centre,
                            c.pinNets.get(pad.number),
                            () ->
                                    Connectivity.terminalKeyForPad(
                                            p, c.id, pad.number, centre, layer));
            }
        for (Via via : p.vias) {
            Point centre = new Point(via.x, via.y);
            if (centre.distance(point) <= Math.max(grid, via.diameter / 2 + .4))
                search.consider(centre, via.net, () -> Connectivity.viaTerminal(via.id));
        }
        for (Track track : p.tracks)
            if (track.layer == layer) {
                Point first = track.points.get(0), last = track.points.get(track.points.size() - 1);
                double tolerance = Math.max(grid, track.width / 2 + .4);
                if (first.distance(point) <= tolerance)
                    search.consider(
                            first, track.net, () -> Connectivity.trackTerminal(track.id, false));
                if (last.distance(point) <= tolerance)
                    search.consider(
                            last, track.net, () -> Connectivity.trackTerminal(track.id, true));
            }
        return search.result();
    }

    private void interactiveRouteTap(Point point) {
        if (calculating) {
            calculationBusy();
            return;
        }
        try {
            Project p = session.project();
            RouteAnchor target = routingAnchor(p, point);
            if (interactiveStart == null) {
                long sourceRevision = revision;
                int layer = activeLayer;
                Consumer<String> choose =
                        net -> {
                            if (revision != sourceRevision
                                    || activeLayer != layer
                                    || !tool.equals("interactive-route")) return;
                            interactiveStart =
                                    new RouteAnchor(
                                            target.position,
                                            net,
                                            target.net.isEmpty() ? "" : target.terminal);
                            interactiveRevision = revision;
                            routeNet = net;
                            draft.clear();
                            draft.add(target.position);
                            canvas.setPreview(draft, net);
                            refresh();
                        };
                if (target.net.isEmpty()) chooseNet(choose);
                else choose.accept(target.net);
                return;
            }
            if (interactiveRevision != revision) {
                changeTool("interactive-route");
                throw new IllegalArgumentException(
                        t(
                                "Design changed; choose the start again",
                                "Проєкт змінився; повторіть вибір початку"));
            }
            if (!target.net.isEmpty() && !target.net.equals(interactiveStart.net))
                throw new IllegalArgumentException(
                        t(
                                "Destination belongs to another net",
                                "Кінцева точка належить іншій мережі"));
            if (target.position.distance(interactiveStart.position) < 1e-8) return;
            RouteAnchor start = interactiveStart;
            interactiveStart = null;
            routeNet = null;
            draft.clear();
            canvas.clearPreview();
            refresh();
            double width = Math.max(trackWidth, NetRules.of(p).forNet(start.net).minTrack);
            interactiveRoutingController.show(
                    start.position,
                    target.position,
                    start.net,
                    activeLayer,
                    start.terminal,
                    width,
                    grid);
        } catch (Exception error) {
            error(error);
        }
    }

    private void displayRoutingPreview(Project proposal) {
        if (!ready()) return;
        Project displayed = proposal == null ? session.project() : proposal;
        canvas.setProject(displayed);
        canvas.setAssembly(Assembly.resolve(displayed, activeVariant));
        canvas.setSheet(activeSheet);
        canvas.setSelected(selected);
        queueFill(displayed);
    }

    private void routeTap(Point point) {
        draftGeneration++;
        Project snapshot = session.project();
        String hitNet = null;
        Point snapped = point;
        double best = Double.POSITIVE_INFINITY;
        // PTH pads attach on either layer; opposite-side SMD pads do not silently become vias.
        for (Component c : snapshot.components)
            for (Pad pad : snapshot.part(c.libraryId).pads) {
                if (pad.drill == 0 && (c.bottom ? 1 : 0) != activeLayer) continue;
                Point q = Geometry.padPosition(c, pad);
                double distance = q.distance(point);
                if (distance < best
                        && distance < Math.max(grid, Math.max(pad.width, pad.height) / 2 + .4)) {
                    best = distance;
                    snapped = q;
                    hitNet = c.pinNets.get(pad.number);
                }
            }
        for (Via via : snapshot.vias) {
            Point q = new Point(via.x, via.y);
            double distance = q.distance(point);
            if (distance < best && distance < Math.max(grid, via.diameter / 2 + .4)) {
                best = distance;
                snapped = q;
                hitNet = via.net;
            }
        }
        final Point target = snapped;
        if (draft.isEmpty()) {
            if (hitNet == null || hitNet.isEmpty()) {
                chooseNet(
                        net -> {
                            routeNet = net;
                            draft.add(target);
                            canvas.setPreview(draft, routeNet);
                        });
            } else {
                routeNet = hitNet;
                draft.add(target);
                canvas.setPreview(draft, routeNet);
            }
            return;
        }
        if (hitNet != null && !hitNet.isEmpty() && !hitNet.equals(routeNet)) {
            toast(t("Pad belongs to another net", "Майданчик належить іншій мережі"));
            return;
        }
        Point last = draft.get(draft.size() - 1);
        double dx = target.x - last.x, dy = target.y - last.y;
        if (Math.hypot(dx, dy) < .0001) return;
        // One 45 degree segment followed by an orthogonal segment.
        if (Math.abs(Math.abs(dx) - Math.abs(dy)) > .0001
                && Math.abs(dx) > .0001
                && Math.abs(dy) > .0001) {
            double m = Math.min(Math.abs(dx), Math.abs(dy));
            draft.add(new Point(last.x + Math.copySign(m, dx), last.y + Math.copySign(m, dy)));
        }
        draft.add(target);
        canvas.setPreview(draft, routeNet);
        if (hitNet != null && !hitNet.isEmpty()) finishRoute();
    }

    private Track draftTrack() {
        Track track = new Track();
        track.net = routeNet;
        track.layer = activeLayer;
        track.width = trackWidth;
        track.points.addAll(draft);
        return track;
    }

    private void finishRoute() {
        if (tool.equals("zone")) {
            finishZone();
            return;
        }
        if (!ready() || draft.size() < 2 || !tool.equals("route") || validatingCopper) return;
        commitCopper(
                t("Route track", "Прокласти доріжку"),
                Collections.singletonList(draftTrack()),
                Collections.emptyList(),
                () -> {
                    draft.clear();
                    routeNet = null;
                    canvas.clearPreview();
                });
    }

    private void finishZone() {
        if (!ready() || draft.size() < 3) {
            toast(
                    t(
                            "A zone needs at least three corners",
                            "Полігону потрібні щонайменше три вершини"));
            return;
        }
        List<Point> points = new ArrayList<>(draft);
        String net = routeNet;
        int layer = activeLayer;
        if (edit(
                t("Place copper zone", "Розмістити полігон міді"),
                p -> {
                    Zone zone = new Zone();
                    zone.net = net;
                    zone.layer = layer;
                    zone.points.addAll(points);
                    p.zones.add(zone);
                    selected = zone.id;
                })) {
            draft.clear();
            canvas.clearPreview();
            canvas.setSelected(selected);
        }
    }

    /**
     * Validate frozen candidate copper off the UI thread, then commit one revision-safe
     * transaction.
     */
    private void commitCopper(String label, List<Track> tracks, List<Via> vias, Runnable accepted) {
        if (validatingCopper || !ready()) return;
        if (calculating) {
            calculationBusy();
            return;
        }
        Project candidate = session.project();
        long basedOn = revision, gesture = draftGeneration;
        for (Track track : tracks) candidate.tracks.add(track.copy());
        for (Via via : vias) candidate.vias.add(via.copy());
        validatingCopper = true;
        hint.setText(t("Checking copper clearance…", "Перевірка зазорів міді…"));
        executeAnalysis(
                () -> {
                    try {
                        ZoneFiller.FillResult fill = ZoneFiller.fill(candidate);
                        List<Issue> issues = new ArrayList<>();
                        for (Track track : tracks)
                            issues.addAll(RoutingGuard.validateTrack(candidate, track, fill));
                        for (Via via : vias)
                            issues.addAll(RoutingGuard.validateVia(candidate, via, fill));
                        post(
                                () -> {
                                    validatingCopper = false;
                                    refresh();
                                    if (basedOn != revision) {
                                        toast(
                                                t(
                                                        "Design changed; finish the route again",
                                                        "Проєкт змінився; повторіть завершення"
                                                                + " траси"));
                                        return;
                                    }
                                    if (!issues.isEmpty()) {
                                        StringBuilder message = new StringBuilder();
                                        for (Issue issue : issues)
                                            message.append(issue.code)
                                                    .append(" · ")
                                                    .append(issue.message)
                                                    .append('\n');
                                        textDocument(
                                                t("Copper edit rejected", "Зміну міді відхилено"),
                                                message.toString());
                                        return;
                                    }
                                    if (edit(
                                                    label,
                                                    p -> {
                                                        for (Track track : tracks)
                                                            p.tracks.add(track.copy());
                                                        for (Via via : vias) p.vias.add(via.copy());
                                                    })
                                            && gesture == draftGeneration) {
                                        accepted.run();
                                        refresh();
                                    }
                                });
                    } catch (Exception e) {
                        post(
                                () -> {
                                    validatingCopper = false;
                                    refresh();
                                    error(e);
                                });
                    }
                });
    }

    /** A layer switch during routing adds a through via and preceding track atomically. */
    private void changeLayer(int next) {
        if (!ready()) return;
        Layers.of(session.project()).require(next);
        if (next == activeLayer || validatingCopper) return;
        if (tool.equals("interactive-route")) {
            interactiveStart = null;
            draft.clear();
            canvas.clearPreview();
        }
        if (tool.equals("route") && !draft.isEmpty()) {
            if (calculating) {
                calculationBusy();
                return;
            }
            Point at = draft.get(draft.size() - 1);
            Project snapshot = session.project();
            boolean plated = false;
            for (Component component : snapshot.components)
                for (Pad pad : snapshot.part(component.libraryId).pads)
                    if (pad.drill > 0
                            && routeNet.equals(component.pinNets.get(pad.number))
                            && Geometry.padPosition(component, pad).distance(at) < 1e-6)
                        plated = true;
            for (Via existing : snapshot.vias)
                if (routeNet.equals(existing.net)
                        && new Point(existing.x, existing.y).distance(at) < 1e-6) plated = true;
            Via via = new Via();
            via.net = routeNet;
            via.x = at.x;
            via.y = at.y;
            via.diameter = viaDiameter;
            via.drill = viaDrill;
            List<Track> tracks =
                    draft.size() > 1
                            ? Collections.singletonList(draftTrack())
                            : Collections.emptyList();
            Runnable accepted =
                    () -> {
                        activeLayer = next;
                        canvas.setLayer(next);
                        draft.clear();
                        draft.add(at);
                        canvas.setPreview(draft, routeNet);
                        draftGeneration++;
                        refresh();
                    };
            if (plated && tracks.isEmpty()) {
                accepted.run();
                return;
            }
            commitCopper(
                    t("Route layer transition", "Перехід траси між шарами"),
                    tracks,
                    plated ? Collections.emptyList() : Collections.singletonList(via),
                    accepted);
        } else {
            activeLayer = next;
            canvas.setLayer(next);
            refresh();
        }
    }

    private void placeHole(Hole hole) {
        if (calculating) {
            calculationBusy();
            return;
        }
        Project candidate = session.project();
        candidate.holes.add(hole.copy());
        long basedOn = revision;
        executeAnalysis(
                () -> {
                    try {
                        ZoneFiller.FillResult fill = ZoneFiller.fill(candidate);
                        List<Issue> issues = RoutingGuard.validateHole(candidate, hole, fill);
                        post(
                                () -> {
                                    if (basedOn != revision) {
                                        toast(
                                                t(
                                                        "Design changed; place the hole again",
                                                        "Проєкт змінився; повторіть розміщення"
                                                                + " отвору"));
                                        return;
                                    }
                                    try {
                                        requireCopper(issues);
                                        commitEdit(
                                                t(
                                                        "Place mounting hole",
                                                        "Розмістити монтажний отвір"),
                                                p -> p.holes.add(hole.copy()));
                                        selected = hole.id;
                                        canvas.setSelected(selected);
                                    } catch (Exception e) {
                                        error(e);
                                    }
                                });
                    } catch (Exception e) {
                        post(() -> error(e));
                    }
                });
    }

    @Override
    public void onInspect(String id) {
        inspect(id);
    }

    @Override
    public void onStatus(String text) {
        if (status != null) status.setText(text);
    }

    private void library() {
        if (!ready()) return;
        LinearLayout panel = Ui.column(this);
        EditText search =
                Ui.input(
                        this,
                        "",
                        t("Search components or footprints", "Пошук компонентів або корпусів"));
        panel.addView(search);
        ListView list = new ListView(this);
        panel.addView(list, new LinearLayout.LayoutParams(-1, Ui.dp(this, 400)));
        List<Part> parts = new ArrayList<>(session.project().allParts());
        ArrayAdapter<String> adapter =
                new ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
        for (Part p : parts) adapter.add(p.name + " · " + p.category);
        list.setAdapter(adapter);
        AlertDialog dialog =
                new AlertDialog.Builder(this)
                        .setTitle(t("Component library", "Бібліотека компонентів"))
                        .setView(panel)
                        .setNegativeButton(t("Close", "Закрити"), null)
                        .create();
        search.addTextChangedListener(
                new android.text.TextWatcher() {
                    public void beforeTextChanged(CharSequence s, int a, int c, int n) {}

                    public void afterTextChanged(android.text.Editable e) {}

                    public void onTextChanged(CharSequence s, int a, int b, int c) {
                        parts.clear();
                        parts.addAll(session.project().searchParts(s.toString()));
                        adapter.clear();
                        for (Part p : parts) adapter.add(p.name + " · " + p.category);
                    }
                });
        list.setOnItemClickListener(
                (p, v, i, id) -> {
                    placingPart = parts.get(i).id;
                    dialog.dismiss();
                    changeTool("place");
                });
        list.setOnItemLongClickListener(
                (p, v, i, id) -> {
                    Part part = parts.get(i);
                    dialog.dismiss();
                    partActions(part);
                    return true;
                });
        dialog.show();
    }

    private void components() {
        if (!ready()) return;
        Project snapshot = session.project();
        List<Component> parts = snapshot.components;
        String[] names = new String[parts.size()];
        for (int i = 0; i < names.length; i++) {
            Component c = parts.get(i);
            names[i] = c.reference + " · " + c.value + " · " + snapshot.part(c.libraryId).name;
        }
        new AlertDialog.Builder(this)
                .setTitle(
                        t(
                                "Components · select to inspect",
                                "Компоненти · виберіть для редагування"))
                .setItems(
                        names,
                        (d, i) -> {
                            Component c = parts.get(i);
                            selected = c.id;
                            canvas.setSelected(selected);
                            if (schematic && !activeSheet.equals(c.sheetId))
                                activateSheet(c.sheetId);
                            canvas.focus(schematic ? c.sx : c.x, schematic ? c.sy : c.y);
                            inspect(c.id);
                        })
                .show();
    }

    /**
     * User definitions live in the project aggregate and participate in undo and external backup.
     */
    private void libraryEditor(Part part, boolean editing) {
        if (!ready()) return;
        LibraryEditorDialog.show(
                this,
                part,
                editing,
                result ->
                        commitEdit(
                                t("Edit library component", "Редагувати бібліотечний компонент"),
                                p -> {
                                    p.customParts.removeIf(
                                            existing -> existing.id.equals(result.id));
                                    p.customParts.add(result);
                                }));
    }

    private void partActions(Part part) {
        boolean custom = part.id.startsWith("custom_");
        List<String> options = new ArrayList<>();
        options.add(t("Place component", "Розмістити компонент"));
        options.add(t("Clone and edit", "Клонувати й редагувати"));
        if (custom) {
            options.add(t("Edit definition", "Редагувати визначення"));
            options.add(t("Export definition", "Експортувати визначення"));
            options.add(t("Remove unused definition", "Прибрати невикористане визначення"));
        }
        new AlertDialog.Builder(this)
                .setTitle(part.name)
                .setItems(
                        options.toArray(new String[0]),
                        (d, i) -> {
                            if (i == 0) {
                                placingPart = part.id;
                                changeTool("place");
                            } else if (i == 1) libraryEditor(part, false);
                            else if (i == 2) libraryEditor(part, true);
                            else if (i == 3)
                                produce(
                                        part.name + ".pcbpart.json",
                                        "application/json",
                                        () ->
                                                PartCodec.encode(part)
                                                        .getBytes(StandardCharsets.UTF_8));
                            else {
                                for (Component c : session.project().components)
                                    if (c.libraryId.equals(part.id)) {
                                        toast(
                                                t(
                                                                "This definition is used by ",
                                                                "Це визначення використовує ")
                                                        + c.reference);
                                        return;
                                    }
                                edit(
                                        t(
                                                "Remove library definition",
                                                "Прибрати бібліотечне визначення"),
                                        p ->
                                                p.customParts.removeIf(
                                                        existing -> existing.id.equals(part.id)));
                            }
                        })
                .show();
    }

    private void importPart() {
        if (!ready()) return;
        startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .setType("*/*")
                        .addCategory(Intent.CATEGORY_OPENABLE),
                OPEN_PART);
    }

    private SortedSet<String> netNames() {
        SortedSet<String> names = new TreeSet<>();
        Project p = session.project();
        for (Component c : p.components) names.addAll(c.pinNets.values());
        for (Wire wire : p.wires) names.add(wire.net);
        for (Junction junction : p.junctions) names.add(junction.net);
        for (SchematicBus bus : p.buses) for (BusMember member : bus.members) names.add(member.net);
        names.remove("");
        return names;
    }

    private void nets() {
        if (!ready()) return;
        StringBuilder report = new StringBuilder();
        for (String net : netNames()) {
            report.append(net).append('\n');
            for (Component c : session.project().components)
                for (Map.Entry<String, String> entry : c.pinNets.entrySet())
                    if (net.equals(entry.getValue()))
                        report.append("  ")
                                .append(c.reference)
                                .append('.')
                                .append(entry.getKey())
                                .append('\n');
            report.append('\n');
        }
        textDocument(t("Net connections", "З'єднання мереж"), report.toString());
    }

    private void chooseNet(Consumer<String> picked) {
        List<String> names = new ArrayList<>(netNames());
        if (names.isEmpty()) {
            toast(t("Connect schematic pins first", "Спочатку з'єднайте виводи на схемі"));
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(t("Choose net", "Виберіть мережу"))
                .setItems(names.toArray(new String[0]), (d, i) -> picked.accept(names.get(i)))
                .show();
    }

    private void inspect(String id) {
        if (!ready()) return;
        Project snapshot = session.project();
        for (SchematicBus bus : snapshot.buses)
            if (bus.id.equals(id)) {
                busController.manage(id);
                return;
            }
        for (BusTap tap : snapshot.busTaps)
            if (tap.id.equals(id)) {
                busController.manage(tap.busId);
                return;
            }
        Component c = snapshot.component(id);
        if (c != null) {
            inspectComponent(c);
            return;
        }
        for (Track track : snapshot.tracks)
            if (track.id.equals(id)) {
                inspectTrack(track);
                return;
            }
        for (Wire wire : snapshot.wires)
            if (wire.id.equals(id)) {
                ask(
                        t("Net name", "Назва мережі"),
                        wireInspectorName(snapshot, wire),
                        name ->
                                commitEdit(
                                        "Rename net",
                                        p -> Connectivity.renameWireNet(p, wire.id, name)));
                return;
            }
        for (NetPort port : snapshot.ports)
            if (port.id.equals(id)) {
                ask(
                        t("Net / power name", "Назва мережі / живлення"),
                        port.name,
                        name ->
                                commitEdit(
                                        "Rename net",
                                        p -> Connectivity.renamePortNet(p, port.id, name)));
                return;
            }
        for (Junction junction : snapshot.junctions)
            if (junction.id.equals(id)) {
                inspectJunction(junction);
                return;
            }
        for (Via via : snapshot.vias)
            if (via.id.equals(id)) {
                inspectVia(via);
                return;
            }
        for (Label label : snapshot.labels)
            if (label.id.equals(id)) {
                inspectLabel(label);
                return;
            }
        for (Hole hole : snapshot.holes)
            if (hole.id.equals(id)) {
                inspectHole(hole);
                return;
            }
        for (Zone zone : snapshot.zones)
            if (zone.id.equals(id)) {
                inspectZone(zone);
                return;
            }
        toast(
                t(
                        "Select a component, wire, track, via or text first",
                        "Спочатку виберіть компонент, провід, доріжку, перехід або текст"));
    }

    /** Show a local owner label instead of its opaque physical net digest in an editable field. */
    private String wireInspectorName(Project project, Wire wire) {
        if (!wire.net.startsWith("N$L")) return wire.net;
        Map<String, String> terminalNets = new HashMap<>();
        for (Component component : project.components)
            for (Map.Entry<String, String> pin : component.pinNets.entrySet())
                terminalNets.put(
                        SchematicTopology.Endpoint.pin(component.id, pin.getKey()).key(),
                        pin.getValue());
        for (Junction node : project.junctions)
            terminalNets.put(SchematicTopology.Endpoint.junction(node.id).key(), node.net);
        for (NetPort port : project.ports)
            if (NetPort.LOCAL.equals(port.scope)
                    && wire.sheetId.equals(port.sheetId)
                    && wire.net.equals(terminalNets.get(SchematicTopology.terminal(port).key())))
                return port.name;
        return wire.net;
    }

    private void inspectJunction(Junction junction) {
        LinearLayout form = Ui.column(this);
        Map<String, EditText> fields = new LinkedHashMap<>();
        field(form, fields, "X (mm)", "" + junction.x);
        field(form, fields, "Y (mm)", "" + junction.y);
        form.addView(
                Ui.text(
                        this,
                        t("Resolved net: ", "Визначена мережа: ") + junction.net,
                        14,
                        Ui.MUTED));
        propertyDialog(
                t("Junction properties", "Властивості вузла"),
                form,
                () -> {
                    double x = finite(value(fields, "X (mm)")), y = finite(value(fields, "Y (mm)"));
                    commitEdit(
                            t("Move schematic junction", "Перемістити вузол схеми"),
                            p -> {
                                for (Junction node : p.junctions)
                                    if (node.id.equals(junction.id)) {
                                        node.x = x;
                                        node.y = y;
                                    }
                            });
                });
    }

    /** Copper IDs follow physical order; silk label IDs belong to a separate namespace. */
    private final class CopperLayerChoice {
        final List<Integer> order;
        final Spinner selector;

        CopperLayerChoice(List<Integer> order, Spinner selector) {
            this.order = order;
            this.selector = selector;
        }

        int selected() {
            int id = order.get(selector.getSelectedItemPosition());
            Layers.of(session.project()).require(id);
            return id;
        }
    }

    private CopperLayerChoice copperLayerChoice(LinearLayout form, int selected) {
        Project p = session.project();
        List<Integer> order = Layers.of(p).physicalOrder;
        String[] labels = new String[order.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = Layers.nativeName(order.get(i));
        form.addView(Ui.text(this, t("Copper layer", "Мідний шар"), 13, Ui.MUTED));
        Spinner picker = new Spinner(this);
        picker.setContentDescription(t("Copper layer", "Мідний шар"));
        picker.setAdapter(
                new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
        picker.setSelection(order.indexOf(selected));
        form.addView(picker);
        return new CopperLayerChoice(order, picker);
    }

    private void inspectTrack(Track track) {
        LinearLayout form = Ui.column(this);
        Map<String, EditText> fields = new LinkedHashMap<>();
        field(form, fields, "Net", track.net);
        field(form, fields, "Width (mm)", "" + track.width);
        CopperLayerChoice layerChoice = copperLayerChoice(form, track.layer);
        form.addView(
                Ui.text(this, track.points.size() + " " + t("vertices", "вершин"), 12, Ui.MUTED));
        checkedPropertyDialog(
                t("Track properties", "Властивості доріжки"),
                form,
                () -> {
                    String net = value(fields, "Net");
                    requireNet(net);
                    double width = positive(value(fields, "Width (mm)"));
                    int layer = layerChoice.selected();
                    return new CopperDraft(
                            track.id,
                            0,
                            p -> {
                                for (Track current : p.tracks)
                                    if (current.id.equals(track.id)) {
                                        current.net = net;
                                        current.width = width;
                                        current.layer = layer;
                                    }
                            });
                });
    }

    private void inspectVia(Via via) {
        LinearLayout form = Ui.column(this);
        Map<String, EditText> fields = new LinkedHashMap<>();
        field(form, fields, "Net", via.net);
        field(form, fields, "X (mm)", "" + via.x);
        field(form, fields, "Y (mm)", "" + via.y);
        field(form, fields, "Diameter (mm)", "" + via.diameter);
        field(form, fields, "Drill (mm)", "" + via.drill);
        checkedPropertyDialog(
                t("Through via properties", "Властивості наскрізного переходу"),
                form,
                () -> {
                    String net = value(fields, "Net");
                    requireNet(net);
                    double x = finite(value(fields, "X (mm)")),
                            y = finite(value(fields, "Y (mm)")),
                            diameter = positive(value(fields, "Diameter (mm)")),
                            drill = positive(value(fields, "Drill (mm)"));
                    if (drill >= diameter)
                        throw new IllegalArgumentException(
                                t(
                                        "Drill must be smaller than copper diameter",
                                        "Свердління має бути меншим за діаметр міді"));
                    return new CopperDraft(
                            via.id,
                            1,
                            p -> {
                                for (Via current : p.vias)
                                    if (current.id.equals(via.id)) {
                                        current.net = net;
                                        current.x = x;
                                        current.y = y;
                                        current.diameter = diameter;
                                        current.drill = drill;
                                    }
                            });
                });
    }

    private void inspectLabel(Label label) {
        LinearLayout form = Ui.column(this);
        Map<String, EditText> fields = new LinkedHashMap<>();
        field(form, fields, "Text", label.text);
        field(form, fields, "X (mm)", "" + label.x);
        field(form, fields, "Y (mm)", "" + label.y);
        field(form, fields, "Height (mm)", "" + label.size);
        CheckBox bottom = new CheckBox(this);
        bottom.setText(t("Bottom silkscreen", "Нижня шовкографія"));
        bottom.setChecked(label.layer == 3);
        form.addView(bottom);
        propertyDialog(
                t("Text properties", "Властивості тексту"),
                form,
                () -> {
                    String text = value(fields, "Text");
                    double x = finite(value(fields, "X (mm)")),
                            y = finite(value(fields, "Y (mm)")),
                            height = positive(value(fields, "Height (mm)"));
                    commitEdit(
                            "Text properties",
                            p -> {
                                for (Label l : p.labels)
                                    if (l.id.equals(label.id)) {
                                        l.text = text;
                                        l.x = x;
                                        l.y = y;
                                        l.size = height;
                                        l.layer = bottom.isChecked() ? 3 : 2;
                                    }
                            });
                });
    }

    private void inspectHole(Hole hole) {
        LinearLayout form = Ui.column(this);
        Map<String, EditText> fields = new LinkedHashMap<>();
        field(form, fields, "X (mm)", "" + hole.x);
        field(form, fields, "Y (mm)", "" + hole.y);
        field(form, fields, "Drill (mm)", "" + hole.diameter);
        form.addView(
                Ui.text(
                        this,
                        t(
                                "Non-plated hole. It has no copper or electrical net and is"
                                        + " included in the separate NPTH drill file.",
                                "Неплакірований отвір без міді й електричної мережі. Експортується"
                                        + " в окремому файлі свердлінь NPTH."),
                        12,
                        Ui.MUTED));
        checkedPropertyDialog(
                t("Mounting hole properties", "Властивості монтажного отвору"),
                form,
                () -> {
                    double x = finite(value(fields, "X (mm)")),
                            y = finite(value(fields, "Y (mm)")),
                            diameter = positive(value(fields, "Drill (mm)"));
                    return new CopperDraft(
                            hole.id,
                            2,
                            p -> {
                                for (Hole current : p.holes)
                                    if (current.id.equals(hole.id)) {
                                        current.x = x;
                                        current.y = y;
                                        current.diameter = diameter;
                                    }
                            });
                });
    }

    /**
     * UI parsing produces a data-only transaction; geometry verification reads no View on its
     * worker.
     */
    private static final class CopperDraft {
        final String id;
        final int kind;
        final Consumer<Project> mutation;

        CopperDraft(String id, int kind, Consumer<Project> mutation) {
            this.id = id;
            this.kind = kind;
            this.mutation = mutation;
        }
    }

    private void checkedPropertyDialog(
            String name, LinearLayout form, Supplier<CopperDraft> factory) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        AlertDialog dialog =
                new AlertDialog.Builder(this)
                        .setTitle(name)
                        .setView(scroll)
                        .setPositiveButton(t("Apply", "Застосувати"), null)
                        .setNegativeButton(t("Cancel", "Скасувати"), null)
                        .setNeutralButton(t("Delete", "Видалити"), (d, i) -> deleteSelected())
                        .create();
        dialog.setOnShowListener(
                d ->
                        dialog.getButton(-1)
                                .setOnClickListener(
                                        view -> {
                                            if (calculating) {
                                                calculationBusy();
                                                return;
                                            }
                                            try {
                                                CopperDraft proposed = factory.get();
                                                Project candidate = session.project();
                                                proposed.mutation.accept(candidate);
                                                ProjectValidator.validate(candidate);
                                                long basedOn = revision;
                                                executeAnalysis(
                                                        () -> {
                                                            try {
                                                                ZoneFiller.FillResult fill =
                                                                        ZoneFiller.fill(candidate);
                                                                List<Issue> issues =
                                                                        new ArrayList<>();
                                                                if (proposed.kind == 0)
                                                                    for (Track track :
                                                                            candidate.tracks)
                                                                        if (track.id.equals(
                                                                                proposed.id))
                                                                            issues.addAll(
                                                                                    RoutingGuard
                                                                                            .validateTrack(
                                                                                                    candidate,
                                                                                                    track,
                                                                                                    fill));
                                                                if (proposed.kind == 1)
                                                                    for (Via via : candidate.vias)
                                                                        if (via.id.equals(
                                                                                proposed.id))
                                                                            issues.addAll(
                                                                                    RoutingGuard
                                                                                            .validateVia(
                                                                                                    candidate,
                                                                                                    via,
                                                                                                    fill));
                                                                if (proposed.kind == 2)
                                                                    for (Hole hole :
                                                                            candidate.holes)
                                                                        if (hole.id.equals(
                                                                                proposed.id))
                                                                            issues.addAll(
                                                                                    RoutingGuard
                                                                                            .validateHole(
                                                                                                    candidate,
                                                                                                    hole,
                                                                                                    fill));
                                                                post(
                                                                        () -> {
                                                                            if (!dialog.isShowing())
                                                                                return;
                                                                            if (basedOn
                                                                                    != revision) {
                                                                                toast(
                                                                                        t(
                                                                                                "Design"
                                                                                                    + " changed;"
                                                                                                    + " apply"
                                                                                                    + " again",
                                                                                                "Проєкт"
                                                                                                    + " змінився;"
                                                                                                    + " повторіть"
                                                                                                    + " застосування"));
                                                                                return;
                                                                            }
                                                                            try {
                                                                                requireCopper(
                                                                                        issues);
                                                                                commitEdit(
                                                                                        name,
                                                                                        proposed.mutation);
                                                                                dialog.dismiss();
                                                                            } catch (Exception e) {
                                                                                error(e);
                                                                            }
                                                                        });
                                                            } catch (Exception e) {
                                                                post(() -> error(e));
                                                            }
                                                        });
                                            } catch (Exception e) {
                                                error(e);
                                            }
                                        }));
        dialog.show();
    }

    private void requireCopper(List<Issue> issues) {
        if (!issues.isEmpty())
            throw new IllegalArgumentException(issues.get(0).code + " · " + issues.get(0).message);
    }

    private void inspectZone(Zone zone) {
        LinearLayout form = Ui.column(this);
        Map<String, EditText> fields = new LinkedHashMap<>();
        field(form, fields, "Net", zone.net);
        CopperLayerChoice layerChoice = copperLayerChoice(form, zone.layer);
        CheckBox thermal = new CheckBox(this);
        thermal.setText(t("Thermal relief pad connection", "Теплові перемички до майданчиків"));
        thermal.setContentDescription(thermal.getText());
        thermal.setChecked(zone.connectionMode == Zone.ConnectionMode.THERMAL);
        form.addView(thermal);
        LinearLayout thermalFields = Ui.column(this);
        field(thermalFields, fields, "Thermal gap (mm)", "" + zone.thermalGap);
        field(thermalFields, fields, "Spoke width (mm)", "" + zone.thermalSpokeWidth);
        field(thermalFields, fields, "Spoke angle (°)", "" + zone.thermalAngle);
        field(thermalFields, fields, "Minimum spokes", "" + zone.thermalMinSpokes);
        thermalFields.setVisibility(thermal.isChecked() ? View.VISIBLE : View.GONE);
        thermal.setOnCheckedChangeListener(
                (button, checked) ->
                        thermalFields.setVisibility(checked ? View.VISIBLE : View.GONE));
        form.addView(thermalFields);
        form.addView(
                Ui.text(
                        this,
                        t(
                                "Polygon vertices (mm): one X Y pair per line",
                                "Вершини полігона (мм): по одній парі X Y у рядку"),
                        12,
                        Ui.MUTED));
        StringBuilder text = new StringBuilder();
        for (Point point : zone.points)
            text.append(point.x).append(' ').append(point.y).append('\n');
        EditText vertices = Ui.input(this, text.toString(), t("X Y vertices", "Вершини X Y"));
        vertices.setSingleLine(false);
        vertices.setMinLines(4);
        vertices.setMaxLines(12);
        vertices.setInputType(
                android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        vertices.setFilters(
                new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(65536)});
        form.addView(vertices);
        form.addView(
                Ui.text(
                        this,
                        t(
                                "Fill follows the current board, clearances and obstacles. Thermal"
                                        + " relief uses up to four full-width spokes; blocked or"
                                        + " insufficient connections are reported by DRC.",
                                "Заливка враховує поточну плату, зазори й перешкоди. Теплове"
                                        + " з'єднання має до чотирьох перемичок повної ширини;"
                                        + " заблоковані або недостатні з'єднання відображаються у"
                                        + " DRC."),
                        12,
                        Ui.MUTED));
        propertyDialog(
                t("Copper zone properties", "Властивості полігона міді"),
                form,
                () -> {
                    String net = value(fields, "Net");
                    requireNet(net);
                    List<Point> points = new ArrayList<>();
                    for (String line : vertices.getText().toString().trim().split("\\n")) {
                        String[] pair = line.trim().split("\\s+");
                        if (pair.length != 2)
                            throw new IllegalArgumentException(
                                    t(
                                            "Each line needs X and Y separated by a space",
                                            "У кожному рядку задайте X і Y через пробіл"));
                        points.add(new Point(finite(pair[0]), finite(pair[1])));
                    }
                    if (points.size() < 3 || points.size() > 1024)
                        throw new IllegalArgumentException(
                                t("Use 3–1024 corners", "Задайте 3–1024 вершини"));
                    double gap = positive(value(fields, "Thermal gap (mm)"));
                    double spoke = positive(value(fields, "Spoke width (mm)"));
                    double angle = finite(value(fields, "Spoke angle (°)"));
                    int minimum = Integer.parseInt(value(fields, "Minimum spokes"));
                    if (thermal.isChecked()
                            && spoke < NetRules.of(session.project()).forNet(net).minTrack)
                        throw new IllegalArgumentException(
                                t(
                                        "Spoke width must meet the minimum track width",
                                        "Ширина перемички має бути не меншою за мінімальну"
                                                + " доріжку"));
                    commitEdit(
                            "Copper zone properties",
                            p -> {
                                for (Zone current : p.zones)
                                    if (current.id.equals(zone.id)) {
                                        current.net = net;
                                        current.layer = layerChoice.selected();
                                        current.connectionMode =
                                                thermal.isChecked()
                                                        ? Zone.ConnectionMode.THERMAL
                                                        : Zone.ConnectionMode.SOLID;
                                        current.thermalGap = gap;
                                        current.thermalSpokeWidth = spoke;
                                        current.thermalAngle = angle;
                                        current.thermalMinSpokes = minimum;
                                        current.points.clear();
                                        current.points.addAll(points);
                                    }
                            });
                });
    }

    private void requireNet(String net) {
        if (!netNames().contains(net))
            throw new IllegalArgumentException(
                    t("Choose an existing schematic net", "Виберіть наявну мережу схеми"));
    }

    private void propertyDialog(String name, LinearLayout form, Runnable apply) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        AlertDialog dialog =
                new AlertDialog.Builder(this)
                        .setTitle(name)
                        .setView(scroll)
                        .setPositiveButton(t("Apply", "Застосувати"), null)
                        .setNegativeButton(t("Cancel", "Скасувати"), null)
                        .setNeutralButton(t("Delete", "Видалити"), (d, i) -> deleteSelected())
                        .create();
        dialog.setOnShowListener(
                d ->
                        dialog.getButton(-1)
                                .setOnClickListener(
                                        v -> {
                                            try {
                                                apply.run();
                                                dialog.dismiss();
                                            } catch (Exception e) {
                                                error(e);
                                            }
                                        }));
        dialog.show();
    }

    private void inspectComponent(Component c) {
        LinearLayout form = Ui.column(this);
        Map<String, EditText> fields = new LinkedHashMap<>();
        field(form, fields, "Reference", c.reference);
        field(form, fields, "Value", c.value);
        field(form, fields, "X (mm)", Double.toString(schematic ? c.sx : c.x));
        field(form, fields, "Y (mm)", Double.toString(schematic ? c.sy : c.y));
        field(
                form,
                fields,
                "Rotation (°)",
                Double.toString(schematic ? c.schematicRotation : c.rotation));
        CheckBox locked = new CheckBox(this);
        locked.setText(t("Lock position", "Заблокувати позицію"));
        locked.setChecked(c.locked);
        form.addView(locked);
        CheckBox bottom = new CheckBox(this);
        bottom.setText(t("Bottom side", "Нижня сторона"));
        bottom.setChecked(c.bottom);
        form.addView(bottom);
        for (Pin pin : session.project().part(c.libraryId).pins)
            form.addView(
                    Ui.text(
                            this,
                            pin.number
                                    + " "
                                    + pin.name
                                    + " → "
                                    + c.pinNets.getOrDefault(
                                            pin.number, t("unconnected", "не з'єднано")),
                            12,
                            Ui.MUTED));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        AlertDialog dialog =
                new AlertDialog.Builder(this)
                        .setTitle(c.reference + " · " + session.project().part(c.libraryId).name)
                        .setView(scroll)
                        .setPositiveButton(t("Apply", "Застосувати"), null)
                        .setNegativeButton(t("Cancel", "Скасувати"), null)
                        .setNeutralButton(
                                t("Delete", "Видалити"),
                                (d, w) -> {
                                    selected = c.id;
                                    deleteSelected();
                                })
                        .create();
        dialog.setOnShowListener(
                d ->
                        dialog.getButton(-1)
                                .setOnClickListener(
                                        v -> {
                                            try {
                                                String ref = value(fields, "Reference"),
                                                        val = value(fields, "Value");
                                                double x = finite(value(fields, "X (mm)")),
                                                        y = finite(value(fields, "Y (mm)")),
                                                        rotation =
                                                                finite(
                                                                        value(
                                                                                fields,
                                                                                "Rotation (°)"));
                                                if (ref.isEmpty())
                                                    throw new IllegalArgumentException(
                                                            "Reference is required");
                                                for (Component other : session.project().components)
                                                    if (!other.id.equals(c.id)
                                                            && other.reference.equalsIgnoreCase(
                                                                    ref))
                                                        throw new IllegalArgumentException(
                                                                "Reference already exists");
                                                commitEdit(
                                                        "Component properties",
                                                        p -> {
                                                            Component copy = p.component(c.id);
                                                            copy.reference = ref;
                                                            copy.value = val;
                                                            copy.locked = locked.isChecked();
                                                            copy.bottom = bottom.isChecked();
                                                            if (schematic) {
                                                                copy.sx = x;
                                                                copy.sy = y;
                                                                copy.schematicRotation = rotation;
                                                            } else {
                                                                copy.x = x;
                                                                copy.y = y;
                                                                copy.rotation = rotation;
                                                            }
                                                        });
                                                dialog.dismiss();
                                            } catch (Exception e) {
                                                error(e);
                                            }
                                        }));
        dialog.show();
    }

    private void field(LinearLayout form, Map<String, EditText> fields, String name, String value) {
        String caption = fieldCaption(name);
        form.addView(Ui.text(this, caption, 12, Ui.MUTED));
        EditText e = Ui.input(this, value, caption);
        e.setContentDescription(caption);
        fields.put(name, e);
        form.addView(e);
    }

    private String fieldCaption(String name) {
        switch (name) {
            case "Name":
                return t(name, "Назва");
            case "Reference":
                return t(name, "Позначення");
            case "Value":
                return t(name, "Значення");
            case "Net":
                return t(name, "Мережа");
            case "Text":
                return t(name, "Текст");
            case "Rotation (°)":
                return t(name, "Поворот (°)");
            case "Width (mm)":
                return t(name, "Ширина (мм)");
            case "Height (mm)":
                return t(name, "Висота (мм)");
            case "Diameter (mm)":
                return t(name, "Діаметр (мм)");
            case "Drill (mm)":
                return t(name, "Свердління (мм)");
            case "Clearance (mm)":
                return t(name, "Зазор (мм)");
            case "Minimum track (mm)":
                return t(name, "Мінімальна доріжка (мм)");
            case "Minimum drill (mm)":
                return t(name, "Мінімальне свердління (мм)");
            case "Edge clearance (mm)":
                return t(name, "Зазор до краю (мм)");
            case "Grid (mm)":
                return t(name, "Сітка (мм)");
            case "Track width (mm)":
                return t(name, "Ширина доріжки (мм)");
            case "Ground net":
                return t(name, "Мережа землі");
            case "Supply net":
                return t(name, "Мережа живлення");
            case "Supply (V)":
                return t(name, "Джерело (В)");
            case "Duration (s)":
                return t(name, "Тривалість (с)");
            case "Time step (s)":
                return t(name, "Крок часу (с)");
            case "Thermal gap (mm)":
                return t(name, "Тепловий зазор (мм)");
            case "Spoke width (mm)":
                return t(name, "Ширина перемички (мм)");
            case "Spoke angle (°)":
                return t(name, "Кут перемичок (°)");
            case "Minimum spokes":
                return t(name, "Мінімум перемичок");
            case "X (mm)":
                return t(name, "X (мм)");
            case "Y (mm)":
                return t(name, "Y (мм)");
            default:
                return name;
        }
    }

    private String value(Map<String, EditText> fields, String key) {
        return fields.get(key).getText().toString().trim();
    }

    private double finite(String text) {
        double v = Double.parseDouble(text.replace(',', '.'));
        if (!Double.isFinite(v) || Math.abs(v) > 100000)
            throw new IllegalArgumentException("Value is out of range");
        return v;
    }

    private double positive(String text) {
        double v = finite(text);
        if (v <= 0) throw new IllegalArgumentException("Value must be greater than zero");
        return v;
    }

    private void deleteSelected() {
        if (!ready() || selected == null) return;
        String id = selected;
        for (SchematicBus bus : session.project().buses)
            if (bus.id.equals(id)) {
                busController.deleteBus(id);
                return;
            }
        boolean accepted =
                edit(
                        t("Delete object", "Видалити об'єкт"),
                        p -> {
                            Assembly.removeComponent(p, id);
                            p.components.removeIf(c -> c.id.equals(id));
                            p.busTaps.removeIf(
                                    tap ->
                                            tap.id.equals(id)
                                                    || tap.componentId.equals(id)
                                                    || tap.junctionId.equals(id));
                            p.wires.removeIf(
                                    w ->
                                            w.id.equals(id)
                                                    || w.fromComponent.equals(id)
                                                    || w.toComponent.equals(id)
                                                    || w.fromJunction.equals(id)
                                                    || w.toJunction.equals(id));
                            p.tracks.removeIf(tr -> tr.id.equals(id));
                            p.vias.removeIf(v -> v.id.equals(id));
                            p.labels.removeIf(l -> l.id.equals(id));
                            p.holes.removeIf(h -> h.id.equals(id));
                            p.ports.removeIf(
                                    port ->
                                            port.id.equals(id)
                                                    || port.componentId.equals(id)
                                                    || port.junctionId.equals(id));
                            p.junctions.removeIf(j -> j.id.equals(id));
                            p.hierarchicalPorts.removeIf(
                                    h ->
                                            h.id.equals(id)
                                                    || h.parentComponent.equals(id)
                                                    || h.childComponent.equals(id)
                                                    || h.parentJunction.equals(id)
                                                    || h.childJunction.equals(id));
                            p.zones.removeIf(z -> z.id.equals(id));
                        });
        if (accepted) {
            selected = null;
            canvas.setSelected(null);
        }
    }

    private void rotate() {
        if (!ready() || session.project().component(selected) == null) return;
        edit(
                "Rotate component",
                p -> {
                    Component c = p.component(selected);
                    if (c.locked) return;
                    if (schematic) c.schematicRotation = (c.schematicRotation + 90) % 360;
                    else c.rotation = (c.rotation + 90) % 360;
                });
    }

    private void duplicate() {
        if (!ready()) return;
        Component source = session.project().component(selected);
        if (source == null) return;
        edit(
                "Duplicate component",
                p -> {
                    Component c = source.copy();
                    c.id = UUID.randomUUID().toString();
                    c.reference = p.nextReference(p.part(c.libraryId).prefix);
                    c.pinNets.clear();
                    c.locked = false;
                    c.x += 5;
                    c.y += 5;
                    c.sx += 10;
                    c.sy += 10;
                    p.components.add(c);
                    Assembly.duplicateComponent(p, source.id, c.id);
                    selected = c.id;
                });
        canvas.setSelected(selected);
    }

    /**
     * Preflight new mechanical geometry on the bounded worker; publish only its opening revision.
     */
    private void submitBoardContours(
            String label,
            long sourceRevision,
            List<Point> outline,
            List<BoardCutout> cutouts,
            BooleanSupplier stillOpen,
            Consumer<Exception> completed) {
        if (!ready() || sourceRevision != revision) {
            completed.accept(
                    new IllegalStateException(
                            t(
                                    "Design changed; reopen the contour editor",
                                    "Проєкт змінився; відкрийте редактор контуру знову")));
            return;
        }
        if (calculating) {
            completed.accept(
                    new IllegalStateException(
                            t(
                                    "A calculation is running; finish or cancel it first",
                                    "Триває обчислення; спершу дочекайтеся завершення або скасуйте"
                                            + " його")));
            return;
        }
        Project candidate = session.project();
        executeAnalysis(
                () -> {
                    try {
                        BoardGeometry.setContours(candidate, outline, cutouts);
                        ProjectValidator.validate(candidate);
                        post(
                                () -> {
                                    if (!stillOpen.getAsBoolean()) return;
                                    if (sourceRevision != revision) {
                                        completed.accept(
                                                new IllegalStateException(
                                                        t(
                                                                "Design changed; reopen the contour"
                                                                        + " editor",
                                                                "Проєкт змінився; відкрийте"
                                                                    + " редактор контуру знову")));
                                        return;
                                    }
                                    try {
                                        commitEdit(
                                                label,
                                                project ->
                                                        BoardGeometry.setContours(
                                                                project, outline, cutouts));
                                        completed.accept(null);
                                    } catch (Exception error) {
                                        completed.accept(error);
                                    }
                                });
                    } catch (Exception error) {
                        post(() -> completed.accept(error));
                    }
                });
    }

    private void boardSettings() {
        if (!ready()) return;
        Project p = session.project();
        LinearLayout form = Ui.column(this);
        Map<String, EditText> f = new LinkedHashMap<>();
        field(form, f, "Name", p.name);
        field(form, f, "Width (mm)", "" + p.boardWidth);
        field(form, f, "Height (mm)", "" + p.boardHeight);
        field(form, f, "Clearance (mm)", "" + p.rules.clearance);
        field(form, f, "Minimum track (mm)", "" + p.rules.minTrack);
        field(form, f, "Minimum drill (mm)", "" + p.rules.minDrill);
        field(form, f, "Edge clearance (mm)", "" + p.rules.edgeClearance);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        AlertDialog d =
                new AlertDialog.Builder(this)
                        .setTitle(t("Board and rules", "Плата та правила"))
                        .setView(scroll)
                        .setPositiveButton(t("Apply", "Застосувати"), null)
                        .setNegativeButton(t("Cancel", "Скасувати"), null)
                        .create();
        d.setOnShowListener(
                v ->
                        d.getButton(-1)
                                .setOnClickListener(
                                        button -> {
                                            try {
                                                String name = value(f, "Name");
                                                double w = positive(value(f, "Width (mm)")),
                                                        h = positive(value(f, "Height (mm)")),
                                                        cl = positive(value(f, "Clearance (mm)")),
                                                        tr =
                                                                positive(
                                                                        value(
                                                                                f,
                                                                                "Minimum track"
                                                                                        + " (mm)")),
                                                        dr =
                                                                positive(
                                                                        value(
                                                                                f,
                                                                                "Minimum drill"
                                                                                        + " (mm)")),
                                                        edge =
                                                                positive(
                                                                        value(
                                                                                f,
                                                                                "Edge clearance"
                                                                                        + " (mm)"));
                                                if (w > 1000 || h > 1000)
                                                    throw new IllegalArgumentException(
                                                            "Maximum board size is 1000 mm");
                                                commitEdit(
                                                        "Board rules",
                                                        q -> {
                                                            q.name = name;
                                                            q.boardWidth = w;
                                                            q.boardHeight = h;
                                                            q.rules.clearance = cl;
                                                            q.rules.minTrack = tr;
                                                            q.rules.minDrill = dr;
                                                            q.rules.edgeClearance = edge;
                                                        });
                                                d.dismiss();
                                            } catch (Exception e) {
                                                error(e);
                                            }
                                        }));
        d.show();
    }

    private void editorSettings() {
        LinearLayout form = Ui.column(this);
        Map<String, EditText> f = new LinkedHashMap<>();
        field(form, f, "Grid (mm)", "" + grid);
        field(form, f, "Track width (mm)", "" + trackWidth);
        field(form, f, "Via diameter (mm)", "" + viaDiameter);
        field(form, f, "Via drill (mm)", "" + viaDrill);
        AlertDialog d =
                new AlertDialog.Builder(this)
                        .setTitle(t("Editor settings", "Налаштування редактора"))
                        .setView(form)
                        .setPositiveButton(t("Apply", "Застосувати"), null)
                        .setNegativeButton(t("Cancel", "Скасувати"), null)
                        .create();
        d.setOnShowListener(
                v ->
                        d.getButton(-1)
                                .setOnClickListener(
                                        b -> {
                                            try {
                                                double g = positive(value(f, "Grid (mm)")),
                                                        w = positive(value(f, "Track width (mm)"));
                                                if (g < .01 || g > 10 || w > 20)
                                                    throw new IllegalArgumentException(
                                                            "Grid: 0.01–10 mm; track width: ≤20"
                                                                    + " mm");
                                                double
                                                        diameter =
                                                                positive(
                                                                        value(
                                                                                f,
                                                                                "Via diameter"
                                                                                        + " (mm)")),
                                                        drill =
                                                                positive(
                                                                        value(f, "Via drill (mm)"));
                                                if (diameter > 20 || diameter - drill < .2)
                                                    throw new IllegalArgumentException(
                                                            t(
                                                                    "Via needs at least 0.10 mm"
                                                                            + " annular ring",
                                                                    "Перехід потребує кільця міді"
                                                                        + " щонайменше 0,10 мм"));
                                                grid = g;
                                                trackWidth = w;
                                                viaDiameter = diameter;
                                                viaDrill = drill;
                                                canvas.setGrid(g);
                                                preferences
                                                        .edit()
                                                        .putFloat("grid", (float) g)
                                                        .putFloat("trackWidth", (float) w)
                                                        .putFloat(
                                                                "viaDiameter", (float) viaDiameter)
                                                        .putFloat("viaDrill", (float) viaDrill)
                                                        .apply();
                                                d.dismiss();
                                                refresh();
                                            } catch (Exception e) {
                                                error(e);
                                            }
                                        }));
        d.show();
    }

    private void layers() {
        if (!ready()) return;
        Project p = session.project();
        List<Integer> order = Layers.of(p).physicalOrder;
        String[] names = new String[order.size()];
        for (int i = 0; i < order.size(); i++) {
            int id = order.get(i);
            String name =
                    p.stackup == null
                            ? (id == 0 ? t("Top", "Верх") : t("Bottom", "Низ"))
                            : p.stackup.copper.get(i).name;
            names[i] = Layers.nativeName(id) + " · " + name;
        }
        new AlertDialog.Builder(this)
                .setTitle(t("Active copper layer", "Активний мідний шар"))
                .setSingleChoiceItems(
                        names,
                        order.indexOf(activeLayer),
                        (d, i) -> {
                            d.dismiss();
                            changeLayer(order.get(i));
                        })
                .setNeutralButton(
                        t("Toggle ratsnest", "Перемкнути зв'язки"),
                        (d, i) -> {
                            boolean checked = !preferences.getBoolean("ratsnest", true);
                            canvas.setRatsnest(checked);
                            preferences.edit().putBoolean("ratsnest", checked).apply();
                        })
                .setPositiveButton(t("Close", "Закрити"), null)
                .show();
    }

    private void show3D() {
        if (!ready()) return;
        if (preview == null) {
            preview = new BoardPreview3D(this);
            document.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        }
        preview.setProject(session.project());
        preview.setAssembly(Assembly.resolve(session.project(), activeVariant));
        preview.setZoneFill(latestFill);
        preview.setVisibility(View.VISIBLE);
        canvas.setVisibility(View.GONE);
        previewing = true;
        hint.setText(
                t(
                        "3D · drag to orbit · pinch to zoom",
                        "3D · перетягуйте для обертання · зводьте пальці для масштабу"));
    }

    private void check() {
        if (!ready()) return;
        Project snapshot = session.project();
        long checkedRevision = revision;
        hint.setText(t("Checking design…", "Перевірка проєкту…"));
        executeAnalysis(
                () -> {
                    try {
                        List<Issue> issues = RulesChecker.check(snapshot);
                        post(
                                () -> {
                                    refresh();
                                    if (checkedRevision != revision) {
                                        toast(
                                                t(
                                                        "Design changed; run checks again",
                                                        "Проєкт змінився; повторіть перевірку"));
                                        return;
                                    }
                                    String[] rows = new String[issues.size()];
                                    for (int i = 0; i < rows.length; i++) {
                                        Issue v = issues.get(i);
                                        rows[i] = v.severity + " · " + v.code + "\n" + v.message;
                                    }
                                    if (rows.length == 0) {
                                        toast(
                                                t(
                                                        "No issues in the implemented ERC/DRC"
                                                                + " checks",
                                                        "Реалізовані перевірки ERC/DRC не виявили"
                                                                + " проблем"));
                                        return;
                                    }
                                    new AlertDialog.Builder(this)
                                            .setTitle("ERC / DRC · " + rows.length)
                                            .setItems(
                                                    rows,
                                                    (d, i) -> {
                                                        Issue issue = issues.get(i);
                                                        mode(false);
                                                        selected = issue.objectId;
                                                        canvas.setSelected(selected);
                                                        canvas.focus(issue.x, issue.y);
                                                    })
                                            .setPositiveButton(t("Close", "Закрити"), null)
                                            .show();
                                });
                    } catch (Exception e) {
                        post(() -> error(e));
                    }
                });
    }

    /** Routing is proposed against a frozen revision and committed as one undoable transaction. */
    private void autoRoute() {
        if (!ready()) return;
        Project snapshot = session.project();
        long basedOn = revision;
        int layer = activeLayer;
        double width = trackWidth;
        hint.setText(t("Finding clearance-safe routes…", "Пошук трас із потрібними зазорами…"));
        executeAnalysis(
                () -> {
                    try {
                        AutoRouter.Result result =
                                AutoRouter.route(
                                        snapshot, layer, width, Math.max(.25, Math.min(1, grid)));
                        post(
                                () -> {
                                    refresh();
                                    if (revision != basedOn) {
                                        toast(
                                                t(
                                                        "Design changed; route again",
                                                        "Проєкт змінився; повторіть трасування"));
                                        return;
                                    }
                                    edit(
                                            t(
                                                    "Route remaining connections",
                                                    "Розвести решту з'єднань"),
                                            p -> {
                                                p.tracks.clear();
                                                for (Track track : result.project.tracks)
                                                    p.tracks.add(track.copy());
                                            });
                                    mode(false);
                                    String message =
                                            String.format(
                                                            Locale.getDefault(),
                                                            t(
                                                                    "Routed: %d · Remaining: %d",
                                                                    "Розведено: %d · Залишилося:"
                                                                            + " %d"),
                                                            result.routed,
                                                            result.remaining)
                                                    + "\n\n"
                                                    + String.join("\n", result.notes);
                                    textDocument(
                                            t("Routing result", "Результат трасування"), message);
                                });
                    } catch (Exception e) {
                        post(
                                () -> {
                                    refresh();
                                    error(e);
                                });
                    }
                });
    }

    private void simulation(boolean transientAnalysis) {
        if (!ready()) return;
        List<String> names = new ArrayList<>(netNames());
        if (names.size() < 2) {
            toast(
                    t(
                            "Connect at least two schematic nets first",
                            "Спочатку створіть щонайменше дві мережі на схемі"));
            return;
        }
        LinearLayout form = Ui.column(this);
        Map<String, EditText> fields = new LinkedHashMap<>();
        field(form, fields, "Ground net", names.contains("GND") ? "GND" : names.get(0));
        field(form, fields, "Supply net", names.contains("VCC") ? "VCC" : names.get(1));
        field(form, fields, "Supply (V)", "5");
        if (transientAnalysis) {
            field(form, fields, "Duration (s)", "0.01");
            field(form, fields, "Time step (s)", "0.0001");
        }
        form.addView(
                Ui.text(
                        this,
                        t(
                                "Models: R, C, generic diode/LED and connectors. Choose ground and"
                                        + " ideal supply nets. Active IC models require a separate"
                                        + " model library.",
                                "Моделі: R, C, типовий діод/LED і роз'єми. Виберіть мережі землі та"
                                        + " ідеального джерела. Активні IC потребують окремої"
                                        + " бібліотеки моделей."),
                        12,
                        Ui.MUTED));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        AlertDialog dialog =
                new AlertDialog.Builder(this)
                        .setTitle(
                                transientAnalysis
                                        ? t("Transient analysis", "Перехідні процеси")
                                        : t("DC operating point", "Робоча точка DC"))
                        .setView(scroll)
                        .setPositiveButton(t("Analyze", "Аналізувати"), null)
                        .setNegativeButton(t("Cancel", "Скасувати"), null)
                        .create();
        dialog.setOnShowListener(
                d ->
                        dialog.getButton(-1)
                                .setOnClickListener(
                                        v -> {
                                            try {
                                                SimulationConfig config = new SimulationConfig();
                                                config.ground = value(fields, "Ground net");
                                                config.supply = value(fields, "Supply net");
                                                config.voltage =
                                                        finite(value(fields, "Supply (V)"));
                                                if (transientAnalysis) {
                                                    config.duration =
                                                            positive(value(fields, "Duration (s)"));
                                                    config.timeStep =
                                                            positive(
                                                                    value(fields, "Time step (s)"));
                                                }
                                                Project p =
                                                        Assembly.simulationProject(
                                                                session.project(), activeVariant);
                                                dialog.dismiss();
                                                hint.setText(
                                                        t("Analyzing circuit…", "Аналіз кола…"));
                                                executeAnalysis(
                                                        () -> {
                                                            try {
                                                                SimulationResult result =
                                                                        transientAnalysis
                                                                                ? CircuitSimulator
                                                                                        .transientAnalysis(
                                                                                                p,
                                                                                                config)
                                                                                : CircuitSimulator
                                                                                        .dc(
                                                                                                p,
                                                                                                config);
                                                                post(
                                                                        () -> {
                                                                            refresh();
                                                                            simulationResult(
                                                                                    result);
                                                                        });
                                                            } catch (Exception e) {
                                                                post(
                                                                        () -> {
                                                                            refresh();
                                                                            error(e);
                                                                        });
                                                            }
                                                        });
                                            } catch (Exception e) {
                                                error(e);
                                            }
                                        }));
        dialog.show();
    }

    private void simulationResult(SimulationResult result) {
        StringBuilder report = new StringBuilder();
        for (Map.Entry<String, Double> voltage : result.nodeVoltages.entrySet())
            report.append(
                    String.format(
                            Locale.getDefault(),
                            "%s: %.6g V\n",
                            voltage.getKey(),
                            voltage.getValue()));
        report.append('\n');
        for (Map.Entry<String, Double> current : result.componentCurrents.entrySet())
            report.append(
                    String.format(
                            Locale.getDefault(),
                            "%s: %.6g mA\n",
                            current.getKey(),
                            current.getValue() * 1000));
        report.append('\n').append(String.join("\n\n", result.notes));
        LinearLayout panel = Ui.column(this);
        TextView text = Ui.text(this, report.toString(), 13, Ui.TEXT);
        text.setTextIsSelectable(true);
        panel.addView(text);
        if (!result.times.isEmpty()) {
            Spinner nodes = new Spinner(this);
            List<String> names = new ArrayList<>(result.traces.keySet());
            nodes.setAdapter(
                    new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
            panel.addView(nodes);
            FrameLayout plot = new FrameLayout(this);
            panel.addView(plot, new LinearLayout.LayoutParams(-1, Ui.dp(this, 240)));
            nodes.setOnItemSelectedListener(
                    new AdapterView.OnItemSelectedListener() {
                        public void onNothingSelected(AdapterView<?> parent) {}

                        public void onItemSelected(
                                AdapterView<?> parent, View view, int index, long id) {
                            plot.removeAllViews();
                            plot.addView(
                                    new WaveformView(MainActivity.this, result, names.get(index)),
                                    new FrameLayout.LayoutParams(-1, -1));
                        }
                    });
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        new AlertDialog.Builder(this)
                .setTitle(t("Circuit analysis result", "Результат аналізу кола"))
                .setView(scroll)
                .setPositiveButton(t("Close", "Закрити"), null)
                .setNeutralButton(
                        "CSV",
                        (d, w) ->
                                produce(
                                        "circuit-analysis.csv",
                                        "text/csv",
                                        () ->
                                                simulationCsv(result)
                                                        .getBytes(StandardCharsets.UTF_8)))
                .show();
    }

    private String simulationCsv(SimulationResult result) {
        StringBuilder csv = new StringBuilder();
        if (result.times.isEmpty()) {
            csv.append("Node,Voltage_V\r\n");
            for (Map.Entry<String, Double> entry : result.nodeVoltages.entrySet())
                csv.append(csvCell(entry.getKey()))
                        .append(',')
                        .append(entry.getValue())
                        .append("\r\n");
        } else {
            csv.append("Time_s");
            for (String net : result.traces.keySet()) csv.append(',').append(csvCell(net + "_V"));
            csv.append("\r\n");
            for (int i = 0; i < result.times.size(); i++) {
                csv.append(result.times.get(i));
                for (List<Double> trace : result.traces.values())
                    csv.append(',').append(trace.get(i));
                csv.append("\r\n");
            }
        }
        return csv.toString();
    }

    private String csvCell(String value) {
        if (!value.isEmpty() && "=+-@".indexOf(value.charAt(0)) >= 0) value = "'" + value;
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private void scheduleSave() {
        handler.removeCallbacks(checkpoint);
        handler.postDelayed(checkpoint, 1500);
    }

    private void save() {
        if (!ready() || storage == null || pendingNavigation != null) return;
        handler.removeCallbacks(checkpoint);
        EditorSession.SavePoint point = session.checkpoint();
        try {
            observeStorage(
                    storage.save(point),
                    (activity, ignored) -> {
                        if (!point.belongsTo(activity.session)) return;
                        activity.refresh();
                        if (!activity.session.isDirty())
                            activity.hint.setText(
                                    activity.t("Saved locally · ", "Збережено локально · ")
                                            + activity.toolHint());
                    },
                    (activity, failure) -> {
                        if (point.belongsTo(activity.session)) activity.error(failure);
                    });
        } catch (Exception failure) {
            error(failure);
        }
    }

    private <T> void observeStorage(
            CompletableFuture<T> result, BiConsumer<MainActivity, T> completed) {
        observeStorage(result, completed, (activity, failure) -> activity.error(failure));
    }

    /**
     * Completion retains only a weak UI owner; storage commits its captured state independently.
     */
    private <T> void observeStorage(
            CompletableFuture<T> result,
            BiConsumer<MainActivity, T> completed,
            BiConsumer<MainActivity, Exception> failed) {
        WeakReference<MainActivity> reference = new WeakReference<>(this);
        Handler ui = handler;
        result.whenComplete(
                (value, failure) ->
                        ui.post(
                                () -> {
                                    MainActivity activity = reference.get();
                                    if (activity == null || activity.destroyed) return;
                                    Throwable cause = failure;
                                    while (cause instanceof CompletionException
                                            && cause.getCause() != null) cause = cause.getCause();
                                    if (cause instanceof DocumentPersistence.Superseded) return;
                                    if (cause == null) completed.accept(activity, value);
                                    else
                                        failed.accept(
                                                activity,
                                                cause instanceof Exception
                                                        ? (Exception) cause
                                                        : new IOException(
                                                                "Local storage failed", cause));
                                }));
    }

    private boolean history(boolean repeat) {
        if (!ready() || pendingNavigation != null) return false;
        return repeat ? session.redo() : session.undo();
    }

    private void openKiCad() {
        startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .setType("*/*")
                        .addCategory(Intent.CATEGORY_OPENABLE),
                OPEN_KICAD);
    }

    private void openKiCadProject() {
        startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .setType("application/zip")
                        .addCategory(Intent.CATEGORY_OPENABLE),
                OPEN_KICAD_PROJECT);
    }

    private void openDocument() {
        Intent intent =
                new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .setType("*/*")
                        .addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent, OPEN_PROJECT);
    }

    private void exportProject() {
        if (!ready()) return;
        Project p = session.project();
        produce(
                p.name + ".pcb.json",
                "application/json",
                () -> ProjectCodec.encode(p).getBytes(StandardCharsets.UTF_8));
    }

    /** Root and child filenames remain fixed so native KiCad instance paths keep their meaning. */
    private void exportKiCadProject() {
        if (!ready()) return;
        Project project = session.project();
        produce(
                project.name + "-kicad.zip",
                "application/zip",
                () -> {
                    Map<String, String> documents = KiCadProjectDocuments.write(project);
                    return TextArchive.zip(documents);
                });
    }

    private void ensureActiveVariant(Project p) {
        if (activeVariant == null) activeVariant = "";
        if (!activeVariant.isEmpty()) {
            boolean exists = false;
            for (AssemblyVariant v : p.variants) if (v.id.equals(activeVariant)) exists = true;
            if (!exists) activeVariant = "";
        }
    }

    private void selectVariant(String id) {
        if (!ready()) return;
        Project p = session.project();
        Assembly.resolve(p, id);
        activeVariant = id;
        preferences.edit().putString("assembly." + p.id, id).apply();
        refresh();
    }

    private void exportAssembly() {
        if (!ready()) return;
        Project p = session.project();
        String variant = activeVariant;
        produce(
                p.name + "-assembly.zip",
                "application/zip",
                () -> TextArchive.zip(AssemblyExporter.files(p, variant)));
    }

    private void exportManufacturing() {
        if (!ready()) return;
        Project p = session.project();
        String variant = activeVariant;
        produce(
                p.name + "-fabrication.zip",
                "application/zip",
                () -> TextArchive.zip(ManufacturingExporter.export(p, variant)));
    }

    private void produce(String name, String mime, Callable<byte[]> producer) {
        if (pendingExport != null) {
            resumeExport();
            return;
        }
        if (preparingExport) return;
        preparingExport = true;
        hint.setText(t("Preparing export…", "Підготовка експорту…"));
        io.execute(
                () -> {
                    try {
                        byte[] bytes = producer.call();
                        File exportDirectory = new File(getFilesDir(), "prepared-exports");
                        if (!exportDirectory.isDirectory() && !exportDirectory.mkdirs())
                            throw new IOException("Cannot create export directory");
                        File spool =
                                new File(exportDirectory, "export-" + UUID.randomUUID() + ".bin");
                        try (FileOutputStream out = new FileOutputStream(spool)) {
                            out.write(bytes);
                            out.getFD().sync();
                        }
                        if (!preferences
                                .edit()
                                .putString("pendingExport", spool.getName())
                                .putString(
                                        "exportName", name.replaceAll("[^\\p{L}\\p{N}._ -]", "_"))
                                .putString("exportMime", mime)
                                .commit())
                            throw new IOException("Could not record prepared export");
                        post(
                                () -> {
                                    preparingExport = false;
                                    pendingExport = spool;
                                    resumeExport();
                                    refresh();
                                });
                    } catch (Exception e) {
                        post(
                                () -> {
                                    preparingExport = false;
                                    refresh();
                                    error(e);
                                });
                    }
                });
    }

    private void resumeExport() {
        if (writingExport) {
            toast(t("Export is being written", "Триває запис експорту"));
            return;
        }
        if (pendingExport == null || !pendingExport.isFile()) {
            clearExport();
            toast(t("No prepared export", "Немає підготовленого експорту"));
            return;
        }
        Intent intent =
                new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .setType(preferences.getString("exportMime", "application/octet-stream"))
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .putExtra(
                                Intent.EXTRA_TITLE,
                                preferences.getString("exportName", "pcbcreator-export"));
        startActivityForResult(intent, WRITE_DOCUMENT);
    }

    private void clearExport() {
        if (writingExport) return;
        if (pendingExport != null) {
            pendingExport.delete();
            pendingExport = null;
        }
        preferences
                .edit()
                .remove("pendingExport")
                .remove("exportName")
                .remove("exportMime")
                .apply();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) {
            if (request == WRITE_DOCUMENT) clearExport();
            return;
        }
        Uri uri = data.getData();
        if (request == OPEN_PART) {
            io.execute(
                    () -> {
                        try (InputStream input = getContentResolver().openInputStream(uri)) {
                            Part imported = PartCodec.decode(ProjectRepository.read(input));
                            Part detached =
                                    new Part(
                                            "custom_" + UUID.randomUUID(),
                                            imported.name,
                                            imported.category,
                                            imported.prefix,
                                            imported.defaultValue,
                                            imported.width,
                                            imported.height,
                                            imported.pins,
                                            imported.pads);
                            post(() -> libraryEditor(detached, true));
                        } catch (Exception e) {
                            post(() -> error(e));
                        }
                    });
        }
        if (request == OPEN_KICAD_PROJECT) {
            io.execute(
                    () -> {
                        try (InputStream input = getContentResolver().openInputStream(uri)) {
                            Project restored = KiCadProjectDocuments.read(TextArchive.read(input));
                            // External import creates a separate local document; component/variant
                            // IDs survive.
                            restored.id = UUID.randomUUID().toString();
                            post(
                                    () ->
                                            new AlertDialog.Builder(this)
                                                    .setTitle(
                                                            t(
                                                                    "Restore KiCad project",
                                                                    "Відновити проєкт KiCad"))
                                                    .setMessage(
                                                            restored.name
                                                                    + "\n"
                                                                    + restored.components.size()
                                                                    + t(
                                                                            " components · ",
                                                                            " компонентів · ")
                                                                    + restored.variants.size()
                                                                    + t(
                                                                            " assembly variants."
                                                                                    + " Complete"
                                                                                    + " unchanged"
                                                                                    + " bundle"
                                                                                    + " verified.",
                                                                            " варіантів складання."
                                                                                + " Повний"
                                                                                + " незмінений"
                                                                                + " пакет"
                                                                                + " перевірено."))
                                                    .setNegativeButton(
                                                            t("Cancel", "Скасувати"), null)
                                                    .setPositiveButton(
                                                            t(
                                                                    "Open restored project",
                                                                    "Відкрити відновлений проєкт"),
                                                            (dialog, which) ->
                                                                    switchAfterSave(restored))
                                                    .show());
                        } catch (Exception error) {
                            post(() -> error(error));
                        }
                    });
        }
        if (request == OPEN_KICAD) {
            io.execute(
                    () -> {
                        try (InputStream input = getContentResolver().openInputStream(uri)) {
                            KiCadImporter.ImportResult resultData =
                                    KiCadImporter.readPcb(ProjectRepository.read(input));
                            post(
                                    () ->
                                            new AlertDialog.Builder(this)
                                                    .setTitle(
                                                            t(
                                                                    "Import KiCad PCB",
                                                                    "Імпортувати PCB KiCad"))
                                                    .setMessage(
                                                            String.join("\n\n", resultData.notes))
                                                    .setNegativeButton(
                                                            t("Cancel", "Скасувати"), null)
                                                    .setPositiveButton(
                                                            t(
                                                                    "Open imported board",
                                                                    "Відкрити імпортовану плату"),
                                                            (dialog, button) -> {
                                                                switchAfterSave(
                                                                        resultData.project, true);
                                                            })
                                                    .show());
                        } catch (Exception e) {
                            post(() -> error(e));
                        }
                    });
        }
        if (request == OPEN_PROJECT) {
            io.execute(
                    () -> {
                        try (InputStream input = getContentResolver().openInputStream(uri)) {
                            Project p = ProjectCodec.decode(ProjectRepository.read(input));
                            p.id = UUID.randomUUID().toString();
                            post(() -> switchAfterSave(p));
                        } catch (Exception e) {
                            post(() -> error(e));
                        }
                    });
        }
        if (request == WRITE_DOCUMENT) {
            File spool = pendingExport;
            if (spool == null) {
                toast(
                        t(
                                "Export interrupted; generate the document again",
                                "Експорт перервано; створіть документ повторно"));
                return;
            }
            if (writingExport) return;
            writingExport = true;
            io.execute(
                    () -> {
                        try {
                            // Success is reported only after flush and provider close both succeed.
                            try (InputStream in = new FileInputStream(spool);
                                    OutputStream out =
                                            getContentResolver().openOutputStream(uri, "wt")) {
                                if (out == null)
                                    throw new IOException(
                                            "Document provider returned no output stream");
                                byte[] bytes = new byte[8192];
                                int n;
                                while ((n = in.read(bytes)) != -1) out.write(bytes, 0, n);
                                out.flush();
                            }
                            post(
                                    () -> {
                                        writingExport = false;
                                        clearExport();
                                        toast(t("Export complete", "Експорт завершено"));
                                    });
                        } catch (Exception e) {
                            post(
                                    () -> {
                                        writingExport = false;
                                        error(e);
                                    });
                        }
                    });
        }
    }

    private void ask(String title, String initial, Consumer<String> answer) {
        EditText field = Ui.input(this, initial, title);
        AlertDialog dialog =
                new AlertDialog.Builder(this)
                        .setTitle(title)
                        .setView(field)
                        .setPositiveButton(t("Apply", "Застосувати"), null)
                        .setNegativeButton(t("Cancel", "Скасувати"), null)
                        .create();
        dialog.setOnShowListener(
                d ->
                        dialog.getButton(-1)
                                .setOnClickListener(
                                        v -> {
                                            String value = field.getText().toString().trim();
                                            if (value.isEmpty() || value.length() > 160) {
                                                field.setError(
                                                        t(
                                                                "Enter 1–160 characters",
                                                                "Введіть 1–160 символів"));
                                                return;
                                            }
                                            try {
                                                answer.accept(value);
                                                dialog.dismiss();
                                            } catch (Exception failure) {
                                                field.setError(failure.getMessage());
                                                error(failure);
                                            }
                                        }));
        dialog.show();
    }

    private void textDocument(String title, String text) {
        TextView content = Ui.text(this, text, 14, Ui.TEXT);
        content.setTextIsSelectable(true);
        content.setTypeface(android.graphics.Typeface.MONOSPACE);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton(t("Close", "Закрити"), null)
                .show();
    }

    private void help() {
        textDocument(
                t("Getting started", "Початок роботи"),
                t(
                        "1. Create a project from File. Set board dimensions and fabrication rules"
                            + " in Design.\n\n"
                            + "2. Open Library, select a component and tap the schematic. Double"
                            + " tap it to edit its reference, value and position.\n\n"
                            + "3. Choose Wire, then tap two terminal pins. Pin connections generate"
                            + " the PCB nets. The schematic and PCB share component identities.\n\n"
                            + "4. Switch to PCB. Move footprints inside the board. Choose Route,"
                            + " tap a connected pad and add corners. Tap another pad on the same"
                            + " net or press Finish. Use Layers for F.Cu/B.Cu. Place through vias"
                            + " to change layers.\n\n"
                            + "5. Run ERC/DRC. Select an issue to locate it. Resolve errors and"
                            + " unrouted connections before manufacturing export.\n\n"
                            + "6. Export Project to back up the editable document. Manufacturing"
                            + " ZIP contains Gerber, drills, BOM and placement data. SVG is a"
                            + " drawing, not fabrication copper.\n\n"
                            + "Undo/Redo covers model edits. Internal projects are autosaved after"
                            + " changes. External documents are written only when you choose"
                            + " Export.\n\n"
                            + "The bundled footprints and fabrication output need verification"
                            + " against your actual component datasheets and board manufacturer's"
                            + " process.",
                        "1. Створіть проєкт через «Файл». У «Проєкт» задайте розміри плати та"
                            + " виробничі правила.\n\n"
                            + "2. Відкрийте бібліотеку, виберіть компонент і торкніться схеми."
                            + " Подвійний дотик відкриває його позначення, значення та позицію.\n\n"
                            + "3. Виберіть «Провід», потім торкніться двох кінцевих виводів. Ці"
                            + " з'єднання створюють мережі PCB. Схема та плата використовують"
                            + " спільні ідентифікатори компонентів.\n\n"
                            + "4. Перейдіть у PCB. Розмістіть корпуси в межах плати. Виберіть"
                            + " трасування, торкніться з'єднаного майданчика та додавайте кути."
                            + " Завершіть дотиком іншого майданчика цієї мережі або кнопкою"
                            + " «Завершити». Шари перемикають F.Cu/B.Cu; наскрізні переходи"
                            + " з'єднують шари.\n\n"
                            + "5. Запустіть ERC/DRC. Виберіть проблему для переходу до неї. Перед"
                            + " виробничим експортом виправте помилки та непроведені зв'язки.\n\n"
                            + "6. Експортуйте проєкт для резервної копії. Виробничий ZIP містить"
                            + " Gerber, свердління, BOM і позиції компонентів. SVG — це"
                            + " креслення.\n\n"
                            + "Скасування та повторення охоплюють зміни моделі. Локальні проєкти"
                            + " автоматично зберігаються після редагування. Зовнішні документи"
                            + " записуються лише через експорт.\n\n"
                            + "Перед виготовленням перевірте корпуси за специфікаціями реальних"
                            + " компонентів та файлами вимог виробника."));
    }

    private void privacy() {
        textDocument(
                t("Privacy and licenses", "Приватність та ліцензії"),
                t(
                        "PCBCreator processes projects locally. It has no network, advertising,"
                            + " analytics or account permissions. Projects are stored in private"
                            + " application storage and participate in Android backup. Uninstalling"
                            + " removes local files; export backups first. Document access uses the"
                            + " Android system picker.\n\n"
                            + "This application is an independent PCB design tool. All bundled"
                            + " symbols and footprint geometry were authored for PCBCreator."
                            + " JavaDroid workspace patterns and WireDroid electronics were studied"
                            + " as architectural references; no Fritzing artwork or Altium"
                            + " proprietary code/assets are bundled.\n\n"
                            + "Development version 0.1.0. Supported fabrication scope: rigid"
                            + " two-layer boards with straight-edge polygonal outlines and unplated"
                            + " milling cutouts, straight tracks, through vias and library pads."
                            + " See the repository's release checklist for remaining qualification"
                            + " work.",
                        "PCBCreator обробляє проєкти локально. Додаток не має мережевих, рекламних,"
                            + " аналітичних дозволів або облікових записів. Проєкти зберігаються у"
                            + " приватному сховищі та входять до резервного копіювання Android."
                            + " Видалення додатка прибирає локальні файли; спочатку експортуйте"
                            + " резервні копії. Доступ до документів відбувається через системний"
                            + " вибір файлів.\n\n"
                            + "Це незалежний інструмент проєктування PCB. Символи й геометрія"
                            + " корпусів створені для PCBCreator. JavaDroid та WireDroid"
                            + " використані як архітектурні орієнтири; графіка Fritzing та"
                            + " власницький код або активи Altium не включені.\n\n"
                            + "Версія для розробки 0.1.0. Виробничий експорт: жорсткі двошарові"
                            + " плати з багатокутним контуром і неметалізованими фрезерованими"
                            + " вирізами, прямі доріжки, наскрізні переходи та бібліотечні"
                            + " майданчики. Незавершені перевірки релізу описані в репозиторії."));
    }

    private void language() {
        String selectedLanguage = preferences.getString("language", "");
        if (Build.VERSION.SDK_INT >= 33) {
            LocaleList locales = getSystemService(LocaleManager.class).getApplicationLocales();
            selectedLanguage = locales.isEmpty() ? "" : locales.get(0).getLanguage();
        }
        int selectedIndex =
                selectedLanguage.equals("uk") ? 1 : selectedLanguage.equals("en") ? 2 : 0;
        new AlertDialog.Builder(this)
                .setTitle(t("Application language", "Мова додатка"))
                .setSingleChoiceItems(
                        new String[] {
                            t("System language", "Мова системи"), "Українська", "English"
                        },
                        selectedIndex,
                        (dialog, index) -> {
                            String selected = index == 1 ? "uk" : index == 2 ? "en" : "";
                            dialog.dismiss();
                            if (Build.VERSION.SDK_INT >= 33) {
                                getSystemService(LocaleManager.class)
                                        .setApplicationLocales(
                                                selected.isEmpty()
                                                        ? LocaleList.getEmptyLocaleList()
                                                        : LocaleList.forLanguageTags(selected));
                            } else {
                                preferences.edit().putString("language", selected).apply();
                                recreate();
                            }
                        })
                .setNegativeButton(t("Cancel", "Скасувати"), null)
                .show();
    }

    private void post(Runnable r) {
        Long ticket = calculationTicket.get();
        handler.post(
                () -> {
                    if (!destroyed && (ticket == null || ticket == calculationGeneration)) r.run();
                });
    }

    /** A bounded computation lane keeps storage responsive and rejects repeated queued analyses. */
    private void executeAnalysis(Runnable work) {
        if (calculating) {
            calculationBusy();
            return;
        }
        calculating = true;
        long ticket = ++calculationGeneration;
        calculations.purge();
        calculationTask =
                calculations.submit(
                        () -> {
                            calculationTicket.set(ticket);
                            try {
                                work.run();
                            } finally {
                                calculationTicket.remove();
                                post(
                                        () -> {
                                            if (ticket == calculationGeneration)
                                                calculating = false;
                                        });
                            }
                        });
    }

    private void calculationBusy() {
        toast(
                t(
                        "A calculation is running. Finish or cancel it before starting another.",
                        "Триває обчислення. Дочекайтеся завершення або скасуйте його перед"
                                + " новим."));
        refresh();
    }

    private void cancelCalculation() {
        calculationGeneration++;
        if (calculationTask != null) calculationTask.cancel(true);
        calculations.purge();
        calculating = false;
        validatingCopper = false;
        refresh();
        toast(t("Calculation cancelled", "Обчислення скасовано"));
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void error(Exception error) {
        new AlertDialog.Builder(this)
                .setTitle(t("Could not complete operation", "Не вдалося завершити операцію"))
                .setMessage(
                        error.getMessage() == null
                                ? error.getClass().getSimpleName()
                                : error.getMessage())
                .setPositiveButton("OK", null)
                .show();
    }

    @Override
    public boolean onKeyDown(int key, KeyEvent event) {
        if (event.isCtrlPressed()) {
            if (key == KeyEvent.KEYCODE_Z) {
                if (history(event.isShiftPressed())) changed();
                return true;
            }
            if (key == KeyEvent.KEYCODE_S) {
                save();
                return true;
            }
            if (key == KeyEvent.KEYCODE_P) {
                palette();
                return true;
            }
        }
        if (key == KeyEvent.KEYCODE_DEL) {
            deleteSelected();
            return true;
        }
        if (key == KeyEvent.KEYCODE_ESCAPE) {
            changeTool("select");
            return true;
        }
        return super.onKeyDown(key, event);
    }

    @Override
    protected void onPause() {
        super.onPause();
        save();
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        if (!ready()) return null;
        WorkspaceState state = new WorkspaceState();
        state.session = session;
        state.schematic = schematic;
        state.selected = selected;
        state.layer = activeLayer;
        state.sheetId = activeSheet;
        state.variantId = activeVariant;
        state.revision = revision;
        state.navigation = pendingNavigation;
        return state;
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(checkpoint);
        destroyed = true;
        io.shutdown();
        calculationGeneration++;
        calculations.shutdownNow();
        if (fillTask != null) fillTask.cancel(true);
        fillWorker.shutdownNow();
        BoardGeometry.clearThreadCache();
        if (differentialRoutingController != null) differentialRoutingController.close();
        super.onDestroy();
    }
}
