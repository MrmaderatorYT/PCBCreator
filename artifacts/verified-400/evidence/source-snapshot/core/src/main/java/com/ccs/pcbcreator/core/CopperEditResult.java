package com.ccs.pcbcreator.core;

import java.util.*;

/** One detached pair/tuning edit, including persisted coupling boundaries; no partial failures. */
public final class CopperEditResult {
    public final RoutingResult.Status status;
    public final List<Issue> issues;
    public final List<TrackLengths.Measurement> lengths;
    public final PairGeometry.Coupling coupling;
    private final Project source;
    private final List<Track> added, replaced;
    private final List<CoupledRoute> routes;

    CopperEditResult(
            RoutingResult.Status s,
            List<Issue> issues,
            Project source,
            List<Track> add,
            List<Track> replace,
            List<CoupledRoute> routes,
            List<TrackLengths.Measurement> lengths,
            PairGeometry.Coupling coupling) {
        status = s;
        this.issues = Collections.unmodifiableList(new ArrayList<>(issues));
        this.source = s == RoutingResult.Status.READY ? source : null;
        added = copy(add);
        replaced = copy(replace);
        this.routes = new ArrayList<>();
        for (CoupledRoute c : routes) this.routes.add(c.copy());
        this.lengths = Collections.unmodifiableList(new ArrayList<>(lengths));
        this.coupling = coupling;
    }

    private static List<Track> copy(List<Track> list) {
        List<Track> r = new ArrayList<>();
        for (Track t : list) r.add(t.copy());
        return r;
    }

    public boolean ready() {
        return status == RoutingResult.Status.READY;
    }

    public List<Track> addedTracks() {
        return Collections.unmodifiableList(copy(added));
    }

    public List<Track> replacementTracks() {
        return Collections.unmodifiableList(copy(replaced));
    }

    public List<CoupledRoute> coupledRoutes() {
        List<CoupledRoute> r = new ArrayList<>();
        for (CoupledRoute c : routes) r.add(c.copy());
        return Collections.unmodifiableList(r);
    }

    public void applyTo(Project p) {
        if (!ready())
            throw new IllegalStateException("Copper preview is not committable: " + status);
        if (!ProjectContent.same(source, p))
            throw new IllegalArgumentException("Copper preview is stale; recompute this revision");
        Map<String, Track> replace = new HashMap<>();
        for (Track t : replaced) replace.put(t.id, t);
        for (int i = 0; i < p.tracks.size(); i++) {
            Track t = replace.get(p.tracks.get(i).id);
            if (t != null) p.tracks.set(i, t.copy());
        }
        for (Track t : added) p.tracks.add(t.copy());
        p.coupledRoutes.clear();
        for (CoupledRoute c : routes) p.coupledRoutes.add(c.copy());
    }

    static CopperEditResult failure(RoutingResult.Status status, String message) {
        return new CopperEditResult(
                status,
                Collections.singletonList(
                        new Issue("ERROR", "COUPLED_" + status, message, "", 0, 0)),
                null,
                Collections.emptyList(),
                Collections.emptyList(),
                Collections.emptyList(),
                Collections.emptyList(),
                null);
    }

    static CopperEditResult rejected(Exception e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return failure(
                Thread.currentThread().isInterrupted()
                        ? RoutingResult.Status.CANCELLED
                        : m.contains("budget")
                                ? RoutingResult.Status.LIMIT
                                : RoutingResult.Status.UNSUPPORTED,
                m);
    }
}
