package com.ccs.pcbcreator.ui;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.*;

import com.ccs.pcbcreator.R;
import com.ccs.pcbcreator.core.Component;
import com.ccs.pcbcreator.core.Pad;
import com.ccs.pcbcreator.core.Part;
import com.ccs.pcbcreator.core.Pin;
import com.ccs.pcbcreator.core.Project;

import java.text.DecimalFormat;
import java.util.*;
import java.util.function.Consumer;

/** Sectioned library and cross-probe list. Each row keeps its own immutable project snapshot. */
@android.annotation.SuppressLint("ViewConstructor") // Created only with a project snapshot.
public final class PartBrowser extends LinearLayout {
    private final boolean uk, library;
    private final List<Entry> entries = new ArrayList<>(), visible = new ArrayList<>();
    private final Map<PartSection, Integer> totals = new EnumMap<>(PartSection.class);
    private final Map<PartSection, Button> buttons = new EnumMap<>(PartSection.class);
    private final ListView list;
    private final TextView count, empty;
    private final Button picker;
    private final Dialog dialog;
    private final Consumer<Entry> choose;
    private PartSection selected = PartSection.ALL;
    private String query = "";
    private final DecimalFormat mm = new DecimalFormat("0.###");

    public static void library(
            Context c, Project project, Consumer<Part> place, Consumer<Part> options) {
        new PartBrowser(c, project, true, e -> place.accept(e.part), options).show();
    }

    public static void placed(Context c, Project project, Consumer<Component> inspect) {
        new PartBrowser(c, project, false, e -> inspect.accept(e.component), null).show();
    }

    PartBrowser(
            Context c,
            Project project,
            boolean library,
            Consumer<Entry> choose,
            Consumer<Part> options) {
        super(c);
        this.library = library;
        this.choose = choose;
        Configuration config = getResources().getConfiguration();
        uk = "uk".equals(config.getLocales().get(0).getLanguage());
        boolean wide = config.screenWidthDp >= 720;
        boolean compact = config.screenHeightDp < 460;
        if (library) {
            for (Part p : project.allParts()) entries.add(new Entry(p, null));
        } else
            for (Component component : project.components)
                entries.add(new Entry(project.part(component.libraryId), component));
        entries.sort(Comparator.comparing(e -> e.section));
        totals.put(PartSection.ALL, entries.size());
        for (Entry e : entries) totals.merge(e.section, 1, Integer::sum);

        dialog = new Dialog(c, R.style.WorkspaceDialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        setOrientation(VERTICAL);
        int pad = Ui.dp(c, wide ? 16 : 6);
        setPadding(pad, Ui.dp(c, compact ? 0 : 6), pad, Ui.dp(c, 8));
        LinearLayout header = Ui.row(c);
        String title =
                library
                        ? t("Component library", "Бібліотека компонентів")
                        : t("Project components", "Компоненти проєкту");
        dialog.setTitle(title);
        TextView heading = Ui.text(c, title, wide ? 23 : 19, Ui.TEXT);
        heading.setPadding(Ui.dp(c, 6), 0, 0, 0);
        if (!compact) header.addView(heading, new LayoutParams(0, -2, 1));
        count = Ui.text(c, "", 14, R.color.primary);
        if (wide && !compact) header.addView(count);
        header.addView(
                Ui.iconButton(c, t("Close", "Закрити"), R.drawable.ic_close, dialog::dismiss));
        if (!compact) addView(header);
        LinearLayout body = Ui.row(c);
        LinearLayout results = Ui.column(c);
        picker = Ui.button(c, "", R.drawable.ic_down, Ui.Style.TONAL, this::pick);
        if (wide) {
            ScrollView scroll = new ScrollView(c);
            LinearLayout sections = Ui.column(c);
            for (PartSection section : totals.keySet()) {
                Button b = Ui.button(c, label(section), 0, Ui.Style.TEXT, () -> select(section));
                b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                b.setSelected(section == selected);
                buttons.put(section, b);
                sections.addView(b, new LayoutParams(-1, -2));
            }
            scroll.addView(sections);
            body.addView(scroll, new LayoutParams(Ui.dp(c, 216), -1));
            View divider = new View(c);
            divider.setBackgroundColor(c.getColor(R.color.divider));
            LayoutParams rule = new LayoutParams(Ui.dp(c, 1), -1);
            rule.setMargins(Ui.dp(c, 10), 0, Ui.dp(c, 16), 0);
            body.addView(divider, rule);
        }
        body.addView(results, new LayoutParams(0, -1, 1));
        addView(body, new LayoutParams(-1, 0, 1));
        FrameLayout content = new FrameLayout(c);
        list = new ListView(c);
        list.setDivider(null);
        list.setAdapter(new Rows());
        list.setOnItemClickListener((parent, row, i, id) -> accept(visible.get(i)));
        if (options != null)
            list.setOnItemLongClickListener(
                    (parent, row, i, id) -> {
                        Entry e = visible.get(i);
                        dialog.dismiss();
                        options.accept(e.part);
                        return true;
                    });
        empty = Ui.text(c, "", 16, Ui.MUTED);
        empty.setGravity(Gravity.CENTER);
        empty.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(list);
        content.addView(empty);
        list.setEmptyView(empty);
        LinearLayout search =
                SearchPanel.searchField(
                        c,
                        library
                                ? t(
                                        "Search components or footprints",
                                        "Пошук компонентів або корпусів")
                                : t(
                                        "Search by reference or value",
                                        "Пошук за позначенням або значенням"),
                        s -> {
                            query = s;
                            refresh();
                        });
        if (compact) {
            header.addView(search, 0, new LayoutParams(0, -2, 1));
            if (!wide) header.addView(picker, 0, new LayoutParams(Ui.dp(c, 180), -2));
            results.addView(header);
        } else {
            results.addView(search);
            if (!wide) {
                LinearLayout line = Ui.row(c);
                line.addView(picker, new LayoutParams(0, -2, 1));
                line.addView(count);
                results.addView(line);
            }
        }
        results.addView(content, new LayoutParams(-1, 0, 1));
        if (!compact && config.screenHeightDp >= 550)
            results.addView(
                    Ui.text(
                            c,
                            library
                                    ? t(
                                            "Tap to place · Hold for options",
                                            "Дотик — розмістити · Утримання — інші дії")
                                    : t(
                                            "Tap to inspect on the board",
                                            "Торкніться, щоб відкрити властивості"),
                            13,
                            Ui.MUTED));
    }

    private void show() {
        dialog.setContentView(this);
        Window window = dialog.getWindow();
        Configuration config = getResources().getConfiguration();
        window.setLayout(
                Ui.dp(getContext(), Math.min(864, config.screenWidthDp)),
                Ui.dp(getContext(), Math.min(684, config.screenHeightDp)));
        window.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        dialog.show();
    }

    private String t(String en, String ua) {
        return uk ? ua : en;
    }

    private String name(PartSection s) {
        return t(s.en, s.uk);
    }

    private String label(PartSection s) {
        return name(s) + "  ·  " + totals.get(s);
    }

    private void pick() {
        List<PartSection> sections = new ArrayList<>(totals.keySet());
        String[] labels = new String[sections.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = label(sections.get(i));
        new AlertDialog.Builder(getContext())
                .setTitle(t("Sections", "Розділи"))
                .setSingleChoiceItems(
                        labels,
                        sections.indexOf(selected),
                        (d, i) -> {
                            d.dismiss();
                            select(sections.get(i));
                        })
                .show();
    }

    private void select(PartSection section) {
        selected = section;
        for (Map.Entry<PartSection, Button> b : buttons.entrySet())
            b.getValue().setSelected(b.getKey() == section);
        refresh();
    }

    private void refresh() {
        visible.clear();
        String[] terms = query.toLowerCase(Locale.ROOT).split("\\s+");
        outer:
        for (Entry e : entries) {
            if (selected != PartSection.ALL && selected != e.section) continue;
            for (String term : terms) if (!e.key.contains(term)) continue outer;
            visible.add(e);
        }
        picker.setText(name(selected));
        picker.setContentDescription(t("Section: ", "Розділ: ") + name(selected));
        count.setText(
                String.format(Locale.getDefault(), "%d / %d", visible.size(), entries.size()));
        empty.setText(
                entries.isEmpty()
                        ? t("No components in this project", "У проєкті ще немає компонентів")
                        : t(
                                "No matches. Try another section or search.",
                                "Збігів немає. Змініть розділ або запит."));
        ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
        list.setSelection(0);
    }

    private void accept(Entry e) {
        dialog.dismiss();
        choose.accept(e);
    }

    private void preview(Entry e) {
        Context c = getContext();
        LinearLayout info = Ui.column(c);
        LinearLayout images = Ui.row(c);
        for (boolean pads : new boolean[] {false, true}) {
            LinearLayout column = Ui.column(c);
            PartPreview image = new PartPreview(c, pads);
            image.bind(e.part, e.value);
            column.addView(
                    image,
                    new LayoutParams(
                            -1,
                            Ui.dp(
                                    c,
                                    getResources().getConfiguration().screenWidthDp >= 600
                                            ? 202
                                            : 144)));
            TextView caption =
                    Ui.text(
                            c,
                            pads ? t("Footprint", "Майданчики") : t("Top view", "Вигляд зверху"),
                            13,
                            Ui.MUTED);
            caption.setGravity(Gravity.CENTER);
            column.addView(caption, new LayoutParams(-1, -2));
            LayoutParams cell = new LayoutParams(0, -2, 1);
            cell.setMargins(Ui.dp(c, 4), 0, Ui.dp(c, 4), 0);
            images.addView(column, cell);
        }
        info.addView(images);
        info.addView(Ui.text(c, e.subtitle, 15, Ui.TEXT));
        info.addView(
                Ui.text(
                        c,
                        t("Body", "Корпус")
                                + " · "
                                + mm.format(e.part.width)
                                + " × "
                                + mm.format(e.part.height)
                                + t(" mm", " мм"),
                        15,
                        Ui.TEXT));
        info.addView(Ui.text(c, t("Pins", "Виводи"), 14, R.color.primary));
        List<Pin> pins = e.part.pins;
        // Keep each pin number with its name. Dual in-line packages follow the top view.
        boolean dual =
                e.section != PartSection.CUSTOM
                        && (e.part.id.contains("_dip") || e.part.id.contains("_soic"));
        int rows = (pins.size() + 1) / 2;
        for (int i = 0; i < rows; i++) {
            LinearLayout line = Ui.row(c);
            if (i % 2 == 0) line.setBackground(Ui.shape(c, c.getColor(R.color.container), 8));
            int left = dual ? i : i * 2;
            int right = dual ? pins.size() - 1 - i : left + 1;
            line.addView(pinCell(c, pins.get(left)), new LayoutParams(0, -2, 1));
            if (right < pins.size() && right != left)
                line.addView(pinCell(c, pins.get(right)), new LayoutParams(0, -2, 1));
            info.addView(line);
        }
        ScrollView scroll = new ScrollView(c);
        scroll.addView(info);
        new AlertDialog.Builder(c)
                .setTitle(e.title)
                .setView(scroll)
                .setNegativeButton(t("Back", "Назад"), null)
                .setPositiveButton(
                        library ? t("Place", "Розмістити") : t("Inspect", "Властивості"),
                        (d, i) -> accept(e))
                .show();
    }

    private TextView pinCell(Context c, Pin pin) {
        String label = pin.number;
        if (!pin.name.isEmpty() && !pin.number.equals(pin.name)) label += "   " + pin.name;
        TextView cell = Ui.text(c, label, 14, Ui.TEXT);
        cell.setPadding(Ui.dp(c, 12), Ui.dp(c, 5), Ui.dp(c, 8), Ui.dp(c, 5));
        return cell;
    }

    private String pinCount(int n) {
        if (!uk) return n + (n == 1 ? " pin" : " pins");
        if (n % 100 >= 11 && n % 100 <= 14) return n + " виводів";
        if (n % 10 == 1) return n + " вивід";
        if (n % 10 >= 2 && n % 10 <= 4) return n + " виводи";
        return n + " виводів";
    }

    final class Entry {
        final Part part;
        final Component component;
        final PartSection section;
        final String title, subtitle, key, value;

        Entry(Part p, Component component) {
            part = p;
            this.component = component;
            section = PartSection.of(p);
            title = component == null ? p.name : component.reference + " · " + p.name;
            boolean through = false, surface = false;
            for (Pad pad : p.pads) {
                if (pad.drill > 0) through = true;
                else surface = true;
            }
            String mount = through ? (surface ? "THT + SMD" : "THT") : "SMD";
            value = component == null ? p.defaultValue : component.value;
            subtitle =
                    (value.isEmpty() || title.contains(value) ? "" : value + " · ")
                            + mount
                            + " · "
                            + pinCount(p.pins.size());
            key =
                    (title
                                    + " "
                                    + p.id
                                    + " "
                                    + value
                                    + " "
                                    + p.category
                                    + " "
                                    + section.en
                                    + " "
                                    + section.uk
                                    + " "
                                    + section.keywords
                                    + " "
                                    + mount)
                            .toLowerCase(Locale.ROOT);
        }
    }

    private final class Rows extends BaseAdapter {
        public int getCount() {
            return visible.size();
        }

        public String getItem(int i) {
            return visible.get(i).title + " · " + visible.get(i).part.category;
        }

        public long getItemId(int i) {
            return i;
        }

        public View getView(int i, View old, ViewGroup parent) {
            Row row = old == null ? new Row(getContext()) : (Row) old;
            Entry e = visible.get(i);
            boolean start =
                    selected == PartSection.ALL
                            && (i == 0 || visible.get(i - 1).section != e.section);
            row.heading.setVisibility(start ? VISIBLE : GONE);
            row.heading.setText(name(e.section));
            row.image.bind(e.part, e.value);
            row.title.setText(e.title);
            row.subtitle.setText(e.subtitle);
            String previewLabel = t("Preview ", "Переглянути ") + e.title;
            row.eye.setContentDescription(previewLabel);
            if (android.os.Build.VERSION.SDK_INT >= 26) row.eye.setTooltipText(previewLabel);
            row.eye.setOnClickListener(v -> preview(e));
            return row;
        }
    }

    private static final class Row extends LinearLayout {
        final TextView heading, title, subtitle;
        final PartPreview image;
        final ImageButton eye;

        Row(Context c) {
            super(c);
            setOrientation(VERTICAL);
            setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
            heading = Ui.text(c, "", 14, R.color.primary);
            heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            addView(heading);
            LinearLayout row = Ui.row(c);
            row.setPadding(Ui.dp(c, 6), Ui.dp(c, 6), 0, Ui.dp(c, 6));
            image = new PartPreview(c, false);
            row.addView(image, new LayoutParams(Ui.dp(c, 72), Ui.dp(c, 60)));
            LinearLayout text = Ui.column(c);
            title = Ui.text(c, "", 16, Ui.TEXT);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setPadding(Ui.dp(c, 12), 0, 0, 0);
            subtitle = Ui.text(c, "", 13, Ui.MUTED);
            subtitle.setPadding(Ui.dp(c, 12), Ui.dp(c, 3), 0, 0);
            text.addView(title);
            text.addView(subtitle);
            row.addView(text, new LayoutParams(0, -2, 1));
            eye = Ui.iconButton(c, "", R.drawable.ic_view, () -> {});
            eye.setFocusable(false);
            row.addView(eye);
            addView(row);
        }
    }
}
