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

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Native pair-policy, four-terminal routing and measured tuning dialogs. All numerical work belongs
 * to the host's bounded worker. A dialog generation, revision and exact source comparison protect
 * every preview and commit; no dialog can independently publish one differential polarity.
 */
public final class DifferentialRoutingController implements AutoCloseable {
    public interface Host {
        Project project();

        long revision();

        /** Runs off-main; callbacks and cancellation action run on the UI thread. */
        Runnable analyze(
                Supplier<Outcome> work, Consumer<Outcome> completed, Consumer<Exception> failed);

        /** Null restores the current document after a transient checked proposal. */
        void preview(Project proposal);

        /** Applies one editor transaction, rechecking revision and exact source before mutation. */
        boolean apply(String label, long revision, Project source, Consumer<Project> mutation);

        void error(Exception error);
    }

    /**
     * Detached, non-partial worker result. Applying measurement-only or rejected work is forbidden.
     */
    public static final class Outcome {
        public final List<TrackLengths.Measurement> measurements;
        private final Project source;
        private final CopperEditResult copper;
        private final Consumer<Project> policy;
        private final String note;

        private Outcome(
                Project source,
                CopperEditResult copper,
                Consumer<Project> policy,
                List<TrackLengths.Measurement> measurements,
                String note) {
            this.source = source;
            this.copper = copper;
            this.policy = policy;
            this.measurements = Collections.unmodifiableList(new ArrayList<>(measurements));
            this.note = note;
        }

        public boolean ready() {
            return copper != null ? copper.ready() : policy != null;
        }

        public void applyTo(Project p) {
            if (!ready()) throw new IllegalStateException("This result cannot be applied");
            if (!ProjectContent.matches(source, p))
                throw new IllegalArgumentException("Preview is stale; calculate again");
            if (copper != null) copper.applyTo(p);
            else policy.accept(p);
        }

        private Project proposal() {
            Project p = source.copy();
            applyTo(p);
            return p;
        }
    }

    private static final int MAX_OPTIONS = 512;
    private final Activity activity;
    private final Host host;
    private final List<AlertDialog> dialogs = new ArrayList<>();
    private final Map<AlertDialog, Runnable> dialogCleanup = new HashMap<>();
    private boolean closed;

    public DifferentialRoutingController(Activity activity, Host host) {
        this.activity = Objects.requireNonNull(activity);
        this.host = Objects.requireNonNull(host);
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

    /** Manager entry point for the Design menu; existing pair records retain stable identities. */
    public void show() {
        Project p = host.project();
        List<String> labels = new ArrayList<>();
        labels.add(t("New differential pair", "Нова диференціальна пара"));
        for (DifferentialPair d : p.differentialPairs)
            labels.add(d.name + " · " + d.positiveNet + " / " + d.negativeNet);
        AlertDialog dialog =
                new AlertDialog.Builder(activity)
                        .setTitle(t("Differential pairs", "Диференціальні пари"))
                        .setItems(
                                labels.toArray(new String[0]),
                                (ignored, index) -> {
                                    try {
                                        if (index == 0) showPolicy(null);
                                        else pairActions(p.differentialPairs.get(index - 1).id);
                                    } catch (Exception e) {
                                        host.error(e);
                                    }
                                })
                        .setNegativeButton(t("Close", "Закрити"), null)
                        .create();
        track(dialog, null);
    }

    private void pairActions(String id) {
        DifferentialPair d = pair(host.project(), id);
        String[] labels = {
            t("Edit full pair policy", "Змінити всі правила пари"),
            t("Route four terminals", "З'єднати чотири контакти"),
            t("Tune a coupled span", "Підібрати довжину пари"),
            t("Remove pair policy; keep copper", "Видалити правила; зберегти мідь")
        };
        AlertDialog dialog =
                new AlertDialog.Builder(activity)
                        .setTitle(d.name)
                        .setItems(
                                labels,
                                (ignored, index) -> {
                                    try {
                                        if (index == 0) showPolicy(id);
                                        else if (index == 1) showRoute(id);
                                        else if (index == 2) chooseCoupled(id);
                                        else removePolicy(id);
                                    } catch (Exception e) {
                                        host.error(e);
                                    }
                                })
                        .setNegativeButton(t("Close", "Закрити"), null)
                        .create();
        track(dialog, null);
    }

    /** All authored scalars are editable; a zero target explicitly disables target enforcement. */
    public void showPolicy(String pairId) {
        Project source = host.project();
        DifferentialPair d = pairId == null ? new DifferentialPair() : pair(source, pairId);
        if (pairId == null) {
            d.name = "";
            d.positiveNet = "";
            d.negativeNet = "";
        }
        LinearLayout form = Ui.column(activity);
        info(
                form,
                t(
                        "Use the exact logical net names. Target 0 disables the target. Copper"
                            + " stays fabrication-gated until its pair gap, skew and full lengths"
                            + " satisfy this policy.",
                        "Укажіть точні імена мереж. Ціль 0 вимикає цільову довжину. Виготовлення"
                            + " доступне лише після відповідності міді зазору, перекосу та повній"
                            + " довжині."));
        EditText name = input(form, d.name, t("Pair name", "Назва пари"), 128);
        EditText positive = input(form, d.positiveNet, t("Positive net", "Позитивна мережа"), 128);
        EditText negative = input(form, d.negativeNet, t("Negative net", "Негативна мережа"), 128);
        EditText width = number(form, d.width, t("Pair width (mm)", "Ширина пари (мм)"));
        EditText gap = number(form, d.gap, t("Coupled gap (mm)", "Зазор пари (мм)"));
        EditText gapTolerance =
                number(form, d.gapTolerance, t("Gap tolerance (mm)", "Допуск зазору (мм)"));
        EditText skew =
                number(
                        form,
                        d.skewTolerance,
                        t("Maximum full-path skew (mm)", "Максимальний перекіс (мм)"));
        EditText target =
                number(
                        form,
                        d.targetLength,
                        t("Target length; 0 disables (mm)", "Цільова довжина; 0 вимикає (мм)"));
        EditText tolerance =
                number(form, d.lengthTolerance, t("Length tolerance (mm)", "Допуск довжини (мм)"));
        EditText fanout =
                number(
                        form,
                        d.maxFanoutLength,
                        t(
                                "Maximum total terminal fanout (mm)",
                                "Максимальна сумарна довжина відводів (мм)"));
        Draft draft =
                dialog(
                        form,
                        source,
                        t("Pair policy", "Правила пари"),
                        t("Preview policy", "Переглянути правила"));
        draft.watch(
                name,
                positive,
                negative,
                width,
                gap,
                gapTolerance,
                skew,
                target,
                tolerance,
                fanout);
        draft.preview =
                () -> {
                    DifferentialPair authored = d.copy();
                    authored.name = text(name);
                    authored.positiveNet = text(positive);
                    authored.negativeNet = text(negative);
                    authored.width = value(width);
                    authored.gap = value(gap);
                    authored.gapTolerance = value(gapTolerance);
                    authored.skewTolerance = value(skew);
                    authored.targetLength = value(target);
                    authored.lengthTolerance = value(tolerance);
                    authored.maxFanoutLength = value(fanout);
                    draft.begin(
                            () ->
                                    policy(
                                            source,
                                            p -> {
                                                if (pairId == null)
                                                    p.differentialPairs.add(authored.copy());
                                                else {
                                                    int index = pairIndex(p, pairId);
                                                    p.differentialPairs.set(index, authored.copy());
                                                }
                                            }));
                };
        draft.show();
    }

    private void removePolicy(String id) {
        Project source = host.project();
        DifferentialPair d = pair(source, id);
        LinearLayout form = Ui.column(activity);
        info(
                form,
                t(
                                "This removes the authored policy and coupled/fanout declarations"
                                        + " for ",
                                "Буде видалено правила й опис зв'язаних ділянок пари ")
                        + d.name
                        + t(
                                ". Existing physical tracks and connections stay in place as"
                                        + " ordinary copper.",
                                ". Фізичні доріжки та з'єднання залишаться як звичайна мідь."));
        Draft draft =
                dialog(
                        form,
                        source,
                        t("Remove pair policy", "Видалити правила пари"),
                        t("Preview removal", "Переглянути видалення"));
        draft.preview =
                () ->
                        draft.begin(
                                () ->
                                        policy(
                                                source,
                                                p -> {
                                                    p.differentialPairs.remove(pairIndex(p, id));
                                                    p.coupledRoutes.removeIf(
                                                            c -> c.pairId.equals(id));
                                                }));
        draft.show();
    }

    /** Actual joint four-pad intent; optional authored coordinates select one shared spine. */
    public void showRoute(String pairId) {
        Project source = host.project();
        DifferentialPair d = pair(source, pairId);
        LinearLayout form = Ui.column(activity);
        info(form, d.name + " · " + d.positiveNet + " / " + d.negativeNet);
        info(
                form,
                t(
                        "Both polarities are previewed and saved together. One copper layer; no"
                                + " pair shove or via synthesis. Terminal fanouts are measured"
                                + " separately from the coupled spine.",
                        "Обидві полярності переглядаються й зберігаються разом. Один шар міді;"
                                + " відтискання та автоматичних переходів немає. Довжина відводів"
                                + " рахується окремо."));
        List<Integer> layers = Layers.of(source).physicalOrder;
        Spinner layer = choice(form, t("Copper layer", "Шар міді"), layerLabels(layers));
        Spinner
                ps =
                        choice(
                                form,
                                t("Positive start terminal", "Позитивний початковий контакт"),
                                ""),
                pe = choice(form, t("Positive end terminal", "Позитивний кінцевий контакт"), ""),
                ns =
                        choice(
                                form,
                                t("Negative start terminal", "Негативний початковий контакт"),
                                ""),
                ne = choice(form, t("Negative end terminal", "Негативний кінцевий контакт"), "");
        Spinner posture = angles(form), elbow = elbows(form), side = sides(form);
        Spinner mode =
                choice(
                        form,
                        t("Shared spine", "Спільна вісь"),
                        t("Direct endpoint intent", "Безпосередньо за контактами"),
                        t("Authored coordinates", "Власні координати"));
        EditText spine =
                input(form, "", t("Spine x,y; x,y; … (mm)", "Вісь x,y; x,y; … (мм)"), 8192);
        List<Endpoint> positive = new ArrayList<>(), negative = new ArrayList<>();
        Draft draft =
                dialog(
                        form,
                        source,
                        t("Route differential pair", "Розвести диференціальну пару"),
                        t("Preview pair route", "Переглянути трасу пари"));
        Runnable rebuild =
                () -> {
                    try {
                        int selectedLayer = layers.get(layer.getSelectedItemPosition());
                        positive.clear();
                        positive.addAll(endpoints(source, d.positiveNet, selectedLayer, false));
                        negative.clear();
                        negative.addAll(endpoints(source, d.negativeNet, selectedLayer, false));
                        setChoices(ps, labels(positive));
                        setChoices(pe, labels(positive));
                        setChoices(ns, labels(negative));
                        setChoices(ne, labels(negative));
                        pe.setSelection(Math.min(1, Math.max(0, positive.size() - 1)));
                        ne.setSelection(Math.min(1, Math.max(0, negative.size() - 1)));
                    } catch (Exception e) {
                        positive.clear();
                        negative.clear();
                        host.error(e);
                    }
                };
        rebuild.run();
        draft.watch(ps, pe, ns, ne, posture, elbow, side, mode, spine);
        draft.controls.add(layer);
        listen(
                layer,
                () -> {
                    draft.invalidate();
                    rebuild.run();
                });
        draft.preview =
                () -> {
                    Endpoint a = selected(positive, ps),
                            b = selected(positive, pe),
                            c = selected(negative, ns),
                            e = selected(negative, ne);
                    int selectedLayer = layers.get(layer.getSelectedItemPosition());
                    RoutingRequest.Posture postureValue = posture(posture);
                    RoutingRequest.Elbow elbowValue =
                            elbow.getSelectedItemPosition() == 0
                                    ? RoutingRequest.Elbow.FIRST
                                    : RoutingRequest.Elbow.LAST;
                    boolean normal = side.getSelectedItemPosition() == 0;
                    List<Point> points =
                            mode.getSelectedItemPosition() == 1 ? points(text(spine)) : null;
                    draft.begin(
                            () -> {
                                String ak = a.key(source, selectedLayer),
                                        bk = b.key(source, selectedLayer),
                                        ck = c.key(source, selectedLayer),
                                        ek = e.key(source, selectedLayer);
                                CopperEditResult result =
                                        points == null
                                                ? CoupledRouter.direct(
                                                        source,
                                                        pairId,
                                                        selectedLayer,
                                                        ak,
                                                        bk,
                                                        ck,
                                                        ek,
                                                        postureValue,
                                                        elbowValue,
                                                        normal)
                                                : CoupledRouter.route(
                                                        source,
                                                        new PairRoutingRequest(
                                                                pairId,
                                                                selectedLayer,
                                                                points,
                                                                ak,
                                                                bk,
                                                                ck,
                                                                ek,
                                                                postureValue,
                                                                elbowValue,
                                                                normal));
                                return copper(source, result);
                            });
                };
        draft.show();
    }

    private void chooseCoupled(String pairId) {
        Project p = host.project();
        List<CoupledRoute> routes = new ArrayList<>();
        for (CoupledRoute c : p.coupledRoutes) if (c.pairId.equals(pairId)) routes.add(c);
        if (routes.isEmpty())
            throw new IllegalArgumentException(
                    t("Route the pair before tuning a coupled span", "Спочатку розведіть пару"));
        String[] labels = new String[routes.size()];
        for (int i = 0; i < labels.length; i++)
            labels[i] =
                    t("Coupled span ", "Зв'язана ділянка ")
                            + (i + 1)
                            + " · "
                            + Layers.nativeName(track(p, routes.get(i).positiveTrack).layer);
        AlertDialog dialog =
                new AlertDialog.Builder(activity)
                        .setTitle(t("Choose coupled span", "Виберіть зв'язану ділянку"))
                        .setItems(
                                labels,
                                (ignored, index) -> {
                                    try {
                                        showPairTune(routes.get(index).id);
                                    } catch (Exception e) {
                                        host.error(e);
                                    }
                                })
                        .setNegativeButton(t("Cancel", "Скасувати"), null)
                        .create();
        track(dialog, null);
    }

    public void showPairTune(String routeId) {
        Project source = host.project();
        CoupledRoute route = null;
        for (CoupledRoute c : source.coupledRoutes) if (c.id.equals(routeId)) route = c;
        if (route == null)
            throw new IllegalArgumentException(
                    t("Missing coupled span", "Зв'язана ділянка відсутня"));
        DifferentialPair d = pair(source, route.pairId);
        int layer = track(source, route.positiveTrack).layer;
        LinearLayout form = Ui.column(activity);
        info(
                form,
                t(
                        "Joint tuning requires one straight coupled span and centred, unambiguous"
                                + " complete paths. Both polarities must reach the target; existing"
                                + " fanouts, clearance and connections are preserved.",
                        "Для спільного підбору потрібна пряма зв'язана ділянка й однозначні повні"
                                + " траси. Обидві полярності мають досягти цілі зі збереженням"
                                + " відводів, зазорів і з'єднань."));
        List<Endpoint> positive = endpoints(source, d.positiveNet, layer, false),
                negative = endpoints(source, d.negativeNet, layer, false);
        Spinner
                ps =
                        choice(
                                form,
                                t("Positive start terminal", "Позитивний початковий контакт"),
                                labels(positive)),
                pe =
                        choice(
                                form,
                                t("Positive end terminal", "Позитивний кінцевий контакт"),
                                labels(positive)),
                ns =
                        choice(
                                form,
                                t("Negative start terminal", "Негативний початковий контакт"),
                                labels(negative)),
                ne =
                        choice(
                                form,
                                t("Negative end terminal", "Негативний кінцевий контакт"),
                                labels(negative));
        pe.setSelection(Math.min(1, Math.max(0, positive.size() - 1)));
        ne.setSelection(Math.min(1, Math.max(0, negative.size() - 1)));
        EditText target =
                input(
                        form,
                        d.targetLength > 0 ? Double.toString(d.targetLength) : "",
                        t("Target full-path length (mm)", "Цільова повна довжина (мм)"),
                        32);
        EditText
                tolerance =
                        number(
                                form,
                                d.lengthTolerance,
                                t("Target tolerance (mm)", "Допуск цілі (мм)")),
                amplitude =
                        number(
                                form,
                                5,
                                t("Maximum bump amplitude (mm)", "Максимальна амплітуда (мм)"));
        Spinner posture = angles(form), side = sides(form);
        Draft draft =
                dialog(
                        form,
                        source,
                        t("Tune differential pair", "Підібрати довжину пари"),
                        t("Preview pair tuning", "Переглянути підбір пари"));
        draft.watch(ps, pe, ns, ne, target, tolerance, amplitude, posture, side);
        draft.preview =
                () -> {
                    Endpoint a = selected(positive, ps),
                            b = selected(positive, pe),
                            c = selected(negative, ns),
                            e = selected(negative, ne);
                    double goal = value(target), tol = value(tolerance), max = value(amplitude);
                    RoutingRequest.Posture postureValue = posture(posture);
                    boolean normal = side.getSelectedItemPosition() == 0;
                    draft.begin(
                            () ->
                                    copper(
                                            source,
                                            LengthTuner.tunePair(
                                                    source,
                                                    routeId,
                                                    a.key(source, layer),
                                                    b.key(source, layer),
                                                    c.key(source, layer),
                                                    e.key(source, layer),
                                                    goal,
                                                    tol,
                                                    max,
                                                    postureValue,
                                                    normal)));
                };
        draft.show();
    }

    public void showLengths() {
        Project source = host.project();
        if (source.tracks.isEmpty())
            throw new IllegalArgumentException(
                    t("No tracks to measure or tune", "Немає доріжок для вимірювання"));
        if (source.tracks.size() > MAX_OPTIONS)
            throw new IllegalArgumentException(
                    t(
                            "Select a track on the board; the list is limited to 512 tracks",
                            "Виберіть доріжку на платі; список обмежено 512 доріжками"));
        String[] labels = new String[source.tracks.size()];
        for (int i = 0; i < labels.length; i++) {
            Track track = source.tracks.get(i);
            labels[i] = track.net + " · " + Layers.nativeName(track.layer) + " · " + (i + 1);
        }
        AlertDialog dialog =
                new AlertDialog.Builder(activity)
                        .setTitle(t("Track lengths and tuning", "Довжини та підбір доріжок"))
                        .setItems(
                                labels,
                                (ignored, index) -> {
                                    try {
                                        showLength(source.tracks.get(index).id);
                                    } catch (Exception e) {
                                        host.error(e);
                                    }
                                })
                        .setNegativeButton(t("Cancel", "Скасувати"), null)
                        .create();
        track(dialog, null);
    }

    /** Reachable from a selected track too, avoiding any broad catalog limit on dense boards. */
    public void showLength(String trackId) {
        Project source = host.project();
        Track chosen = track(source, trackId);
        LinearLayout form = Ui.column(activity);
        info(form, chosen.net + " · " + Layers.nativeName(chosen.layer));
        info(
                form,
                t(
                        "Measures the complete unique centreline path, including used copper-centre"
                            + " via height. Branches, copper shortcuts and poured same-net paths"
                            + " are explicitly unsupported. Coupled segments require joint pair"
                            + " tuning.",
                        "Вимірюється повна однозначна вісь траси з висотою переходів між центрами"
                            + " міді. Розгалуження, скорочення через мідь і заливка цієї мережі не"
                            + " підтримуються. Зв'язані ділянки налаштовуються спільно."));
        List<Endpoint> ends = endpoints(source, chosen.net, null, true);
        Spinner
                start =
                        choice(
                                form,
                                t("Length start terminal", "Початковий контакт довжини"),
                                labels(ends)),
                end =
                        choice(
                                form,
                                t("Length end terminal", "Кінцевий контакт довжини"),
                                labels(ends));
        end.setSelection(Math.min(1, Math.max(0, ends.size() - 1)));
        Spinner mode =
                choice(
                        form,
                        t("Length operation", "Операція з довжиною"),
                        t("Measure unique path", "Виміряти однозначну трасу"),
                        t("Tune selected segment", "Підібрати вибрану ділянку"));
        String[] segments = new String[chosen.points.size() - 1];
        if (segments.length > MAX_OPTIONS)
            throw new IllegalArgumentException(
                    t(
                            "The segment list is limited to 512; split this track for editing",
                            "Список обмежено 512 ділянками; розділіть доріжку для редагування"));
        for (int i = 0; i < segments.length; i++)
            segments[i] =
                    (i + 1)
                            + " · "
                            + String.format(
                                    Locale.ROOT,
                                    "%.6f mm",
                                    chosen.points.get(i).distance(chosen.points.get(i + 1)));
        Spinner segment =
                choice(form, t("Selected straight segment", "Вибрана пряма ділянка"), segments);
        EditText
                target =
                        input(
                                form,
                                "",
                                t("Target full-path length (mm)", "Цільова повна довжина (мм)"),
                                32),
                tolerance = number(form, .01, t("Target tolerance (mm)", "Допуск цілі (мм)")),
                amplitude =
                        number(
                                form,
                                5,
                                t("Maximum bump amplitude (mm)", "Максимальна амплітуда (мм)"));
        Spinner posture = angles(form), side = sides(form);
        Draft draft =
                dialog(
                        form,
                        source,
                        t("Measured track length", "Виміряна довжина доріжки"),
                        t("Measure / preview tuning", "Виміряти / переглянути підбір"));
        draft.watch(start, end, mode, segment, target, tolerance, amplitude, posture, side);
        draft.preview =
                () -> {
                    Endpoint a = selected(ends, start), b = selected(ends, end);
                    boolean tune = mode.getSelectedItemPosition() == 1;
                    double goal = tune ? value(target) : 0,
                            tol = tune ? value(tolerance) : 0,
                            max = tune ? value(amplitude) : 0;
                    int selectedSegment = segment.getSelectedItemPosition();
                    RoutingRequest.Posture postureValue = posture(posture);
                    boolean normal = side.getSelectedItemPosition() == 0;
                    draft.begin(
                            () -> {
                                String ak = a.key(source, a.layer), bk = b.key(source, b.layer);
                                if (tune)
                                    return copper(
                                            source,
                                            LengthTuner.tune(
                                                    source,
                                                    new LengthTuningRequest(
                                                            trackId,
                                                            selectedSegment,
                                                            ak,
                                                            bk,
                                                            goal,
                                                            tol,
                                                            max,
                                                            postureValue,
                                                            normal)));
                                TrackLengths.Measurement m =
                                        TrackLengths.measure(
                                                source, ak, bk, ZoneFiller.fill(source));
                                return new Outcome(
                                        source, null, null, Collections.singletonList(m), "");
                            });
                };
        draft.show();
    }

    private static Outcome copper(Project source, CopperEditResult result) {
        return new Outcome(source, result, null, result.lengths, "");
    }

    private Outcome policy(Project source, Consumer<Project> mutation) {
        if (ProjectContent.estimatedHeapBytes(source) > 32L * 1024 * 1024)
            throw new IllegalArgumentException(
                    t(
                            "Policy source exceeds the 32 MiB budget",
                            "Проєкт правил перевищує ліміт 32 МіБ"));
        Project candidate = source.copy();
        mutation.accept(candidate);
        ProjectValidator.validate(candidate);
        Connectivity.rebuild(candidate);
        ProjectValidator.validate(candidate);
        List<DifferentialPair> pairs = new ArrayList<>();
        for (DifferentialPair d : candidate.differentialPairs) pairs.add(d.copy());
        List<CoupledRoute> routes = new ArrayList<>();
        for (CoupledRoute c : candidate.coupledRoutes) routes.add(c.copy());
        StringBuilder note = new StringBuilder();
        int shown = 0;
        for (Issue issue : RulesChecker.check(candidate))
            if (issue.isError()) {
                if (shown++ < 5) note.append('\n').append(issue.message);
            }
        if (shown > 5)
            note.append('\n').append(shown - 5).append(" additional current-copper errors");
        return new Outcome(
                source,
                null,
                p -> {
                    p.differentialPairs.clear();
                    for (DifferentialPair d : pairs) p.differentialPairs.add(d.copy());
                    p.coupledRoutes.clear();
                    for (CoupledRoute c : routes) p.coupledRoutes.add(c.copy());
                },
                Collections.emptyList(),
                note.toString());
    }

    private String describe(Outcome result) {
        if (result.copper != null && !result.copper.ready()) {
            StringBuilder text = new StringBuilder(result.copper.status.name());
            for (Issue issue : result.copper.issues) text.append('\n').append(issue.message);
            return text.toString();
        }
        StringBuilder text =
                new StringBuilder(
                        result.policy != null
                                ? t(
                                        "Policy structure checked. Current-copper errors must be"
                                                + " resolved before fabrication.",
                                        "Структуру правил перевірено. Помилки поточної міді слід"
                                                + " усунути до виготовлення.")
                                : t(
                                        "Unique physical path measured",
                                        "Однозначну фізичну трасу виміряно"));
        for (TrackLengths.Measurement m : result.measurements)
            text.append('\n')
                    .append(m.net)
                    .append(String.format(Locale.ROOT, " · %.6f mm", m.length))
                    .append(t(" total; ", " загалом; "))
                    .append(String.format(Locale.ROOT, "%.6f", m.planarLength))
                    .append(t(" planar + ", " на площині + "))
                    .append(String.format(Locale.ROOT, "%.6f", m.viaLength))
                    .append(t(" via mm", " переходи, мм"));
        if (result.measurements.size() == 2)
            text.append('\n')
                    .append(t("Full-path skew: ", "Перекіс повної траси: "))
                    .append(
                            String.format(
                                    Locale.ROOT,
                                    "%.6f mm",
                                    Math.abs(
                                            result.measurements.get(0).length
                                                    - result.measurements.get(1).length)));
        if (result.copper != null && result.copper.coupling != null) {
            PairGeometry.Coupling c = result.copper.coupling;
            text.append('\n')
                    .append(t("Coupled P/N: ", "Зв'язана ділянка P/N: "))
                    .append(
                            String.format(
                                    Locale.ROOT,
                                    "%.6f / %.6f mm",
                                    c.positiveCoupled,
                                    c.negativeCoupled));
            text.append('\n')
                    .append(t("Terminal fanout P/N: ", "Відводи P/N: "))
                    .append(
                            String.format(
                                    Locale.ROOT,
                                    "%.6f / %.6f mm",
                                    c.positiveFanout,
                                    c.negativeFanout));
        }
        return text.append(
                        result.note.replace(
                                " additional current-copper errors",
                                t(
                                        " additional current-copper errors",
                                        " додаткових помилок поточної міді")))
                .toString();
    }

    private Draft dialog(LinearLayout form, Project source, String title, String previewLabel) {
        TextView status =
                Ui.text(
                        activity,
                        t(
                                "Choose options, then calculate the preview.",
                                "Виберіть параметри й обчисліть перегляд."),
                        14,
                        Ui.TEXT);
        status.setContentDescription(t("Pair and length result", "Результат пари та довжини"));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        form.addView(status);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(form);
        LinearLayout content = Ui.column(activity);
        content.setBackgroundColor(activity.getColor(com.ccs.pcbcreator.R.color.dialog));
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout actions = Ui.column(activity);
        android.widget.Button preview = Ui.button(activity, previewLabel, () -> {});
        android.widget.Button apply =
                Ui.button(activity, t("Apply checked edit", "Зберегти перевірену зміну"), () -> {});
        android.widget.Button cancel = Ui.button(activity, t("Cancel", "Скасувати"), () -> {});
        for (android.widget.Button button : new android.widget.Button[] {preview, apply, cancel}) {
            button.setSingleLine(false);
            button.setMaxLines(3);
            button.setEllipsize(null);
            actions.addView(button, new LinearLayout.LayoutParams(-1, -2));
        }
        ScrollView actionScroll = new ScrollView(activity);
        actionScroll.setFillViewport(false);
        actionScroll.addView(actions);
        content.addView(actionScroll, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog dialog =
                new AlertDialog.Builder(activity).setTitle(title).setView(content).create();
        return new Draft(
                dialog,
                source,
                host.revision(),
                title,
                status,
                content,
                actions,
                actionScroll,
                preview,
                apply,
                cancel);
    }

    private final class Draft {
        final AlertDialog dialog;
        final Project source;
        final long revision;
        final String title;
        final TextView status;
        final List<View> controls = new ArrayList<>();
        long generation;
        boolean busy, dismissed, previewed;
        Runnable cancellation, preview;
        Outcome result;

        final LinearLayout content, actions;
        final ScrollView actionScroll;
        final android.widget.Button previewButton, applyButton, cancelButton;
        final android.view.ViewTreeObserver.OnGlobalLayoutListener sizing = this::sizeContent;
        int sizedHeight = -1, sizedFooter = -1;

        Draft(
                AlertDialog dialog,
                Project source,
                long revision,
                String title,
                TextView status,
                LinearLayout content,
                LinearLayout actions,
                ScrollView actionScroll,
                android.widget.Button preview,
                android.widget.Button apply,
                android.widget.Button cancel) {
            this.dialog = dialog;
            this.source = source;
            this.revision = revision;
            this.title = title;
            this.status = status;
            this.content = content;
            this.actions = actions;
            this.actionScroll = actionScroll;
            previewButton = preview;
            applyButton = apply;
            cancelButton = cancel;
        }

        /**
         * Own content sizing follows visible chrome/IME, while either scroll area remains
         * reachable.
         */
        void sizeContent() {
            if (!dialog.isShowing()) return;
            android.graphics.Rect visible = new android.graphics.Rect();
            dialog.getWindow().getDecorView().getWindowVisibleDisplayFrame(visible);
            int usable = visible.height();
            if (usable <= 0) usable = activity.getResources().getDisplayMetrics().heightPixels;
            int width = content.getWidth();
            if (width <= 0) width = Math.max(1, visible.width() - Ui.dp(activity, 48));
            View decor = dialog.getWindow().getDecorView();
            int chrome =
                    decor.getHeight() > 0 && content.getHeight() > 0
                            ? Math.max(0, decor.getHeight() - content.getHeight())
                            : Ui.dp(activity, 96);
            int height = Math.max(Ui.dp(activity, 48), usable - chrome - Ui.dp(activity, 32));
            actions.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int footer =
                    Math.min(
                            actions.getMeasuredHeight(),
                            Math.max(Ui.dp(activity, 48), height - Ui.dp(activity, 64)));
            if (height == sizedHeight && footer == sizedFooter) return;
            sizedHeight = height;
            sizedFooter = footer;
            android.view.ViewGroup.LayoutParams size = content.getLayoutParams();
            if (size != null) {
                size.height = height;
                content.setLayoutParams(size);
            }
            actionScroll.setLayoutParams(new LinearLayout.LayoutParams(-1, footer));
        }

        void requireCurrent() {
            if (closed
                    || dismissed
                    || !dialog.isShowing()
                    || revision != host.revision()
                    || !ProjectContent.matches(source, host.project())) {
                invalidate();
                throw new IllegalArgumentException(
                        t(
                                "Design changed; reopen this operation",
                                "Проєкт змінився; відкрийте операцію знову"));
            }
        }

        void invalidate() {
            if (dismissed) return;
            generation++;
            result = null;
            if (cancellation != null) cancellation.run();
            cancellation = null;
            setBusy(false);
            applyButton.setEnabled(false);
            if (previewed) {
                previewed = false;
                host.preview(null);
            }
            status.setText(
                    t("Options changed; calculate again.", "Параметри змінено; обчисліть знову."));
        }

        void watch(View... views) {
            for (View view : views) {
                controls.add(view);
                if (view instanceof EditText)
                    ((EditText) view)
                            .addTextChangedListener(
                                    new TextWatcher() {
                                        public void beforeTextChanged(
                                                CharSequence s, int start, int count, int after) {}

                                        public void onTextChanged(
                                                CharSequence s, int start, int before, int count) {
                                            invalidate();
                                        }

                                        public void afterTextChanged(Editable s) {}
                                    });
                else if (view instanceof Spinner) listen((Spinner) view, this::invalidate);
            }
        }

        void setBusy(boolean value) {
            busy = value;
            for (View control : controls) control.setEnabled(!value);
            previewButton.setEnabled(!value);
        }

        void begin(Supplier<Outcome> work) {
            requireCurrent();
            invalidate();
            long ticket = generation;
            setBusy(true);
            status.setText(
                    t(
                            "Checking geometry and complete connections…",
                            "Перевірка геометрії та повних з'єднань…"));
            Runnable cancel =
                    host.analyze(
                            work,
                            outcome -> completed(ticket, outcome),
                            error -> failed(ticket, error));
            if (busy && generation == ticket && !dismissed) cancellation = cancel;
        }

        boolean live(long ticket) {
            return !closed && !dismissed && dialog.isShowing() && generation == ticket;
        }

        void completed(long ticket, Outcome outcome) {
            if (!live(ticket)) return;
            cancellation = null;
            setBusy(false);
            try {
                requireCurrent();
                result = outcome;
                status.setText(describe(outcome));
                if (outcome.ready()) {
                    host.preview(outcome.proposal());
                    previewed = true;
                    applyButton.setEnabled(true);
                }
            } catch (Exception e) {
                result = null;
                applyButton.setEnabled(false);
                host.error(e);
            }
        }

        void failed(long ticket, Exception error) {
            if (!live(ticket)) return;
            cancellation = null;
            setBusy(false);
            result = null;
            applyButton.setEnabled(false);
            status.setText(error.getMessage());
            host.error(error);
        }

        void show() {
            dialog.setOnShowListener(
                    ignored -> {
                        dialog.getWindow()
                                .setSoftInputMode(
                                        android.view.WindowManager.LayoutParams
                                                .SOFT_INPUT_ADJUST_RESIZE);
                        dialog.getWindow()
                                .getDecorView()
                                .getViewTreeObserver()
                                .addOnGlobalLayoutListener(sizing);
                        applyButton.setEnabled(false);
                        previewButton.setOnClickListener(
                                view -> {
                                    if (busy) return;
                                    try {
                                        requireCurrent();
                                        preview.run();
                                    } catch (Exception e) {
                                        setBusy(false);
                                        status.setText(e.getMessage());
                                        host.error(e);
                                    }
                                });
                        applyButton.setOnClickListener(
                                view -> {
                                    try {
                                        requireCurrent();
                                        if (result != null
                                                && result.ready()
                                                && !busy
                                                && host.apply(
                                                        title, revision, source, result::applyTo))
                                            dialog.dismiss();
                                    } catch (Exception e) {
                                        host.error(e);
                                    }
                                });
                        cancelButton.setOnClickListener(view -> dialog.dismiss());
                        sizeContent();
                    });
            track(
                    dialog,
                    () -> {
                        dialog.getWindow()
                                .getDecorView()
                                .getViewTreeObserver()
                                .removeOnGlobalLayoutListener(sizing);
                        dismissed = true;
                        generation++;
                        if (cancellation != null) cancellation.run();
                        cancellation = null;
                        host.preview(null);
                    });
        }
    }

    private void track(AlertDialog dialog, Runnable dismissed) {
        if (closed) throw new IllegalStateException("Controller is closed");
        dialogs.add(dialog);
        dialogCleanup.put(dialog, dismissed);
        dialog.setOnDismissListener(ignored -> dispose(dialog));
        dialog.show();
    }

    /** OnDismiss can be queued by the platform; owned teardown must run before close returns. */
    private void dispose(AlertDialog dialog) {
        if (!dialogs.remove(dialog)) return;
        Runnable cleanup = dialogCleanup.remove(dialog);
        if (cleanup != null) cleanup.run();
    }

    public void close() {
        closed = true;
        for (AlertDialog dialog : new ArrayList<>(dialogs)) {
            dispose(dialog);
            dialog.dismiss();
        }
    }

    private DifferentialPair pair(Project p, String id) {
        return p.differentialPairs.get(pairIndex(p, id)).copy();
    }

    private int pairIndex(Project p, String id) {
        for (int i = 0; i < p.differentialPairs.size(); i++)
            if (p.differentialPairs.get(i).id.equals(id)) return i;
        throw new IllegalArgumentException(
                t("Missing differential pair", "Диференціальна пара відсутня"));
    }

    private Track track(Project p, String id) {
        for (Track t : p.tracks) if (t.id.equals(id)) return t;
        throw new IllegalArgumentException(t("Missing selected track", "Вибрана доріжка відсутня"));
    }

    private void info(LinearLayout form, String text) {
        form.addView(Ui.text(activity, text, 14, Ui.MUTED));
    }

    private EditText input(LinearLayout form, String value, String hint, int max) {
        EditText input = Ui.input(activity, value, hint);
        input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(max)});
        input.setContentDescription(hint);
        form.addView(input);
        return input;
    }

    private EditText number(LinearLayout form, double value, String hint) {
        return input(form, Double.toString(value), hint, 32);
    }

    private static String text(EditText field) {
        return field.getText().toString().trim();
    }

    private double value(EditText field) {
        final double v;
        try {
            v = Double.parseDouble(text(field));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    t("Enter a valid number: ", "Укажіть коректне число: ") + field.getHint());
        }
        if (!Double.isFinite(v))
            throw new IllegalArgumentException(
                    t("Enter a finite number", "Укажіть скінченне число"));
        return v;
    }

    private Spinner choice(LinearLayout form, String label, String... values) {
        form.addView(Ui.text(activity, label, 14, Ui.TEXT));
        Spinner spinner = new Spinner(activity);
        spinner.setContentDescription(label);
        spinner.setMinimumHeight(Ui.dp(activity, 48));
        setChoices(spinner, values);
        form.addView(spinner);
        return spinner;
    }

    private void setChoices(Spinner spinner, String[] values) {
        ArrayAdapter<String> adapter =
                new ArrayAdapter<String>(
                        activity,
                        android.R.layout.simple_spinner_item,
                        values.length == 0
                                ? new String[] {
                                    t(
                                            "No matching physical terminals",
                                            "Немає відповідних фізичних контактів")
                                }
                                : values) {
                    private View wrap(View view) {
                        TextView text = (TextView) view;
                        text.setSingleLine(false);
                        text.setMaxLines(Integer.MAX_VALUE);
                        text.setEllipsize(null);
                        text.setMinimumHeight(Ui.dp(activity, 48));
                        return text;
                    }

                    @Override
                    public View getView(
                            int position, View recycled, android.view.ViewGroup parent) {
                        return wrap(super.getView(position, recycled, parent));
                    }

                    @Override
                    public View getDropDownView(
                            int position, View recycled, android.view.ViewGroup parent) {
                        return wrap(super.getDropDownView(position, recycled, parent));
                    }
                };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
    }

    private static void listen(Spinner spinner, Runnable changed) {
        spinner.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {
                    public void onItemSelected(
                            AdapterView<?> parent, View view, int position, long id) {
                        changed.run();
                    }

                    public void onNothingSelected(AdapterView<?> parent) {
                        changed.run();
                    }
                });
    }

    private Spinner angles(LinearLayout form) {
        return choice(form, t("Route angles", "Кути траси"), "45°", "90°");
    }

    private Spinner elbows(LinearLayout form) {
        return choice(
                form,
                t("Fanout elbow", "Поворот відводів"),
                t("First posture", "Перший варіант"),
                t("Opposite posture", "Протилежний варіант"));
    }

    private Spinner sides(LinearLayout form) {
        return choice(
                form,
                t("Swap sides", "Поміняти сторони"),
                t("Original side", "Початкова сторона"),
                t("Swapped side", "Поміняна сторона"));
    }

    private static RoutingRequest.Posture posture(Spinner spinner) {
        return spinner.getSelectedItemPosition() == 0
                ? RoutingRequest.Posture.FORTY_FIVE
                : RoutingRequest.Posture.NINETY;
    }

    private static String[] layerLabels(List<Integer> layers) {
        String[] labels = new String[layers.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = Layers.nativeName(layers.get(i));
        return labels;
    }

    private static String[] labels(List<Endpoint> ends) {
        String[] labels = new String[ends.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = ends.get(i).label;
        return labels;
    }

    private Endpoint selected(List<Endpoint> list, Spinner spinner) {
        int i = spinner.getSelectedItemPosition();
        if (i < 0 || i >= list.size())
            throw new IllegalArgumentException(
                    t(
                            "No matching physical endpoint on this layer",
                            "На цьому шарі немає відповідного фізичного контакту"));
        return list.get(i);
    }

    private List<Point> points(String text) {
        String[] rows = text.split("[;\\r\\n]+", -1);
        if (rows.length < 2 || rows.length > 256)
            throw new IllegalArgumentException(
                    t("Spine needs 2..256 x,y coordinates", "Вісь потребує 2..256 координат x,y"));
        List<Point> points = new ArrayList<>();
        for (String row : rows) {
            String[] xy = row.trim().split("\\s*,\\s*", -1);
            if (xy.length != 2)
                throw new IllegalArgumentException(
                        t(
                                "Use x,y; x,y coordinates in millimetres",
                                "Укажіть координати x,y; x,y у міліметрах"));
            final double x, y;
            try {
                x = Double.parseDouble(xy[0]);
                y = Double.parseDouble(xy[1]);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(
                        t(
                                "Enter valid x,y spine coordinates",
                                "Укажіть коректні координати осі x,y"));
            }
            if (!Double.isFinite(x) || !Double.isFinite(y))
                throw new IllegalArgumentException(
                        t(
                                "Spine coordinates must be finite",
                                "Координати осі мають бути скінченними"));
            points.add(new Point(x, y));
        }
        return points;
    }

    /**
     * Pad identity is resolved from number/centre/active conductivity only when computing intent.
     */
    private static final class Endpoint {
        final String component, pad, opaque, label;
        final Point centre;
        final int layer;

        Endpoint(
                String component,
                String pad,
                String opaque,
                String label,
                Point centre,
                int layer) {
            this.component = component;
            this.pad = pad;
            this.opaque = opaque;
            this.label = label;
            this.centre = centre;
            this.layer = layer;
        }

        String key(Project p, int layer) {
            return component == null
                    ? opaque
                    : Connectivity.terminalKeyForPad(p, component, pad, centre, layer);
        }
    }

    private List<Endpoint> endpoints(
            Project p, String net, Integer selectedLayer, boolean includeCopperEnds) {
        Map<String, Part> definitions = new HashMap<>();
        long physicalObjects = p.tracks.size() + p.vias.size();
        for (Component c : p.components) {
            Part definition = definitions.computeIfAbsent(c.libraryId, p::part);
            physicalObjects += definition.pads.size();
            if (physicalObjects > 50000)
                throw new IllegalArgumentException(
                        t(
                                "Physical routing exceeds the 50000 copper-object budget",
                                "Фізичне трасування перевищує ліміт 50000 об'єктів міді"));
        }
        List<Endpoint> ends = new ArrayList<>();
        for (Component c : p.components)
            for (Pad pad : definitions.get(c.libraryId).pads) {
                if (!net.equals(c.pinNets.get(pad.number))
                        || selectedLayer != null
                                && pad.drill <= 0
                                && selectedLayer != (c.bottom ? 1 : 0)) continue;
                Point centre = Geometry.padPosition(c, pad);
                String label =
                        c.reference
                                + "."
                                + pad.number
                                + String.format(
                                        Locale.ROOT, " · %.3f, %.3f mm · ", centre.x, centre.y)
                                + (pad.drill > 0
                                        ? t("all copper", "усі шари міді")
                                        : Layers.nativeName(c.bottom ? 1 : 0));
                ends.add(new Endpoint(c.id, pad.number, null, label, centre, c.bottom ? 1 : 0));
                if (ends.size() > MAX_OPTIONS)
                    throw new IllegalArgumentException(
                            t(
                                    "Physical terminal selector exceeds 512 options; choose a"
                                            + " smaller unbranched net",
                                    "Список фізичних контактів перевищує 512 варіантів; виберіть"
                                            + " меншу мережу без розгалужень"));
            }
        if (includeCopperEnds) {
            for (Via via : p.vias)
                if (net.equals(via.net)) {
                    if (ends.size() >= MAX_OPTIONS)
                        throw new IllegalArgumentException(
                                t(
                                        "Physical terminal selector exceeds 512 options",
                                        "Список фізичних контактів перевищує 512 варіантів"));
                    ends.add(
                            new Endpoint(
                                    null,
                                    null,
                                    Connectivity.viaTerminal(via.id),
                                    t("Through via", "Наскрізний перехід")
                                            + String.format(
                                                    Locale.ROOT, " · %.3f, %.3f mm", via.x, via.y),
                                    new Point(via.x, via.y),
                                    0));
                }
            for (Track track : p.tracks)
                if (net.equals(track.net))
                    for (boolean last : new boolean[] {false, true}) {
                        Point position = track.points.get(last ? track.points.size() - 1 : 0);
                        ends.add(
                                new Endpoint(
                                        null,
                                        null,
                                        Connectivity.trackTerminal(track.id, last),
                                        t("Track endpoint", "Кінець доріжки")
                                                + String.format(
                                                        Locale.ROOT,
                                                        " · %.3f, %.3f mm · ",
                                                        position.x,
                                                        position.y)
                                                + Layers.nativeName(track.layer),
                                        position,
                                        track.layer));
                        if (ends.size() > MAX_OPTIONS)
                            throw new IllegalArgumentException(
                                    t(
                                            "Physical terminal selector exceeds 512 options",
                                            "Список фізичних контактів перевищує 512 варіантів"));
                    }
        }
        return ends;
    }
}
