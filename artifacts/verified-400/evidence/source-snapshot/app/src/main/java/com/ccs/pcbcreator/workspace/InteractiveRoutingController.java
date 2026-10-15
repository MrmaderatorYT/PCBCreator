package com.ccs.pcbcreator.workspace;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.ccs.pcbcreator.core.*;
import com.ccs.pcbcreator.ui.Ui;

import java.util.Locale;
import java.util.function.Consumer;

/**
 * A two-endpoint route is a detached proposal until the user accepts its checked geometry. The host
 * owns the bounded worker and document history; this controller owns a dialog generation and its
 * cancellation handle. Neither late completion nor changing a preview option can commit old work.
 */
public final class InteractiveRoutingController {
    public interface Host {
        Project project();

        long revision();

        /** Starts off the UI thread; callbacks and the returned cancellation action run on it. */
        Runnable solve(
                Project source,
                RoutingRequest request,
                Consumer<RoutingResult> completed,
                Consumer<Exception> failed);

        /** Displays transient geometry, or restores the current document when given null. */
        void preview(Project project);

        boolean apply(long revision, RoutingResult result);

        void error(Exception error);
    }

    private final Activity activity;
    private final Host host;

    public InteractiveRoutingController(Activity activity, Host host) {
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

    public void show(
            Point start,
            Point end,
            String net,
            int layer,
            String startTerminal,
            double initialWidth,
            double grid) {
        Project source = host.project();
        long revision = host.revision();
        LinearLayout form = Ui.column(activity);
        form.addView(
                Ui.text(
                        activity,
                        net
                                + " · "
                                + Layers.nativeName(layer)
                                + "\n"
                                + String.format(
                                        Locale.ROOT,
                                        "%.3f, %.3f → %.3f, %.3f mm",
                                        start.x,
                                        start.y,
                                        end.x,
                                        end.y),
                        14,
                        Ui.TEXT));
        form.addView(
                Ui.text(
                        activity,
                        t(
                                "Preview checks board edges, cutouts, copper clearance and every"
                                    + " existing physical connection. Shove keeps original"
                                    + " terminals fixed; ambiguous branches are rejected.",
                                "Попередній перегляд перевіряє краї, вирізи, зазори міді й усі"
                                    + " наявні фізичні з'єднання. Відтискання зберігає кінцеві"
                                    + " точки; неоднозначні розгалуження відхиляються."),
                        14,
                        Ui.MUTED));
        EditText width =
                Ui.input(
                        activity,
                        Double.toString(initialWidth),
                        t("Track width (mm)", "Ширина доріжки (мм)"));
        width.setFilters(new InputFilter[] {new InputFilter.LengthFilter(32)});
        form.addView(width);
        Spinner posture = choice(form, t("Route angles", "Кути траси"), "45°", "90°");
        Spinner elbow =
                choice(
                        form,
                        t("First bend", "Перший поворот"),
                        t("Diagonal / vertical first", "Діагональ / вертикаль спочатку"),
                        t("Horizontal first", "Горизонталь спочатку"));
        Spinner mode =
                choice(
                        form,
                        t("Obstacle strategy", "Обхід перешкод"),
                        t("Walk around", "Обійти"),
                        t("Shove tracks", "Відтиснути доріжки"));
        TextView status =
                Ui.text(
                        activity,
                        t(
                                "Choose options, then Preview route.",
                                "Виберіть параметри й перегляньте трасу."),
                        14,
                        Ui.TEXT);
        status.setContentDescription(t("Routing result", "Результат трасування"));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        form.addView(status);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(form);
        AlertDialog dialog =
                new AlertDialog.Builder(activity)
                        .setTitle(t("Interactive route", "Інтерактивне трасування"))
                        .setView(scroll)
                        .setPositiveButton(t("Preview route", "Переглянути трасу"), null)
                        .setNeutralButton(t("Apply route", "Зберегти трасу"), null)
                        .setNegativeButton(t("Cancel", "Скасувати"), null)
                        .create();
        Draft draft =
                new Draft(
                        dialog, source, revision, status, new View[] {width, posture, elbow, mode});
        Runnable invalidate = () -> draft.invalidate();
        width.addTextChangedListener(
                new TextWatcher() {
                    public void beforeTextChanged(
                            CharSequence s, int begin, int count, int after) {}

                    public void onTextChanged(CharSequence s, int begin, int before, int count) {
                        invalidate.run();
                    }

                    public void afterTextChanged(Editable text) {}
                });
        for (Spinner spinner : new Spinner[] {posture, elbow, mode}) {
            spinner.setOnItemSelectedListener(
                    new AdapterView.OnItemSelectedListener() {
                        public void onItemSelected(
                                AdapterView<?> parent, View view, int position, long id) {
                            invalidate.run();
                        }

                        public void onNothingSelected(AdapterView<?> parent) {
                            invalidate.run();
                        }
                    });
        }
        dialog.setOnShowListener(
                ignored -> {
                    dialog.getButton(-3).setEnabled(false);
                    dialog.getButton(-1)
                            .setOnClickListener(
                                    view -> {
                                        if (draft.busy) return;
                                        try {
                                            draft.requireCurrent();
                                            double parsed =
                                                    Double.parseDouble(
                                                            width.getText().toString().trim());
                                            if (!Double.isFinite(parsed) || parsed <= 0)
                                                throw new IllegalArgumentException(
                                                        t(
                                                                "Enter a positive finite width",
                                                                "Задайте скінченну додатну"
                                                                    + " ширину"));
                                            RoutingRequest request =
                                                    new RoutingRequest(
                                                            java.util.UUID.randomUUID().toString(),
                                                            net,
                                                            layer,
                                                            parsed,
                                                            grid,
                                                            start,
                                                            end,
                                                            posture.getSelectedItemPosition() == 0
                                                                    ? RoutingRequest.Posture
                                                                            .FORTY_FIVE
                                                                    : RoutingRequest.Posture.NINETY,
                                                            elbow.getSelectedItemPosition() == 0
                                                                    ? RoutingRequest.Elbow.FIRST
                                                                    : RoutingRequest.Elbow.LAST,
                                                            mode.getSelectedItemPosition() == 0
                                                                    ? RoutingRequest.Mode
                                                                            .WALK_AROUND
                                                                    : RoutingRequest.Mode.SHOVE,
                                                            startTerminal,
                                                            2_000_000,
                                                            200_000,
                                                            32);
                                            draft.invalidate();
                                            long generation = draft.generation;
                                            draft.setBusy(true);
                                            status.setText(
                                                    t("Checking route…", "Перевірка траси…"));
                                            Runnable cancellation =
                                                    host.solve(
                                                            source,
                                                            request,
                                                            result ->
                                                                    draft.completed(
                                                                            generation, result),
                                                            error ->
                                                                    draft.failed(
                                                                            generation, error));
                                            // A synchronous host callback must not retain an
                                            // already completed job.
                                            if (draft.busy && draft.generation == generation)
                                                draft.cancel = cancellation;
                                        } catch (Exception error) {
                                            draft.setBusy(false);
                                            host.error(error);
                                        }
                                    });
                    dialog.getButton(-3)
                            .setOnClickListener(
                                    view -> {
                                        try {
                                            draft.requireCurrent();
                                            if (draft.result != null
                                                    && !draft.busy
                                                    && host.apply(revision, draft.result))
                                                dialog.dismiss();
                                        } catch (Exception error) {
                                            host.error(error);
                                        }
                                    });
                });
        dialog.setOnDismissListener(
                ignored -> {
                    draft.closed = true;
                    draft.generation++;
                    if (draft.cancel != null) draft.cancel.run();
                    draft.cancel = null;
                    host.preview(null);
                });
        dialog.show();
    }

    private Spinner choice(LinearLayout form, String label, String... values) {
        form.addView(Ui.text(activity, label, 14, Ui.TEXT));
        Spinner spinner = new Spinner(activity);
        spinner.setContentDescription(label);
        ArrayAdapter<String> adapter =
                new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setMinimumHeight(Ui.dp(activity, 48));
        form.addView(spinner);
        return spinner;
    }

    private final class Draft {
        final AlertDialog dialog;
        final Project source;
        final long revision;
        final TextView status;
        final View[] controls;
        long generation;
        boolean busy, closed, previewed;
        Runnable cancel;
        RoutingResult result;

        Draft(AlertDialog dialog, Project source, long revision, TextView status, View[] controls) {
            this.dialog = dialog;
            this.source = source;
            this.revision = revision;
            this.status = status;
            this.controls = controls;
        }

        void requireCurrent() {
            if (closed
                    || !dialog.isShowing()
                    || revision != host.revision()
                    || !ProjectContent.matches(source, host.project()))
                throw new IllegalArgumentException(
                        t(
                                "Design changed; choose the endpoints again",
                                "Проєкт змінився; виберіть кінцеві точки ще раз"));
        }

        void invalidate() {
            if (busy || closed) return;
            generation++;
            result = null;
            if (dialog.getButton(-3) != null) dialog.getButton(-3).setEnabled(false);
            if (previewed) {
                previewed = false;
                host.preview(null);
                status.setText(
                        t(
                                "Options changed; preview again.",
                                "Параметри змінено; повторіть перегляд."));
            }
        }

        void setBusy(boolean value) {
            busy = value;
            for (View control : controls) control.setEnabled(!value);
            if (dialog.getButton(-1) != null) dialog.getButton(-1).setEnabled(!value);
        }

        boolean live(long ticket) {
            return !closed && dialog.isShowing() && generation == ticket;
        }

        void completed(long ticket, RoutingResult completed) {
            if (!live(ticket)) return;
            cancel = null;
            setBusy(false);
            try {
                requireCurrent();
                if (!completed.ready()) {
                    StringBuilder text = new StringBuilder(completed.status.name());
                    for (Issue issue : completed.issues) text.append('\n').append(issue.message);
                    status.setText(text);
                    result = null;
                    return;
                }
                Project proposal = source.copy();
                completed.applyTo(proposal);
                host.preview(proposal);
                previewed = true;
                result = completed;
                dialog.getButton(-3).setEnabled(true);
                status.setText(
                        t("Checked preview · ", "Перевірений перегляд · ")
                                + completed.addedTracks().size()
                                + t(" new · ", " нових · ")
                                + completed.replacementTracks().size()
                                + t(
                                        " displaced tracks. Apply saves one undoable edit.",
                                        " відтиснутих доріжок. Збереження створює одну зворотну"
                                            + " зміну."));
            } catch (Exception error) {
                host.error(error);
            }
        }

        void failed(long ticket, Exception error) {
            if (!live(ticket)) return;
            cancel = null;
            setBusy(false);
            host.error(error);
        }
    }
}
