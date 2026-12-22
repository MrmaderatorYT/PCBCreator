package com.ccs.pcbcreator.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Parcel;
import android.os.Parcelable;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;

import com.ccs.pcbcreator.R;
import com.ccs.pcbcreator.core.Assembly;
import com.ccs.pcbcreator.core.BusMember;
import com.ccs.pcbcreator.core.BusTap;
import com.ccs.pcbcreator.core.BusTopology;
import com.ccs.pcbcreator.core.Component;
import com.ccs.pcbcreator.core.Connection;
import com.ccs.pcbcreator.core.Connectivity;
import com.ccs.pcbcreator.core.FabricationText;
import com.ccs.pcbcreator.core.Hole;
import com.ccs.pcbcreator.core.Junction;
import com.ccs.pcbcreator.core.Label;
import com.ccs.pcbcreator.core.Layers;
import com.ccs.pcbcreator.core.NetPort;
import com.ccs.pcbcreator.core.Pad;
import com.ccs.pcbcreator.core.Part;
import com.ccs.pcbcreator.core.Pin;
import com.ccs.pcbcreator.core.Point;
import com.ccs.pcbcreator.core.Project;
import com.ccs.pcbcreator.core.SchematicBus;
import com.ccs.pcbcreator.core.SchematicSheet;
import com.ccs.pcbcreator.core.SchematicTopology;
import com.ccs.pcbcreator.core.Track;
import com.ccs.pcbcreator.core.Via;
import com.ccs.pcbcreator.core.Wire;
import com.ccs.pcbcreator.core.Zone;
import com.ccs.pcbcreator.core.ZoneFiller;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Hardware accelerated, millimetre-based schematic and PCB viewport.
 *
 * <p>The view never mutates the document. A drag has a temporary visual offset and produces a
 * single {@link Listener#onMove} command when committed. This keeps document validation and undo
 * transactions in the editor controller. Reused drawing primitives and viewport culling keep
 * rendering independent of history snapshots; connectivity is cached when a document is supplied.
 */
public final class BoardCanvas extends View {
    public interface Listener {
        void onTap(double x, double y);

        void onSelect(String id);

        void onMove(String id, double x, double y);

        void onPin(String componentId, String pinNumber);

        /** A junction owns a stable graph terminal; the controller applies the wire transaction. */
        default void onJunction(String id) {}

        /**
         * Deliberate bundle selection; the controller still chooses an explicit member/terminal.
         */
        default void onBus(String busId) {}

        void onInspect(String id);

        void onStatus(String text);
    }

    private static final int PCB_BACKGROUND = Color.rgb(14, 23, 34);
    private static final int BOARD_FILL = Color.rgb(20, 43, 43);
    private final int sheetColor,
            sheetGrid,
            symbolColor,
            wireColor,
            selectedWire,
            selectedColor,
            busColor,
            portColor,
            secondaryText,
            errorColor;
    private final boolean ukrainian;
    private static final int ACCENT = Color.rgb(56, 215, 190);
    private static final int[] COPPER_BASE = {
        Color.rgb(242, 113, 89), Color.rgb(86, 162, 250),
        Color.rgb(179, 132, 231), Color.rgb(214, 175, 76),
        Color.rgb(143, 199, 105), Color.rgb(204, 124, 194)
    };
    private static final int[] COPPER = copperPalette();
    private static final float MIN_SCALE = 0.35f;
    private static final float MAX_SCALE = 220f;

    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint();
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final float[] gridPoints = new float[16384];
    private final Map<String, Part> parts = new HashMap<>();
    private final Map<String, Component> componentIndex = new HashMap<>();
    private final Map<String, Assembly.Item> assemblyItems = new HashMap<>();
    private final Map<String, SymbolGeometry> symbols = new HashMap<>();
    private final Map<Part, FootprintBounds> footprints = new IdentityHashMap<>();
    private final Map<String, WireGeometry> wireGeometry = new HashMap<>();
    private final Map<String, SchematicBus> busIndex = new LinkedHashMap<>();
    private final Map<String, BusGeometry> busGeometry = new HashMap<>();
    private final Map<String, BusTapGeometry> tapGeometry = new LinkedHashMap<>();
    private Layers.Snapshot layers;
    private final Map<String, LabelGeometry> labelGeometry = new HashMap<>();
    private final Map<String, PortGeometry> portGeometry = new HashMap<>();
    private final Viewport pcbViewport = new Viewport();
    private Viewport schematicViewport = new Viewport();
    private final Map<String, Viewport> sheetViewports = new LinkedHashMap<>();
    private final Map<String, String> sheetNames = new HashMap<>();
    private final Map<String, Junction> junctionIndex = new HashMap<>();
    private String sheetId = "";
    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;
    private final int touchSlop;
    private final float density;
    private List<Connection> connections = Collections.emptyList();
    private ExecutorService connectivityExecutor;
    private Future<?> connectivityTask;
    private long connectivityGeneration;
    private boolean connectivityReady;
    private ZoneFiller.FillResult zoneFill;
    private final List<FilledIsland> filledIslands = new ArrayList<>();
    private final Set<String> filledZoneIds = new HashSet<>();
    private String zoneFillState = "pending";
    private List<Point> preview = Collections.emptyList();
    private String previewKind = "";
    private Listener listener;
    private Project project;
    private BoardVisualGeometry boardGeometry;
    private boolean schematic;
    private boolean ratsnest = true;
    private String tool = "select";
    private String selected = "";
    private int activeLayer;
    private double grid = 1;
    private float scale = 8;
    private float offsetX;
    private float offsetY;
    private double visibleLeft, visibleTop, visibleRight, visibleBottom;
    private boolean pendingFit = true;
    private boolean restoredViewport;
    private boolean pendingCenter;
    private double deferredCenterX, deferredCenterY;
    private float downX, downY, lastX, lastY, scaleFocusX, scaleFocusY;
    private boolean moved, multiTouch, dragging, doubleTap;
    private String dragId = "";
    private double dragStartX, dragStartY, dragOffsetX, dragOffsetY;
    private double pointerX, pointerY;
    private boolean pointerVisible;
    private String lastStatus = "";
    private DashPathEffect dash;

    public BoardCanvas(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        ukrainian =
                "uk".equals(getResources().getConfiguration().getLocales().get(0).getLanguage());
        sheetColor = context.getColor(R.color.sheet);
        sheetGrid = context.getColor(R.color.sheet_grid);
        symbolColor = context.getColor(R.color.symbol);
        wireColor = context.getColor(R.color.wire);
        selectedWire = context.getColor(R.color.selected_wire);
        selectedColor = context.getColor(R.color.selected_object);
        busColor = context.getColor(R.color.bus);
        portColor = context.getColor(R.color.port);
        secondaryText = context.getColor(Ui.MUTED);
        errorColor = context.getColor(R.color.error);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        text.setTypeface(
                android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL));
        setFocusable(true);
        setFocusableInTouchMode(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setContentDescription(
                "PCB editor canvas. Pinch to zoom, drag to pan. Select a component to move it.");
        scaleDetector =
                new ScaleGestureDetector(
                        context,
                        new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                            @Override
                            public boolean onScaleBegin(ScaleGestureDetector detector) {
                                cancelDrag();
                                multiTouch = true;
                                moved = true;
                                scaleFocusX = detector.getFocusX();
                                scaleFocusY = detector.getFocusY();
                                return true;
                            }

                            @Override
                            public boolean onScale(ScaleGestureDetector detector) {
                                double wx = worldX(scaleFocusX), wy = worldY(scaleFocusY);
                                scale = clampScale(scale * detector.getScaleFactor());
                                offsetX = detector.getFocusX() - (float) (wx * scale);
                                offsetY = detector.getFocusY() - (float) (wy * scale);
                                scaleFocusX = detector.getFocusX();
                                scaleFocusY = detector.getFocusY();
                                updateDash();
                                invalidate();
                                return true;
                            }
                        });
        // Double tap belongs to inspection; reserve scaling for pinch and stylus gestures.
        scaleDetector.setQuickScaleEnabled(false);
        gestureDetector =
                new GestureDetector(
                        context,
                        new GestureDetector.SimpleOnGestureListener() {
                            @Override
                            public boolean onDown(MotionEvent e) {
                                return true;
                            }

                            @Override
                            public boolean onDoubleTap(MotionEvent e) {
                                // Placement and connection tools need every tap, even when pins are
                                // close together.
                                if (!"select".equals(tool) && !"pan".equals(tool)) return false;
                                doubleTap = true;
                                cancelDrag();
                                Hit hit = hitTest(worldX(e.getX()), worldY(e.getY()));
                                if (hit != null) {
                                    select(hit.id);
                                    if (listener != null) listener.onInspect(hit.id);
                                } else {
                                    zoomAt(1.6f, e.getX(), e.getY());
                                }
                                return true;
                            }

                            @Override
                            public void onLongPress(MotionEvent e) {
                                if (multiTouch || moved || !"select".equals(tool)) return;
                                Hit hit = hitTest(worldX(e.getX()), worldY(e.getY()));
                                if (hit != null) {
                                    moved = true;
                                    cancelDrag();
                                    select(hit.id);
                                    if (listener != null) listener.onInspect(hit.id);
                                }
                            }
                        });
        updateDash();
    }

    public void setListener(Listener value) {
        listener = value;
    }

    /**
     * Applies a previously resolved, detached assembly projection once per workspace refresh. Call
     * after setProject; null explicitly restores the authored Base assembly. A replacement document
     * clears the projection so a stale variant cannot leak into another snapshot. Fitting only
     * changes body/label presentation; terminals, pads and connectivity stay physical.
     */
    public void setAssembly(Assembly.Snapshot assembly) {
        Map<String, Assembly.Item> next = new HashMap<>();
        if (assembly != null) {
            if (project == null
                    || !project.id.equals(assembly.projectId)
                    || assembly.items.size() != componentIndex.size())
                throw new IllegalArgumentException("Assembly does not match the displayed project");
            for (Assembly.Item item : assembly.items) {
                if (!componentIndex.containsKey(item.componentId)
                        || next.put(item.componentId, item) != null)
                    throw new IllegalArgumentException("Assembly has stale component identities");
            }
        }
        assemblyItems.clear();
        assemblyItems.putAll(next);
        invalidate();
    }

    private boolean fitted(Component component) {
        Assembly.Item item = assemblyItems.get(component.id);
        return item == null ? component.fitted : item.fitted;
    }

    private String assemblyValue(Component component) {
        Assembly.Item item = assemblyItems.get(component.id);
        return item == null ? component.value : item.value;
    }

    public void setProject(Project value) {
        boolean first = project == null;
        String previousSheet = sheetId;
        boolean differentDocument =
                project != null && value != null && !project.id.equals(value.id);
        if (differentDocument) {
            sheetViewports.clear();
            schematicViewport = new Viewport();
            sheetId = "";
            pcbViewport.valid = schematicViewport.valid = false;
            pendingFit = true;
            pendingCenter = false;
            restoredViewport = false;
        }
        project = value;
        assemblyItems.clear();
        layers = value == null ? null : Layers.of(value);
        if (layers != null && !layers.active(activeLayer)) activeLayer = 0;
        boardGeometry = value == null ? null : new BoardVisualGeometry(value);
        sheetNames.clear();
        junctionIndex.clear();
        sheetNames.put("", value == null ? "Root" : value.name);
        if (value != null) {
            for (SchematicSheet sheet : value.sheets) sheetNames.put(sheet.id, sheet.name);
            for (Junction junction : value.junctions) junctionIndex.put(junction.id, junction);
        }
        sheetViewports.keySet().retainAll(sheetNames.keySet());
        if (!sheetNames.containsKey(sheetId)) sheetId = "";
        if (sheetViewports.containsKey(sheetId)) schematicViewport = sheetViewports.get(sheetId);
        else sheetViewports.put(sheetId, schematicViewport);
        zoneFill = null;
        filledIslands.clear();
        filledZoneIds.clear();
        zoneFillState = "pending";
        parts.clear();
        symbols.clear();
        footprints.clear();
        componentIndex.clear();
        wireGeometry.clear();
        busIndex.clear();
        busGeometry.clear();
        tapGeometry.clear();
        labelGeometry.clear();
        portGeometry.clear();
        if (value != null) {
            for (Component component : value.components) {
                componentIndex.put(component.id, component);
                Part part = value.part(component.libraryId);
                if (part != null) {
                    parts.put(component.id, part);
                    if (!symbols.containsKey(part.id))
                        symbols.put(part.id, new SymbolGeometry(part));
                    if (!footprints.containsKey(part))
                        footprints.put(part, new FootprintBounds(part));
                }
            }
            SchematicTopology.Index topology = new SchematicTopology.Index(value);
            BusTopology.Index buses = new BusTopology.Index(value);
            for (SchematicBus bus : value.buses) {
                busIndex.put(bus.id, bus);
                busGeometry.put(bus.id, new BusGeometry(bus));
            }
            for (BusTap tap : value.busTaps) {
                SchematicBus bus = buses.buses.get(tap.busId);
                BusMember member = buses.member(tap.busId, tap.memberId);
                tapGeometry.put(
                        tap.id,
                        new BusTapGeometry(
                                tap, bus, member, topology.position(BusTopology.terminal(tap))));
            }
            for (Wire wire : value.wires) {
                Point from = topology.position(SchematicTopology.start(wire));
                Point to = topology.position(SchematicTopology.end(wire));
                wireGeometry.put(wire.id, new WireGeometry(wire, from, to));
            }
            for (NetPort port : value.ports) {
                Component component = componentIndex.get(port.componentId);
                Point anchor = topology.position(SchematicTopology.terminal(port));
                portGeometry.put(port.id, new PortGeometry(port, anchor, component));
            }
            setContentDescription(
                    (schematic ? "Schematic" : "PCB")
                            + " for "
                            + value.name
                            + ", "
                            + value.components.size()
                            + " components. Tool: "
                            + tool
                            + ". Pinch to zoom and drag to pan.");
        }
        updateConnectivity(value);
        if (schematic && !previousSheet.equals(sheetId) && !differentDocument) {
            if (schematicViewport.valid) restoreViewport(schematicViewport);
            else pendingFit = true;
            selected = "";
        }
        if (first && !restoredViewport) pendingFit = true;
        if (pendingFit && getWidth() > 0 && getHeight() > 0) fit();
        invalidate();
    }

    public void setSchematic(boolean value) {
        if (schematic == value) return;
        rememberViewport();
        schematic = value;
        if (project != null)
            setContentDescription(
                    (schematic ? "Schematic" : "PCB")
                            + " for "
                            + project.name
                            + ". Tool: "
                            + tool
                            + ". Pinch to zoom and drag to pan.");
        cancelDrag();
        clearPreview();
        resetGestureSequence();
        pointerVisible = false;
        Viewport target = schematic ? schematicViewport : pcbViewport;
        if (target.valid) restoreViewport(target);
        else {
            pendingCenter = false;
            fit();
        }
    }

    /** Selects one schematic page; PCB geometry and its viewport always span the whole project. */
    public void setSheet(String value) {
        String target = value == null ? "" : value;
        if (!target.isEmpty() && !sheetNames.containsKey(target))
            throw new IllegalArgumentException("Unknown schematic sheet: " + target);
        if (target.equals(sheetId)) return;
        if (schematic) rememberViewport();
        sheetId = target;
        schematicViewport = sheetViewports.get(target);
        if (schematicViewport == null) {
            if (sheetViewports.size() >= SchematicTopology.MAX_SHEETS + 1)
                throw new IllegalArgumentException("Too many schematic viewports");
            schematicViewport = new Viewport();
            sheetViewports.put(target, schematicViewport);
        }
        cancelDrag();
        clearPreview();
        resetGestureSequence();
        pointerVisible = false;
        if (schematic) {
            select("");
            if (schematicViewport.valid) restoreViewport(schematicViewport);
            else {
                pendingCenter = false;
                fit();
            }
        }
        invalidate();
    }

    public String sheet() {
        return sheetId;
    }

    public String getSheet() {
        return sheetId;
    }

    public void setTool(String value) {
        tool = value == null ? "select" : value;
        cancelDrag();
        pointerVisible = false;
        if (project != null)
            setContentDescription(
                    (schematic ? "Schematic" : "PCB")
                            + " for "
                            + project.name
                            + ". Tool: "
                            + tool
                            + ". Pinch to zoom and drag to pan.");
        invalidate();
    }

    public void setSelected(String value) {
        selected = value == null ? "" : value;
        invalidate();
    }

    /**
     * Use the indexed snapshot and the active assembly without copying the project on every tap.
     */
    public String selectedPartLabel() {
        Component component = componentIndex.get(selected);
        if (component == null || (schematic && !sheetId.equals(component.sheetId))) return null;
        String value = assemblyValue(component);
        return component.reference
                + (value == null || value.isEmpty() ? "" : " · " + value)
                + (fitted(component) ? "" : " · DNP");
    }

    public boolean canRotateSelection() {
        Component component = componentIndex.get(selected);
        return component != null && !component.locked;
    }

    public void setLayer(int value) {
        if (value < 0 || value >= Layers.MAX_COPPER)
            throw new IllegalArgumentException("Unknown copper layer: " + value);
        if (layers != null) layers.require(value);
        activeLayer = value;
        invalidate();
    }

    public int getLayer() {
        return activeLayer;
    }

    public void setGrid(double value) {
        if (Double.isFinite(value) && value > 0 && value <= 100) {
            grid = value;
            invalidate();
        }
    }

    public void setRatsnest(boolean value) {
        if (ratsnest == value) return;
        ratsnest = value;
        if (!value || !connectivityReady) updateConnectivity(project);
        invalidate();
    }

    /**
     * Accepts controller-computed copper only for the current geometry fingerprint. No JTS
     * operation runs on the UI thread. Cached even-odd paths retain every clearance/drill void and
     * are reused between frames. New documents clear their old fill immediately; invalid or stale
     * results cannot display copper.
     */
    public void setZoneFill(ZoneFiller.FillResult value) {
        zoneFill = null;
        filledIslands.clear();
        filledZoneIds.clear();
        zoneFillState = "pending";
        String failure = null;
        if (value != null && project != null) {
            if (!value.valid()) {
                zoneFillState = "invalid";
                failure =
                        "Unable to fill copper zones: "
                                + (value.issues.isEmpty()
                                        ? "Invalid geometry"
                                        : value.issues.get(0).message);
            } else if (project.zones.isEmpty() && !value.zones.isEmpty()
                    || !project.zones.isEmpty()
                            && (value.zones.size() != project.zones.size()
                                    || !value.fingerprint.equals(
                                            ZoneFiller.fingerprint(project)))) {
                zoneFillState = "stale";
                failure = "Copper fill is out of date; calculate the current document again.";
            } else {
                zoneFill = value;
                for (ZoneFiller.FilledZone zone : value.zones) {
                    filledZoneIds.add(zone.id);
                    for (ZoneFiller.Polygon polygon : zone.polygons)
                        filledIslands.add(new FilledIsland(zone, polygon));
                }
            }
        }
        updateConnectivity(project);
        if (failure != null && listener != null) listener.onStatus(failure);
        invalidate();
    }

    /** Expensive physical connectivity never blocks touch dispatch or a document load. */
    private void updateConnectivity(Project snapshot) {
        final long generation = ++connectivityGeneration;
        if (connectivityTask != null) {
            connectivityTask.cancel(true);
            connectivityTask = null;
        }
        if (connectivityExecutor instanceof ThreadPoolExecutor)
            ((ThreadPoolExecutor) connectivityExecutor).purge();
        connections = Collections.emptyList();
        connectivityReady = false;
        if (snapshot == null || !ratsnest || !isAttachedToWindow()) return;
        // The controller owns the one certified fill; connectivity must never refill through JTS
        // here.
        if (!snapshot.zones.isEmpty() && zoneFill == null) return;
        final ZoneFiller.FillResult certifiedFill = snapshot.zones.isEmpty() ? null : zoneFill;
        if (connectivityExecutor == null || connectivityExecutor.isShutdown()) {
            connectivityExecutor =
                    new ThreadPoolExecutor(
                            1,
                            1,
                            0,
                            TimeUnit.MILLISECONDS,
                            new ArrayBlockingQueue<>(1),
                            runnable -> {
                                Thread worker = new Thread(runnable, "PCB-ratsnest");
                                worker.setDaemon(true);
                                return worker;
                            });
        }
        connectivityTask =
                connectivityExecutor.submit(
                        () -> {
                            List<Connection> result;
                            String failure = null;
                            try {
                                result = Connectivity.ratsnest(snapshot, certifiedFill);
                            } catch (IllegalArgumentException exception) {
                                result = Collections.emptyList();
                                failure =
                                        "Unable to calculate unrouted connections: "
                                                + exception.getMessage();
                            }
                            final List<Connection> calculated = result;
                            final String message = failure;
                            post(
                                    () -> {
                                        if (generation != connectivityGeneration) return;
                                        connections = calculated;
                                        connectivityReady = message == null;
                                        connectivityTask = null;
                                        if (message != null && listener != null)
                                            listener.onStatus(message);
                                        invalidate();
                                    });
                        });
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (project != null && !connectivityReady && connectivityExecutor == null)
            updateConnectivity(project);
    }

    @Override
    protected void onDetachedFromWindow() {
        ++connectivityGeneration;
        if (connectivityTask != null) {
            connectivityTask.cancel(true);
            connectivityTask = null;
        }
        if (connectivityExecutor != null) {
            connectivityExecutor.shutdownNow();
            connectivityExecutor = null;
        }
        connections = Collections.emptyList();
        connectivityReady = false;
        cancelDrag();
        long now = android.os.SystemClock.uptimeMillis();
        MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0, 0, 0);
        gestureDetector.onTouchEvent(cancel);
        scaleDetector.onTouchEvent(cancel);
        cancel.recycle();
        super.onDetachedFromWindow();
    }

    /** Supplies an immutable visual draft; the controller owns its edit transaction. */
    public void setPreview(List<Point> points, String kind) {
        preview = points == null ? Collections.emptyList() : new ArrayList<>(points);
        previewKind = kind == null ? tool : kind;
        invalidate();
    }

    public void clearPreview() {
        preview = Collections.emptyList();
        previewKind = "";
        invalidate();
    }

    public Point center() {
        return new Point(worldX(getWidth() / 2f), worldY(getHeight() / 2f));
    }

    /** Converts document millimetres to local view pixels for overlays and native input tests. */
    public android.graphics.PointF screenPosition(double x, double y) {
        return new android.graphics.PointF(
                (float) (x * scale + offsetX), (float) (y * scale + offsetY));
    }

    public void focus(double x, double y) {
        if (!Double.isFinite(x) || !Double.isFinite(y)) return;
        offsetX = getWidth() / 2f - (float) (x * scale);
        offsetY = getHeight() / 2f - (float) (y * scale);
        pendingCenter = getWidth() == 0 || getHeight() == 0;
        deferredCenterX = x;
        deferredCenterY = y;
        pendingFit = false;
        invalidate();
    }

    public void zoomBy(float factor) {
        zoomAt(factor, getWidth() / 2f, getHeight() / 2f);
    }

    /** Fits document extents, including objects beyond the board edge for DRC inspection. */
    public void fit() {
        if (project == null || getWidth() == 0 || getHeight() == 0) {
            pendingFit = true;
            return;
        }
        double left = schematic ? Double.POSITIVE_INFINITY : boardGeometry.left;
        double top = schematic ? Double.POSITIVE_INFINITY : boardGeometry.top;
        double right = schematic ? Double.NEGATIVE_INFINITY : boardGeometry.right;
        double bottom = schematic ? Double.NEGATIVE_INFINITY : boardGeometry.bottom;
        for (Component component : project.components) {
            if (schematic && !sheetId.equals(component.sheetId)) continue;
            Part part = parts.get(component.id);
            double radius =
                    part == null
                            ? 5
                            : (schematic
                                            ? Math.hypot(part.width, part.height) / 2
                                            : footprints.get(part).radius)
                                    + 5;
            if (schematic && part != null) {
                for (Pin pin : part.pins) radius = Math.max(radius, Math.hypot(pin.x, pin.y) + 5);
            }
            double x = schematic ? component.sx : component.x,
                    y = schematic ? component.sy : component.y;
            left = Math.min(left, x - radius);
            top = Math.min(top, y - radius);
            right = Math.max(right, x + radius);
            bottom = Math.max(bottom, y + radius);
        }
        if (schematic) {
            for (BusGeometry geometry : busGeometry.values()) {
                if (!sheetId.equals(geometry.bus.sheetId)) continue;
                left = Math.min(left, geometry.left - 3);
                top = Math.min(top, geometry.top - 4);
                right = Math.max(right, geometry.right + 3);
                bottom = Math.max(bottom, geometry.bottom + 3);
            }
            for (BusTapGeometry geometry : tapGeometry.values()) {
                if (!sheetId.equals(geometry.bus.sheetId)) continue;
                left = Math.min(left, Math.min(geometry.tap.x, geometry.endpoint.x) - 2);
                top = Math.min(top, Math.min(geometry.tap.y, geometry.endpoint.y) - 2);
                right = Math.max(right, Math.max(geometry.tap.x, geometry.endpoint.x) + 2);
                bottom = Math.max(bottom, Math.max(geometry.tap.y, geometry.endpoint.y) + 2);
            }
            for (Wire wire : project.wires) {
                if (!sheetId.equals(wire.sheetId)) continue;
                WireGeometry geometry = wireGeometry.get(wire.id);
                if (geometry == null) continue;
                left = Math.min(left, geometry.left);
                top = Math.min(top, geometry.top);
                right = Math.max(right, geometry.right);
                bottom = Math.max(bottom, geometry.bottom);
            }
            for (Junction junction : project.junctions) {
                if (!sheetId.equals(junction.sheetId)) continue;
                left = Math.min(left, junction.x - 1);
                top = Math.min(top, junction.y - 1);
                right = Math.max(right, junction.x + 1);
                bottom = Math.max(bottom, junction.y + 1);
            }
            for (NetPort port : project.ports) {
                if (!sheetId.equals(port.sheetId)) continue;
                PortGeometry geometry = portGeometry.get(port.id);
                if (geometry == null) continue;
                double end = geometry.x + geometry.direction * (4 + geometry.displayName.length());
                left = Math.min(left, Math.min(geometry.x, end));
                right = Math.max(right, Math.max(geometry.x, end));
                top = Math.min(top, geometry.y - 3);
                bottom = Math.max(bottom, geometry.y + 1);
            }
        } else {
            for (Track track : project.tracks)
                for (Point p : track.points) {
                    left = Math.min(left, p.x - track.width);
                    top = Math.min(top, p.y - track.width);
                    right = Math.max(right, p.x + track.width);
                    bottom = Math.max(bottom, p.y + track.width);
                }
            for (Via via : project.vias) {
                left = Math.min(left, via.x - via.diameter);
                top = Math.min(top, via.y - via.diameter);
                right = Math.max(right, via.x + via.diameter);
                bottom = Math.max(bottom, via.y + via.diameter);
            }
            for (Hole hole : project.holes) {
                left = Math.min(left, hole.x - hole.diameter / 2);
                top = Math.min(top, hole.y - hole.diameter / 2);
                right = Math.max(right, hole.x + hole.diameter / 2);
                bottom = Math.max(bottom, hole.y + hole.diameter / 2);
            }
            for (Label label : project.labels) {
                LabelGeometry geometry = labelBounds(label);
                left = Math.min(left, geometry.left);
                top = Math.min(top, geometry.top);
                right = Math.max(right, geometry.right);
                bottom = Math.max(bottom, geometry.bottom);
            }
            for (Zone zone : project.zones)
                for (Point p : zone.points) {
                    left = Math.min(left, p.x);
                    top = Math.min(top, p.y);
                    right = Math.max(right, p.x);
                    bottom = Math.max(bottom, p.y);
                }
        }
        if (!Double.isFinite(left)) {
            left = 0;
            top = 0;
            right = 80;
            bottom = 60;
        }
        double width = Math.max(10, right - left), height = Math.max(10, bottom - top);
        float margin = 32 * density;
        scale =
                clampScale(
                        (float)
                                Math.min(
                                        Math.max(20, getWidth() - margin * 2) / width,
                                        Math.max(20, getHeight() - margin * 2) / height));
        offsetX = getWidth() / 2f - (float) ((left + right) * .5 * scale);
        offsetY = getHeight() / 2f - (float) ((top + bottom) * .5 * scale);
        pendingFit = false;
        pendingCenter = false;
        updateDash();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (pendingCenter) {
            offsetX = w / 2f - (float) (deferredCenterX * scale);
            offsetY = h / 2f - (float) (deferredCenterY * scale);
            pendingCenter = false;
        } else if (pendingFit || (oldw == 0 && !restoredViewport)) fit();
        else if (oldw > 0 && oldh > 0) {
            offsetX += (w - oldw) * .5f;
            offsetY += (h - oldh) * .5f;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(schematic ? sheetColor : PCB_BACKGROUND);
        visibleLeft = worldX(-40 * density);
        visibleTop = worldY(-40 * density);
        visibleRight = worldX(getWidth() + 40 * density);
        visibleBottom = worldY(getHeight() + 40 * density);
        if (project == null) return;
        if (!schematic) {
            int boardSave = canvas.save();
            canvas.translate(offsetX, offsetY);
            canvas.scale(scale, scale);
            fill.setColor(BOARD_FILL);
            canvas.drawPath(boardGeometry.material, fill);
            canvas.restoreToCount(boardSave);
        }
        drawGrid(canvas);
        int save = canvas.save();
        canvas.translate(offsetX, offsetY);
        canvas.scale(scale, scale);
        if (schematic) {
            for (BusGeometry geometry : busGeometry.values())
                if (sheetId.equals(geometry.bus.sheetId)) drawBus(canvas, geometry);
            for (BusTapGeometry geometry : tapGeometry.values())
                if (sheetId.equals(geometry.bus.sheetId)) drawBusTap(canvas, geometry);
            for (Wire wire : project.wires)
                if (sheetId.equals(wire.sheetId)) drawWire(canvas, wire);
            for (Component component : project.components)
                if (sheetId.equals(component.sheetId)) drawSymbol(canvas, component);
            for (Junction junction : project.junctions)
                if (sheetId.equals(junction.sheetId)) drawJunction(canvas, junction);
            for (NetPort port : project.ports)
                if (sheetId.equals(port.sheetId)) drawPort(canvas, port);
        } else {
            drawOutline(canvas);
            for (FilledIsland island : filledIslands)
                if (island.layer != activeLayer) drawFilledIsland(canvas, island);
            for (FilledIsland island : filledIslands)
                if (island.layer == activeLayer) drawFilledIsland(canvas, island);
            for (Zone zone : project.zones) drawZone(canvas, zone);
            // The active copper layer is painted last, so routing remains readable.
            for (Track track : project.tracks)
                if (track.layer != activeLayer) drawTrack(canvas, track);
            for (Track track : project.tracks)
                if (track.layer == activeLayer) drawTrack(canvas, track);
            if (ratsnest) drawRatsnest(canvas);
            for (Component component : project.components) drawFootprint(canvas, component);
            for (Via via : project.vias) drawVia(canvas, via);
            for (Hole hole : project.holes) drawHole(canvas, hole);
            for (Label label : project.labels) drawLabel(canvas, label);
        }
        drawPreview(canvas);
        canvas.restoreToCount(save);
        drawViewportLegend(canvas);
    }

    private void drawGrid(Canvas canvas) {
        double spacing = grid;
        while (spacing * scale < 12 * density) spacing *= 2;
        double x0 = Math.ceil(worldX(0) / spacing) * spacing;
        double y0 = Math.ceil(worldY(0) / spacing) * spacing;
        gridPaint.setColor(schematic ? sheetGrid : Color.rgb(58, 80, 89));
        gridPaint.setStrokeWidth(Math.max(1, 1.4f * density));
        gridPaint.setStrokeCap(Paint.Cap.ROUND);
        int count = 0;
        for (double x = x0; x <= worldX(getWidth()); x += spacing) {
            for (double y = y0; y <= worldY(getHeight()); y += spacing) {
                gridPoints[count++] = (float) (x * scale + offsetX);
                gridPoints[count++] = (float) (y * scale + offsetY);
                if (count == gridPoints.length) {
                    canvas.drawPoints(gridPoints, 0, count, gridPaint);
                    count = 0;
                }
            }
        }
        if (count > 0) canvas.drawPoints(gridPoints, 0, count, gridPaint);
    }

    private void drawOutline(Canvas canvas) {
        configureStroke(Color.rgb(146, 196, 186), 1.5f * density / scale);
        canvas.drawPath(boardGeometry.material, stroke);
        screenText(
                canvas,
                String.format(
                        Locale.US,
                        "%.1f × %.1f mm",
                        boardGeometry.right - boardGeometry.left,
                        boardGeometry.bottom - boardGeometry.top),
                boardGeometry.left + .8,
                boardGeometry.top - .9,
                Color.rgb(146, 178, 181),
                11);
        configureStroke(Color.rgb(109, 147, 153), density / scale);
        float cross = 5 * density / scale;
        canvas.drawLine(-cross, 0, cross, 0, stroke);
        canvas.drawLine(0, -cross, 0, cross, stroke);
    }

    private void drawTrack(Canvas canvas, Track track) {
        if (!layers.active(track.layer)) return;
        if (!polylineVisible(track.points, track.width)) return;
        boolean isSelected = selected.equals(track.id);
        if (isSelected) {
            configureStroke(ACCENT, (float) track.width + 5 * density / scale);
            stroke.setAlpha(140);
            polyline(canvas, track.points, stroke, false);
        }
        configureStroke(copperColor(track.layer), Math.max((float) track.width, density / scale));
        stroke.setAlpha(track.layer == activeLayer ? 255 : 110);
        polyline(canvas, track.points, stroke, false);
    }

    private void drawVia(Canvas canvas, Via via) {
        if (!visible(via.x, via.y, via.diameter)) return;
        if (selected.equals(via.id)) {
            configureStroke(ACCENT, 2 * density / scale);
            canvas.drawCircle(
                    (float) via.x,
                    (float) via.y,
                    (float) via.diameter / 2 + 3 * density / scale,
                    stroke);
        }
        fill.setColor(Color.rgb(223, 188, 101));
        canvas.drawCircle((float) via.x, (float) via.y, (float) via.diameter / 2, fill);
        fill.setColor(PCB_BACKGROUND);
        canvas.drawCircle((float) via.x, (float) via.y, (float) via.drill / 2, fill);
        configureStroke(Color.rgb(248, 216, 143), density / scale);
        canvas.drawCircle((float) via.x, (float) via.y, (float) via.diameter / 2, stroke);
    }

    private void drawZone(Canvas canvas, Zone zone) {
        if (!layers.active(zone.layer)) return;
        if (zone.points.size() < 2 || !polylineVisible(zone.points, 1)) return;
        makePath(zone.points, true);
        configureStroke(
                selected.equals(zone.id) ? ACCENT : copperColor(zone.layer),
                1.2f * density / scale);
        boolean filled = filledZoneIds.contains(zone.id);
        stroke.setAlpha(170);
        stroke.setPathEffect(filled && !selected.equals(zone.id) ? null : dash);
        canvas.drawPath(path, stroke);
        stroke.setPathEffect(null);
        Point first = zone.points.get(0);
        screenText(
                canvas,
                (filled ? "" : "invalid".equals(zoneFillState) ? "FILL ERROR " : "FILL PENDING ")
                        + (zone.net == null ? "" : zone.net),
                first.x,
                first.y - .5,
                copperColor(zone.layer),
                10);
    }

    private void drawFilledIsland(Canvas canvas, FilledIsland island) {
        if (!layers.active(island.layer)) return;
        if (!rectVisible(island.left, island.top, island.right, island.bottom)) return;
        fill.setColor(copperColor(island.layer));
        fill.setAlpha(island.layer == activeLayer ? 120 : 55);
        canvas.drawPath(island.path, fill);
    }

    private void drawRatsnest(Canvas canvas) {
        configureStroke(Color.rgb(134, 187, 174), density / scale);
        stroke.setAlpha(135);
        stroke.setPathEffect(dash);
        for (Connection connection : connections) {
            if (!segmentVisible(
                    connection.from.x, connection.from.y, connection.to.x, connection.to.y, 1))
                continue;
            canvas.drawLine(
                    (float) connection.from.x,
                    (float) connection.from.y,
                    (float) connection.to.x,
                    (float) connection.to.y,
                    stroke);
        }
        stroke.setPathEffect(null);
    }

    private void drawFootprint(Canvas canvas, Component component) {
        Part part = parts.get(component.id);
        double x = componentX(component), y = componentY(component);
        double radius = part == null ? 5 : footprints.get(part).radius + 3;
        if (!visible(x, y, radius)) return;
        if (part == null) {
            drawMissing(canvas, component, x, y);
            return;
        }
        int save = canvas.save();
        canvas.translate((float) x, (float) y);
        canvas.rotate((float) component.rotation);
        if (component.bottom) canvas.scale(-1, 1);
        float halfWidth = (float) part.width / 2, halfHeight = (float) part.height / 2;
        boolean isSelected = selected.equals(component.id);
        if (isSelected) {
            fill.setColor(ACCENT);
            fill.setAlpha(22);
            canvas.drawRect(
                    -halfWidth - .7f, -halfHeight - .7f, halfWidth + .7f, halfHeight + .7f, fill);
            configureStroke(ACCENT, 1.8f * density / scale);
            canvas.drawRect(
                    -halfWidth - .7f, -halfHeight - .7f, halfWidth + .7f, halfHeight + .7f, stroke);
        }
        boolean populated = fitted(component);
        configureStroke(
                !populated
                        ? Color.rgb(122, 132, 141)
                        : component.bottom ? Color.rgb(146, 169, 190) : Color.rgb(210, 220, 212),
                Math.max(.12f, density / scale));
        canvas.drawRect(-halfWidth, -halfHeight, halfWidth, halfHeight, stroke);
        if (!populated) drawDnpMark(canvas, halfWidth, halfHeight);
        if (part.pads.size() > 4 && halfWidth > 1 && halfHeight > 1) {
            canvas.drawArc(-1, -halfHeight - .65f, 1, -halfHeight + .65f, 0, 180, false, stroke);
        }
        for (Pad pad : part.pads) {
            // An inner-copper editor displays through pads, never surface pads as inner copper.
            if (!Layers.outer(activeLayer) && pad.drill <= 0) continue;
            if (!isSelected && Math.max(pad.width, pad.height) * scale < .75f) continue;
            fill.setColor(
                    pad.drill > 0
                            ? Color.rgb(215, 189, 105)
                            : copperColor(component.bottom ? 1 : 0));
            fill.setAlpha(pad.drill <= 0 && (component.bottom ? 1 : 0) != activeLayer ? 110 : 255);
            rect.set(
                    (float) (pad.x - pad.width / 2),
                    (float) (pad.y - pad.height / 2),
                    (float) (pad.x + pad.width / 2),
                    (float) (pad.y + pad.height / 2));
            float padRadius = pad.round ? (float) Math.min(pad.width, pad.height) / 2 : 0;
            canvas.drawRoundRect(rect, padRadius, padRadius, fill);
            if (pad.drill > 0) {
                fill.setColor(PCB_BACKGROUND);
                canvas.drawCircle((float) pad.x, (float) pad.y, (float) pad.drill / 2, fill);
            }
            if (Math.min(pad.width, pad.height) * scale > 17 * density && pad.drill <= 0) {
                screenText(
                        canvas,
                        pad.number,
                        pad.x,
                        pad.y + 3 * density / scale,
                        PCB_BACKGROUND,
                        9,
                        Paint.Align.CENTER);
            }
        }
        canvas.restoreToCount(save);
        double rotation = Math.toRadians(component.rotation);
        double labelExtent =
                Math.abs(Math.sin(rotation)) * halfWidth
                        + Math.abs(Math.cos(rotation)) * halfHeight;
        boolean readableLabels =
                isSelected || Math.max(part.width, part.height) * scale >= 22 * density;
        if (readableLabels)
            screenText(
                    canvas,
                    component.reference
                            + (populated ? "" : " · DNP")
                            + (component.locked ? " •" : ""),
                    x - part.width / 2,
                    y - labelExtent - 1,
                    isSelected ? ACCENT : Color.rgb(220, 232, 224),
                    13);
        String value = assemblyValue(component);
        if (readableLabels
                && (isSelected || scale > 8 * density)
                && value != null
                && !value.isEmpty()) {
            screenText(
                    canvas,
                    value,
                    x - part.width / 2,
                    y + labelExtent + Math.max(2, 14 * density / scale),
                    Color.rgb(157, 182, 183),
                    10);
        }
    }

    /** Bundles are distinct strokes; an intersection with any drawing has no graph meaning. */
    private void drawBus(Canvas canvas, BusGeometry geometry) {
        SchematicBus bus = geometry.bus;
        if (!rectVisible(geometry.left, geometry.top - 4, geometry.right, geometry.bottom + 3))
            return;
        boolean focused = selected.equals(bus.id);
        int color = focused ? selectedColor : busColor;
        configureStroke(color, (focused ? 3.5f : 2.5f) * density / scale);
        makePath(bus.points, false);
        canvas.drawPath(path, stroke);
        Point anchor = bus.points.get(0);
        if (focused
                || (geometry.right - geometry.left + geometry.bottom - geometry.top) * scale
                        >= 28 * density) {
            screenText(
                    canvas,
                    bus.name + " [" + bus.members.size() + "]",
                    anchor.x,
                    anchor.y - 1,
                    color,
                    11);
        }
    }

    /** The scalar lead is drawn only for a stored stable member/terminal association. */
    private void drawBusTap(Canvas canvas, BusTapGeometry geometry) {
        BusTap tap = geometry.tap;
        double ex = wireX(geometry.endpoint.x, geometry.endpointId),
                ey = wireY(geometry.endpoint.y, geometry.endpointId);
        if (!segmentVisible(tap.x, tap.y, ex, ey, 3)) return;
        boolean focused = selected.equals(tap.id);
        int color = focused ? selectedWire : wireColor;
        configureStroke(color, (focused ? 2f : 1.2f) * density / scale);
        canvas.drawLine((float) tap.x, (float) tap.y, (float) ex, (float) ey, stroke);
        // A diamond distinguishes one explicit member from a scalar junction shorting all strokes.
        float radius = 3 * density / scale;
        path.reset();
        path.moveTo((float) tap.x - radius, (float) tap.y);
        path.lineTo((float) tap.x, (float) tap.y - radius);
        path.lineTo((float) tap.x + radius, (float) tap.y);
        path.lineTo((float) tap.x, (float) tap.y + radius);
        path.close();
        fill.setColor(color);
        fill.setAlpha(255);
        canvas.drawPath(path, fill);
        if (focused || Math.hypot(ex - tap.x, ey - tap.y) * scale >= 28 * density)
            screenText(
                    canvas,
                    geometry.member.name,
                    tap.x + 4 * density / scale,
                    tap.y - 4 * density / scale,
                    color,
                    10);
    }

    private SchematicBus nearestBus(double x, double y, double tolerance) {
        double bestDistance = tolerance * tolerance;
        SchematicBus result = null;
        for (SchematicBus bus : project.buses) {
            if (!sheetId.equals(bus.sheetId)) continue;
            BusGeometry geometry = busGeometry.get(bus.id);
            if (geometry == null
                    || x < geometry.left - tolerance
                    || x > geometry.right + tolerance
                    || y < geometry.top - tolerance
                    || y > geometry.bottom + tolerance) continue;
            for (int i = 1; i < bus.points.size(); i++) {
                Point a = bus.points.get(i - 1), b = bus.points.get(i);
                double distance = segmentDistanceSquared(x, y, a.x, a.y, b.x, b.y);
                if (distance <= bestDistance) {
                    bestDistance = distance;
                    result = bus;
                }
            }
        }
        return result;
    }

    private void drawSymbol(Canvas canvas, Component component) {
        Part part = parts.get(component.id);
        double x = componentX(component), y = componentY(component);
        if (part == null) {
            if (visible(x, y, 5)) drawMissing(canvas, component, x, y);
            return;
        }
        SymbolGeometry symbol = symbols.get(part.id);
        double maxX = symbol.maxX, maxY = symbol.maxY, radius = symbol.radius;
        if (!visible(x, y, radius)) return;
        int save = canvas.save();
        canvas.translate((float) x, (float) y);
        canvas.rotate((float) component.schematicRotation);
        boolean isSelected = selected.equals(component.id);
        float halfWidth = symbol.halfWidth, halfHeight = symbol.halfHeight;
        if (isSelected) {
            fill.setColor(ACCENT);
            fill.setAlpha(30);
            canvas.drawRoundRect(
                    -(float) maxX - 1,
                    -(float) maxY - 2,
                    (float) maxX + 1,
                    (float) maxY + 2,
                    .6f,
                    .6f,
                    fill);
        }
        boolean populated = fitted(component);
        configureStroke(
                isSelected ? selectedColor : populated ? symbolColor : Color.rgb(136, 143, 151),
                Math.max(.17f, 1.2f * density / scale));
        if (symbol.kind == SymbolGeometry.RESISTOR) {
            drawTwoPinLeads(canvas, part, 2.5f);
            canvas.drawRect(-2.5f, -.9f, 2.5f, .9f, stroke);
        } else if (symbol.kind == SymbolGeometry.CAPACITOR) {
            drawTwoPinLeads(canvas, part, .6f);
            canvas.drawLine(-.6f, -2, -.6f, 2, stroke);
            canvas.drawLine(.6f, -2, .6f, 2, stroke);
            if (symbol.polar) {
                screenText(canvas, "+", -2, -2.5, symbolColor, 11);
            }
        } else if (symbol.kind == SymbolGeometry.DIODE) {
            drawTwoPinLeads(canvas, part, 1.5f);
            int diodeSave = canvas.save();
            canvas.scale(symbol.cathodeRight ? 1 : -1, 1);
            path.reset();
            path.moveTo(-1.5f, -1.7f);
            path.lineTo(1.5f, 0);
            path.lineTo(-1.5f, 1.7f);
            path.close();
            canvas.drawPath(path, stroke);
            canvas.drawLine(1.5f, -1.7f, 1.5f, 1.7f, stroke);
            if (symbol.led) {
                canvas.drawLine(.3f, -2.2f, 1.5f, -3.4f, stroke);
                canvas.drawLine(1.4f, -1.9f, 2.6f, -3.1f, stroke);
                canvas.drawLine(1.5f, -3.4f, 1.1f, -3.4f, stroke);
                canvas.drawLine(2.6f, -3.1f, 2.2f, -3.1f, stroke);
            }
            canvas.restoreToCount(diodeSave);
        } else if (symbol.kind == SymbolGeometry.GROUND) {
            for (Pin pin : part.pins) canvas.drawLine((float) pin.x, (float) pin.y, 0, 0, stroke);
            canvas.drawLine(-2, 0, 2, 0, stroke);
            canvas.drawLine(-1.4f, .7f, 1.4f, .7f, stroke);
            canvas.drawLine(-.7f, 1.4f, .7f, 1.4f, stroke);
        } else if (symbol.kind == SymbolGeometry.INDUCTOR) {
            drawTwoPinLeads(canvas, part, 2.5f);
            for (int i = 0; i < 4; i++)
                canvas.drawArc(
                        -2.5f + i * 1.25f,
                        -1.25f,
                        -1.25f + i * 1.25f,
                        1.25f,
                        180,
                        180,
                        false,
                        stroke);
        } else if (symbol.kind == SymbolGeometry.TRANSISTOR) {
            canvas.drawCircle(0, 0, 2.5f, stroke);
            canvas.drawLine(-.7f, -1.4f, -.7f, 1.4f, stroke);
            for (Pin pin : part.pins)
                canvas.drawLine(
                        (float) pin.x,
                        (float) pin.y,
                        pin.x < 0 ? -.7f : .7f,
                        (float) Math.copySign(1, pin.y),
                        stroke);
        } else if (symbol.kind == SymbolGeometry.OPAMP) {
            path.reset();
            path.moveTo(-halfWidth, -halfHeight);
            path.lineTo(halfWidth, 0);
            path.lineTo(-halfWidth, halfHeight);
            path.close();
            canvas.drawPath(path, stroke);
            drawGenericPins(canvas, part, halfWidth, halfHeight);
        } else {
            fill.setColor(sheetColor);
            fill.setAlpha(240);
            canvas.drawRect(-halfWidth, -halfHeight, halfWidth, halfHeight, fill);
            canvas.drawRect(-halfWidth, -halfHeight, halfWidth, halfHeight, stroke);
            drawGenericPins(canvas, part, halfWidth, halfHeight);
            if (part.pins.size() > 3 && scale > 4 * density) {
                screenText(
                        canvas,
                        part.name,
                        0,
                        .4f,
                        symbolColor,
                        Math.min(1.1f * scale / density, 11),
                        Paint.Align.CENTER);
            }
        }
        if (!populated) drawDnpMark(canvas, halfWidth, halfHeight);
        for (Pin pin : part.pins) {
            boolean connected =
                    component.pinNets.get(pin.number) != null
                            && !component.pinNets.get(pin.number).isEmpty();
            fill.setColor(connected ? wireColor : sheetColor);
            fill.setAlpha(255);
            canvas.drawCircle(
                    (float) pin.x, (float) pin.y, Math.max(.24f, 2.3f * density / scale), fill);
            configureStroke(connected ? wireColor : errorColor, density / scale);
            canvas.drawCircle(
                    (float) pin.x, (float) pin.y, Math.max(.24f, 2.3f * density / scale), stroke);
            if (scale > 8 * density) {
                int pinSave = canvas.save();
                canvas.translate((float) pin.x, (float) pin.y);
                canvas.rotate((float) -component.schematicRotation);
                screenText(canvas, pin.number, .35, -.45, secondaryText, 10);
                canvas.restoreToCount(pinSave);
            }
        }
        canvas.restoreToCount(save);
        double rotation = Math.toRadians(component.schematicRotation);
        double labelExtent =
                Math.abs(Math.sin(rotation)) * halfWidth
                        + Math.abs(Math.cos(rotation)) * halfHeight;
        boolean readableLabels =
                isSelected || Math.max(halfWidth, halfHeight) * 2 * scale >= 22 * density;
        if (readableLabels)
            screenText(
                    canvas,
                    component.reference
                            + (populated ? "" : " · DNP")
                            + (component.locked ? " •" : ""),
                    x - halfWidth,
                    y - labelExtent - 1.3,
                    isSelected ? selectedColor : symbolColor,
                    14);
        if (readableLabels)
            screenText(
                    canvas,
                    assemblyValue(component) == null ? "" : assemblyValue(component),
                    x - halfWidth,
                    y + labelExtent + Math.max(2.2, 15 * density / scale),
                    secondaryText,
                    12);
    }

    /** A constant-cost body cross identifies DNP without masking any physical terminal. */
    private void drawDnpMark(Canvas canvas, float halfWidth, float halfHeight) {
        configureStroke(Color.rgb(136, 143, 151), Math.max(.12f, density / scale));
        canvas.drawLine(-halfWidth, -halfHeight, halfWidth, halfHeight, stroke);
        canvas.drawLine(-halfWidth, halfHeight, halfWidth, -halfHeight, stroke);
    }

    private void drawTwoPinLeads(Canvas canvas, Part part, float bodyEnd) {
        for (Pin pin : part.pins) {
            if (Math.abs(pin.x) >= Math.abs(pin.y))
                canvas.drawLine(
                        (float) pin.x,
                        (float) pin.y,
                        (float) Math.copySign(bodyEnd, pin.x),
                        0,
                        stroke);
            else
                canvas.drawLine(
                        (float) pin.x,
                        (float) pin.y,
                        0,
                        (float) Math.copySign(bodyEnd, pin.y),
                        stroke);
        }
    }

    private void drawGenericPins(Canvas canvas, Part part, float halfWidth, float halfHeight) {
        for (Pin pin : part.pins) {
            float endX = (float) Math.max(-halfWidth, Math.min(halfWidth, pin.x));
            float endY = (float) Math.max(-halfHeight, Math.min(halfHeight, pin.y));
            canvas.drawLine((float) pin.x, (float) pin.y, endX, endY, stroke);
            if (scale > 7 * density && part.pins.size() > 3) {
                screenText(
                        canvas,
                        pin.name,
                        endX + (pin.x < 0 ? .35f : -.35f),
                        endY + .35f,
                        symbolColor,
                        Math.min(scale / density, 10),
                        pin.x < 0 ? Paint.Align.LEFT : Paint.Align.RIGHT);
            }
        }
    }

    private void drawMissing(Canvas canvas, Component component, double x, double y) {
        configureStroke(Color.rgb(244, 127, 109), 2 * density / scale);
        canvas.drawRect((float) x - 3, (float) y - 3, (float) x + 3, (float) y + 3, stroke);
        screenText(canvas, "? " + component.reference, x - 3, y - 4, Color.rgb(244, 127, 109), 12);
    }

    private void drawWire(Canvas canvas, Wire wire) {
        WireGeometry geometry = wireGeometry.get(wire.id);
        if (geometry == null) return;
        if (!dragging
                && !rectVisible(
                        geometry.left - 2,
                        geometry.top - 2,
                        geometry.right + 2,
                        geometry.bottom + 2)) return;
        configureStroke(
                selected.equals(wire.id) ? selectedWire : wireColor,
                (selected.equals(wire.id) ? 2.5f : 1.5f) * density / scale);
        makeWirePath(wire, geometry);
        canvas.drawPath(path, stroke);
        fill.setColor(wireColor);
        fill.setAlpha(255);
        for (int i = 1; i < wire.points.size() - 1; i++) {
            Point point = wire.points.get(i);
            canvas.drawCircle(
                    (float) point.x, (float) point.y, Math.max(.15f, 1.5f * density / scale), fill);
        }
    }

    private void makeWirePath(Wire wire, WireGeometry geometry) {
        double
                ax =
                        wireX(
                                geometry.fromX,
                                (wire.fromJunction.isEmpty()
                                        ? wire.fromComponent
                                        : wire.fromJunction)),
                ay =
                        wireY(
                                geometry.fromY,
                                (wire.fromJunction.isEmpty()
                                        ? wire.fromComponent
                                        : wire.fromJunction));
        double
                bx =
                        wireX(
                                geometry.toX,
                                (wire.toJunction.isEmpty() ? wire.toComponent : wire.toJunction)),
                by =
                        wireY(
                                geometry.toY,
                                (wire.toJunction.isEmpty() ? wire.toComponent : wire.toJunction));
        path.reset();
        path.moveTo((float) ax, (float) ay);
        if (wire.points.size() < 2) {
            float middle = (float) ((ax + bx) * .5);
            path.lineTo(middle, (float) ay);
            path.lineTo(middle, (float) by);
        } else {
            for (int i = 1; i < wire.points.size() - 1; i++) {
                Point point = wire.points.get(i);
                path.lineTo((float) point.x, (float) point.y);
            }
        }
        path.lineTo((float) bx, (float) by);
    }

    private double wireX(double x, String componentId) {
        return x + (dragging && dragId.equals(componentId) ? dragOffsetX : 0);
    }

    private double wireY(double y, String componentId) {
        return y + (dragging && dragId.equals(componentId) ? dragOffsetY : 0);
    }

    private void drawLabel(Canvas canvas, Label label) {
        LabelGeometry geometry = labelBounds(label);
        if (!rectVisible(geometry.left, geometry.top, geometry.right, geometry.bottom)) return;
        geometry.calculate(label);
        int color =
                selected.equals(label.id)
                        ? ACCENT
                        : label.layer == 3 ? Color.rgb(169, 188, 220) : Color.rgb(216, 228, 217);
        if (geometry.segments != null) {
            for (FabricationText.Segment segment : geometry.segments) {
                if (!rectVisible(
                        Math.min(segment.a.x, segment.b.x) - segment.width,
                        Math.min(segment.a.y, segment.b.y) - segment.width,
                        Math.max(segment.a.x, segment.b.x) + segment.width,
                        Math.max(segment.a.y, segment.b.y) + segment.width)) continue;
                configureStroke(color, (float) segment.width);
                if (segment.a.x == segment.b.x && segment.a.y == segment.b.y) {
                    fill.setColor(color);
                    fill.setAlpha(255);
                    canvas.drawCircle(
                            (float) segment.a.x,
                            (float) segment.a.y,
                            (float) segment.width / 2,
                            fill);
                } else
                    canvas.drawLine(
                            (float) segment.a.x,
                            (float) segment.a.y,
                            (float) segment.b.x,
                            (float) segment.b.y,
                            stroke);
            }
        } else {
            // Unsupported glyphs remain inspectable; fabrication reports their validation error.
            int save = canvas.save();
            canvas.translate((float) label.x, (float) label.y);
            if (label.layer == 3) canvas.scale(-1, 1);
            String[] lines = label.text.split("\n", -1);
            for (int i = 0; i < lines.length; i++)
                screenText(
                        canvas,
                        lines[i],
                        0,
                        i * label.size * 1.3,
                        color,
                        (float) (label.size * scale / density));
            canvas.restoreToCount(save);
        }
        if (selected.equals(label.id)) {
            configureStroke(ACCENT, density / scale);
            canvas.drawRect(
                    (float) geometry.left - .3f,
                    (float) geometry.top - .3f,
                    (float) geometry.right + .3f,
                    (float) geometry.bottom + .3f,
                    stroke);
        }
    }

    /** NPTH is a physical void through the board, with no copper annulus or electrical identity. */
    private void drawHole(Canvas canvas, Hole hole) {
        if (!visible(hole.x, hole.y, hole.diameter / 2 + 2)) return;
        fill.setColor(PCB_BACKGROUND);
        fill.setAlpha(255);
        canvas.drawCircle((float) hole.x, (float) hole.y, (float) hole.diameter / 2, fill);
        boolean isSelected = selected.equals(hole.id);
        configureStroke(isSelected ? ACCENT : Color.rgb(129, 151, 166), density / scale);
        canvas.drawCircle((float) hole.x, (float) hole.y, (float) hole.diameter / 2, stroke);
        if (isSelected) {
            float cross = (float) Math.min(hole.diameter / 4, 5 * density / scale);
            canvas.drawLine(
                    (float) hole.x - cross,
                    (float) hole.y,
                    (float) hole.x + cross,
                    (float) hole.y,
                    stroke);
            canvas.drawLine(
                    (float) hole.x,
                    (float) hole.y - cross,
                    (float) hole.x,
                    (float) hole.y + cross,
                    stroke);
            screenText(
                    canvas,
                    "NPTH Ø" + String.format(Locale.ROOT, "%.2f mm", hole.diameter),
                    hole.x + hole.diameter / 2 + 1,
                    hole.y,
                    ACCENT,
                    11);
        }
    }

    private LabelGeometry labelBounds(Label label) {
        LabelGeometry geometry = labelGeometry.get(label.id);
        if (geometry == null) {
            geometry = new LabelGeometry(label);
            labelGeometry.put(label.id, geometry);
        }
        return geometry;
    }

    /** Named ports attach to graph terminals, so pin anchors follow component drag and rotation. */
    private void drawJunction(Canvas canvas, Junction junction) {
        double x = junction.x + (dragging && dragId.equals(junction.id) ? dragOffsetX : 0);
        double y = junction.y + (dragging && dragId.equals(junction.id) ? dragOffsetY : 0);
        double radius = Math.max(.3, 2.5 * density / scale);
        if (!visible(x, y, radius + 1)) return;
        boolean focused = selected.equals(junction.id);
        fill.setColor(focused ? selectedWire : wireColor);
        fill.setAlpha(255);
        canvas.drawCircle((float) x, (float) y, (float) radius, fill);
        if (focused) {
            configureStroke(selectedColor, density / scale);
            canvas.drawCircle((float) x, (float) y, (float) (radius + 3 * density / scale), stroke);
        }
    }

    private void drawPort(Canvas canvas, NetPort port) {
        PortGeometry geometry = portGeometry.get(port.id);
        if (geometry == null) return;
        portBounds(port, geometry);
        if (!rectVisible(rect.left, rect.top, rect.right, rect.bottom)) return;
        float
                x =
                        (float)
                                wireX(
                                        geometry.x,
                                        (port.junctionId.isEmpty()
                                                ? port.componentId
                                                : port.junctionId)),
                y =
                        (float)
                                wireY(
                                        geometry.y,
                                        (port.junctionId.isEmpty()
                                                ? port.componentId
                                                : port.junctionId));
        float direction = geometry.direction;
        int color = selected.equals(port.id) ? selectedColor : portColor;
        configureStroke(color, Math.max(.14f, 1.2f * density / scale));
        path.reset();
        path.moveTo(x, y);
        path.lineTo(x + direction * 1.4f, y - .7f);
        path.lineTo(x + direction * 3, y - .7f);
        path.lineTo(x + direction * 3, y + .7f);
        path.lineTo(x + direction * 1.4f, y + .7f);
        path.close();
        canvas.drawPath(path, stroke);
        screenText(
                canvas,
                geometry.displayName,
                x + direction * 4,
                y - 1.2f,
                color,
                12,
                direction > 0 ? Paint.Align.LEFT : Paint.Align.RIGHT);
        if (selected.equals(port.id)) {
            configureStroke(color, density / scale);
            canvas.drawRect(
                    rect.left - .3f, rect.top - .3f, rect.right + .3f, rect.bottom + .3f, stroke);
        }
    }

    private void portBounds(NetPort port, PortGeometry geometry) {
        double
                x =
                        wireX(
                                geometry.x,
                                (port.junctionId.isEmpty() ? port.componentId : port.junctionId)),
                y =
                        wireY(
                                geometry.y,
                                (port.junctionId.isEmpty() ? port.componentId : port.junctionId));
        text.setTextSize(12 * density);
        double end = x + geometry.direction * (4 + text.measureText(geometry.displayName) / scale);
        rect.set(
                (float) Math.min(x, end),
                (float) (y - 1.2 - text.getTextSize() / scale),
                (float) Math.max(x, end),
                (float) y + .7f);
    }

    private void drawPreview(Canvas canvas) {
        if (preview.isEmpty() && (!pointerVisible || "select".equals(tool) || "pan".equals(tool)))
            return;
        int color = schematic ? selectedColor : ACCENT;
        configureStroke(color, 1.7f * density / scale);
        stroke.setPathEffect(dash);
        if (!preview.isEmpty()) {
            boolean fixedMeasurement = "measure".equals(previewKind) && preview.size() >= 2;
            path.reset();
            Point first = preview.get(0);
            path.moveTo((float) first.x, (float) first.y);
            for (int i = 1; i < preview.size(); i++) {
                Point point = preview.get(i);
                path.lineTo((float) point.x, (float) point.y);
            }
            if (pointerVisible && !fixedMeasurement)
                path.lineTo((float) pointerX, (float) pointerY);
            if ("zone".equals(previewKind) && preview.size() >= 2) path.close();
            canvas.drawPath(path, stroke);
            if ("measure".equals(previewKind) && pointerVisible) {
                Point last = preview.get(preview.size() - 1);
                double x = fixedMeasurement ? last.x : pointerX,
                        y = fixedMeasurement ? last.y : pointerY;
                screenText(
                        canvas,
                        String.format(Locale.US, "%.3f mm", Math.hypot(x - first.x, y - first.y)),
                        x + 1,
                        y - 1,
                        color,
                        12);
            }
        }
        stroke.setPathEffect(null);
        if (pointerVisible) {
            float cross = 6 * density / scale;
            canvas.drawLine(
                    (float) pointerX - cross,
                    (float) pointerY,
                    (float) pointerX + cross,
                    (float) pointerY,
                    stroke);
            canvas.drawLine(
                    (float) pointerX,
                    (float) pointerY - cross,
                    (float) pointerX,
                    (float) pointerY + cross,
                    stroke);
            canvas.drawCircle((float) pointerX, (float) pointerY, 3 * density / scale, stroke);
        }
    }

    private void drawViewportLegend(Canvas canvas) {
        float barWidth = 64 * density;
        double millimetres = barWidth / scale;
        double power = Math.pow(10, Math.floor(Math.log10(Math.max(.001, millimetres))));
        double length = Math.floor(millimetres / power) * power;
        float pixels = (float) length * scale;
        int color = schematic ? secondaryText : Color.rgb(150, 176, 186);
        configureStroke(color, density);
        float x = 16 * density, y = getHeight() - 18 * density;
        canvas.drawLine(x, y, x + pixels, y, stroke);
        canvas.drawLine(x, y - 3 * density, x, y + 3 * density, stroke);
        canvas.drawLine(x + pixels, y - 3 * density, x + pixels, y + 3 * density, stroke);
        text.setTextAlign(Paint.Align.LEFT);
        text.setColor(color);
        text.setTextSize(12 * density);
        canvas.drawText(
                String.format(Locale.US, "%s mm", formatDistance(length)),
                x,
                y - 7 * density,
                text);
        if (schematic) return;
        text.setTextAlign(Paint.Align.RIGHT);
        String layerName =
                Layers.nativeName(activeLayer)
                        + " · "
                        + (layers.physicalOrder.indexOf(activeLayer) + 1)
                        + "/"
                        + layers.physicalOrder.size()
                        + " · "
                        + String.format(Locale.ROOT, "%.3f mm", layers.thickness);
        canvas.drawText(layerName, getWidth() - 16 * density, y, text);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        gestureDetector.onTouchEvent(event);
        int action = event.getActionMasked();
        float x = event.getX(), y = event.getY();
        if (action == MotionEvent.ACTION_DOWN) {
            requestFocus();
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            downX = lastX = x;
            downY = lastY = y;
            moved = false;
            multiTouch = false;
            dragging = false;
            dragOffsetX = dragOffsetY = 0;
            dragId = "";
            if (!doubleTap && "select".equals(tool) && project != null) {
                Hit hit = hitTest(worldX(x), worldY(y));
                if (hit != null
                        && hit.component != null
                        && selected.equals(hit.id)
                        && !hit.component.locked) {
                    dragId = hit.id;
                    dragStartX = schematic ? hit.component.sx : hit.component.x;
                    dragStartY = schematic ? hit.component.sy : hit.component.y;
                } else if (schematic
                        && hit != null
                        && selected.equals(hit.id)
                        && junctionIndex.containsKey(hit.id)) {
                    Junction junction = junctionIndex.get(hit.id);
                    dragId = junction.id;
                    dragStartX = junction.x;
                    dragStartY = junction.y;
                }
            }
            updatePointer(x, y);
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            multiTouch = true;
            moved = true;
            cancelDrag();
            lastX = centroidX(event, -1);
            lastY = centroidY(event, -1);
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (event.getPointerCount() > 1) {
                float cx = centroidX(event, -1), cy = centroidY(event, -1);
                if (!scaleDetector.isInProgress()) {
                    offsetX += cx - lastX;
                    offsetY += cy - lastY;
                }
                lastX = cx;
                lastY = cy;
                invalidate();
            } else if (!multiTouch && !doubleTap) {
                if (Math.hypot(x - downX, y - downY) > touchSlop) moved = true;
                if (moved && !dragId.isEmpty()) {
                    dragging = true;
                    dragOffsetX = snap(dragStartX + (x - downX) / scale) - dragStartX;
                    dragOffsetY = snap(dragStartY + (y - downY) / scale) - dragStartY;
                } else if (moved) {
                    offsetX += x - lastX;
                    offsetY += y - lastY;
                }
                lastX = x;
                lastY = y;
                updatePointer(x, y);
                invalidate();
            }
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            lastX = centroidX(event, event.getActionIndex());
            lastY = centroidY(event, event.getActionIndex());
        } else if (action == MotionEvent.ACTION_UP) {
            if (dragging && !dragId.isEmpty() && (dragOffsetX != 0 || dragOffsetY != 0)) {
                String id = dragId;
                double nx = dragStartX + dragOffsetX, ny = dragStartY + dragOffsetY;
                cancelDrag();
                if (listener != null) listener.onMove(id, nx, ny);
            } else if (!moved && !multiTouch && !doubleTap) {
                performClick();
                tap(worldX(x), worldY(y));
            }
            doubleTap = false;
            multiTouch = false;
            cancelDrag();
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
            invalidate();
        } else if (action == MotionEvent.ACTION_CANCEL) {
            doubleTap = false;
            multiTouch = false;
            cancelDrag();
            pointerVisible = false;
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
            invalidate();
        }
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setScrollable(true);
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
    }

    @Override
    public boolean performAccessibilityAction(int action, android.os.Bundle arguments) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) {
            zoomBy(1.25f);
            return true;
        }
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
            zoomBy(.8f);
            return true;
        }
        return super.performAccessibilityAction(action, arguments);
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_SCROLL) {
            float vertical = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
            float horizontal = event.getAxisValue(MotionEvent.AXIS_HSCROLL);
            if ((event.getMetaState() & KeyEvent.META_SHIFT_ON) != 0) {
                offsetX += vertical * 35 * density;
                offsetY += horizontal * 35 * density;
                invalidate();
            } else if (vertical != 0)
                zoomAt((float) Math.pow(1.16, vertical), event.getX(), event.getY());
            else if (horizontal != 0) {
                offsetX += horizontal * 35 * density;
                invalidate();
            }
            updatePointer(event.getX(), event.getY());
            return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_HOVER_MOVE
                || event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER) {
            updatePointer(event.getX(), event.getY());
            invalidate();
        } else if (event.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT) {
            pointerVisible = false;
            invalidate();
        }
        return super.onGenericMotionEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_PLUS:
            case KeyEvent.KEYCODE_EQUALS:
            case KeyEvent.KEYCODE_NUMPAD_ADD:
                zoomBy(1.2f);
                return true;
            case KeyEvent.KEYCODE_MINUS:
            case KeyEvent.KEYCODE_NUMPAD_SUBTRACT:
                zoomBy(1 / 1.2f);
                return true;
            case KeyEvent.KEYCODE_HOME:
                fit();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                offsetX += 40 * density;
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                offsetX -= 40 * density;
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
                offsetY += 40 * density;
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                offsetY -= 40 * density;
                break;
            default:
                return super.onKeyDown(keyCode, event);
        }
        invalidate();
        return true;
    }

    private void tap(double x, double y) {
        if (project == null) return;
        if ("select".equals(tool)) {
            Hit hit = hitTest(x, y);
            select(hit == null ? "" : hit.id);
        } else if ("bus-tap".equals(tool) && schematic) {
            SchematicBus bus = nearestBus(x, y, 18 * density / scale);
            if (bus != null && listener != null) listener.onBus(bus.id);
        } else if (("wire".equals(tool) || "port".equals(tool)) && schematic) {
            TerminalHit pin = nearestTerminal(x, y, true, 18 * density / scale);
            Junction node = nearestJunction(x, y, 18 * density / scale);
            boolean useJunction =
                    node != null
                            && (pin == null
                                    || Math.hypot(node.x - x, node.y - y)
                                            <= Math.hypot(pin.x - x, pin.y - y));
            if (useJunction && listener != null) listener.onJunction(node.id);
            else if (pin != null && listener != null) listener.onPin(pin.componentId, pin.number);
            else if (listener != null) listener.onTap(snap(x), snap(y));
        } else if (!"pan".equals(tool)) {
            TerminalHit pad =
                    !schematic && ("route".equals(tool) || "interactive-route".equals(tool))
                            ? nearestTerminal(x, y, false, 18 * density / scale)
                            : null;
            double tx = pad == null ? snap(x) : pad.x, ty = pad == null ? snap(y) : pad.y;
            pointerX = tx;
            pointerY = ty;
            if (listener != null) listener.onTap(tx, ty);
        }
        invalidate();
    }

    private void select(String id) {
        selected = id == null ? "" : id;
        if (listener != null) listener.onSelect(selected);
        if (!selected.isEmpty() && project != null) {
            Component component = componentIndex.get(selected);
            SchematicBus bus = busIndex.get(selected);
            BusTapGeometry tap = tapGeometry.get(selected);
            announceForAccessibility(
                    bus != null
                            ? "Bus " + bus.name + ", " + bus.members.size() + " signals, selected"
                            : tap != null
                                    ? "Bus tap " + tap.member.name + ", selected"
                                    : component == null
                                            ? "Object selected"
                                            : component.reference
                                                    + ", "
                                                    + assemblyValue(component)
                                                    + (fitted(component) ? "" : ", DNP")
                                                    + ", selected");
        }
        invalidate();
    }

    private void updatePointer(float x, float y) {
        double wx = worldX(x), wy = worldY(y);
        TerminalHit terminal =
                ((schematic && ("wire".equals(tool) || "port".equals(tool)))
                                || (!schematic
                                        && ("route".equals(tool)
                                                || "interactive-route".equals(tool))))
                        ? nearestTerminal(wx, wy, schematic, 18 * density / scale)
                        : null;
        pointerX = terminal == null ? snap(wx) : terminal.x;
        pointerY = terminal == null ? snap(wy) : terminal.y;
        Junction node =
                schematic && ("wire".equals(tool) || "port".equals(tool))
                        ? nearestJunction(wx, wy, 18 * density / scale)
                        : null;
        if (node != null
                && (terminal == null
                        || Math.hypot(node.x - wx, node.y - wy)
                                <= Math.hypot(terminal.x - wx, terminal.y - wy))) {
            pointerX = node.x;
            pointerY = node.y;
        }
        pointerVisible = true;
        String status =
                String.format(
                        Locale.US,
                        ukrainian
                                ? "X %.3f   Y %.3f мм   Сітка %s мм"
                                : "X %.3f   Y %.3f mm   Grid %s mm",
                        pointerX,
                        pointerY,
                        formatDistance(grid));
        if (terminal != null) status += (ukrainian ? "   Вивід " : "   Pin ") + terminal.number;
        if (dragging)
            status =
                    String.format(
                            Locale.US,
                            ukrainian ? "Рух  X %.3f   Y %.3f мм" : "Move  X %.3f   Y %.3f mm",
                            dragStartX + dragOffsetX,
                            dragStartY + dragOffsetY);
        if (!status.equals(lastStatus)) {
            lastStatus = status;
            if (listener != null) listener.onStatus(status);
        }
    }

    private Hit hitTest(double x, double y) {
        if (project == null) return null;
        double tolerance = 11 * density / scale;
        if (schematic)
            for (int i = project.ports.size() - 1; i >= 0; i--) {
                NetPort port = project.ports.get(i);
                if (!sheetId.equals(port.sheetId)) continue;
                PortGeometry geometry = portGeometry.get(port.id);
                if (geometry == null) continue;
                portBounds(port, geometry);
                if (x >= rect.left - tolerance * .35
                        && x <= rect.right + tolerance * .35
                        && y >= rect.top - tolerance * .35
                        && y <= rect.bottom + tolerance * .35) return new Hit(port.id, null);
            }
        if (schematic)
            for (int i = project.junctions.size() - 1; i >= 0; i--) {
                Junction junction = project.junctions.get(i);
                if (sheetId.equals(junction.sheetId)
                        && Math.hypot(x - junction.x, y - junction.y)
                                <= Math.max(.3, 8 * density / scale))
                    return new Hit(junction.id, null);
            }
        if (!schematic)
            for (int i = project.holes.size() - 1; i >= 0; i--) {
                Hole hole = project.holes.get(i);
                if (Math.hypot(x - hole.x, y - hole.y) <= hole.diameter / 2 + tolerance * .35)
                    return new Hit(hole.id, null);
            }
        // Pads belong to their component. Smaller primitives take precedence only outside
        // footprints.
        for (int i = project.components.size() - 1; i >= 0; i--) {
            Component component = project.components.get(i);
            if (schematic && !sheetId.equals(component.sheetId)) continue;
            Part part = parts.get(component.id);
            if (part == null) continue;
            double angle =
                    Math.toRadians(schematic ? component.schematicRotation : component.rotation);
            double dx = x - componentX(component), dy = y - componentY(component);
            double localX = dx * Math.cos(angle) + dy * Math.sin(angle);
            double localY = -dx * Math.sin(angle) + dy * Math.cos(angle);
            if (!schematic && component.bottom) localX = -localX;
            double halfWidth = part.width / 2, halfHeight = part.height / 2;
            if (schematic) {
                if (!part.id.startsWith("custom_")) halfWidth = halfHeight = 2;
                for (Pin pin : part.pins) {
                    halfWidth = Math.max(halfWidth, Math.abs(pin.x));
                    halfHeight = Math.max(halfHeight, Math.abs(pin.y));
                }
            } else {
                for (Pad pad : part.pads) {
                    halfWidth = Math.max(halfWidth, Math.abs(pad.x) + pad.width / 2);
                    halfHeight = Math.max(halfHeight, Math.abs(pad.y) + pad.height / 2);
                }
            }
            if (Math.abs(localX) <= halfWidth + tolerance * .35
                    && Math.abs(localY) <= halfHeight + tolerance * .35)
                return new Hit(component.id, component);
        }
        if (schematic) {
            for (int i = project.wires.size() - 1; i >= 0; i--) {
                Wire wire = project.wires.get(i);
                if (!sheetId.equals(wire.sheetId)) continue;
                WireGeometry geometry = wireGeometry.get(wire.id);
                if (geometry != null && nearWire(x, y, wire, geometry, tolerance))
                    return new Hit(wire.id, null);
            }
            List<BusTap> taps = project.busTaps;
            for (int i = taps.size() - 1; i >= 0; i--) {
                BusTapGeometry geometry = tapGeometry.get(taps.get(i).id);
                if (geometry == null || !sheetId.equals(geometry.bus.sheetId)) continue;
                double ex = wireX(geometry.endpoint.x, geometry.endpointId),
                        ey = wireY(geometry.endpoint.y, geometry.endpointId);
                if (segmentDistanceSquared(x, y, geometry.tap.x, geometry.tap.y, ex, ey)
                        <= tolerance * tolerance) return new Hit(geometry.tap.id, null);
            }
            SchematicBus bus = nearestBus(x, y, tolerance);
            if (bus != null) return new Hit(bus.id, null);
        } else {
            for (int i = project.vias.size() - 1; i >= 0; i--) {
                Via via = project.vias.get(i);
                if (Math.hypot(x - via.x, y - via.y) <= via.diameter / 2 + tolerance)
                    return new Hit(via.id, null);
            }
            for (int i = project.labels.size() - 1; i >= 0; i--) {
                Label label = project.labels.get(i);
                LabelGeometry geometry = labelBounds(label);
                if (x >= geometry.left - tolerance
                        && x <= geometry.right + tolerance
                        && y >= geometry.top - tolerance
                        && y <= geometry.bottom + tolerance) {
                    geometry.calculate(label);
                    if (x >= geometry.left - tolerance
                            && x <= geometry.right + tolerance
                            && y >= geometry.top - tolerance
                            && y <= geometry.bottom + tolerance) return new Hit(label.id, null);
                }
            }
            for (int pass = 0; pass < 2; pass++)
                for (int i = project.tracks.size() - 1; i >= 0; i--) {
                    Track track = project.tracks.get(i);
                    if (layers.active(track.layer)
                            && (track.layer == activeLayer) == (pass == 0)
                            && nearPolyline(x, y, track.points, tolerance + track.width / 2))
                        return new Hit(track.id, null);
                }
            for (int i = project.zones.size() - 1; i >= 0; i--) {
                Zone zone = project.zones.get(i);
                if (layers.active(zone.layer)
                        && (insidePolygon(x, y, zone.points)
                                || nearPolyline(x, y, zone.points, tolerance)))
                    return new Hit(zone.id, null);
            }
        }
        return null;
    }

    private TerminalHit nearestTerminal(double x, double y, boolean pins, double radius) {
        if (project == null) return null;
        TerminalHit best = null;
        double bestDistance = radius;
        for (Component component : project.components) {
            if (pins && !sheetId.equals(component.sheetId)) continue;
            Part part = parts.get(component.id);
            if (part == null) continue;
            double angle = Math.toRadians(pins ? component.schematicRotation : component.rotation);
            double cos = Math.cos(angle), sin = Math.sin(angle);
            double cx = pins ? component.sx : component.x, cy = pins ? component.sy : component.y;
            if (pins) {
                for (Pin pin : part.pins) {
                    double px = cx + pin.x * cos - pin.y * sin, py = cy + pin.x * sin + pin.y * cos;
                    double distance = Math.hypot(px - x, py - y);
                    if (distance <= bestDistance) {
                        bestDistance = distance;
                        best = new TerminalHit(component.id, pin.number, px, py);
                    }
                }
            } else {
                for (Pad pad : part.pads) {
                    if (pad.drill <= 0 && (component.bottom ? 1 : 0) != activeLayer) continue;
                    double lx = component.bottom ? -pad.x : pad.x;
                    double px = cx + lx * cos - pad.y * sin, py = cy + lx * sin + pad.y * cos;
                    double distance = Math.hypot(px - x, py - y);
                    if (distance <= bestDistance) {
                        bestDistance = distance;
                        best = new TerminalHit(component.id, pad.number, px, py);
                    }
                }
            }
        }
        return best;
    }

    private Junction nearestJunction(double x, double y, double radius) {
        Junction nearest = null;
        if (project == null) return null;
        for (Junction junction : project.junctions) {
            if (!sheetId.equals(junction.sheetId)) continue;
            double distance = Math.hypot(junction.x - x, junction.y - y);
            if (distance <= radius) {
                radius = distance;
                nearest = junction;
            }
        }
        return nearest;
    }

    private double componentX(Component component) {
        return (schematic ? component.sx : component.x)
                + (dragging && dragId.equals(component.id) ? dragOffsetX : 0);
    }

    private double componentY(Component component) {
        return (schematic ? component.sy : component.y)
                + (dragging && dragId.equals(component.id) ? dragOffsetY : 0);
    }

    private void cancelDrag() {
        dragging = false;
        dragId = "";
        dragOffsetX = dragOffsetY = 0;
    }

    private void resetGestureSequence() {
        long now = android.os.SystemClock.uptimeMillis();
        MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0, 0, 0);
        try {
            gestureDetector.onTouchEvent(cancel);
            scaleDetector.onTouchEvent(cancel);
        } finally {
            cancel.recycle();
        }
        doubleTap = false;
        multiTouch = false;
    }

    private double worldX(float px) {
        return (px - offsetX) / scale;
    }

    private double worldY(float py) {
        return (py - offsetY) / scale;
    }

    private double snap(double value) {
        return Math.rint(value / grid) * grid;
    }

    private float clampScale(float value) {
        return Math.max(MIN_SCALE * density, Math.min(MAX_SCALE * density, value));
    }

    private void zoomAt(float factor, float x, float y) {
        if (!Float.isFinite(factor) || factor <= 0) return;
        double wx = worldX(x), wy = worldY(y);
        scale = clampScale(scale * factor);
        offsetX = x - (float) (wx * scale);
        offsetY = y - (float) (wy * scale);
        pendingFit = false;
        updateDash();
        invalidate();
    }

    private void updateDash() {
        dash = new DashPathEffect(new float[] {5 * density / scale, 4 * density / scale}, 0);
    }

    private int copperColor(int layer) {
        return COPPER[Math.max(0, Math.min(COPPER.length - 1, layer))];
    }

    private static int[] copperPalette() {
        int[] colors = new int[Layers.MAX_COPPER];
        System.arraycopy(COPPER_BASE, 0, colors, 0, COPPER_BASE.length);
        float[] hsv = {0, .58f, .95f};
        for (int i = COPPER_BASE.length; i < colors.length; i++) {
            hsv[0] = (float) ((i * 137.507764) % 360);
            colors[i] = Color.HSVToColor(hsv);
        }
        return colors;
    }

    private void configureStroke(int color, float width) {
        stroke.setColor(color);
        stroke.setAlpha(255);
        stroke.setStrokeWidth(width);
        stroke.setPathEffect(null);
    }

    private void screenText(
            Canvas canvas, String value, double x, double y, int color, float size) {
        screenText(canvas, value, x, y, color, size, Paint.Align.LEFT);
    }

    /**
     * Shape glyphs at screen resolution. Sub-pixel text sizes round advances to zero on Android.
     */
    private void screenText(
            Canvas canvas,
            String value,
            double x,
            double y,
            int color,
            float size,
            Paint.Align align) {
        int save = canvas.save();
        canvas.translate((float) x, (float) y);
        canvas.scale(1f / scale, 1f / scale);
        text.setTextAlign(align);
        text.setColor(color);
        text.setTextSize(size * density);
        canvas.drawText(value, 0, 0, text);
        canvas.restoreToCount(save);
    }

    private void polyline(Canvas canvas, List<Point> points, Paint paint, boolean close) {
        if (points.isEmpty()) return;
        makePath(points, close);
        canvas.drawPath(path, paint);
    }

    private void makePath(List<Point> points, boolean close) {
        path.reset();
        Point first = points.get(0);
        path.moveTo((float) first.x, (float) first.y);
        for (int i = 1; i < points.size(); i++) {
            Point p = points.get(i);
            path.lineTo((float) p.x, (float) p.y);
        }
        if (close) path.close();
    }

    private boolean visible(double x, double y, double radius) {
        return rectVisible(x - radius, y - radius, x + radius, y + radius);
    }

    private boolean rectVisible(double left, double top, double right, double bottom) {
        return right >= visibleLeft
                && left <= visibleRight
                && bottom >= visibleTop
                && top <= visibleBottom;
    }

    private boolean segmentVisible(double ax, double ay, double bx, double by, double radius) {
        return rectVisible(
                Math.min(ax, bx) - radius,
                Math.min(ay, by) - radius,
                Math.max(ax, bx) + radius,
                Math.max(ay, by) + radius);
    }

    private boolean polylineVisible(List<Point> points, double radius) {
        for (int i = 1; i < points.size(); i++) {
            Point a = points.get(i - 1), b = points.get(i);
            if (segmentVisible(a.x, a.y, b.x, b.y, radius)) return true;
        }
        // A large polygon may contain the viewport while all its edges are outside.
        return points.size() >= 3
                && insidePolygon(
                        (visibleLeft + visibleRight) / 2, (visibleTop + visibleBottom) / 2, points);
    }

    private boolean nearPolyline(double x, double y, List<Point> points, double tolerance) {
        double threshold = tolerance * tolerance;
        for (int i = 1; i < points.size(); i++) {
            Point a = points.get(i - 1), b = points.get(i);
            if (segmentDistanceSquared(x, y, a.x, a.y, b.x, b.y) <= threshold) return true;
        }
        return false;
    }

    private boolean nearWire(
            double x, double y, Wire wire, WireGeometry geometry, double tolerance) {
        double
                ax =
                        wireX(
                                geometry.fromX,
                                (wire.fromJunction.isEmpty()
                                        ? wire.fromComponent
                                        : wire.fromJunction)),
                ay =
                        wireY(
                                geometry.fromY,
                                (wire.fromJunction.isEmpty()
                                        ? wire.fromComponent
                                        : wire.fromJunction));
        double
                bx =
                        wireX(
                                geometry.toX,
                                (wire.toJunction.isEmpty() ? wire.toComponent : wire.toJunction)),
                by =
                        wireY(
                                geometry.toY,
                                (wire.toJunction.isEmpty() ? wire.toComponent : wire.toJunction));
        double threshold = tolerance * tolerance;
        if (wire.points.size() < 2) {
            double middle = (ax + bx) * .5;
            return segmentDistanceSquared(x, y, ax, ay, middle, ay) <= threshold
                    || segmentDistanceSquared(x, y, middle, ay, middle, by) <= threshold
                    || segmentDistanceSquared(x, y, middle, by, bx, by) <= threshold;
        }
        for (int i = 1; i < wire.points.size() - 1; i++) {
            Point point = wire.points.get(i);
            if (segmentDistanceSquared(x, y, ax, ay, point.x, point.y) <= threshold) return true;
            ax = point.x;
            ay = point.y;
        }
        return segmentDistanceSquared(x, y, ax, ay, bx, by) <= threshold;
    }

    private double segmentDistanceSquared(
            double x, double y, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay, length = dx * dx + dy * dy;
        double t =
                length == 0
                        ? 0
                        : Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / length));
        double ex = x - ax - t * dx, ey = y - ay - t * dy;
        return ex * ex + ey * ey;
    }

    private boolean insidePolygon(double x, double y, List<Point> points) {
        boolean inside = false;
        for (int i = 0, j = points.size() - 1; i < points.size(); j = i++) {
            Point a = points.get(i), b = points.get(j);
            if ((a.y > y) != (b.y > y) && x < (b.x - a.x) * (y - a.y) / (b.y - a.y) + a.x)
                inside = !inside;
        }
        return inside;
    }

    private float centroidX(MotionEvent event, int exclude) {
        float sum = 0;
        int count = 0;
        for (int i = 0; i < event.getPointerCount(); i++)
            if (i != exclude) {
                sum += event.getX(i);
                count++;
            }
        return count == 0 ? 0 : sum / count;
    }

    private float centroidY(MotionEvent event, int exclude) {
        float sum = 0;
        int count = 0;
        for (int i = 0; i < event.getPointerCount(); i++)
            if (i != exclude) {
                sum += event.getY(i);
                count++;
            }
        return count == 0 ? 0 : sum / count;
    }

    private static String formatDistance(double value) {
        if (value >= 1 && value == Math.rint(value)) return String.format(Locale.US, "%.0f", value);
        return String.format(Locale.US, "%.3f", value).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static final class BusGeometry {
        final SchematicBus bus;
        final double left, top, right, bottom;

        BusGeometry(SchematicBus bus) {
            this.bus = bus;
            double l = Double.POSITIVE_INFINITY, t = l, r = Double.NEGATIVE_INFINITY, b = r;
            for (Point point : bus.points) {
                l = Math.min(l, point.x);
                t = Math.min(t, point.y);
                r = Math.max(r, point.x);
                b = Math.max(b, point.y);
            }
            left = l;
            top = t;
            right = r;
            bottom = b;
        }
    }

    private static final class BusTapGeometry {
        final BusTap tap;
        final SchematicBus bus;
        final BusMember member;
        final Point endpoint;
        final String endpointId;

        BusTapGeometry(BusTap tap, SchematicBus bus, BusMember member, Point endpoint) {
            this.tap = tap;
            this.bus = bus;
            this.member = member;
            this.endpoint = endpoint;
            endpointId = tap.junctionId.isEmpty() ? tap.componentId : tap.junctionId;
        }
    }

    private static final class Hit {
        final String id;
        final Component component;

        Hit(String id, Component component) {
            this.id = id;
            this.component = component;
        }
    }

    /** Rotation-independent bounds include every real copper pad, even beyond a custom body. */
    private static final class FootprintBounds {
        final double radius;

        FootprintBounds(Part part) {
            double maximum = Math.hypot(part.width, part.height) / 2;
            for (Pad pad : part.pads)
                maximum =
                        Math.max(
                                maximum,
                                Math.hypot(
                                        Math.abs(pad.x) + pad.width / 2,
                                        Math.abs(pad.y) + pad.height / 2));
            radius = maximum;
        }
    }

    private static final class WireGeometry {
        final double fromX, fromY, toX, toY, left, top, right, bottom;

        WireGeometry(Wire wire, Point from, Point to) {
            fromX = from.x;
            fromY = from.y;
            toX = to.x;
            toY = to.y;
            double l = Math.min(from.x, to.x), t = Math.min(from.y, to.y);
            double r = Math.max(from.x, to.x), b = Math.max(from.y, to.y);
            for (int i = 1; i < wire.points.size() - 1; i++) {
                Point point = wire.points.get(i);
                l = Math.min(l, point.x);
                t = Math.min(t, point.y);
                r = Math.max(r, point.x);
                b = Math.max(b, point.y);
            }
            left = l;
            top = t;
            right = r;
            bottom = b;
        }
    }

    /**
     * Library geometry is immutable, so pin extents and symbol styles need only one calculation.
     */
    private static final class SymbolGeometry {
        static final int GENERIC = 0,
                RESISTOR = 1,
                CAPACITOR = 2,
                DIODE = 3,
                GROUND = 4,
                INDUCTOR = 5,
                TRANSISTOR = 6,
                OPAMP = 7;
        final double maxX, maxY, radius;
        final float halfWidth, halfHeight;
        final int kind;
        final boolean polar, led, cathodeRight;

        SymbolGeometry(Part part) {
            double x = 0, y = 0;
            for (Pin pin : part.pins) {
                x = Math.max(x, Math.abs(pin.x));
                y = Math.max(y, Math.abs(pin.y));
            }
            boolean custom = part.id.startsWith("custom_");
            if (custom) {
                x = Math.max(x, part.width / 2);
                y = Math.max(y, part.height / 2);
            }
            maxX = x;
            maxY = y;
            radius = Math.max(4, Math.hypot(x, y) + 3);
            halfWidth = (float) (custom ? part.width / 2 : x == 0 ? 2.5 : Math.max(1.8, x - 2.2));
            halfHeight =
                    (float)
                            (custom
                                    ? part.height / 2
                                    : x == 0 ? Math.max(1.2, y - 2.2) : Math.max(1.8, y + .9));
            String name =
                    (part.id + " " + part.category + " " + part.name).toLowerCase(Locale.ROOT);
            polar = name.contains("polar") || name.contains("electro");
            led = name.contains("led");
            boolean cathodeAtRight = true;
            for (Pin pin : part.pins) {
                String pinName = pin.name.toUpperCase(Locale.ROOT);
                if ("K".equals(pinName) || pinName.contains("CATHODE")) cathodeAtRight = pin.x >= 0;
            }
            cathodeRight = cathodeAtRight;
            boolean simple = part.pins.size() <= 3;
            if (custom) kind = GENERIC;
            else if (simple && name.contains("resistor")) kind = RESISTOR;
            else if (simple && (name.contains("capacitor") || name.contains("cap_")))
                kind = CAPACITOR;
            else if (simple && (name.contains("diode") || led)) kind = DIODE;
            else if (simple && (name.contains("ground") || name.contains("gnd"))) kind = GROUND;
            else if (simple && name.contains("inductor")) kind = INDUCTOR;
            else if (simple && (name.contains("transistor") || name.contains("mosfet")))
                kind = TRANSISTOR;
            else if (name.contains("opamp")
                    || name.contains("op-amp")
                    || name.contains("amplifier")) kind = OPAMP;
            else kind = GENERIC;
        }
    }

    private static final class TerminalHit {
        final String componentId, number;
        final double x, y;

        TerminalHit(String componentId, String number, double x, double y) {
            this.componentId = componentId;
            this.number = number;
            this.x = x;
            this.y = y;
        }
    }

    /**
     * Lazily materialized only for visible labels; generated strokes match the Gerber engraving
     * font.
     */
    private static final class LabelGeometry {
        double left, top, right, bottom;
        boolean calculated;
        List<FabricationText.Segment> segments;

        LabelGeometry(Label label) {
            int line = 0, longest = 0, length = 0;
            for (int i = 0; i < label.text.length(); i++) {
                if (label.text.charAt(i) == '\n') {
                    line++;
                    longest = Math.max(longest, length);
                    length = 0;
                } else length++;
            }
            longest = Math.max(longest, length);
            double width = longest * label.size * 6 / 7;
            left = label.layer == 3 ? label.x - width : label.x;
            right = label.layer == 3 ? label.x : label.x + width;
            top = label.y - label.size;
            bottom = label.y + line * label.size * 1.3;
        }

        void calculate(Label label) {
            if (calculated) return;
            calculated = true;
            try {
                segments = FabricationText.strokes(label);
            } catch (IllegalArgumentException unsupported) {
                return;
            }
            if (segments.isEmpty()) return;
            left = top = Double.POSITIVE_INFINITY;
            right = bottom = Double.NEGATIVE_INFINITY;
            for (FabricationText.Segment segment : segments) {
                double radius = segment.width / 2;
                left = Math.min(left, Math.min(segment.a.x, segment.b.x) - radius);
                top = Math.min(top, Math.min(segment.a.y, segment.b.y) - radius);
                right = Math.max(right, Math.max(segment.a.x, segment.b.x) + radius);
                bottom = Math.max(bottom, Math.max(segment.a.y, segment.b.y) + radius);
            }
        }
    }

    private static final class FilledIsland {
        final Path path = new Path();
        final int layer;
        final double left, top, right, bottom;

        FilledIsland(ZoneFiller.FilledZone zone, ZoneFiller.Polygon polygon) {
            layer = zone.layer;
            left = polygon.minX;
            top = polygon.minY;
            right = polygon.maxX;
            bottom = polygon.maxY;
            path.setFillType(Path.FillType.EVEN_ODD);
            ring(polygon.outer);
            for (List<Point> hole : polygon.holes) ring(hole);
        }

        private void ring(List<Point> points) {
            if (points.isEmpty()) return;
            path.moveTo((float) points.get(0).x, (float) points.get(0).y);
            for (int i = 1; i < points.size(); i++)
                path.lineTo((float) points.get(i).x, (float) points.get(i).y);
            path.close();
        }
    }

    private static final class PortGeometry {
        final double x, y;
        final float direction;
        final String displayName;

        PortGeometry(NetPort port, Point anchor, Component component) {
            x = anchor.x;
            y = anchor.y;
            direction = component != null && anchor.x < component.sx - .00001 ? -1 : 1;
            displayName = port.name.length() > 28 ? port.name.substring(0, 27) + "…" : port.name;
        }
    }

    /** A mode remembers document-space centre and scale, independent of screen dimensions. */
    private static final class Viewport {
        boolean valid;
        float scale;
        double x, y;

        void set(float scale, double x, double y) {
            this.scale = scale;
            this.x = x;
            this.y = y;
            valid = true;
        }

        void write(Parcel parcel) {
            parcel.writeInt(valid ? 1 : 0);
            parcel.writeFloat(scale);
            parcel.writeDouble(x);
            parcel.writeDouble(y);
        }

        void read(Parcel parcel) {
            valid = parcel.readInt() != 0;
            scale = parcel.readFloat();
            x = parcel.readDouble();
            y = parcel.readDouble();
        }

        void copy(Viewport source) {
            valid = source.valid;
            scale = source.scale;
            x = source.x;
            y = source.y;
        }
    }

    private void rememberViewport() {
        if (pendingFit) return;
        Viewport target = schematic ? schematicViewport : pcbViewport;
        if (pendingCenter) target.set(scale, deferredCenterX, deferredCenterY);
        else if (getWidth() > 0 && getHeight() > 0) {
            Point center = center();
            target.set(scale, center.x, center.y);
        }
    }

    private void restoreViewport(Viewport viewport) {
        scale = clampScale(viewport.scale);
        deferredCenterX = viewport.x;
        deferredCenterY = viewport.y;
        offsetX = getWidth() / 2f - (float) (viewport.x * scale);
        offsetY = getHeight() / 2f - (float) (viewport.y * scale);
        pendingCenter = getWidth() == 0 || getHeight() == 0;
        pendingFit = false;
        updateDash();
        invalidate();
    }

    @Override
    protected Parcelable onSaveInstanceState() {
        rememberViewport();
        SavedState state = new SavedState(super.onSaveInstanceState());
        state.scale = scale;
        state.offsetX = offsetX;
        state.offsetY = offsetY;
        state.schematic = schematic;
        state.selected = selected;
        state.grid = grid;
        state.width = getWidth();
        state.height = getHeight();
        state.pcb.copy(pcbViewport);
        state.sch.copy(schematicViewport);
        state.sheetId = sheetId;
        for (Map.Entry<String, Viewport> entry : sheetViewports.entrySet()) {
            Viewport copy = new Viewport();
            copy.copy(entry.getValue());
            state.pages.put(entry.getKey(), copy);
        }
        return state;
    }

    @Override
    protected void onRestoreInstanceState(Parcelable value) {
        if (!(value instanceof SavedState)) {
            super.onRestoreInstanceState(value);
            return;
        }
        SavedState state = (SavedState) value;
        super.onRestoreInstanceState(state.getSuperState());
        scale = clampScale(state.scale);
        offsetX = state.offsetX;
        offsetY = state.offsetY;
        schematic = state.schematic;
        selected = state.selected == null ? "" : state.selected;
        if (Double.isFinite(state.grid) && state.grid > 0) grid = state.grid;
        pcbViewport.copy(state.pcb);
        sheetId = state.sheetId == null ? "" : state.sheetId;
        boolean removedPage = project != null && !sheetNames.containsKey(sheetId);
        if (removedPage) {
            sheetId = "";
            selected = "";
        }
        sheetViewports.clear();
        for (Map.Entry<String, Viewport> entry : state.pages.entrySet()) {
            if (project != null && !sheetNames.containsKey(entry.getKey())) continue;
            Viewport copy = new Viewport();
            copy.copy(entry.getValue());
            sheetViewports.put(entry.getKey(), copy);
        }
        schematicViewport = sheetViewports.get(sheetId);
        if (schematicViewport == null) {
            schematicViewport = new Viewport();
            if (!removedPage) schematicViewport.copy(state.sch);
            sheetViewports.put(sheetId, schematicViewport);
        }
        restoredViewport = true;
        pendingFit = false;
        Viewport current = schematic ? schematicViewport : pcbViewport;
        if (current.valid) restoreViewport(current);
        else if (removedPage && schematic) {
            pendingCenter = false;
            fit();
        } else {
            deferredCenterX = (state.width / 2f - state.offsetX) / scale;
            deferredCenterY = (state.height / 2f - state.offsetY) / scale;
            pendingCenter = true;
        }
        if (project != null)
            setContentDescription(
                    (schematic ? "Schematic" : "PCB")
                            + " for "
                            + project.name
                            + ". Tool: "
                            + tool
                            + ". Pinch to zoom and drag to pan.");
        updateDash();
        invalidate();
    }

    public static final class SavedState extends BaseSavedState {
        float scale, offsetX, offsetY;
        boolean schematic;
        String selected;
        String sheetId = "";
        final Map<String, Viewport> pages = new LinkedHashMap<>();
        double grid;
        int width, height;
        final Viewport pcb = new Viewport(), sch = new Viewport();

        SavedState(Parcelable parent) {
            super(parent);
        }

        SavedState(Parcel parcel) {
            super(parcel);
            scale = parcel.readFloat();
            offsetX = parcel.readFloat();
            offsetY = parcel.readFloat();
            schematic = parcel.readInt() != 0;
            selected = parcel.readString();
            grid = parcel.readDouble();
            width = parcel.readInt();
            height = parcel.readInt();
            pcb.read(parcel);
            sch.read(parcel);
            sheetId = parcel.readString();
            int count = parcel.readInt();
            if (count < 0 || count > SchematicTopology.MAX_SHEETS + 1)
                throw new IllegalArgumentException("Invalid saved schematic viewport count");
            for (int i = 0; i < count; i++) {
                String id = parcel.readString();
                if (id == null || id.length() > 128 || pages.containsKey(id))
                    throw new IllegalArgumentException("Invalid saved schematic sheet");
                Viewport viewport = new Viewport();
                viewport.read(parcel);
                pages.put(id, viewport);
            }
        }

        @Override
        public void writeToParcel(Parcel parcel, int flags) {
            super.writeToParcel(parcel, flags);
            parcel.writeFloat(scale);
            parcel.writeFloat(offsetX);
            parcel.writeFloat(offsetY);
            parcel.writeInt(schematic ? 1 : 0);
            parcel.writeString(selected);
            parcel.writeDouble(grid);
            parcel.writeInt(width);
            parcel.writeInt(height);
            pcb.write(parcel);
            sch.write(parcel);
            parcel.writeString(sheetId);
            parcel.writeInt(pages.size());
            for (Map.Entry<String, Viewport> entry : pages.entrySet()) {
                parcel.writeString(entry.getKey());
                entry.getValue().write(parcel);
            }
        }

        public static final Parcelable.Creator<SavedState> CREATOR =
                new Parcelable.Creator<SavedState>() {
                    @Override
                    public SavedState createFromParcel(Parcel parcel) {
                        return new SavedState(parcel);
                    }

                    @Override
                    public SavedState[] newArray(int size) {
                        return new SavedState[size];
                    }
                };
    }
}
