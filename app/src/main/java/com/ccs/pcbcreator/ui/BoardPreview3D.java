package com.ccs.pcbcreator.ui;

import android.content.Context;
import android.graphics.*;
import android.view.*;

import com.ccs.pcbcreator.core.*;

import java.util.*;

/**
 * Interactive orthographic board preview. Physical XY geometry and the authored copper/dielectric
 * thickness are preserved.
 */
public final class BoardPreview3D extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path surfaceMaterial = new Path();
    private final ScaleGestureDetector scaleDetector;
    private Project project;
    private final Map<String, Assembly.Item> assemblyItems = new HashMap<>();
    private BoardVisualGeometry boardGeometry;
    private Layers.Snapshot layers;
    private double thickness = 1.6;
    private double[] copperTop = new double[0], copperBottom = new double[0];
    private final double[][] edgeStripe = new double[4][3];
    private final List<BoardWall> boardWalls = new ArrayList<>();
    private double centreX, centreY, projectionX, projectionY;
    private ZoneFiller.FillResult zoneFill;
    private final List<Body> bodies = new ArrayList<>();
    private final Map<Part, Footprint> footprintCache = new IdentityHashMap<>();
    private final List<double[][]> mechanicalHoles = new ArrayList<>();
    private final double[][] low = new double[4][3], high = new double[4][3];
    private final double[][] side = new double[4][];
    private double sinYaw, cosYaw, sinTilt, cosTilt;
    private boolean orderDirty = true, bottom;
    private final Comparator<Body> depthOrder =
            (a, b) ->
                    Double.compare(
                            a.component.x * (bottom ? -sinYaw : sinYaw) + a.component.y * cosYaw,
                            b.component.x * (bottom ? -sinYaw : sinYaw) + b.component.y * cosYaw);
    private final Comparator<BoardWall> wallDepthOrder =
            (a, b) ->
                    Double.compare(
                            a.x * (bottom ? -sinYaw : sinYaw) + a.y * cosYaw,
                            b.x * (bottom ? -sinYaw : sinYaw) + b.y * cosYaw);

    /** Physical vertical laminate faces, cached once per document snapshot. */
    private static final class BoardWall {
        final double[][] face;
        final double x, y;

        BoardWall(
                com.ccs.pcbcreator.core.Point a,
                com.ccs.pcbcreator.core.Point b,
                double thickness) {
            face =
                    new double[][] {
                        {a.x, a.y, -thickness}, {b.x, b.y, -thickness}, {b.x, b.y, 0}, {a.x, a.y, 0}
                    };
            x = (a.x + b.x) / 2;
            y = (a.y + b.y) / 2;
        }
    }

    /**
     * Immutable local outlines are shared by every instance of a footprint, avoiding per-pad
     * tessellation copies.
     */
    private static final class Footprint {
        final double[][][] pads, holes;

        Footprint(Part part) {
            pads = new double[part.pads.size()][][];
            holes = new double[part.pads.size()][][];
            for (int i = 0; i < pads.length; i++) {
                Pad pad = part.pads.get(i);
                pads[i] = outline(pad);
                if (pad.drill > 0) holes[i] = circle(0, 0, pad.drill / 2);
            }
        }
    }

    private static final class Body {
        final Component component;
        final Part part;
        boolean fitted;
        String label;
        final Footprint footprint;
        final double height, co, si, mirror;
        final double[] centers;

        Body(Component c, Part p, Footprint footprint) {
            component = c;
            part = p;
            fitted = c.fitted;
            label = c.reference + (c.value == null || c.value.isEmpty() ? "" : " · " + c.value);
            this.footprint = footprint;
            height =
                    p.category.toLowerCase(Locale.ROOT).contains("connector")
                            ? 5
                            : p.pins.size() > 4 ? 3 : 2;
            double radians = Math.toRadians(c.rotation);
            co = Math.cos(radians);
            si = Math.sin(radians);
            mirror = c.bottom ? -1 : 1;
            centers = new double[p.pads.size() * 2];
            for (int i = 0; i < p.pads.size(); i++) {
                com.ccs.pcbcreator.core.Point center = Geometry.padPosition(c, p.pads.get(i));
                centers[2 * i] = center.x;
                centers[2 * i + 1] = center.y;
            }
        }
    }

    private double yaw = .3, tilt = .65, scale = 1, base = 1, lastX, lastY;
    private boolean moved;

    public BoardPreview3D(Context context) {
        super(context);
        setContentDescription(
                "Interactive 3D printed circuit board preview. Drag to orbit, pinch to zoom.");
        setFocusable(true);
        scaleDetector =
                new ScaleGestureDetector(
                        context,
                        new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                            @Override
                            public boolean onScale(ScaleGestureDetector d) {
                                zoomBy(d.getScaleFactor());
                                return true;
                            }
                        });
    }

    /**
     * Applies an immutable assembly projection after setProject, without resolving per frame. Null
     * restores Base; a document replacement also clears the transient projection. DNP keeps its
     * physical pads/holes and loses only the fitted envelope body.
     */
    public void setAssembly(Assembly.Snapshot assembly) {
        Map<String, Assembly.Item> next = new HashMap<>();
        if (assembly != null) {
            if (project == null
                    || !project.id.equals(assembly.projectId)
                    || assembly.items.size() != project.components.size())
                throw new IllegalArgumentException("Assembly does not match the displayed project");
            Set<String> identities = new HashSet<>();
            for (Component component : project.components) identities.add(component.id);
            for (Assembly.Item item : assembly.items) {
                if (!identities.contains(item.componentId)
                        || next.put(item.componentId, item) != null)
                    throw new IllegalArgumentException("Assembly has stale component identities");
            }
        }
        assemblyItems.clear();
        assemblyItems.putAll(next);
        for (Body body : bodies) {
            Assembly.Item item = assemblyItems.get(body.component.id);
            body.fitted = item == null ? body.component.fitted : item.fitted;
            String value = item == null ? body.component.value : item.value;
            body.label =
                    body.component.reference
                            + (value == null || value.isEmpty() ? "" : " · " + value);
        }
        invalidate();
    }

    public void setProject(Project p) {
        project = p;
        assemblyItems.clear();
        layers = p == null ? null : Layers.of(p);
        thickness = layers == null ? 1.6 : layers.thickness;
        cacheCopperElevations(p);
        boardGeometry = p == null ? null : new BoardVisualGeometry(p);
        boardWalls.clear();
        if (boardGeometry != null) {
            centreX = (boardGeometry.left + boardGeometry.right) / 2;
            centreY = (boardGeometry.top + boardGeometry.bottom) / 2;
            for (List<com.ccs.pcbcreator.core.Point> contour : boardGeometry.contours)
                for (int i = 0; i < contour.size(); i++)
                    boardWalls.add(
                            new BoardWall(
                                    contour.get(i),
                                    contour.get((i + 1) % contour.size()),
                                    thickness));
        }
        zoneFill = null;
        bodies.clear();
        footprintCache.clear();
        mechanicalHoles.clear();
        if (p != null)
            for (Hole hole : p.holes)
                mechanicalHoles.add(circle(hole.x, hole.y, hole.diameter / 2));
        if (p != null)
            for (Component c : p.components) {
                Part part = p.part(c.libraryId);
                if (part != null) {
                    Footprint geometry = footprintCache.get(part);
                    if (geometry == null) {
                        geometry = new Footprint(part);
                        footprintCache.put(part, geometry);
                    }
                    bodies.add(new Body(c, part, geometry));
                }
            }
        orderDirty = true;
        invalidate();
    }

    /** Cache physical foil elevations once; legacy two-layer documents use their nominal 1.6 mm. */
    private void cacheCopperElevations(Project p) {
        if (p == null) {
            copperTop = copperBottom = new double[0];
            return;
        }
        int count = layers.physicalOrder.size();
        copperTop = new double[count];
        copperBottom = new double[count];
        double z = 0;
        for (int i = 0; i < count; i++) {
            copperTop[i] = z;
            double foil = p.stackup == null ? .035 : p.stackup.copper.get(i).thickness;
            z -= foil;
            copperBottom[i] = z;
            if (i + 1 < count)
                z -= p.stackup == null ? thickness - .07 : p.stackup.dielectric.get(i).thickness;
        }
    }

    /**
     * Opaque external preview; readable exposed foil edges use the physical stack, not layer IDs.
     */
    private void drawCopperEdges(Canvas canvas, BoardWall wall) {
        for (int layer = 0; layer < copperTop.length; layer++) {
            if ((copperTop[layer] - copperBottom[layer]) * base * scale * cosTilt < .75) continue;
            for (int i = 0; i < 4; i++) {
                edgeStripe[i][0] = wall.face[i][0];
                edgeStripe[i][1] = wall.face[i][1];
                edgeStripe[i][2] = i < 2 ? copperBottom[layer] : copperTop[layer];
            }
            face(canvas, edgeStripe, Color.rgb(173, 139, 61));
        }
    }

    public void setBottom(boolean value) {
        bottom = value;
        orderDirty = true;
        setContentDescription(
                (bottom ? "Bottom" : "Top") + " 3D board preview. Drag to orbit, pinch to zoom.");
        invalidate();
    }

    public boolean isBottom() {
        return bottom;
    }

    public void setZoneFill(ZoneFiller.FillResult result) {
        zoneFill = result != null && result.valid() ? result : null;
        invalidate();
    }

    public void zoomBy(float factor) {
        scale = Math.max(.2, Math.min(6, scale * factor));
        invalidate();
    }

    public void resetView() {
        yaw = .3;
        tilt = .65;
        scale = 1;
        orderDirty = true;
        invalidate();
    }

    private float px(double x, double y, double z) {
        double cx = (x - centreX) * (bottom ? -1 : 1), cy = y - centreY;
        return (float) (getWidth() / 2 + (cx * cosYaw - cy * sinYaw - projectionX) * base * scale);
    }

    private float py(double x, double y, double z) {
        double cx = (x - centreX) * (bottom ? -1 : 1),
                cy = y - centreY,
                zz = bottom ? -z - thickness : z;
        return (float)
                (getHeight() / 2
                        + ((cx * sinYaw + cy * cosYaw) * sinTilt - zz * cosTilt - projectionY)
                                * base
                                * scale);
    }

    /** Converts physical millimetres, including laminate Z, into the current orbit projection. */
    public android.graphics.PointF screenPosition(double x, double y, double z) {
        if (project == null) return new android.graphics.PointF();
        updateProjection();
        return new android.graphics.PointF(px(x, y, z), py(x, y, z));
    }

    /** Fit projected material rather than the larger document coordinate field. */
    private void updateProjection() {
        sinYaw = Math.sin(yaw);
        cosYaw = Math.cos(yaw);
        sinTilt = Math.sin(tilt);
        cosTilt = Math.cos(tilt);
        double minX = Double.POSITIVE_INFINITY,
                minY = Double.POSITIVE_INFINITY,
                maxX = Double.NEGATIVE_INFINITY,
                maxY = Double.NEGATIVE_INFINITY;
        for (com.ccs.pcbcreator.core.Point point : boardGeometry.contours.get(0)) {
            double x = (point.x - centreX) * (bottom ? -1 : 1),
                    y = point.y - centreY,
                    xx = x * cosYaw - y * sinYaw,
                    yy = (x * sinYaw + y * cosYaw) * sinTilt;
            minX = Math.min(minX, xx);
            maxX = Math.max(maxX, xx);
            minY = Math.min(minY, yy);
            maxY = Math.max(maxY, yy + thickness * cosTilt);
        }
        projectionX = (minX + maxX) / 2;
        projectionY = (minY + maxY) / 2;
        base =
                Math.min(
                        getWidth() / (Math.max(1, maxX - minX) * 1.5),
                        getHeight() / (Math.max(1, maxY - minY) * 1.5));
    }

    private void face(Canvas canvas, double[][] coords, int color) {
        path.reset();
        for (int i = 0; i < coords.length; i++) {
            float x = px(coords[i][0], coords[i][1], coords[i][2]),
                    y = py(coords[i][0], coords[i][1], coords[i][2]);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }

    private void box(
            Canvas c,
            double x,
            double y,
            double w,
            double h,
            double z,
            double thickness,
            double rotation,
            int color) {
        double rad = Math.toRadians(rotation), cs = Math.cos(rad), sn = Math.sin(rad);
        for (int i = 0; i < 4; i++) {
            double dx = (i == 0 || i == 3 ? -1 : 1) * w / 2, dy = (i < 2 ? -1 : 1) * h / 2;
            double xx = x + dx * cs - dy * sn, yy = y + dx * sn + dy * cs;
            low[i][0] = high[i][0] = xx;
            low[i][1] = high[i][1] = yy;
            low[i][2] = z;
            high[i][2] = z + thickness;
        }
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            side[0] = low[i];
            side[1] = low[j];
            side[2] = high[j];
            side[3] = high[i];
            face(c, side, darken(color, .65f));
        }
        face(c, bottom ? low : high, color);
    }

    private int darken(int color, float multiplier) {
        return Color.rgb(
                (int) (Color.red(color) * multiplier),
                (int) (Color.green(color) * multiplier),
                (int) (Color.blue(color) * multiplier));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(Ui.BACKGROUND);
        if (project == null) return;
        updateProjection();
        if (orderDirty) {
            bodies.sort(depthOrder);
            boardWalls.sort(wallDepthOrder);
            orderDirty = false;
        }
        drawBoard(canvas);
        paint.setColor(Color.rgb(212, 161, 66));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        double surface = bottom ? -thickness - .02 : .02;
        // Surface contours also clip copper; DRC-invalid copper remains visible on the 2D editor.
        int surfaceSave = canvas.save();
        materialPath(surface);
        surfaceMaterial.set(path);
        canvas.clipPath(surfaceMaterial);
        if (zoneFill != null)
            for (ZoneFiller.FilledZone zone : zoneFill.zones)
                if (zone.layer == (bottom ? 1 : 0))
                    for (ZoneFiller.Polygon polygon : zone.polygons) {
                        path.reset();
                        path.setFillType(Path.FillType.EVEN_ODD);
                        ring(polygon.outer, surface);
                        for (List<com.ccs.pcbcreator.core.Point> hole : polygon.holes)
                            ring(hole, surface);
                        paint.setColor(Color.rgb(145, 125, 55));
                        paint.setStyle(Paint.Style.FILL);
                        canvas.drawPath(path, paint);
                        path.setFillType(Path.FillType.WINDING);
                    }
        for (Track t : project.tracks)
            if (t.layer == (bottom ? 1 : 0)) {
                paint.setStrokeWidth((float) (t.width * base * scale));
                for (int i = 1; i < t.points.size(); i++) {
                    com.ccs.pcbcreator.core.Point a = t.points.get(i - 1), b = t.points.get(i);
                    canvas.drawLine(
                            px(a.x, a.y, surface),
                            py(a.x, a.y, surface),
                            px(b.x, b.y, surface),
                            py(b.x, b.y, surface),
                            paint);
                }
            }
        for (double[][] hole : mechanicalHoles) flat(canvas, hole, surface, Ui.BACKGROUND);
        for (Body body : bodies) {
            Component component = body.component;
            Part part = body.part;
            for (int i = 0; i < part.pads.size(); i++) {
                Pad pad = part.pads.get(i);
                if ((pad.drill > 0 || component.bottom == bottom)
                        && Math.max(pad.width, pad.height) * base * scale >= .75) {
                    flatPad(
                            canvas,
                            body.footprint.pads[i],
                            body,
                            i,
                            surface,
                            Color.rgb(213, 175, 79));
                    if (body.footprint.holes[i] != null && pad.drill * base * scale >= .75)
                        flatPad(canvas, body.footprint.holes[i], body, i, surface, Ui.BACKGROUND);
                }
            }
        }
        for (Via via : project.vias) {
            float x = px(via.x, via.y, surface),
                    y = py(via.x, via.y, surface),
                    r = (float) (via.diameter * base * scale / 2);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(213, 175, 79));
            canvas.drawOval(x - r, y - r * (float) sinTilt, x + r, y + r * (float) sinTilt, paint);
            paint.setColor(Ui.BACKGROUND);
            r = (float) (via.drill * base * scale / 2);
            canvas.drawOval(x - r, y - r * (float) sinTilt, x + r, y + r * (float) sinTilt, paint);
        }
        canvas.restoreToCount(surfaceSave);
        for (Body body : bodies) {
            Component component = body.component;
            Part part = body.part;
            if (component.bottom == bottom && body.fitted) {
                double height = body.height, z = bottom ? -thickness - .1 - height : .1;
                box(
                        canvas,
                        component.x,
                        component.y,
                        part.width,
                        part.height,
                        z,
                        height,
                        component.rotation,
                        Color.rgb(55, 60, 67));
                if (Math.max(part.width, part.height) * base * scale >= Ui.dp(getContext(), 22)) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(0xffe5efee);
                    paint.setTextSize(Ui.dp(getContext(), 10));
                    double labelZ = bottom ? z - .2 : z + height + .2;
                    canvas.drawText(
                            body.label,
                            px(component.x, component.y, labelZ),
                            py(component.x, component.y, labelZ),
                            paint);
                }
            }
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xffb7c9c9);
        paint.setTextSize(Ui.dp(getContext(), 12));
        boolean uk =
                "uk".equals(getResources().getConfiguration().getLocales().get(0).getLanguage());
        String side = bottom ? (uk ? "Низ" : "Bottom") : (uk ? "Верх" : "Top");
        String caption =
                String.format(
                        Locale.getDefault(),
                        uk ? "%s · %.3f мм · Мідні шари: %d" : "%s · %.3f mm · Copper layers: %d",
                        side,
                        thickness,
                        layers.physicalOrder.size());
        canvas.drawText(
                caption, Ui.dp(getContext(), 16), getHeight() - Ui.dp(getContext(), 18), paint);
    }

    /**
     * Paint all physical edge/cutout walls, then the near laminate surface with transparent holes.
     */
    private void drawBoard(Canvas canvas) {
        path.setFillType(Path.FillType.WINDING);
        for (BoardWall wall : boardWalls) {
            face(canvas, wall.face, Color.rgb(18, 63, 47));
            drawCopperEdges(canvas, wall);
        }
        materialPath(bottom ? -thickness : 0);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.rgb(28, 97, 73));
        canvas.drawPath(path, paint);
        path.setFillType(Path.FillType.WINDING);
    }

    private void materialPath(double z) {
        path.reset();
        path.setFillType(Path.FillType.EVEN_ODD);
        for (List<com.ccs.pcbcreator.core.Point> contour : boardGeometry.contours) ring(contour, z);
    }

    /** Project cached world-space pad outlines; curves are tessellated for display only. */
    private void flat(Canvas canvas, double[][] points, double z, int color) {
        path.reset();
        for (int i = 0; i < points.length; i++) {
            float x = px(points[i][0], points[i][1], z), y = py(points[i][0], points[i][1], z);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }

    private void ring(List<com.ccs.pcbcreator.core.Point> points, double z) {
        for (int i = 0; i < points.size(); i++) {
            com.ccs.pcbcreator.core.Point point = points.get(i);
            float x = px(point.x, point.y, z), y = py(point.x, point.y, z);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        path.close();
    }

    private void flatPad(
            Canvas canvas, double[][] points, Body body, int pad, double z, int color) {
        path.reset();
        double cx = body.centers[2 * pad], cy = body.centers[2 * pad + 1];
        for (int i = 0; i < points.length; i++) {
            double localX = points[i][0] * body.mirror,
                    localY = points[i][1],
                    xx = cx + localX * body.co - localY * body.si,
                    yy = cy + localX * body.si + localY * body.co;
            float x = px(xx, yy, z), y = py(xx, yy, z);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }

    private static double[][] circle(double x, double y, double r) {
        double[][] points = new double[32][2];
        for (int i = 0; i < 32; i++) {
            double a = i * Math.PI / 16;
            points[i][0] = x + r * Math.cos(a);
            points[i][1] = y + r * Math.sin(a);
        }
        return points;
    }

    private static double[][] outline(Pad p) {
        if (!p.round)
            return new double[][] {
                {-p.width / 2, -p.height / 2},
                {p.width / 2, -p.height / 2},
                {p.width / 2, p.height / 2},
                {-p.width / 2, p.height / 2}
            };
        double[][] points = new double[34][2];
        double r = Math.min(p.width, p.height) / 2,
                dx = Math.max(0, (p.width - p.height) / 2),
                dy = Math.max(0, (p.height - p.width) / 2);
        for (int i = 0; i < 34; i++) {
            boolean second = i >= 17;
            double a = (second ? Math.PI / 2 : -Math.PI / 2) + Math.PI * (i % 17) / 16;
            if (dy > 0) a += Math.PI / 2;
            points[i][0] = (second ? -dx : dx) + r * Math.cos(a);
            points[i][1] = (second ? -dy : dy) + r * Math.sin(a);
        }
        return points;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = event.getX();
                lastY = event.getY();
                moved = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!scaleDetector.isInProgress() && event.getPointerCount() == 1) {
                    double dx = event.getX() - lastX, dy = event.getY() - lastY;
                    yaw += dx * .008;
                    orderDirty = true;
                    tilt = Math.max(.15, Math.min(1.45, tilt + dy * .005));
                    lastX = event.getX();
                    lastY = event.getY();
                    moved = true;
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (!moved) performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }
}
