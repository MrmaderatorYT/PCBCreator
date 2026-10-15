package com.ccs.pcbcreator.core;

/** Stable ordered scalar member of a bundle. Scope belongs to each member, never to its drawing. */
public final class BusMember {
  public String id = Ids.newId(), name = "SIGNAL", scope = NetPort.LOCAL;

  /** Derived physical net identity; Connectivity.rebuild is its sole owner. */
  public String net = "";

  public BusMember copy() {
    BusMember m = new BusMember();
    m.id = id;
    m.name = name;
    m.scope = scope;
    m.net = net;
    return m;
  }
}
