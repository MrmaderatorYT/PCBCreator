package com.ccs.pcbcreator.workspace;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputFilter;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import com.ccs.pcbcreator.core.BoardCutout;
import com.ccs.pcbcreator.core.Point;
import com.ccs.pcbcreator.core.Project;
import com.ccs.pcbcreator.ui.Ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Native contour drafts are checked off the main thread by the host. The opening document revision
 * and a live dialog guard prevent stale or cancelled proposals from becoming an undo transaction.
 */
public final class BoardContourController {
    public interface Host {
        Project project();

        long revision();

        void submit(
                String label,
                long revision,
                List<Point> outline,
                List<BoardCutout> cutouts,
                BooleanSupplier stillOpen,
                Consumer<Exception> completed);

        void error(Exception error);
    }

    private final Activity activity;
    private final Host host;

    public BoardContourController(Activity activity, Host host) {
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

    public void showOutline() {
        Project source = host.project();
        long revision = host.revision();
        LinearLayout form = Ui.column(activity);
        form.addView(
                Ui.text(
                        activity,
                        t(
                                "Coordinates in mm, X right and Y down. Last edge closes to the"
                                    + " first vertex. Leave blank for the rectangular board.",
                                "Координати у мм: X праворуч, Y вниз. Останнє ребро замикається до"
                                    + " першої вершини. Порожній список задає прямокутну плату."),
                        14,
                        Ui.MUTED));
        form.addView(
                Ui.text(
                        activity,
                        t("Coordinate extent: ", "Межі координат: ")
                                + source.boardWidth
                                + " × "
                                + source.boardHeight
                                + " mm",
                        14,
                        Ui.TEXT));
        EditText vertices = vertices(source.outline);
        form.addView(vertices);
        form.addView(
                Ui.button(
                        activity,
                        t("Use rectangle", "Використати прямокутник"),
                        () -> vertices.setText("")));
        form.addView(
                Ui.text(
                        activity,
                        t(
                                "Existing copper is retained. Run DRC after changing the mechanical"
                                    + " material; fabrication stays blocked if copper crosses an"
                                    + " edge or cutout.",
                                "Наявна мідь зберігається. Після зміни матеріалу плати запустіть"
                                    + " DRC: виробничий експорт блокується, якщо мідь перетинає"
                                    + " край або виріз."),
                        12,
                        Ui.MUTED));
        draftDialog(
                t("Board outline", "Контур плати"),
                form,
                null,
                (dialog) -> {
                    List<Point> outer = parse(vertices.getText().toString(), true);
                    submit(
                            dialog,
                            t("Edit board outline", "Змінити контур плати"),
                            revision,
                            outer,
                            source.cutouts);
                },
                null);
    }

    public void showCutouts() {
        Project project = host.project();
        String[] rows = new String[project.cutouts.size()];
        for (int i = 0; i < rows.length; i++)
            rows[i] =
                    t("Cutout ", "Виріз ")
                            + (i + 1)
                            + " · "
                            + project.cutouts.get(i).points.size()
                            + t(" corners", " вершин");
        new AlertDialog.Builder(activity)
                .setTitle(t("Mechanical cutouts", "Механічні вирізи"))
                .setItems(rows, (dialog, index) -> editCutout(project.cutouts.get(index).id))
                .setPositiveButton(
                        t("Add cutout", "Додати виріз"), (dialog, which) -> editCutout(null))
                .setNegativeButton(t("Close", "Закрити"), null)
                .show();
    }

    private void editCutout(String id) {
        Project source = host.project();
        long revision = host.revision();
        BoardCutout draft = new BoardCutout();
        if (id != null) {
            boolean found = false;
            for (BoardCutout cutout : source.cutouts)
                if (cutout.id.equals(id)) {
                    draft = cutout.copy();
                    found = true;
                    break;
                }
            if (!found) {
                host.error(
                        new IllegalArgumentException(
                                t("Cutout no longer exists", "Виріз більше не існує")));
                return;
            }
        }
        BoardCutout selected = draft;
        LinearLayout form = Ui.column(activity);
        form.addView(
                Ui.text(
                        activity,
                        t(
                                "Closed unplated milling contour. Enter one X Y coordinate pair per"
                                    + " line, in mm. It must remain inside the board and separate"
                                    + " from every other cutout.",
                                "Замкнений неметалізований фрезерований контур. Задайте одну пару X"
                                    + " Y у мм на рядок. Виріз має залишатися всередині плати й"
                                    + " окремо від інших вирізів."),
                        14,
                        Ui.MUTED));
        EditText vertices = vertices(selected.points);
        form.addView(vertices);
        Consumer<AlertDialog> apply =
                dialog -> {
                    BoardCutout edited = selected.copy();
                    edited.points.clear();
                    edited.points.addAll(parse(vertices.getText().toString(), false));
                    List<BoardCutout> cutouts = copy(source.cutouts);
                    int index = -1;
                    for (int i = 0; i < cutouts.size(); i++)
                        if (cutouts.get(i).id.equals(selected.id)) index = i;
                    if (index < 0) cutouts.add(edited);
                    else cutouts.set(index, edited);
                    submit(
                            dialog,
                            t("Edit mechanical cutout", "Змінити механічний виріз"),
                            revision,
                            source.outline,
                            cutouts);
                };
        Consumer<AlertDialog> remove =
                id == null
                        ? null
                        : dialog -> {
                            List<BoardCutout> cutouts = copy(source.cutouts);
                            cutouts.removeIf(c -> c.id.equals(selected.id));
                            submit(
                                    dialog,
                                    t("Remove mechanical cutout", "Прибрати механічний виріз"),
                                    revision,
                                    source.outline,
                                    cutouts);
                        };
        draftDialog(
                t("Mechanical cutout", "Механічний виріз"),
                form,
                id == null ? null : t("Delete", "Видалити"),
                apply,
                remove);
    }

    private void draftDialog(
            String title,
            LinearLayout form,
            String removeTitle,
            Consumer<AlertDialog> apply,
            Consumer<AlertDialog> remove) {
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(form);
        AlertDialog.Builder builder =
                new AlertDialog.Builder(activity)
                        .setTitle(title)
                        .setView(scroll)
                        .setPositiveButton(t("Apply", "Застосувати"), null)
                        .setNegativeButton(t("Cancel", "Скасувати"), null);
        if (remove != null) builder.setNeutralButton(removeTitle, null);
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(
                ignored -> {
                    dialog.getButton(-1).setOnClickListener(view -> attempt(dialog, apply));
                    if (remove != null)
                        dialog.getButton(-3).setOnClickListener(view -> attempt(dialog, remove));
                });
        dialog.show();
    }

    private void attempt(AlertDialog dialog, Consumer<AlertDialog> action) {
        try {
            action.accept(dialog);
        } catch (Exception error) {
            host.error(error);
        }
    }

    private void submit(
            AlertDialog dialog,
            String label,
            long revision,
            List<Point> outline,
            List<BoardCutout> cutouts) {
        dialog.getButton(-1).setEnabled(false);
        if (dialog.getButton(-3) != null) dialog.getButton(-3).setEnabled(false);
        Consumer<Exception> completed =
                error -> {
                    if (!dialog.isShowing()) return;
                    dialog.getButton(-1).setEnabled(true);
                    if (dialog.getButton(-3) != null) dialog.getButton(-3).setEnabled(true);
                    if (error == null) dialog.dismiss();
                    else host.error(error);
                };
        try {
            host.submit(
                    label,
                    revision,
                    new ArrayList<>(outline),
                    copy(cutouts),
                    dialog::isShowing,
                    completed);
        } catch (Exception error) {
            completed.accept(error);
        }
    }

    private EditText vertices(List<Point> points) {
        StringBuilder text = new StringBuilder();
        for (Point point : points) text.append(point.x).append(' ').append(point.y).append('\n');
        EditText field = Ui.input(activity, text.toString(), t("X Y vertices", "Вершини X Y"));
        field.setContentDescription(field.getHint());
        field.setSingleLine(false);
        field.setMinLines(4);
        field.setMaxLines(12);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(65536)});
        return field;
    }

    private List<Point> parse(String text, boolean allowEmpty) {
        List<Point> points = new ArrayList<>();
        if (text.trim().isEmpty() && allowEmpty) return points;
        for (String line : text.trim().split("\\n")) {
            String[] pair = line.trim().split("\\s+");
            if (pair.length != 2)
                throw new IllegalArgumentException(
                        t(
                                "Each line needs X and Y separated by a space",
                                "У кожному рядку задайте X і Y через пробіл"));
            double x = Double.parseDouble(pair[0].replace(',', '.')),
                    y = Double.parseDouble(pair[1].replace(',', '.'));
            if (!Double.isFinite(x) || !Double.isFinite(y))
                throw new IllegalArgumentException(
                        t("Coordinates must be finite", "Координати мають бути скінченними"));
            points.add(new Point(x, y));
            if (points.size() > 1024)
                throw new IllegalArgumentException(
                        t("Use at most 1024 corners", "Задайте не більше 1024 вершин"));
        }
        return points;
    }

    private static List<BoardCutout> copy(List<BoardCutout> source) {
        List<BoardCutout> result = new ArrayList<>();
        for (BoardCutout cutout : source) result.add(cutout.copy());
        return result;
    }
}
