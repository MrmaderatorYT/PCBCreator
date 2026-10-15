package com.ccs.pcbcreator.workspace;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputFilter;
import android.widget.*;

import com.ccs.pcbcreator.core.*;
import com.ccs.pcbcreator.ui.Ui;

import java.util.*;
import java.util.function.Consumer;

/**
 * Assembly navigation and explicit per-field overrides. Drafts never mutate physical footprints;
 * null inherits a base field and an authored empty string deliberately clears it.
 */
public final class AssemblyController {
    public interface Host {
        Project project();

        long revision();

        String selectedVariant();

        void selectVariant(String id);

        boolean edit(String label, Consumer<Project> mutation);

        void error(Exception e);
    }

    private final Activity activity;
    private final Host host;

    public AssemblyController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    private String t(String en, String uk) {
        return "uk"
                        .equals(
                                activity.getResources()
                                        .getConfiguration()
                                        .getLocales()
                                        .get(0)
                                        .getLanguage())
                ? uk
                : en;
    }

    public void showVariants() {
        Project p = host.project();
        String[] rows = new String[p.variants.size() + 1];
        rows[0] = t("Base assembly", "Базове складання");
        for (int i = 0; i < p.variants.size(); i++) rows[i + 1] = p.variants.get(i).name;
        new AlertDialog.Builder(activity)
                .setTitle(t("Assembly variants", "Варіанти складання"))
                .setSingleChoiceItems(
                        rows,
                        index(p, host.selectedVariant()),
                        (d, which) -> {
                            String id = which == 0 ? "" : p.variants.get(which - 1).id;
                            try {
                                Assembly.resolve(host.project(), id);
                                host.selectVariant(id);
                                d.dismiss();
                            } catch (Exception e) {
                                host.error(e);
                            }
                        })
                .setPositiveButton(t("Add variant", "Додати варіант"), (d, w) -> editVariant(null))
                .setNeutralButton(t("Manage selected", "Керувати вибраним"), (d, w) -> manage())
                .setNegativeButton(t("Close", "Закрити"), null)
                .show();
    }

    private static int index(Project p, String id) {
        for (int i = 0; i < p.variants.size(); i++)
            if (p.variants.get(i).id.equals(id)) return i + 1;
        return 0;
    }

    public void manage() {
        String id = host.selectedVariant();
        Assembly.Snapshot snapshot = Assembly.resolve(host.project(), id);
        if (id.isEmpty()) {
            showComponents();
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle(snapshot.variantName)
                .setItems(
                        new String[] {
                            t("Component overrides", "Перевизначення компонентів"),
                            t("Name and description", "Назва та опис"),
                            t("Delete variant", "Видалити варіант")
                        },
                        (d, which) -> {
                            if (which == 0) showComponents();
                            else if (which == 1) editVariant(id);
                            else deleteVariant(id);
                        })
                .show();
    }

    public void editVariant(String id) {
        long revision = host.revision();
        AssemblyVariant v = id == null ? new AssemblyVariant() : variant(host.project(), id).copy();
        LinearLayout form = Ui.column(activity);
        EditText name = input(form, t("Variant name", "Назва варіанта"), v.name, 128);
        EditText description =
                input(form, t("Variant description", "Опис варіанта"), v.description, 2048);
        description.setSingleLine(false);
        description.setMinLines(3);
        form.addView(
                Ui.text(
                        activity,
                        t(
                                "Every variant uses the same footprint, pin map, pads and copper."
                                    + " Its fit, value and procurement choices are explicit"
                                    + " assembly data.",
                                "Усі варіанти використовують той самий футпринт, відповідність"
                                    + " виводів, майданчики й мідь. Монтаж, номінали та"
                                    + " закупівельні дані задаються окремо."),
                        14,
                        Ui.MUTED));
        draft(
                t(
                        id == null ? "Add assembly variant" : "Edit assembly variant",
                        id == null ? "Додати варіант складання" : "Змінити варіант складання"),
                form,
                d -> {
                    String newName = value(name), newDescription = value(description);
                    boolean committed =
                            commit(
                                    d,
                                    revision,
                                    t("Edit assembly variant", "Змінити варіант складання"),
                                    p -> {
                                        if (id == null) {
                                            AssemblyVariant created = v.copy();
                                            created.name = newName;
                                            created.description = newDescription;
                                            p.variants.add(created);
                                        } else {
                                            AssemblyVariant current = variant(p, id);
                                            current.name = newName;
                                            current.description = newDescription;
                                        }
                                    });
                    if (committed && id == null) host.selectVariant(v.id);
                });
    }

    private void deleteVariant(String id) {
        long revision = host.revision();
        String name = variant(host.project(), id).name;
        new AlertDialog.Builder(activity)
                .setTitle(t("Delete variant: ", "Видалити варіант: ") + name)
                .setMessage(
                        t(
                                "Removes only assembly overrides. The board remains physical. Undo"
                                    + " restores all choices.",
                                "Видаляє лише перевизначення складання. Плата зберігається. Undo"
                                    + " відновить усі налаштування."))
                .setNegativeButton(t("Cancel", "Скасувати"), null)
                .setPositiveButton(
                        t("Delete", "Видалити"),
                        (d, w) -> {
                            try {
                                requireRevision(revision);
                                if (host.edit(
                                        t("Delete assembly variant", "Видалити варіант складання"),
                                        p -> {
                                            variant(p, id);
                                            p.variants.removeIf(v -> v.id.equals(id));
                                        })) host.selectVariant("");
                            } catch (Exception e) {
                                host.error(e);
                            }
                        })
                .show();
    }

    public void showComponents() {
        Assembly.Snapshot snapshot = Assembly.resolve(host.project(), host.selectedVariant());
        String[] rows = new String[snapshot.items.size()];
        for (int i = 0; i < rows.length; i++) {
            Assembly.Item item = snapshot.items.get(i);
            rows[i] =
                    item.reference
                            + " · "
                            + item.value
                            + " · "
                            + (item.fitted ? t("Fitted", "Монтується") : "DNP");
        }
        new AlertDialog.Builder(activity)
                .setTitle(snapshot.variantName)
                .setItems(rows, (d, i) -> editComponent(snapshot.items.get(i).componentId))
                .setNegativeButton(t("Close", "Закрити"), null)
                .show();
    }

    public void editComponent(String componentId) {
        Project p = host.project();
        String variantId = host.selectedVariant();
        Assembly.resolve(p, variantId);
        long revision = host.revision();
        Component component = p.component(componentId);
        if (component == null) throw new IllegalArgumentException("Missing assembly component");
        AssemblyOverride source =
                variantId.isEmpty() ? null : variant(p, variantId).overrides.get(componentId);
        LinearLayout form = Ui.column(activity);
        form.addView(
                Ui.text(
                        activity,
                        component.reference + " · " + p.part(component.libraryId).name,
                        16,
                        Ui.TEXT));
        form.addView(
                Ui.text(
                        activity,
                        t(
                                "DNP keeps every physical pad, drill and copper connection."
                                    + " Alternate procurement parts must match this footprint and"
                                    + " pin map.",
                                "DNP зберігає всі фізичні майданчики, отвори та мідні з’єднання."
                                    + " Альтернативні артикули мають відповідати цьому футпринту й"
                                    + " виводам."),
                        14,
                        Ui.MUTED));
        Spinner fitted = new Spinner(activity);
        String[] fitNames =
                variantId.isEmpty()
                        ? new String[] {t("Fitted", "Монтується"), "DNP"}
                        : new String[] {
                            t("Inherit base fit", "Успадкувати монтаж"),
                            t("Fitted", "Монтується"),
                            "DNP"
                        };
        fitted.setContentDescription(t("Fit choice", "Монтаж компонента"));
        fitted.setAdapter(
                new ArrayAdapter<>(
                        activity, android.R.layout.simple_spinner_dropdown_item, fitNames));
        fitted.setSelection(
                variantId.isEmpty()
                        ? (component.fitted ? 0 : 1)
                        : (source == null || source.fitted == null ? 0 : source.fitted ? 1 : 2));
        form.addView(fitted);
        String[] labels = {
            t("Value", "Номінал"),
            t("Manufacturer", "Виробник"),
            t("MPN", "Артикул виробника"),
            t("Supplier", "Постачальник"),
            t("Supplier part number", "Артикул постачальника"),
            t("Assembly notes", "Примітки складання")
        };
        String[] base = {
            component.value,
            component.manufacturer,
            component.mpn,
            component.supplier,
            component.supplierPartNumber,
            component.assemblyNotes
        };
        String[] overrides =
                source == null
                        ? new String[6]
                        : new String[] {
                            source.value,
                            source.manufacturer,
                            source.mpn,
                            source.supplier,
                            source.supplierPartNumber,
                            source.notes
                        };
        int[] limits = {512, 256, 256, 256, 256, 2048};
        EditText[] fields = new EditText[6];
        CheckBox[] authored = new CheckBox[6];
        for (int i = 0; i < fields.length; i++) {
            fields[i] =
                    input(
                            form,
                            labels[i],
                            overrides[i] == null ? base[i] : overrides[i],
                            limits[i]);
            if (i == 5) {
                fields[i].setSingleLine(false);
                fields[i].setMinLines(3);
            }
            if (!variantId.isEmpty()) {
                CheckBox checkbox = new CheckBox(activity);
                checkbox.setText(t("Override ", "Перевизначити ") + labels[i]);
                checkbox.setContentDescription(checkbox.getText());
                checkbox.setChecked(overrides[i] != null);
                fields[i].setEnabled(checkbox.isChecked());
                EditText field = fields[i];
                checkbox.setOnCheckedChangeListener((v, checked) -> field.setEnabled(checked));
                authored[i] = checkbox;
                form.addView(checkbox);
            }
        }
        form.addView(
                Ui.text(
                        activity,
                        t(
                                "An unchecked override inherits the base. A checked override with"
                                    + " an empty field deliberately clears that value.",
                                "Непозначене перевизначення успадковує базу. Позначене порожнє поле"
                                    + " навмисно очищує значення."),
                        13,
                        Ui.MUTED));
        draft(
                t("Assembly component data", "Дані компонента для складання"),
                form,
                d -> {
                    String[] values = new String[6];
                    for (int i = 0; i < values.length; i++)
                        values[i] =
                                variantId.isEmpty() || authored[i].isChecked()
                                        ? value(fields[i])
                                        : null;
                    int fit = fitted.getSelectedItemPosition();
                    commit(
                            d,
                            revision,
                            t("Edit assembly component", "Змінити компонент складання"),
                            candidate -> {
                                Component current = candidate.component(componentId);
                                if (current == null)
                                    throw new IllegalArgumentException(
                                            "Component no longer exists");
                                if (variantId.isEmpty()) {
                                    current.fitted = fit == 0;
                                    current.value = values[0];
                                    current.manufacturer = values[1];
                                    current.mpn = values[2];
                                    current.supplier = values[3];
                                    current.supplierPartNumber = values[4];
                                    current.assemblyNotes = values[5];
                                } else {
                                    AssemblyVariant variant = variant(candidate, variantId);
                                    AssemblyOverride row = new AssemblyOverride();
                                    row.fitted = fit == 0 ? null : fit == 1;
                                    row.value = values[0];
                                    row.manufacturer = values[1];
                                    row.mpn = values[2];
                                    row.supplier = values[3];
                                    row.supplierPartNumber = values[4];
                                    row.notes = values[5];
                                    boolean empty = row.fitted == null;
                                    for (String value : values) empty &= value == null;
                                    if (empty) variant.overrides.remove(componentId);
                                    else variant.overrides.put(componentId, row);
                                }
                            });
                });
    }

    private static AssemblyVariant variant(Project p, String id) {
        for (AssemblyVariant v : p.variants) if (v.id.equals(id)) return v;
        throw new IllegalArgumentException("Assembly variant no longer exists");
    }

    private void requireRevision(long revision) {
        if (host.revision() != revision)
            throw new IllegalStateException(
                    t(
                            "Design changed; reopen the assembly editor",
                            "Проєкт змінився; відкрийте редактор складання знову"));
    }

    private boolean commit(
            AlertDialog dialog, long revision, String label, Consumer<Project> mutation) {
        requireRevision(revision);
        boolean accepted = host.edit(label, mutation);
        if (accepted) dialog.dismiss();
        return accepted;
    }

    private EditText input(LinearLayout form, String label, String value, int max) {
        form.addView(Ui.text(activity, label, 13, Ui.MUTED));
        EditText input = Ui.input(activity, value, label);
        input.setContentDescription(label);
        input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(max)});
        form.addView(input);
        return input;
    }

    private static String value(EditText input) {
        return input.getText().toString();
    }

    private void draft(String title, LinearLayout form, Consumer<AlertDialog> apply) {
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(form);
        AlertDialog dialog =
                new AlertDialog.Builder(activity)
                        .setTitle(title)
                        .setView(scroll)
                        .setPositiveButton(t("Apply", "Застосувати"), null)
                        .setNegativeButton(t("Cancel", "Скасувати"), null)
                        .create();
        dialog.setOnShowListener(
                d ->
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                                .setOnClickListener(
                                        v -> {
                                            try {
                                                apply.accept(dialog);
                                            } catch (Exception e) {
                                                host.error(e);
                                            }
                                        }));
        dialog.show();
    }
}
