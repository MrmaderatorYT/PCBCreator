package com.ccs.pcbcreator.workspace;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputFilter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import com.ccs.pcbcreator.core.*;
import com.ccs.pcbcreator.ui.Ui;

import java.util.*;
import java.util.function.Consumer;

/**
 * Draft-based physical stack and complete net-class editor. Each save is one document transaction;
 * opening revisions prevent a delayed form from replacing a newer document's metadata.
 */
public final class BoardPolicyController {
    public interface Host {
        Project project();

        long revision();

        boolean edit(String label, Consumer<Project> mutation);

        void error(Exception error);
    }

    private final Activity activity;
    private final Host host;

    public BoardPolicyController(Activity activity, Host host) {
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

    public void showStack() {
        Project source = host.project();
        long revision = host.revision();
        LayerStack stack =
                source.stackup == null ? LayerStack.nominal(2, 1.6) : source.stackup.copy();
        LinearLayout form = Ui.column(activity);
        form.addView(
                Ui.text(
                        activity,
                        t(
                                "Physical order: top to bottom. Values are nominal; confirm the"
                                        + " complete stack with your manufacturer.",
                                "Фізичний порядок: згори донизу. Значення номінальні; погодьте"
                                        + " повний стек із виробником."),
                        14,
                        Ui.MUTED));
        List<EditText[]> copper = new ArrayList<>(), dielectric = new ArrayList<>();
        for (int i = 0; i < stack.copper.size(); i++) {
            CopperLayer c = stack.copper.get(i);
            form.addView(Ui.text(activity, Layers.nativeName(c.id), 16, Ui.TEXT));
            copper.add(
                    new EditText[] {
                        input(form, t("Copper name", "Назва мідного шару"), c.name, 64),
                        input(
                                form,
                                t("Copper thickness (mm)", "Товщина міді (мм)"),
                                number(c.thickness),
                                32)
                    });
            if (i < stack.dielectric.size()) {
                DielectricLayer d = stack.dielectric.get(i);
                form.addView(
                        Ui.text(
                                activity,
                                t("Dielectric gap ", "Діелектричний проміжок ") + (i + 1),
                                16,
                                Ui.TEXT));
                dielectric.add(
                        new EditText[] {
                            input(
                                    form,
                                    t("Type: CORE or PREPREG", "Тип: CORE або PREPREG"),
                                    d.type.name(),
                                    16),
                            input(form, t("Material", "Матеріал"), d.material, 64),
                            input(
                                    form,
                                    t("Dielectric thickness (mm)", "Товщина діелектрика (мм)"),
                                    number(d.thickness),
                                    32),
                            input(
                                    form,
                                    t("Relative permittivity", "Відносна проникність"),
                                    number(d.epsilonR),
                                    32),
                            input(
                                    form,
                                    t("Loss tangent", "Тангенс втрат"),
                                    number(d.lossTangent),
                                    32)
                        });
            }
        }
        draft(
                t("Physical layer stack", "Фізичний стек шарів"),
                form,
                dialog -> {
                    LayerStack edited = stack.copy();
                    for (int i = 0; i < copper.size(); i++) {
                        CopperLayer c = edited.copper.get(i);
                        c.name = value(copper.get(i)[0]);
                        c.thickness = decimal(copper.get(i)[1]);
                    }
                    for (int i = 0; i < dielectric.size(); i++) {
                        DielectricLayer d = edited.dielectric.get(i);
                        EditText[] fields = dielectric.get(i);
                        d.type =
                                DielectricLayer.Type.valueOf(
                                        value(fields[0]).trim().toUpperCase(Locale.ROOT));
                        d.material = value(fields[1]);
                        d.thickness = decimal(fields[2]);
                        d.epsilonR = decimal(fields[3]);
                        d.lossTangent = decimal(fields[4]);
                    }
                    commit(
                            dialog,
                            revision,
                            t("Edit layer stack", "Змінити стек шарів"),
                            p -> Layers.setStack(p, edited));
                });
    }

    /** Creating a new nominal stack is explicit; it never silently rescales authored materials. */
    public void showNominalStack() {
        long revision = host.revision();
        Project source = host.project();
        LinearLayout form = Ui.column(activity);
        form.addView(
                Ui.text(
                        activity,
                        t(
                                "Replaces all copper names, materials and thicknesses with a"
                                    + " nominal evenly spaced FR4 stack. Tracks and zones keep"
                                    + " their stable layer IDs. Removing a used layer is rejected.",
                                "Замінює назви, матеріали та товщини номінальним рівномірним стеком"
                                    + " FR4. Доріжки й зони зберігають сталі ідентифікатори шарів."
                                    + " Видалення зайнятого шару відхиляється."),
                        14,
                        Ui.MUTED));
        EditText count =
                input(
                        form,
                        t("Even copper count (2..32)", "Парна кількість мідних шарів (2..32)"),
                        "" + source.copperLayers,
                        2);
        EditText thickness =
                input(
                        form,
                        t("Total thickness (mm)", "Загальна товщина (мм)"),
                        number(Layers.of(source).thickness),
                        32);
        draft(
                t("Replace with nominal stack", "Замінити номінальним стеком"),
                form,
                dialog -> {
                    LayerStack stack =
                            LayerStack.nominal(
                                    Integer.parseInt(value(count).trim()), decimal(thickness));
                    commit(
                            dialog,
                            revision,
                            t("Replace layer stack", "Замінити стек шарів"),
                            p -> Layers.setStack(p, stack));
                });
    }

    public void showClasses() {
        Project source = host.project();
        String[] rows = new String[source.netClasses.size() + 1];
        rows[0] = t("Default rules", "Правила Default");
        for (int i = 0; i < source.netClasses.size(); i++)
            rows[i + 1] = source.netClasses.get(i).name;
        new AlertDialog.Builder(activity)
                .setTitle(t("Net classes", "Класи мереж"))
                .setItems(
                        rows,
                        (d, index) -> {
                            if (index == 0) editClass(null, false);
                            else showClassActions(source.netClasses.get(index - 1).id);
                        })
                .setPositiveButton(t("Add class", "Додати клас"), (d, w) -> editClass(null, true))
                .setNeutralButton(
                        t("Assign nets", "Призначити мережі"), (d, w) -> showAssignments())
                .setNegativeButton(t("Close", "Закрити"), null)
                .show();
    }

    public void editClass(String id, boolean creating) {
        Project source = host.project();
        long revision = host.revision();
        NetClass selected = new NetClass();
        if (!creating && id != null) selected = findClass(source, id).copy();
        if (!creating && id == null) {
            selected.name = "Default";
            selected.rules = source.rules.copy();
        }
        NetClass base = selected;
        LinearLayout form = Ui.column(activity);
        EditText name = input(form, t("Class name", "Назва класу"), base.name, 64);
        name.setEnabled(creating || id != null);
        EditText clearance =
                input(form, t("Clearance (mm)", "Зазор (мм)"), number(base.rules.clearance), 32);
        EditText track =
                input(
                        form,
                        t("Minimum track (mm)", "Мінімальна доріжка (мм)"),
                        number(base.rules.minTrack),
                        32);
        EditText drill =
                input(
                        form,
                        t("Minimum drill (mm)", "Мінімальне свердління (мм)"),
                        number(base.rules.minDrill),
                        32);
        EditText edge =
                input(
                        form,
                        t("Edge clearance (mm)", "Відступ від краю (мм)"),
                        number(base.rules.edgeClearance),
                        32);
        form.addView(
                Ui.text(
                        activity,
                        t(
                                "Each class defines all four limits. Clearance between different"
                                        + " classes uses the larger limit. Existing copper stays in"
                                        + " place; run DRC after editing rules.",
                                "Клас задає всі чотири межі. Зазор між різними класами використовує"
                                    + " більшу межу. Наявна мідь зберігається; після зміни правил"
                                    + " запустіть DRC."),
                        14,
                        Ui.MUTED));
        draft(
                t(
                        creating ? "Add net class" : "Edit net class",
                        creating ? "Додати клас мереж" : "Змінити клас мереж"),
                form,
                dialog -> {
                    NetClass edited = base.copy();
                    edited.name = value(name);
                    edited.rules.clearance = decimal(clearance);
                    edited.rules.minTrack = decimal(track);
                    edited.rules.minDrill = decimal(drill);
                    edited.rules.edgeClearance = decimal(edge);
                    commit(
                            dialog,
                            revision,
                            t("Edit net rules", "Змінити правила мереж"),
                            p -> {
                                if (!creating && id == null) p.rules = edited.rules.copy();
                                else if (creating) p.netClasses.add(edited.copy());
                                else {
                                    NetClass current = findClass(p, id);
                                    current.name = edited.name;
                                    current.rules = edited.rules.copy();
                                }
                                NetRules.of(p);
                            });
                });
    }

    public void showClassActions(String id) {
        NetClass selected = findClass(host.project(), id);
        new AlertDialog.Builder(activity)
                .setTitle(selected.name)
                .setItems(
                        new String[] {
                            t("Edit rules", "Змінити правила"),
                            t(
                                    "Delete and return assigned nets to Default",
                                    "Видалити та повернути призначені мережі до Default")
                        },
                        (d, index) -> {
                            if (index == 0) editClass(id, false);
                            else confirmDelete(id);
                        })
                .show();
    }

    private void confirmDelete(String id) {
        long revision = host.revision();
        new AlertDialog.Builder(activity)
                .setTitle(t("Delete net class?", "Видалити клас мереж?"))
                .setMessage(
                        t(
                                "Every assigned net returns to Default in the same undo"
                                        + " transaction.",
                                "Усі призначені мережі повернуться до Default однією операцією"
                                        + " Undo."))
                .setNegativeButton(t("Cancel", "Скасувати"), null)
                .setPositiveButton(
                        t("Delete", "Видалити"),
                        (d, w) -> {
                            try {
                                requireRevision(revision);
                                host.edit(
                                        t("Delete net class", "Видалити клас мереж"),
                                        p -> {
                                            findClass(p, id);
                                            p.netClasses.removeIf(c -> c.id.equals(id));
                                            p.netClassAssignments
                                                    .values()
                                                    .removeIf(value -> value.equals(id));
                                            NetRules.of(p);
                                        });
                            } catch (Exception e) {
                                host.error(e);
                            }
                        })
                .show();
    }

    public void showAssignments() {
        Project source = host.project();
        TreeSet<String> nets = new TreeSet<>();
        for (Component c : source.components) nets.addAll(c.pinNets.values());
        for (Wire wire : source.wires) nets.add(wire.net);
        for (Junction junction : source.junctions) nets.add(junction.net);
        for (SchematicBus bus : source.buses)
            for (BusMember member : bus.members) nets.add(member.net);
        nets.remove("");
        String[] keys = nets.toArray(new String[0]);
        String[] rows = new String[keys.length];
        for (int i = 0; i < keys.length; i++) {
            String assigned = source.netClassAssignments.get(keys[i]);
            rows[i] =
                    keys[i]
                            + " · "
                            + (assigned == null ? "Default" : findClass(source, assigned).name);
        }
        new AlertDialog.Builder(activity)
                .setTitle(t("Assign logical net class", "Призначити клас логічної мережі"))
                .setItems(rows, (d, index) -> assignNet(keys[index]))
                .setNegativeButton(t("Close", "Закрити"), null)
                .show();
    }

    public void assignNet(String net) {
        Project source = host.project();
        long revision = host.revision();
        String[] names = new String[source.netClasses.size() + 1], ids = new String[names.length];
        names[0] = "Default";
        for (int i = 0; i < source.netClasses.size(); i++) {
            names[i + 1] = source.netClasses.get(i).name;
            ids[i + 1] = source.netClasses.get(i).id;
        }
        new AlertDialog.Builder(activity)
                .setTitle(net)
                .setItems(
                        names,
                        (d, index) -> {
                            try {
                                requireRevision(revision);
                                host.edit(
                                        t("Assign net class", "Призначити клас мережі"),
                                        p -> {
                                            if (index == 0) p.netClassAssignments.remove(net);
                                            else {
                                                findClass(p, ids[index]);
                                                p.netClassAssignments.put(net, ids[index]);
                                            }
                                            NetRules.of(p);
                                        });
                            } catch (Exception e) {
                                host.error(e);
                            }
                        })
                .setNegativeButton(t("Cancel", "Скасувати"), null)
                .show();
    }

    private NetClass findClass(Project p, String id) {
        for (NetClass c : p.netClasses) if (c.id.equals(id)) return c;
        throw new IllegalArgumentException(
                t("Net class no longer exists", "Клас мереж більше не існує"));
    }

    private void requireRevision(long revision) {
        if (host.revision() != revision)
            throw new IllegalStateException(
                    t(
                            "Design changed; reopen this editor",
                            "Проєкт змінився; відкрийте цей редактор знову"));
    }

    private void commit(
            AlertDialog dialog, long revision, String label, Consumer<Project> mutation) {
        requireRevision(revision);
        if (host.edit(label, mutation)) dialog.dismiss();
    }

    private EditText input(LinearLayout form, String label, String value, int max) {
        form.addView(Ui.text(activity, label, 13, Ui.MUTED));
        EditText input = Ui.input(activity, value, label);
        input.setContentDescription(label);
        input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(max)});
        form.addView(input);
        return input;
    }

    private static String value(EditText field) {
        return field.getText().toString();
    }

    private static String number(double value) {
        return Double.toString(value);
    }

    private static double decimal(EditText field) {
        double value = Double.parseDouble(value(field).trim().replace(',', '.'));
        if (!Double.isFinite(value))
            throw new IllegalArgumentException("Finite numeric value required");
        return value;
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
