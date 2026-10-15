package com.ccs.pcbcreator.core;

/** One straight segment is replaced, preserving its track ID and all pre-existing endpoints. */
public final class LengthTuningRequest {
    public final String trackId, startTerminal, endTerminal;
    public final int segment;
    public final double targetLength, tolerance, maxAmplitude;
    public final RoutingRequest.Posture posture;
    public final boolean left;

    public LengthTuningRequest(
            String trackId,
            int segment,
            String startTerminal,
            String endTerminal,
            double targetLength,
            double tolerance,
            double maxAmplitude,
            RoutingRequest.Posture posture,
            boolean left) {
        this.trackId = trackId;
        this.segment = segment;
        this.startTerminal = startTerminal;
        this.endTerminal = endTerminal;
        this.targetLength = targetLength;
        this.tolerance = tolerance;
        this.maxAmplitude = maxAmplitude;
        this.posture = posture;
        this.left = left;
    }
}
