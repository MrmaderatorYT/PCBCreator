package com.ccs.pcbcreator.workspace;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Spinner;

import com.ccs.pcbcreator.core.Component;
import com.ccs.pcbcreator.core.HierarchicalPort;
import com.ccs.pcbcreator.core.Junction;
import com.ccs.pcbcreator.core.NetPort;
import com.ccs.pcbcreator.core.Pin;
import com.ccs.pcbcreator.core.Project;
import com.ccs.pcbcreator.core.SchematicMoves;
import com.ccs.pcbcreator.core.SchematicSheet;
import com.ccs.pcbcreator.core.SchematicTopology;
import com.ccs.pcbcreator.core.Wire;
import com.ccs.pcbcreator.ui.Ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Native sheet navigator and explicit parent/child net interface editor. The host owns transactions
 * and active view state; dialogs only own drafts. Endpoint selection first chooses a component,
 * then its pins, avoiding a large flattened list of every terminal in a document.
 */
public final class SchematicController {
    public interface Host {
        Project project();

        String sheetId();

        boolean edit(String label, Consumer<Project> change);

        void activateSheet(String id);

        void error(Exception error);
    }

    private final Activity activity;
    private final Host host;

    public SchematicController(Activity activity, Host host) {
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

    public String sheetName(Project project, String id) {
        if (id.isEmpty()) return t("Root schematic", "Головна схема");
        for (SchematicSheet sheet : project.sheets) if (sheet.id.equals(id)) return sheet.name;
        return t("Missing sheet", "Сторінку не знайдено");
    }

    /**
     * Transfers the selected connected drawing group after destination selection and a final
     * closure/LOCAL-join review. The host receives exactly one edit; cancellation changes neither
     * document nor active page. Core preflight rejects invalid hierarchical attachments.
     */
    public void moveSelection(String selectedId) {
        Project project = host.project();
        String source = selectionSheet(project, selectedId);
        if (source == null) {
            host.error(
                    new IllegalArgumentException(
                            t(
                                    "Select a schematic component, wire, junction or net label to"
                                        + " move",
                                    "Оберіть компонент схеми, дріт, вузол або мітку мережі для"
                                        + " перенесення")));
            return;
        }
        List<String> ids = new ArrayList<>(), names = new ArrayList<>();
        if (!source.isEmpty()) {
            ids.add("");
            names.add(sheetName(project, ""));
        }
        for (SchematicSheet sheet : project.sheets)
            if (!sheet.id.equals(source)) {
                ids.add(sheet.id);
                names.add(sheetName(project, sheet.parentId) + " / " + sheet.name);
            }
        if (ids.isEmpty()) {
            host.error(
                    new IllegalArgumentException(
                            t(
                                    "Create another schematic sheet before moving a group",
                                    "Спершу створіть іншу сторінку схеми для перенесення групи")));
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle(t("Move schematic group", "Перенести групу схеми"))
                .setItems(
                        names.toArray(new String[0]),
                        (dialog, index) -> {
                            try {
                                reviewMove(
                                        SchematicMoves.plan(
                                                host.project(), selectedId, ids.get(index)));
                            } catch (Exception error) {
                                host.error(error);
                            }
                        })
                .setNegativeButton(t("Cancel", "Скасувати"), null)
                .show();
    }

    private void reviewMove(SchematicMoves.Plan plan) {
        StringBuilder text = new StringBuilder();
        text.append(sheetName(host.project(), plan.sourceSheetId))
                .append(" → ")
                .append(sheetName(host.project(), plan.targetSheetId))
                .append('\n')
                .append('\n')
                .append(t("Components: ", "Компоненти: "))
                .append(plan.componentCount)
                .append('\n')
                .append(t("Junctions: ", "Вузли: "))
                .append(plan.junctionCount)
                .append('\n')
                .append(t("Wires: ", "Дроти: "))
                .append(plan.wireCount)
                .append('\n')
                .append(t("Attached labels: ", "Приєднані мітки: "))
                .append(plan.portCount)
                .append('\n')
                .append('\n')
                .append(
                        t(
                                "All pins of each component and connected local aliases move"
                                    + " together. PCB positions stay the same.",
                                "Усі виводи кожного компонента та з'єднані локальні мітки"
                                    + " переносяться разом. Позиції на платі зберігаються."))
                .append('\n')
                .append('\n');
        if (plan.targetLocalNames.isEmpty())
            text.append(
                    t(
                            "No matching LOCAL labels on the destination page.",
                            "На цільовій сторінці немає відповідних локальних міток."));
        else {
            text.append(
                            t(
                                    "Will connect to destination LOCAL labels:",
                                    "З'єднається з локальними мітками цільової сторінки:"))
                    .append('\n');
            for (String name : plan.targetLocalNames) text.append("• ").append(name).append('\n');
        }
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(Ui.text(activity, text.toString(), 16, Ui.TEXT));
        LinearLayout content = Ui.column(activity);
        int height =
                Math.max(
                        Ui.dp(activity, 80),
                        Math.min(
                                Ui.dp(activity, 320),
                                activity.getResources().getDisplayMetrics().heightPixels
                                        * 35
                                        / 100));
        content.addView(scroll, new LinearLayout.LayoutParams(-1, height));
        editable(
                t("Review schematic transfer", "Перевірте перенесення схеми"),
                content,
                () -> {
                    if (!host.edit(
                            t("Move schematic group", "Перенести групу схеми"),
                            p -> SchematicMoves.move(p, plan))) return false;
                    host.activateSheet(plan.targetSheetId);
                    return true;
                });
    }

    private static String selectionSheet(Project project, String selectedId) {
        for (Component c : project.components) if (c.id.equals(selectedId)) return c.sheetId;
        for (Junction j : project.junctions) if (j.id.equals(selectedId)) return j.sheetId;
        for (Wire w : project.wires) if (w.id.equals(selectedId)) return w.sheetId;
        for (NetPort p : project.ports) if (p.id.equals(selectedId)) return p.sheetId;
        return null;
    }

    /** Selecting a page changes only view state; creation, renaming and removal are undoable. */
    public void showSheets() {
        Project project = host.project();
        List<String> ids = new ArrayList<>(), names = new ArrayList<>();
        ids.add("");
        names.add(sheetName(project, ""));
        for (SchematicSheet sheet : project.sheets) {
            ids.add(sheet.id);
            names.add(sheetName(project, sheet.parentId) + " / " + sheet.name);
        }
        ListView list = new ListView(activity);
        list.setAdapter(new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1, names));
        list.setContentDescription(t("Schematic sheets", "Сторінки схем"));
        AlertDialog dialog =
                new AlertDialog.Builder(activity)
                        .setTitle(t("Schematic sheets", "Сторінки схем"))
                        .setView(list)
                        .setPositiveButton(
                                t("New child sheet", "Нова дочірня сторінка"), (d, w) -> newSheet())
                        .setNegativeButton(t("Close", "Закрити"), null)
                        .create();
        list.setOnItemClickListener(
                (parent, view, position, id) -> {
                    dialog.dismiss();
                    host.activateSheet(ids.get(position));
                });
        list.setOnItemLongClickListener(
                (parent, view, position, id) -> {
                    if (position == 0) return true;
                    dialog.dismiss();
                    sheetActions(ids.get(position));
                    return true;
                });
        dialog.show();
    }

    private void newSheet() {
        String parent = host.sheetId();
        EditText name =
                Ui.input(
                        activity,
                        t("New sheet", "Нова сторінка"),
                        t("Sheet name", "Назва сторінки"));
        editable(
                t("Create child of ", "Створити дочірню для ") + sheetName(host.project(), parent),
                name,
                () -> {
                    SchematicSheet sheet = new SchematicSheet();
                    sheet.parentId = parent;
                    sheet.name = name.getText().toString().trim();
                    if (!host.edit(
                            t("Create schematic sheet", "Створити сторінку схеми"),
                            p -> p.sheets.add(sheet.copy()))) return false;
                    host.activateSheet(sheet.id);
                    return true;
                });
    }

    private void sheetActions(String id) {
        Project snapshot = host.project();
        String name = sheetName(snapshot, id);
        new AlertDialog.Builder(activity)
                .setTitle(name)
                .setItems(
                        new String[] {
                            t("Open", "Відкрити"),
                            t("Rename", "Перейменувати"),
                            t("Delete empty sheet", "Видалити порожню сторінку")
                        },
                        (d, which) -> {
                            if (which == 0) {
                                host.activateSheet(id);
                                return;
                            }
                            if (which == 1) {
                                EditText field =
                                        Ui.input(activity, name, t("Sheet name", "Назва сторінки"));
                                editable(
                                        t("Rename sheet", "Перейменувати сторінку"),
                                        field,
                                        () ->
                                                host.edit(
                                                        t(
                                                                "Rename schematic sheet",
                                                                "Перейменувати сторінку схеми"),
                                                        p -> {
                                                            for (SchematicSheet sheet : p.sheets)
                                                                if (sheet.id.equals(id))
                                                                    sheet.name =
                                                                            field.getText()
                                                                                    .toString()
                                                                                    .trim();
                                                        }));
                                return;
                            }
                            boolean changed =
                                    host.edit(
                                            t(
                                                    "Delete empty schematic sheet",
                                                    "Видалити порожню сторінку схеми"),
                                            p -> {
                                                for (SchematicSheet sheet : p.sheets)
                                                    if (sheet.parentId.equals(id))
                                                        throw new IllegalArgumentException(
                                                                t(
                                                                        "Remove child sheets first",
                                                                        "Спершу видаліть дочірні"
                                                                                + " сторінки"));
                                                for (Component c : p.components)
                                                    if (c.sheetId.equals(id))
                                                        throw new IllegalArgumentException(
                                                                t(
                                                                        "Move or remove the sheet's"
                                                                            + " components first",
                                                                        "Спершу перенесіть або"
                                                                            + " видаліть компоненти"
                                                                            + " сторінки"));
                                                if (p.wires.stream()
                                                                .anyMatch(w -> w.sheetId.equals(id))
                                                        || p.junctions.stream()
                                                                .anyMatch(j -> j.sheetId.equals(id))
                                                        || p.ports.stream()
                                                                .anyMatch(n -> n.sheetId.equals(id))
                                                        || p.hierarchicalPorts.stream()
                                                                .anyMatch(
                                                                        h ->
                                                                                h.parentSheetId
                                                                                                .equals(
                                                                                                        id)
                                                                                        || h
                                                                                                .childSheetId
                                                                                                .equals(
                                                                                                        id)))
                                                    throw new IllegalArgumentException(
                                                            t(
                                                                    "Remove connections and"
                                                                            + " interfaces first",
                                                                    "Спершу видаліть з'єднання й"
                                                                        + " міжсторінкові порти"));
                                                p.sheets.removeIf(sheet -> sheet.id.equals(id));
                                            });
                            if (changed && host.sheetId().equals(id)) host.activateSheet("");
                        })
                .show();
    }

    /** Both endpoints must be selected explicitly; matching labels never silently join pages. */
    public void createInterface() {
        Project project = host.project();
        if (project.sheets.isEmpty()) {
            host.error(
                    new IllegalArgumentException(
                            t("Create a child sheet first", "Спершу створіть дочірню сторінку")));
            return;
        }
        List<SchematicSheet> sheets = new ArrayList<>(project.sheets);
        String[] names = new String[sheets.size()];
        for (int i = 0; i < names.length; i++)
            names[i] = sheetName(project, sheets.get(i).parentId) + " ↔ " + sheets.get(i).name;
        new AlertDialog.Builder(activity)
                .setTitle(
                        t(
                                "Choose parent and child sheets",
                                "Оберіть батьківську й дочірню сторінки"))
                .setItems(
                        names,
                        (dialog, index) -> {
                            SchematicSheet sheet = sheets.get(index);
                            HierarchicalPort draft = new HierarchicalPort();
                            draft.parentSheetId = sheet.parentId;
                            draft.childSheetId = sheet.id;
                            interfaceMetadata(draft);
                        })
                .setNegativeButton(t("Cancel", "Скасувати"), null)
                .show();
    }

    private void interfaceMetadata(HierarchicalPort draft) {
        LinearLayout form = Ui.column(activity);
        EditText name =
                Ui.input(activity, draft.name, t("Interface name", "Назва міжсторінкового порту"));
        form.addView(name);
        String[] directions = {"bidirectional", "input", "output", "passive"};
        String[] labels = {
            t("Bidirectional", "Двонапрямний"),
            t("Input", "Вхід"),
            t("Output", "Вихід"),
            t("Passive", "Пасивний")
        };
        Spinner direction = new Spinner(activity);
        direction.setAdapter(
                new ArrayAdapter<>(
                        activity, android.R.layout.simple_spinner_dropdown_item, labels));
        direction.setContentDescription(t("Port direction", "Напрям порту"));
        form.addView(direction);
        editable(
                t("Parent/child interface", "Міжсторінковий порт"),
                form,
                () -> {
                    draft.name = name.getText().toString().trim();
                    draft.direction = directions[direction.getSelectedItemPosition()];
                    if (draft.name.isEmpty()) {
                        host.error(
                                new IllegalArgumentException(
                                        t("Interface name is required", "Задайте назву порту")));
                        return false;
                    }
                    chooseEndpoint(
                            draft.parentSheetId,
                            t("Parent endpoint", "Вивід батьківської сторінки"),
                            parent -> {
                                draft.parentComponent = parent.componentId;
                                draft.parentPin = parent.pin;
                                draft.parentJunction = parent.junctionId;
                                chooseEndpoint(
                                        draft.childSheetId,
                                        t("Child endpoint", "Вивід дочірньої сторінки"),
                                        child -> {
                                            draft.childComponent = child.componentId;
                                            draft.childPin = child.pin;
                                            draft.childJunction = child.junctionId;
                                            LinearLayout summary = Ui.column(activity);
                                            summary.addView(
                                                    Ui.text(
                                                            activity,
                                                            draft.name
                                                                    + "\n"
                                                                    + sheetName(
                                                                            host.project(),
                                                                            draft.parentSheetId)
                                                                    + " ↔ "
                                                                    + sheetName(
                                                                            host.project(),
                                                                            draft.childSheetId),
                                                            16,
                                                            Ui.TEXT));
                                            editable(
                                                    t(
                                                            "Connect sheet interfaces",
                                                            "З'єднати міжсторінкові порти"),
                                                    summary,
                                                    () ->
                                                            host.edit(
                                                                    t(
                                                                            "Connect sheet"
                                                                                    + " interfaces",
                                                                            "З'єднати міжсторінкові"
                                                                                    + " порти"),
                                                                    p ->
                                                                            p.hierarchicalPorts.add(
                                                                                    draft.copy())));
                                        });
                            });
                    return true;
                });
    }

    public void showInterfaces() {
        Project project = host.project();
        if (project.hierarchicalPorts.isEmpty()) {
            createInterface();
            return;
        }
        String[] names = new String[project.hierarchicalPorts.size() + 1];
        names[0] = t("Create interface", "Створити міжсторінковий порт");
        for (int i = 1; i < names.length; i++) {
            HierarchicalPort p = project.hierarchicalPorts.get(i - 1);
            names[i] =
                    p.name
                            + " · "
                            + sheetName(project, p.parentSheetId)
                            + " ↔ "
                            + sheetName(project, p.childSheetId);
        }
        new AlertDialog.Builder(activity)
                .setTitle(t("Sheet interfaces", "Міжсторінкові порти"))
                .setItems(
                        names,
                        (dialog, index) -> {
                            if (index == 0) {
                                createInterface();
                                return;
                            }
                            HierarchicalPort port = project.hierarchicalPorts.get(index - 1);
                            new AlertDialog.Builder(activity)
                                    .setTitle(port.name)
                                    .setItems(
                                            new String[] {
                                                t(
                                                        "Open parent sheet",
                                                        "Відкрити батьківську сторінку"),
                                                t("Open child sheet", "Відкрити дочірню сторінку"),
                                                t(
                                                        "Remove interface",
                                                        "Видалити міжсторінковий порт")
                                            },
                                            (d, action) -> {
                                                if (action < 2)
                                                    host.activateSheet(
                                                            action == 0
                                                                    ? port.parentSheetId
                                                                    : port.childSheetId);
                                                else
                                                    host.edit(
                                                            t(
                                                                    "Remove sheet interface",
                                                                    "Видалити міжсторінковий порт"),
                                                            p ->
                                                                    p.hierarchicalPorts.removeIf(
                                                                            h ->
                                                                                    h.id.equals(
                                                                                            port.id)));
                                            })
                                    .show();
                        })
                .setNegativeButton(t("Close", "Закрити"), null)
                .show();
    }

    private void chooseEndpoint(
            String sheet, String title, Consumer<SchematicTopology.Endpoint> chosen) {
        new AlertDialog.Builder(activity)
                .setTitle(title)
                .setItems(
                        new String[] {
                            t("Component pin", "Вивід компонента"), t("Junction", "Вузол з'єднання")
                        },
                        (d, kind) -> {
                            Project p = host.project();
                            if (kind == 1) {
                                List<Junction> nodes = new ArrayList<>();
                                for (Junction j : p.junctions)
                                    if (j.sheetId.equals(sheet)) nodes.add(j);
                                if (nodes.isEmpty()) {
                                    host.error(
                                            new IllegalArgumentException(
                                                    t(
                                                            "Place a junction on this sheet first",
                                                            "Спершу розмістіть вузол на цій"
                                                                    + " сторінці")));
                                    return;
                                }
                                String[] names = new String[nodes.size()];
                                for (int i = 0; i < names.length; i++) {
                                    Junction j = nodes.get(i);
                                    names[i] =
                                            String.format(
                                                    java.util.Locale.ROOT,
                                                    "%s · %.3f, %.3f mm",
                                                    j.net,
                                                    j.x,
                                                    j.y);
                                }
                                new AlertDialog.Builder(activity)
                                        .setTitle(title)
                                        .setItems(
                                                names,
                                                (dialog, i) ->
                                                        chosen.accept(
                                                                SchematicTopology.Endpoint.junction(
                                                                        nodes.get(i).id)))
                                        .setNegativeButton(t("Cancel", "Скасувати"), null)
                                        .show();
                                return;
                            }
                            List<Component> components = new ArrayList<>();
                            for (Component c : p.components)
                                if (c.sheetId.equals(sheet)) components.add(c);
                            if (components.isEmpty()) {
                                host.error(
                                        new IllegalArgumentException(
                                                t(
                                                        "Place a component on this sheet first",
                                                        "Спершу розмістіть компонент на цій"
                                                                + " сторінці")));
                                return;
                            }
                            String[] names = new String[components.size()];
                            for (int i = 0; i < names.length; i++) {
                                Component c = components.get(i);
                                names[i] = c.reference + " · " + c.value;
                            }
                            new AlertDialog.Builder(activity)
                                    .setTitle(title)
                                    .setItems(
                                            names,
                                            (dialog, index) -> {
                                                Component c = components.get(index);
                                                List<Pin> pins = p.part(c.libraryId).pins;
                                                String[] terminals = new String[pins.size()];
                                                for (int i = 0; i < terminals.length; i++)
                                                    terminals[i] =
                                                            pins.get(i).number
                                                                    + " · "
                                                                    + pins.get(i).name;
                                                new AlertDialog.Builder(activity)
                                                        .setTitle(c.reference)
                                                        .setItems(
                                                                terminals,
                                                                (pinDialog, i) ->
                                                                        chosen.accept(
                                                                                SchematicTopology
                                                                                        .Endpoint
                                                                                        .pin(
                                                                                                c.id,
                                                                                                pins
                                                                                                        .get(
                                                                                                                i)
                                                                                                        .number)))
                                                        .setNegativeButton(
                                                                t("Cancel", "Скасувати"), null)
                                                        .show();
                                            })
                                    .setNegativeButton(t("Cancel", "Скасувати"), null)
                                    .show();
                        })
                .setNegativeButton(t("Cancel", "Скасувати"), null)
                .show();
    }

    private interface Apply {
        boolean run();
    }

    private void editable(String title, android.view.View content, Apply apply) {
        AlertDialog dialog =
                new AlertDialog.Builder(activity)
                        .setTitle(title)
                        .setView(content)
                        .setNegativeButton(t("Cancel", "Скасувати"), null)
                        .setPositiveButton(t("Apply", "Застосувати"), null)
                        .create();
        dialog.setOnShowListener(
                ignored ->
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                                .setOnClickListener(
                                        view -> {
                                            try {
                                                if (apply.run()) dialog.dismiss();
                                            } catch (Exception error) {
                                                host.error(error);
                                            }
                                        }));
        dialog.show();
    }
}
