package com.ccs.pcbcreator.core;

/** Persisted distinction between a coupled chain and terminal fanout vertices on two tracks. */
public final class CoupledRoute {
    public String id = Ids.newId(), pairId = "", positiveTrack = "", negativeTrack = "";

    /** Inclusive vertex indices; all other vertices are declared uncoupled terminal fanouts. */
    public int positiveFrom, positiveTo, negativeFrom, negativeTo;

    public CoupledRoute copy() {
        CoupledRoute c = new CoupledRoute();
        c.id = id;
        c.pairId = pairId;
        c.positiveTrack = positiveTrack;
        c.negativeTrack = negativeTrack;
        c.positiveFrom = positiveFrom;
        c.positiveTo = positiveTo;
        c.negativeFrom = negativeFrom;
        c.negativeTo = negativeTo;
        return c;
    }
}
