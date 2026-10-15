package com.ccs.pcbcreator.core;

/** Complete per-net constraint policy. No scalar is inherited from a missing/default class. */
public final class NetClass {
    public String id = Ids.newId(), name = "New class";
    public Rules rules = new Rules();

    public NetClass copy() {
        NetClass c = new NetClass();
        c.id = id;
        c.name = name;
        c.rules = rules.copy();
        return c;
    }
}
