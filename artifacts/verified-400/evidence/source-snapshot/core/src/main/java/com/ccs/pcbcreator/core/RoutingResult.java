package com.ccs.pcbcreator.core;

import java.util.*;

/**
 * Detached complete routing transaction; a failed/cancelled result never contains a partial edit.
 */
public final class RoutingResult {
    public enum Status {
        READY,
        BLOCKED,
        UNSUPPORTED,
        CANCELLED,
        LIMIT,
        INVALID
    }

    public final Status status;
    public final List<Issue> issues;
    public final int exploredStates, geometryWork;
    private final Project source;
    private final List<Track> added, replaced;

    RoutingResult(
            Status status,
            List<Issue> issues,
            int states,
            int work,
            Project source,
            List<Track> added,
            List<Track> replaced) {
        this.status = status;
        this.issues = Collections.unmodifiableList(new ArrayList<>(issues));
        exploredStates = states;
        geometryWork = work;
        this.source = status == Status.READY ? source : null;
        this.added = copy(added);
        this.replaced = copy(replaced);
    }

    private static List<Track> copy(List<Track> tracks) {
        List<Track> result = new ArrayList<>();
        for (Track t : tracks) result.add(t.copy());
        return result;
    }

    /** Mutating returned geometry cannot alter the retained proof or its future application. */
    public List<Track> addedTracks() {
        return Collections.unmodifiableList(copy(added));
    }

    public List<Track> replacementTracks() {
        return Collections.unmodifiableList(copy(replaced));
    }

    public boolean ready() {
        return status == Status.READY;
    }

    /** Call only inside EditorSession.edit after the controller's revision/generation gate. */
    public void applyTo(Project project) {
        if (!ready())
            throw new IllegalStateException("Routing result is not committable: " + status);
        if (!ProjectContent.same(source, project))
            throw new IllegalArgumentException(
                    "Routing preview is stale; recompute this document revision");
        // All checks precede publication. No source object is removed until the complete result
        // matches.
        Map<String, Track> replacements = new HashMap<>();
        for (Track t : replaced) replacements.put(t.id, t);
        for (int i = 0; i < project.tracks.size(); i++) {
            Track t = replacements.get(project.tracks.get(i).id);
            if (t != null) project.tracks.set(i, t.copy());
        }
        for (Track t : added) project.tracks.add(t.copy());
    }
}
