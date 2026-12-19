package com.ccs.pcbcreator.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.ccs.pcbcreator.R;
import com.ccs.pcbcreator.core.Pad;
import com.ccs.pcbcreator.core.Part;
import com.ccs.pcbcreator.core.PartValidator;
import com.ccs.pcbcreator.core.Pin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Native editor for one project-embedded symbol and footprint definition.
 *
 * <p>The dialog owns a detached draft. Save constructs an immutable {@link Part}, validates it
 * through the same boundary as project loading, then invokes one controller transaction. Cancel
 * never changes the supplied definition. Built-in templates receive a new identity; editing a
 * custom definition retains its ID.
 *
 * <p>Pin rows are recycled by a ListView, and each row opens a bounded geometry form. This keeps
 * 128-terminal definitions usable without creating thousands of EditTexts at once. All measurements
 * are millimetres relative to the body centre; pin and pad numbers are edited together so their
 * identity cannot drift.
 */
public final class LibraryEditorDialog {
    private LibraryEditorDialog() {}

    /**
     * Opens a two-terminal draft when initial is null, clones a template when editing is false, or
     * edits a custom definition while preserving its ID. The returned dialog allows its owner to
     * dismiss it during lifecycle changes.
     */
    public static AlertDialog show(
            Activity activity, Part initial, boolean editing, Consumer<Part> commit) {
        if (activity == null || commit == null)
            throw new IllegalArgumentException("Editor requires an owner and save callback");
        if (editing && (initial == null || initial.id == null || !initial.id.startsWith("custom_")))
            throw new IllegalArgumentException("Only a project custom part can be edited in place");
        return new Editor(activity, initial, editing, commit).show();
    }

    private static final class Terminal {
        final Pin pin;
        final Pad pad;

        Terminal(Pin pin, Pad pad) {
            this.pin = pin;
            this.pad = pad;
        }
    }

    private static final class Editor {
        private final Activity owner;
        private final Consumer<Part> commit;
        private final String id;
        private final boolean editing, ukrainian;
        private final List<Terminal> terminals = new ArrayList<>();
        private final Map<String, EditText> metadata = new LinkedHashMap<>();
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final Runnable refreshPreview = this::refreshPreview;
        private final PinAdapter pinAdapter = new PinAdapter();
        private AlertDialog dialog, pinDialog;
        private TextView error, count;
        private GeometryPreview preview;
        private boolean committed;

        Editor(Activity owner, Part source, boolean editing, Consumer<Part> commit) {
            this.owner = owner;
            this.editing = editing;
            this.commit = commit;
            ukrainian =
                    "uk"
                            .equals(
                                    owner.getResources()
                                            .getConfiguration()
                                            .getLocales()
                                            .get(0)
                                            .getLanguage());
            id = editing ? source.id : "custom_" + UUID.randomUUID();
            Part initial =
                    source == null ? blank(id, t("Custom component", "Власний компонент")) : source;
            for (Pin pin : initial.pins) {
                Pad pad = initial.pad(pin.number);
                if (pad == null)
                    throw new IllegalArgumentException(
                            "Template pin has no matching pad: " + pin.number);
                terminals.add(new Terminal(pin, pad));
            }
            initialPart = initial;
        }

        private final Part initialPart;

        AlertDialog show() {
            LinearLayout content = Ui.column(owner);
            content.setBackgroundColor(owner.getColor(R.color.dialog));
            LinearLayout tabs = Ui.row(owner);
            Button metadataTab =
                    Ui.button(owner, t("Definition & preview", "Опис і перегляд"), () -> {});
            Button pinsTab = Ui.button(owner, t("Pins & pads", "Виводи й майданчики"), () -> {});
            metadataTab.setTag("library.definition.tab");
            pinsTab.setTag("library.pins.tab");
            tabs.addView(metadataTab, new LinearLayout.LayoutParams(0, Ui.dp(owner, 48), 1));
            tabs.addView(pinsTab, new LinearLayout.LayoutParams(0, Ui.dp(owner, 48), 1));
            content.addView(tabs);
            FrameLayout pages = new FrameLayout(owner);
            content.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1));
            ScrollView definition = new ScrollView(owner);
            definition.setFillViewport(true);
            LinearLayout form = Ui.column(owner);
            form.setPadding(Ui.dp(owner, 8), 0, Ui.dp(owner, 8), Ui.dp(owner, 12));
            definition.addView(form);
            field(form, metadata, "name", t("Name", "Назва"), initialPart.name, false, "library.");
            field(
                    form,
                    metadata,
                    "category",
                    t("Category", "Категорія"),
                    initialPart.category,
                    false,
                    "library.");
            LinearLayout reference = Ui.row(owner);
            halfField(
                    reference,
                    metadata,
                    "prefix",
                    t("Reference prefix", "Префікс позначення"),
                    initialPart.prefix,
                    false,
                    "library.");
            halfField(
                    reference,
                    metadata,
                    "value",
                    t("Default value", "Типове значення"),
                    initialPart.defaultValue,
                    false,
                    "library.");
            form.addView(reference);
            LinearLayout body = Ui.row(owner);
            halfField(
                    body,
                    metadata,
                    "width",
                    t("Body width (mm)", "Ширина корпусу (мм)"),
                    number(initialPart.width),
                    true,
                    "library.");
            halfField(
                    body,
                    metadata,
                    "height",
                    t("Body height (mm)", "Висота корпусу (мм)"),
                    number(initialPart.height),
                    true,
                    "library.");
            form.addView(body);
            form.addView(
                    Ui.text(
                            owner,
                            t(
                                    "Coordinates are relative to the body centre. Pin numbers link"
                                            + " the schematic to its footprint.",
                                    "Координати відносні до центру корпусу. Номери виводів"
                                            + " пов'язують схему з посадковим місцем."),
                            13,
                            Ui.MUTED));
            preview = new GeometryPreview(owner, ukrainian);
            preview.setTag("library.preview");
            form.addView(preview, new LinearLayout.LayoutParams(-1, Ui.dp(owner, 200)));
            pages.addOnLayoutChangeListener(
                    (view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                        // The complete preview must fit in the scrolling viewport, including its
                        // bottom
                        // padding, on a landscape phone and when accessibility text enlarges the
                        // chrome.
                        int height =
                                Math.min(
                                        Ui.dp(owner, 200),
                                        Math.max(
                                                Ui.dp(owner, 24), bottom - top - Ui.dp(owner, 16)));
                        ViewGroup.LayoutParams parameters = preview.getLayoutParams();
                        if (parameters.height != height) {
                            parameters.height = height;
                            preview.setLayoutParams(parameters);
                        }
                    });
            pages.addView(definition, new FrameLayout.LayoutParams(-1, -1));

            LinearLayout pinPage = Ui.column(owner);
            LinearLayout pinHeader = Ui.row(owner);
            count = Ui.text(owner, "", 14, Ui.TEXT);
            pinHeader.addView(count, new LinearLayout.LayoutParams(0, -2, 1));
            Button add = Ui.button(owner, t("Add pin", "Додати вивід"), () -> editPin(-1));
            add.setTag("library.pin.add");
            pinHeader.addView(add, new LinearLayout.LayoutParams(-2, Ui.dp(owner, 48)));
            pinPage.addView(pinHeader);
            ListView pins = new ListView(owner);
            pins.setTag("library.pin.list");
            pins.setAdapter(pinAdapter);
            pins.setDividerHeight(Ui.dp(owner, 1));
            pinPage.addView(pins, new LinearLayout.LayoutParams(-1, 0, 1));
            pinPage.addView(
                    Ui.text(
                            owner,
                            t(
                                    "Each terminal owns one symbol pin and one copper pad. Drill 0"
                                            + " means an SMD pad.",
                                    "Кожний вивід має контакт схеми та мідний майданчик. Отвір 0"
                                            + " означає SMD."),
                            13,
                            Ui.MUTED));
            pages.addView(pinPage, new FrameLayout.LayoutParams(-1, -1));
            pinPage.setVisibility(View.GONE);
            metadataTab.setSelected(true);
            metadataTab.setOnClickListener(
                    v -> {
                        metadataTab.setSelected(true);
                        pinsTab.setSelected(false);
                        definition.setVisibility(View.VISIBLE);
                        pinPage.setVisibility(View.GONE);
                    });
            pinsTab.setOnClickListener(
                    v -> {
                        pinsTab.setSelected(true);
                        metadataTab.setSelected(false);
                        definition.setVisibility(View.GONE);
                        pinPage.setVisibility(View.VISIBLE);
                    });

            error = errorText();
            error.setTag("library.error");
            content.addView(error);
            dialog =
                    new AlertDialog.Builder(owner)
                            .setTitle(
                                    editing
                                            ? t(
                                                    "Edit custom component",
                                                    "Редагувати власний компонент")
                                            : t(
                                                    "Create custom component",
                                                    "Створити власний компонент"))
                            .setView(content)
                            .setPositiveButton(t("Save", "Зберегти"), null)
                            .setNegativeButton(t("Cancel", "Скасувати"), null)
                            .create();
            dialog.setOnShowListener(
                    d -> {
                        fitDialogContent(owner, dialog, content);
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTag("library.save");
                        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTag("library.cancel");
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                                .setOnClickListener(v -> save());
                        if (dialog.getWindow() != null)
                            dialog.getWindow()
                                    .setSoftInputMode(
                                            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                    });
            dialog.setOnDismissListener(
                    d -> {
                        handler.removeCallbacks(refreshPreview);
                        if (pinDialog != null && pinDialog.isShowing()) pinDialog.dismiss();
                    });
            TextWatcher watcher =
                    new TextWatcher() {
                        @Override
                        public void beforeTextChanged(
                                CharSequence s, int start, int count, int after) {}

                        @Override
                        public void onTextChanged(
                                CharSequence s, int start, int before, int count) {
                            handler.removeCallbacks(refreshPreview);
                            handler.postDelayed(refreshPreview, 100);
                        }

                        @Override
                        public void afterTextChanged(Editable value) {}
                    };
            for (EditText field : metadata.values()) field.addTextChangedListener(watcher);
            changedPins();
            dialog.show();
            return dialog;
        }

        private void save() {
            if (committed) return;
            try {
                Part result = buildPart();
                PartValidator.validate(result);
                commit.accept(result);
                committed = true;
                dialog.dismiss();
            } catch (IllegalArgumentException exception) {
                showError(error, exception);
            }
        }

        private Part buildPart() {
            List<Pin> pins = new ArrayList<>(terminals.size());
            List<Pad> pads = new ArrayList<>(terminals.size());
            for (Terminal terminal : terminals) {
                pins.add(terminal.pin);
                pads.add(terminal.pad);
            }
            return new Part(
                    id,
                    value(metadata, "name"),
                    value(metadata, "category"),
                    value(metadata, "prefix"),
                    value(metadata, "value"),
                    decimal(metadata, "width"),
                    decimal(metadata, "height"),
                    pins,
                    pads);
        }

        private void refreshPreview() {
            try {
                Part current = buildPart();
                PartValidator.validate(current);
                preview.setPart(current);
                error.setVisibility(View.GONE);
            } catch (IllegalArgumentException exception) {
                showError(error, exception);
            }
        }

        private void changedPins() {
            pinAdapter.notifyDataSetChanged();
            if (count != null)
                count.setText(
                        terminals.size()
                                + " / "
                                + PartValidator.MAX_PINS
                                + " "
                                + t("pins", "виводів"));
            if (preview != null) refreshPreview();
        }

        private void editPin(int index) {
            if (index < 0 && terminals.size() >= PartValidator.MAX_PINS) {
                showError(
                        error,
                        new IllegalArgumentException(
                                t("Maximum 128 pins", "Максимум 128 виводів")));
                return;
            }
            Terminal source = index < 0 ? nextTerminal() : terminals.get(index);
            Map<String, EditText> fields = new LinkedHashMap<>();
            LinearLayout form = Ui.column(owner);
            form.setBackgroundColor(owner.getColor(R.color.dialog));
            form.setPadding(Ui.dp(owner, 8), 0, Ui.dp(owner, 8), Ui.dp(owner, 12));
            LinearLayout identity = Ui.row(owner);
            halfField(
                    identity,
                    fields,
                    "number",
                    t("Number", "Номер"),
                    source.pin.number,
                    false,
                    "pin.");
            halfField(identity, fields, "name", t("Name", "Назва"), source.pin.name, false, "pin.");
            form.addView(identity);
            form.addView(Ui.text(owner, t("Electrical type", "Електричний тип"), 13, Ui.MUTED));
            Spinner type = new Spinner(owner);
            type.setTag("pin.type");
            List<String> types = new ArrayList<>(PartValidator.electricalTypes());
            List<String> typeLabels = new ArrayList<>();
            for (String code : types) typeLabels.add(typeLabel(code));
            ArrayAdapter<String> adapter =
                    new ArrayAdapter<String>(
                            owner, android.R.layout.simple_spinner_item, typeLabels) {
                        @Override
                        public View getView(int position, View convertView, ViewGroup parent) {
                            return styleType(super.getView(position, convertView, parent));
                        }

                        @Override
                        public View getDropDownView(
                                int position, View convertView, ViewGroup parent) {
                            View item =
                                    styleType(super.getDropDownView(position, convertView, parent));
                            item.setBackgroundColor(owner.getColor(R.color.container));
                            return item;
                        }

                        private View styleType(View item) {
                            ((TextView) item).setTextColor(owner.getColor(Ui.TEXT));
                            item.setMinimumHeight(Ui.dp(owner, 48));
                            return item;
                        }
                    };
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            type.setAdapter(adapter);
            type.setSelection(Math.max(0, types.indexOf(source.pin.type)));
            form.addView(type, new LinearLayout.LayoutParams(-1, Ui.dp(owner, 48)));
            pair(
                    form,
                    fields,
                    "symbol.x",
                    "symbol.y",
                    t("Symbol X (mm)", "Вивід X (мм)"),
                    t("Symbol Y (mm)", "Вивід Y (мм)"),
                    source.pin.x,
                    source.pin.y);
            pair(
                    form,
                    fields,
                    "pad.x",
                    "pad.y",
                    t("Pad X (mm)", "Майданчик X (мм)"),
                    t("Pad Y (mm)", "Майданчик Y (мм)"),
                    source.pad.x,
                    source.pad.y);
            pair(
                    form,
                    fields,
                    "pad.width",
                    "pad.height",
                    t("Copper width (mm)", "Ширина міді (мм)"),
                    t("Copper height (mm)", "Висота міді (мм)"),
                    source.pad.width,
                    source.pad.height);
            field(
                    form,
                    fields,
                    "pad.drill",
                    t("Drill (mm), 0 = SMD", "Отвір (мм), 0 = SMD"),
                    number(source.pad.drill),
                    true,
                    "pin.");
            CheckBox rounded = new CheckBox(owner);
            rounded.setTag("pin.pad.round");
            rounded.setText(t("Round / obround copper pad", "Круглий / овальний майданчик"));
            rounded.setTextColor(owner.getColor(Ui.TEXT));
            rounded.setChecked(source.pad.round);
            rounded.setMinHeight(Ui.dp(owner, 48));
            form.addView(rounded);
            TextView pinError = errorText();
            pinError.setTag("pin.error");
            ScrollView scroll = new ScrollView(owner);
            scroll.addView(form);
            LinearLayout pinContent = Ui.column(owner);
            pinContent.setBackgroundColor(owner.getColor(R.color.dialog));
            pinContent.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
            pinContent.addView(pinError);
            pinDialog =
                    new AlertDialog.Builder(owner)
                            .setTitle(
                                    index < 0
                                            ? t("Add terminal", "Додати вивід")
                                            : t("Terminal ", "Вивід ") + source.pin.number)
                            .setView(pinContent)
                            .setPositiveButton(t("Apply", "Застосувати"), null)
                            .setNegativeButton(t("Cancel", "Скасувати"), null)
                            .create();
            AlertDialog currentDialog = pinDialog;
            currentDialog.setOnShowListener(
                    d -> {
                        fitDialogContent(owner, currentDialog, pinContent);
                        currentDialog.getButton(AlertDialog.BUTTON_POSITIVE).setTag("pin.apply");
                        currentDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTag("pin.cancel");
                        currentDialog
                                .getButton(AlertDialog.BUTTON_POSITIVE)
                                .setOnClickListener(
                                        v -> {
                                            try {
                                                String number = value(fields, "number");
                                                Pin pin =
                                                        new Pin(
                                                                number,
                                                                value(fields, "name"),
                                                                types.get(
                                                                        type
                                                                                .getSelectedItemPosition()),
                                                                decimal(fields, "symbol.x"),
                                                                decimal(fields, "symbol.y"));
                                                Pad pad =
                                                        new Pad(
                                                                number,
                                                                decimal(fields, "pad.x"),
                                                                decimal(fields, "pad.y"),
                                                                decimal(fields, "pad.width"),
                                                                decimal(fields, "pad.height"),
                                                                decimal(fields, "pad.drill"),
                                                                rounded.isChecked());
                                                // Validate the row independently of temporarily
                                                // incomplete metadata.
                                                PartValidator.validate(
                                                        new Part(
                                                                id,
                                                                "Terminal",
                                                                "Custom",
                                                                "U",
                                                                "",
                                                                5,
                                                                5,
                                                                Arrays.asList(pin),
                                                                Arrays.asList(pad)));
                                                for (int i = 0; i < terminals.size(); i++)
                                                    if (i != index
                                                            && terminals
                                                                    .get(i)
                                                                    .pin
                                                                    .number
                                                                    .equals(number))
                                                        throw new IllegalArgumentException(
                                                                t(
                                                                                "Duplicate pin"
                                                                                    + " number: ",
                                                                                "Повторний номер"
                                                                                    + " виводу: ")
                                                                        + number);
                                                Terminal terminal = new Terminal(pin, pad);
                                                if (index < 0) terminals.add(terminal);
                                                else terminals.set(index, terminal);
                                                changedPins();
                                                currentDialog.dismiss();
                                            } catch (IllegalArgumentException exception) {
                                                showError(pinError, exception);
                                            }
                                        });
                        if (currentDialog.getWindow() != null)
                            currentDialog
                                    .getWindow()
                                    .setSoftInputMode(
                                            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                    });
            currentDialog.setOnDismissListener(
                    d -> {
                        if (pinDialog == currentDialog) pinDialog = null;
                    });
            currentDialog.show();
        }

        private Terminal nextTerminal() {
            int n = 1;
            while (hasNumber(Integer.toString(n))) n++;
            double y = terminals.size() * 2.54;
            return new Terminal(
                    new Pin(Integer.toString(n), "", "passive", -6, y),
                    new Pad(Integer.toString(n), 0, y, 1.8, 1.8, .8, true));
        }

        private boolean hasNumber(String number) {
            for (Terminal terminal : terminals) if (number.equals(terminal.pin.number)) return true;
            return false;
        }

        private void pair(
                LinearLayout form,
                Map<String, EditText> fields,
                String xKey,
                String yKey,
                String xLabel,
                String yLabel,
                double x,
                double y) {
            LinearLayout row = Ui.row(owner);
            halfField(row, fields, xKey, xLabel, number(x), true, "pin.");
            halfField(row, fields, yKey, yLabel, number(y), true, "pin.");
            form.addView(row);
        }

        private void halfField(
                LinearLayout row,
                Map<String, EditText> fields,
                String key,
                String label,
                String value,
                boolean numeric,
                String prefix) {
            LinearLayout column = Ui.column(owner);
            field(column, fields, key, label, value, numeric, prefix);
            row.addView(column, new LinearLayout.LayoutParams(0, -2, 1));
        }

        private void field(
                LinearLayout form,
                Map<String, EditText> fields,
                String key,
                String label,
                String value,
                boolean numeric,
                String prefix) {
            TextView heading = Ui.text(owner, label, 13, Ui.MUTED);
            EditText input = Ui.input(owner, value, label);
            input.setId(View.generateViewId());
            input.setTag(prefix + key);
            input.setMinHeight(Ui.dp(owner, 48));
            input.setContentDescription(label);
            input.setPadding(Ui.dp(owner, 12), 0, Ui.dp(owner, 12), 0);
            input.setInputType(
                    numeric
                            ? InputType.TYPE_CLASS_NUMBER
                                    | InputType.TYPE_NUMBER_FLAG_DECIMAL
                                    | InputType.TYPE_NUMBER_FLAG_SIGNED
                            : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            heading.setLabelFor(input.getId());
            fields.put(key, input);
            form.addView(heading);
            form.addView(input, new LinearLayout.LayoutParams(-1, Ui.dp(owner, 48)));
        }

        private String value(Map<String, EditText> fields, String key) {
            return fields.get(key).getText().toString().trim();
        }

        private double decimal(Map<String, EditText> fields, String key) {
            try {
                double parsed = Double.parseDouble(value(fields, key).replace(',', '.'));
                if (!Double.isFinite(parsed)) throw new NumberFormatException();
                return parsed;
            } catch (NumberFormatException error) {
                throw new IllegalArgumentException(
                        t("Invalid number: ", "Невірне число: ") + fields.get(key).getHint());
            }
        }

        private TextView errorText() {
            TextView label = Ui.text(owner, "", 13, R.color.error);
            label.setPadding(Ui.dp(owner, 8), Ui.dp(owner, 4), Ui.dp(owner, 8), Ui.dp(owner, 4));
            label.setVisibility(View.GONE);
            label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            return label;
        }

        private void showError(TextView label, IllegalArgumentException exception) {
            label.setText(exception.getMessage());
            label.setVisibility(View.VISIBLE);
        }

        private String t(String english, String ukrainianText) {
            return ukrainian ? ukrainianText : english;
        }

        private String typeLabel(String code) {
            if (!ukrainian) return code.replace('_', ' ');
            switch (code) {
                case "input":
                    return "Вхід";
                case "output":
                    return "Вихід";
                case "bidirectional":
                    return "Двонапрямний";
                case "tri_state":
                    return "Три стани";
                case "passive":
                    return "Пасивний";
                case "free":
                    return "Вільний";
                case "unspecified":
                    return "Не визначено";
                case "power_in":
                    return "Вхід живлення";
                case "power_out":
                    return "Вихід живлення";
                case "open_collector":
                    return "Відкритий колектор";
                case "open_emitter":
                    return "Відкритий емітер";
                case "no_connect":
                    return "Без підключення";
                default:
                    return code;
            }
        }

        /** The ListView recycles rows; actions resolve the bound terminal identity. */
        private final class PinAdapter extends BaseAdapter {
            @Override
            public int getCount() {
                return terminals.size();
            }

            @Override
            public Terminal getItem(int position) {
                return terminals.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                LinearLayout row;
                if (convertView instanceof LinearLayout) row = (LinearLayout) convertView;
                else {
                    row = Ui.row(owner);
                    row.setMinimumHeight(Ui.dp(owner, 48));
                    row.addView(
                            Ui.text(owner, "", 13, Ui.TEXT),
                            new LinearLayout.LayoutParams(0, -2, 1));
                    row.addView(
                            Ui.button(owner, t("Edit", "Змінити"), () -> {}),
                            new LinearLayout.LayoutParams(-2, Ui.dp(owner, 48)));
                    row.addView(
                            Ui.button(owner, t("Delete", "Видалити"), () -> {}),
                            new LinearLayout.LayoutParams(-2, Ui.dp(owner, 48)));
                }
                Terminal terminal = getItem(position);
                TextView label = (TextView) row.getChildAt(0);
                label.setText(
                        terminal.pin.number
                                + "  "
                                + terminal.pin.name
                                + "\n"
                                + typeLabel(terminal.pin.type));
                Button edit = (Button) row.getChildAt(1), delete = (Button) row.getChildAt(2);
                edit.setTag("library.pin.edit." + terminal.pin.number);
                delete.setTag("library.pin.delete." + terminal.pin.number);
                edit.setContentDescription(
                        t("Edit terminal ", "Змінити вивід ") + terminal.pin.number);
                delete.setContentDescription(
                        t("Delete terminal ", "Видалити вивід ") + terminal.pin.number);
                edit.setOnClickListener(
                        v -> {
                            int index = terminals.indexOf(terminal);
                            if (index >= 0) editPin(index);
                        });
                delete.setOnClickListener(
                        v -> {
                            if (terminals.remove(terminal)) changedPins();
                        });
                return row;
            }
        }
    }

    private static String number(double value) {
        return String.format(Locale.US, "%.4f", value).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    /**
     * Sizes the scrolling editor from the measured native dialog chrome and visible window. Native
     * titles and action buttons grow with accessibility fonts; their actual measurement also
     * includes theme padding and any custom-panel clipping. Re-measure after window/IME changes so
     * validation footers remain outside the scrolling form and fully visible.
     */
    private static void fitDialogContent(Activity owner, AlertDialog dialog, LinearLayout content) {
        View decor =
                dialog.getWindow() == null
                        ? owner.getWindow().getDecorView()
                        : dialog.getWindow().getDecorView();
        Rect windowVisible = new Rect();
        Rect contentVisible = new Rect();
        Runnable resize =
                () -> {
                    decor.getWindowVisibleDisplayFrame(windowVisible);
                    int available =
                            windowVisible.height() > 0
                                    ? windowVisible.height()
                                    : owner.getResources().getDisplayMetrics().heightPixels;
                    int chrome = 0;
                    if (decor.isLaidOut() && content.isLaidOut() && content.getHeight() > 0) {
                        chrome = decor.getHeight() - content.getHeight();
                        if (content.getGlobalVisibleRect(contentVisible)) {
                            // A constrained native custom panel can clip a forced-height child.
                            // Account for those hidden pixels instead of repeating the overflow.
                            chrome += Math.max(0, content.getHeight() - contentVisible.height());
                        }
                        chrome = Math.max(0, chrome);
                    }
                    int height =
                            Math.min(
                                    Ui.dp(owner, 560),
                                    Math.max(Ui.dp(owner, 80), available - chrome));
                    ViewGroup.LayoutParams parameters = content.getLayoutParams();
                    if (parameters == null || parameters.height != height) {
                        content.setLayoutParams(new FrameLayout.LayoutParams(-1, height));
                    }
                };
        resize.run();
        decor.addOnLayoutChangeListener(
                (view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                        resize.run());
    }

    private static Part blank(String id, String name) {
        return new Part(
                id,
                name,
                "Custom",
                "J",
                "",
                5,
                5,
                Arrays.asList(
                        new Pin("1", "", "passive", -6, -1.27),
                        new Pin("2", "", "passive", -6, 1.27)),
                Arrays.asList(
                        new Pad("1", 0, -1.27, 1.8, 1.8, .8, true),
                        new Pad("2", 0, 1.27, 1.8, 1.8, .8, true)));
    }

    /** Independent fit for the schematic and footprint previews without allocating on draw. */
    private static final class GeometryPreview extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF();
        private final boolean ukrainian;
        private Part part;
        private double symbolWidth, symbolHeight, copperWidth, copperHeight;

        GeometryPreview(Context context, boolean ukrainian) {
            super(context);
            this.ukrainian = ukrainian;
            setContentDescription(
                    ukrainian
                            ? "Перегляд символу та посадкового місця"
                            : "Symbol and footprint preview");
            stroke.setStyle(Paint.Style.STROKE);
        }

        void setPart(Part value) {
            part = value;
            symbolWidth = copperWidth = Math.max(1, value.width) / 2;
            symbolHeight = copperHeight = Math.max(1, value.height) / 2;
            for (Pin pin : value.pins) {
                symbolWidth = Math.max(symbolWidth, Math.abs(pin.x) + 2);
                symbolHeight = Math.max(symbolHeight, Math.abs(pin.y) + 2);
            }
            for (Pad pad : value.pads) {
                copperWidth = Math.max(copperWidth, Math.abs(pad.x) + pad.width / 2 + 1);
                copperHeight = Math.max(copperHeight, Math.abs(pad.y) + pad.height / 2 + 1);
            }
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.drawColor(getContext().getColor(R.color.sheet));
            if (part == null) return;
            float density = getResources().getDisplayMetrics().density;
            float half = getWidth() / 2f, cy = getHeight() / 2f + 8 * density;
            fill.setColor(getContext().getColor(Ui.MUTED));
            fill.setTextSize(12 * density);
            canvas.drawText(ukrainian ? "Символ" : "Symbol", 8 * density, 16 * density, fill);
            canvas.drawText(
                    ukrainian ? "Посадкове місце" : "Footprint",
                    half + 8 * density,
                    16 * density,
                    fill);
            stroke.setColor(getContext().getColor(Ui.MUTED));
            stroke.setStrokeWidth(density);
            canvas.drawLine(half, 0, half, getHeight(), stroke);
            float usableHeight = Math.max(1, getHeight() - 48 * density);
            float usableWidth = Math.max(1, half - 24 * density);
            float symbolScale =
                    (float)
                            Math.min(
                                    usableWidth / (symbolWidth * 2),
                                    usableHeight / (symbolHeight * 2));
            float copperScale =
                    (float)
                            Math.min(
                                    usableWidth / (copperWidth * 2),
                                    usableHeight / (copperHeight * 2));
            int save = canvas.save();
            canvas.translate(half / 2, cy);
            canvas.scale(symbolScale, symbolScale);
            stroke.setColor(getContext().getColor(Ui.TEXT));
            stroke.setStrokeWidth(density / symbolScale);
            bounds.set(
                    (float) -part.width / 2,
                    (float) -part.height / 2,
                    (float) part.width / 2,
                    (float) part.height / 2);
            canvas.drawRect(bounds, stroke);
            fill.setColor(getContext().getColor(R.color.primary));
            for (Pin pin : part.pins) {
                float edgeX = (float) Math.max(-part.width / 2, Math.min(part.width / 2, pin.x));
                float edgeY = (float) Math.max(-part.height / 2, Math.min(part.height / 2, pin.y));
                canvas.drawLine((float) pin.x, (float) pin.y, edgeX, edgeY, stroke);
                canvas.drawCircle((float) pin.x, (float) pin.y, 2 * density / symbolScale, fill);
            }
            canvas.restoreToCount(save);
            save = canvas.save();
            canvas.translate(half * 1.5f, cy);
            canvas.scale(copperScale, copperScale);
            stroke.setColor(getContext().getColor(Ui.MUTED));
            stroke.setStrokeWidth(density / copperScale);
            bounds.set(
                    (float) -part.width / 2,
                    (float) -part.height / 2,
                    (float) part.width / 2,
                    (float) part.height / 2);
            canvas.drawRect(bounds, stroke);
            for (Pad pad : part.pads) {
                fill.setColor(Color.rgb(224, 166, 79));
                bounds.set(
                        (float) (pad.x - pad.width / 2),
                        (float) (pad.y - pad.height / 2),
                        (float) (pad.x + pad.width / 2),
                        (float) (pad.y + pad.height / 2));
                if (pad.round) {
                    float radius = (float) Math.min(pad.width, pad.height) / 2;
                    canvas.drawRoundRect(bounds, radius, radius, fill);
                } else canvas.drawRect(bounds, fill);
                if (pad.drill > 0) {
                    fill.setColor(getContext().getColor(R.color.sheet));
                    canvas.drawCircle((float) pad.x, (float) pad.y, (float) pad.drill / 2, fill);
                }
            }
            canvas.restoreToCount(save);
        }
    }
}
