package com.ccs.pcbcreator.core;

/** Immutable single-layer interactive intent. No geometry is accepted before the worker proof. */
public final class RoutingRequest {
    public enum Posture {
        FORTY_FIVE,
        NINETY
    }

    public enum Elbow {
        FIRST,
        LAST
    }

    public enum Mode {
        WALK_AROUND,
        SHOVE
    }

    public final String trackId, net, startTerminal;
    public final int layer, maxWork, maxStates, maxShoved;
    public final double width, grid;
    public final Point start, end;
    public final Posture posture;
    public final Elbow elbow;
    public final Mode mode;

    public RoutingRequest(
            String net,
            int layer,
            double width,
            double grid,
            Point start,
            Point end,
            Posture posture,
            Elbow elbow,
            Mode mode) {
        this(
                Ids.newId(),
                net,
                layer,
                width,
                grid,
                start,
                end,
                posture,
                elbow,
                mode,
                "",
                2_000_000,
                200_000,
                32);
    }

    public RoutingRequest(
            String trackId,
            String net,
            int layer,
            double width,
            double grid,
            Point start,
            Point end,
            Posture posture,
            Elbow elbow,
            Mode mode,
            String startTerminal,
            int maxWork,
            int maxStates,
            int maxShoved) {
        this.trackId = trackId;
        this.net = net;
        this.layer = layer;
        this.width = width;
        this.grid = grid;
        this.start = start;
        this.end = end;
        this.posture = posture;
        this.elbow = elbow;
        this.mode = mode;
        this.startTerminal = startTerminal;
        this.maxWork = maxWork;
        this.maxStates = maxStates;
        this.maxShoved = maxShoved;
    }
}
