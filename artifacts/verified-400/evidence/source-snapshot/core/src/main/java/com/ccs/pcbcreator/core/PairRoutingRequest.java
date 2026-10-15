package com.ccs.pcbcreator.core;

import java.util.*;

/** Immutable paired intent. One spine owns both coupled paths; four physical IDs own fanouts. */
public final class PairRoutingRequest {
    public final String pairId, positiveStart, positiveEnd, negativeStart, negativeEnd;
    public final String positiveTrackId, negativeTrackId, routeId;
    public final int layer;
    public final boolean positiveLeft;
    public final List<Point> spine;
    public final RoutingRequest.Posture posture;
    public final RoutingRequest.Elbow fanoutElbow;

    public PairRoutingRequest(
            String pairId,
            int layer,
            List<Point> spine,
            String positiveStart,
            String positiveEnd,
            String negativeStart,
            String negativeEnd,
            RoutingRequest.Posture posture,
            RoutingRequest.Elbow fanoutElbow,
            boolean positiveLeft) {
        this(
                pairId,
                layer,
                spine,
                positiveStart,
                positiveEnd,
                negativeStart,
                negativeEnd,
                posture,
                fanoutElbow,
                positiveLeft,
                Ids.newId(),
                Ids.newId(),
                Ids.newId());
    }

    public PairRoutingRequest(
            String pairId,
            int layer,
            List<Point> spine,
            String positiveStart,
            String positiveEnd,
            String negativeStart,
            String negativeEnd,
            RoutingRequest.Posture posture,
            RoutingRequest.Elbow fanoutElbow,
            boolean positiveLeft,
            String positiveTrackId,
            String negativeTrackId,
            String routeId) {
        this.pairId = pairId;
        this.layer = layer;
        this.spine = Collections.unmodifiableList(new ArrayList<>(spine));
        this.positiveStart = positiveStart;
        this.positiveEnd = positiveEnd;
        this.negativeStart = negativeStart;
        this.negativeEnd = negativeEnd;
        this.posture = posture;
        this.fanoutElbow = fanoutElbow;
        this.positiveLeft = positiveLeft;
        this.positiveTrackId = positiveTrackId;
        this.negativeTrackId = negativeTrackId;
        this.routeId = routeId;
    }
}
