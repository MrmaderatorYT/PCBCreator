package com.ccs.pcbcreator.ui;

import static com.ccs.pcbcreator.ui.Ui.Style.*;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.*;

import com.ccs.pcbcreator.R;

import java.text.NumberFormat;
import java.util.EnumMap;
import java.util.function.Consumer;

/** Adaptive editor chrome. Keeps the canvas attached when tools or document modes change. */
public final class WorkspaceView extends LinearLayout {
    public enum Control {
        MENU,
        COMMANDS,
        LIBRARY,
        SCHEMATIC,
        BOARD,
        PREVIEW,
        COMPONENTS,
        NETS,
        CHECK,
        SELECT,
        PAN,
        WIRE,
        ROUTE,
        FINISH,
        MEASURE,
        PROPERTIES,
        UNDO,
        REDO,
        FLIP,
        RESET,
        SHEETS,
        GRID,
        ASSEMBLY,
        LAYERS,
        ZOOM_OUT,
        ZOOM_IN,
        FIT,
        CANCEL,
        ROTATE,
        DUPLICATE,
        CLEAR_SELECTION
    }

    public final FrameLayout document;
    public final TextView title, hint, status, assemblyStatus;
    private final Context context;
    private final Consumer<Control> dispatch;
    private final EnumMap<Control, View> controls = new EnumMap<>(Control.class);
    private final boolean rail, compact, ukrainian;
    private final int width, railWidth;
    private final View separator;
    private final LinearLayout selection;
    private final TextView selectedPart;
    private final Button sheetButton, gridButton;

    public WorkspaceView(Context c, Consumer<Control> dispatch) {
        super(c);
        context = c;
        this.dispatch = dispatch;
        Configuration config = getResources().getConfiguration();
        ukrainian = "uk".equals(config.getLocales().get(0).getLanguage());
        width = (int) (config.screenWidthDp / Math.max(1, config.fontScale));
        compact = config.screenHeightDp < 500;
        rail = config.screenWidthDp >= 600 || (compact && config.screenWidthDp >= 480);
        railWidth = compact ? 84 : Math.min(120, Math.round(92 * Math.max(1, config.fontScale)));
        setOrientation(VERTICAL);
        setBackgroundColor(c.getColor(R.color.surface));
        setOnApplyWindowInsetsListener(this::applyInsets);

        LinearLayout header = Ui.row(c);
        header.setPadding(dp(4), 0, dp(12), 0);
        header.setMinimumHeight(dp(compact ? 52 : 64));
        header.addView(icon(Control.MENU, t("Menu", "Меню"), R.drawable.ic_menu));
        title = Ui.text(c, "PCB Creator", rail && !compact ? 22 : 18, Ui.TEXT);
        title.setId(R.id.workspace_title);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setPadding(dp(6), 0, dp(8), 0);
        singleLine(title);
        header.addView(title, new LayoutParams(0, -2, 1));
        boolean inline = compact && width >= 520;
        if (inline) header.addView(modes(false));
        header.addView(
                button(
                        Control.COMMANDS,
                        t("Commands", "Команди"),
                        width >= 360 ? R.drawable.ic_search : 0,
                        TONAL),
                spaced(8));
        String library = t("Add part", "Компонент");
        if (width >= 520 && !inline) {
            header.addView(button(Control.LIBRARY, library, R.drawable.ic_add, FILLED), spaced(8));
        } else {
            ImageButton add =
                    icon(
                            Control.LIBRARY,
                            t("Component library", "Бібліотека компонентів"),
                            R.drawable.ic_add);
            Ui.fillIcon(add);
            header.addView(add, spaced(6));
        }
        addView(header);

        if (!inline) {
            LinearLayout navigation = Ui.row(c);
            navigation.setPadding(dp(12), 0, dp(12), dp(compact ? 4 : 10));
            boolean shortcuts = width >= 540;
            navigation.addView(
                    modes(width >= 340),
                    new LayoutParams(shortcuts ? -2 : 0, -2, shortcuts ? 0 : 1));
            if (shortcuts) {
                navigation.addView(new Space(c), new LayoutParams(0, 1, 1));
                shortcut(
                        navigation,
                        Control.COMPONENTS,
                        t("Components", "Компоненти"),
                        R.drawable.ic_parts);
                shortcut(navigation, Control.NETS, t("Nets", "Мережі"), R.drawable.ic_nets);
                shortcut(navigation, Control.CHECK, "ERC / DRC", R.drawable.ic_check);
            }
            addView(navigation);
        }

        LinearLayout body = Ui.row(c);
        LinearLayout tools = rail ? Ui.column(c) : Ui.row(c);
        tool(tools, Control.SELECT, t("Select", "Вибір"), R.drawable.ic_cursor);
        tool(tools, Control.PAN, t("Pan", "Панорама"), R.drawable.ic_pan);
        tool(tools, Control.WIRE, t("Wire", "Провід"), R.drawable.ic_wire);
        tool(tools, Control.ROUTE, t("Route", "Трасування"), R.drawable.ic_route);
        tool(tools, Control.FINISH, t("Finish", "Завершити"), R.drawable.ic_done);
        tool(tools, Control.PROPERTIES, t("Properties", "Властивості"), R.drawable.ic_tune);
        tool(tools, Control.MEASURE, t("Measure", "Виміряти"), R.drawable.ic_ruler);
        separator = new View(c);
        separator.setBackgroundColor(c.getColor(R.color.divider));
        LayoutParams line = new LayoutParams(dp(rail ? 48 : 1), dp(rail ? 1 : 32));
        line.gravity = Gravity.CENTER;
        line.setMargins(dp(8), dp(8), dp(8), dp(8));
        tools.addView(separator, line);
        tool(tools, Control.UNDO, t("Undo", "Скасувати"), R.drawable.ic_undo);
        tool(tools, Control.REDO, t("Redo", "Повторити"), R.drawable.ic_redo);
        tool(tools, Control.FLIP, t("Flip side", "Інший бік"), R.drawable.ic_flip);
        tool(tools, Control.RESET, t("Reset", "Скинути"), R.drawable.ic_reset);

        if (rail) {
            ScrollView holder = new ScrollView(c);
            holder.setVerticalScrollBarEnabled(true);
            holder.addView(tools);
            body.addView(holder, new LayoutParams(dp(railWidth), -1));
        }
        FrameLayout workspace = new FrameLayout(c);
        workspace.setBackground(Ui.shape(c, c.getColor(R.color.sheet), 18));
        workspace.setClipToOutline(true);
        document = new FrameLayout(c);
        workspace.addView(document, new FrameLayout.LayoutParams(-1, -1));
        sheetButton = button(Control.SHEETS, t("Sheets", "Сторінки"), R.drawable.ic_sheets, TONAL);
        singleLine(sheetButton);
        sheetButton.setCompoundDrawablesRelative(
                sheetButton.getCompoundDrawablesRelative()[0],
                null,
                Ui.icon(c, R.drawable.ic_down, 18, sheetButton.getTextColors()),
                null);
        gridButton = button(Control.GRID, "", R.drawable.ic_grid, TONAL);
        singleLine(gridButton);
        if (!compact) {
            LinearLayout floating = Ui.row(c);
            floating.setPadding(dp(12), dp(12), dp(12), 0);
            FrameLayout sheetArea = new FrameLayout(c);
            sheetArea.addView(sheetButton, new FrameLayout.LayoutParams(-2, -2));
            floating.addView(sheetArea, new LayoutParams(0, -2, 1));
            floating.addView(gridButton, spaced(8));
            workspace.addView(floating, new FrameLayout.LayoutParams(-1, -2));
        }
        LayoutParams area = new LayoutParams(0, -1, 1);
        area.setMargins(rail ? 0 : dp(8), 0, dp(rail ? 12 : 8), 0);
        body.addView(workspace, area);
        addView(body, new LayoutParams(-1, 0, 1));

        LinearLayout assistance = Ui.row(c);
        hint = Ui.text(c, t("Opening workspace…", "Відкриття проєкту…"), 13, Ui.MUTED);
        hint.setMaxLines(compact ? 1 : 2);
        hint.setEllipsize(TextUtils.TruncateAt.END);
        hint.setPadding(dp(16), dp(compact ? 2 : 8), dp(8), dp(compact ? 2 : 8));
        Ui.leadingIcon(hint, R.drawable.ic_info, 18);
        if (!compact) {
            hint.setMinimumHeight(dp(48));
            hint.setOnClickListener(
                    v ->
                            new android.app.AlertDialog.Builder(c)
                                    .setMessage(hint.getText())
                                    .setPositiveButton("OK", null)
                                    .show());
        }
        assistance.addView(hint, new LayoutParams(0, -2, 1));
        selection = Ui.row(c);
        selection.setPadding(dp(4), 0, dp(4), 0);
        selectedPart = Ui.text(c, "", 14, R.color.primary);
        singleLine(selectedPart);
        selectedPart.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        Ui.leadingIcon(selectedPart, R.drawable.ic_parts, 20);
        selection.addView(selectedPart, new LayoutParams(0, -2, 1));
        selection.addView(
                icon(Control.ROTATE, t("Rotate 90°", "Повернути на 90°"), R.drawable.ic_rotate));
        selection.addView(
                icon(
                        Control.DUPLICATE,
                        t("Duplicate component", "Дублювати компонент"),
                        R.drawable.ic_copy));
        selection.addView(
                Ui.iconButton(
                        c,
                        t("Edit component", "Змінити компонент"),
                        R.drawable.ic_edit,
                        () -> dispatch.accept(Control.PROPERTIES)));
        selection.addView(
                icon(
                        Control.CLEAR_SELECTION,
                        t("Clear selection", "Зняти вибір"),
                        R.drawable.ic_close));
        selection.setVisibility(GONE);
        assistance.addView(selection, new LayoutParams(0, -2, 1));
        assistance.addView(
                icon(Control.CANCEL, t("Exit tool", "Вийти з інструмента"), R.drawable.ic_close));
        addView(assistance);

        if (!rail) {
            HorizontalScrollView scroll = new HorizontalScrollView(c);
            scroll.setHorizontalScrollBarEnabled(true);
            scroll.addView(tools);
            addView(scroll);
        }

        LinearLayout footer = Ui.row(c);
        footer.setPadding(0, dp(4), dp(8), dp(4));
        LinearLayout details = Ui.column(c);
        details.setMinimumHeight(dp(48));
        if (Build.VERSION.SDK_INT >= 26)
            details.setTooltipText(t("Assembly variants", "Варіанти складання"));
        details.setGravity(Gravity.CENTER_VERTICAL);
        details.setBackgroundResource(android.R.drawable.list_selector_background);
        details.setOnClickListener(v -> dispatch.accept(Control.ASSEMBLY));
        status = Ui.text(c, "", 12, Ui.TEXT);
        assemblyStatus = Ui.text(c, "", 12, Ui.MUTED);
        for (TextView label : new TextView[] {status, assemblyStatus}) {
            singleLine(label);
            label.setPadding(dp(16), dp(1), dp(4), dp(1));
            details.addView(label);
        }
        footer.addView(details, new LayoutParams(0, -2, 1));
        footer.addView(
                button(
                        Control.LAYERS,
                        t("Layers", "Шари"),
                        width >= 400 ? R.drawable.ic_layers : 0,
                        TONAL));
        footer.addView(icon(Control.ZOOM_OUT, t("Zoom out", "Зменшити"), R.drawable.ic_remove));
        footer.addView(icon(Control.ZOOM_IN, t("Zoom in", "Збільшити"), R.drawable.ic_add));
        footer.addView(icon(Control.FIT, t("Fit", "Вписати"), R.drawable.ic_fit));
        addView(footer);
        update(true, false, "select", false, false, "", 1);
    }

    private WindowInsets applyInsets(View v, WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets safe =
                    insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
        } else {
            v.setPadding(
                    insets.getSystemWindowInsetLeft(),
                    insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(),
                    insets.getSystemWindowInsetBottom());
        }
        return insets;
    }

    private String t(String en, String uk) {
        return ukrainian ? uk : en;
    }

    private int dp(int value) {
        return Ui.dp(context, value);
    }

    private LayoutParams spaced(int margin) {
        LayoutParams p = new LayoutParams(-2, -2);
        p.setMarginStart(dp(margin));
        return p;
    }

    private void singleLine(TextView label) {
        label.setMaxLines(1);
        label.setEllipsize(TextUtils.TruncateAt.END);
    }

    private ImageButton icon(Control id, String label, int image) {
        ImageButton b = Ui.iconButton(context, label, image, () -> dispatch.accept(id));
        controls.put(id, b);
        return b;
    }

    private Button button(Control id, String label, int image, Ui.Style style) {
        Button b = Ui.button(context, label, image, style, () -> dispatch.accept(id));
        controls.put(id, b);
        return b;
    }

    private LinearLayout modes(boolean icons) {
        LinearLayout row = Ui.row(context);
        row.setBackground(Ui.shape(context, context.getColor(R.color.container), 28));
        row.setPadding(dp(4), dp(4), dp(4), dp(4));
        row.addView(
                button(
                        Control.SCHEMATIC,
                        t("Schematic", "Схема"),
                        icons ? R.drawable.ic_schematic : 0,
                        SEGMENT),
                new LayoutParams(-2, -2, 1));
        row.addView(
                button(Control.BOARD, "PCB", icons ? R.drawable.ic_pcb : 0, SEGMENT),
                new LayoutParams(-2, -2, 1));
        row.addView(
                button(Control.PREVIEW, "3D", icons ? R.drawable.ic_cube : 0, SEGMENT),
                new LayoutParams(-2, -2, 1));
        return row;
    }

    private void shortcut(LinearLayout row, Control id, String label, int image) {
        row.addView(width >= 760 ? button(id, label, image, TEXT) : icon(id, label, image));
    }

    private void tool(LinearLayout parent, Control id, String label, int image) {
        Button b = Ui.tool(context, label, image, () -> dispatch.accept(id));
        controls.put(id, b);
        boolean shortRail = rail && getResources().getConfiguration().screenHeightDp < 850;
        b.setMinimumHeight(dp(shortRail ? 64 : 72));
        int slots = Math.min(5, Math.max(3, width / 78));
        int cell = dp(getResources().getConfiguration().screenWidthDp) / slots;
        parent.addView(b, new LayoutParams(rail ? -1 : cell, -2));
    }

    private void visible(Control id, boolean show) {
        controls.get(id).setVisibility(show ? VISIBLE : GONE);
    }

    public void showSelection(String description, boolean canRotate) {
        boolean show = !compact && description != null;
        hint.setVisibility(show ? GONE : VISIBLE);
        selection.setVisibility(show ? VISIBLE : GONE);
        if (show) {
            selectedPart.setText(description);
            controls.get(Control.ROTATE).setEnabled(canRotate);
        }
    }

    public void update(
            boolean schematic,
            boolean preview,
            String tool,
            boolean canUndo,
            boolean canRedo,
            String sheet,
            double grid) {
        controls.get(Control.SCHEMATIC).setSelected(schematic && !preview);
        controls.get(Control.BOARD).setSelected(!schematic && !preview);
        controls.get(Control.PREVIEW).setSelected(preview);
        controls.get(Control.SELECT).setSelected(tool.equals("select"));
        controls.get(Control.PAN).setSelected(tool.equals("pan"));
        controls.get(Control.WIRE).setSelected(tool.equals("wire"));
        controls.get(Control.ROUTE)
                .setSelected(tool.equals("interactive-route") || tool.equals("route"));
        controls.get(Control.MEASURE).setSelected(tool.equals("measure"));
        controls.get(Control.LIBRARY).setSelected(tool.equals("place"));
        controls.get(Control.UNDO).setEnabled(canUndo);
        controls.get(Control.REDO).setEnabled(canRedo);
        for (Control id :
                new Control[] {
                    Control.SELECT,
                    Control.PAN,
                    Control.PROPERTIES,
                    Control.MEASURE,
                    Control.UNDO,
                    Control.REDO,
                    Control.LAYERS,
                    Control.LIBRARY,
                    Control.GRID
                }) visible(id, !preview);
        separator.setVisibility(preview ? GONE : VISIBLE);
        visible(Control.WIRE, schematic && !preview);
        visible(Control.ROUTE, !schematic && !preview);
        visible(Control.FINISH, !preview && (tool.equals("route") || tool.equals("zone")));
        visible(Control.FLIP, preview);
        visible(Control.RESET, preview);
        visible(Control.CANCEL, preview || !tool.equals("select"));
        visible(Control.SHEETS, schematic && !preview);
        sheetButton.setText(width < 480 ? sheet : t("Sheet: ", "Сторінка: ") + sheet);
        if (Build.VERSION.SDK_INT >= 30) sheetButton.setStateDescription(sheet);
        String gridSize =
                NumberFormat.getNumberInstance(
                                        getResources().getConfiguration().getLocales().get(0))
                                .format(grid)
                        + t(" mm", " мм");
        gridButton.setText(gridSize);
        gridButton.setContentDescription(
                t("Grid and track width", "Сітка та ширина доріжки") + ", " + gridSize);
    }
}
