package com.ccs.pcbcreator.core;

import java.util.*;

/** Complete explicit bijection between equal-width bundles on direct parent and child sheets. */
public final class BusBinding {
  public String id = Ids.newId(),
      name = "BUS_LINK",
      parentBusId = "",
      childBusId = "",
      direction = "bidirectional";
  public final List<MemberPair> pairs = new ArrayList<>();

  public static final class MemberPair {
    public String parentMemberId = "", childMemberId = "";

    public MemberPair() {}

    public MemberPair(String parent, String child) {
      parentMemberId = parent;
      childMemberId = child;
    }

    public MemberPair copy() {
      return new MemberPair(parentMemberId, childMemberId);
    }
  }

  public BusBinding copy() {
    BusBinding b = new BusBinding();
    b.id = id;
    b.name = name;
    b.parentBusId = parentBusId;
    b.childBusId = childBusId;
    b.direction = direction;
    for (MemberPair pair : pairs) b.pairs.add(pair.copy());
    return b;
  }
}
