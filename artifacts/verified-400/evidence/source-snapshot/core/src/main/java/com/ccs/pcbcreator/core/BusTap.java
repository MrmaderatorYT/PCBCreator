package com.ccs.pcbcreator.core;

/** Explicit member-to-terminal association. The drawing anchor carries no electrical identity. */
public final class BusTap {
  public String id = Ids.newId(),
      busId = "",
      memberId = "",
      componentId = "",
      pin = "",
      junctionId = "";
  public double x, y;

  public BusTap copy() {
    BusTap t = new BusTap();
    t.id = id;
    t.busId = busId;
    t.memberId = memberId;
    t.componentId = componentId;
    t.pin = pin;
    t.junctionId = junctionId;
    t.x = x;
    t.y = y;
    return t;
  }
}
