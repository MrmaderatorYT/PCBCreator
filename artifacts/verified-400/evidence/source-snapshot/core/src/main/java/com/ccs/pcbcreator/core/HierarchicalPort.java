package com.ccs.pcbcreator.core;

/** Explicit parent/child endpoint binding. Matching interface text alone never joins sheets. */
public final class HierarchicalPort {
    public String id = Ids.newId(), name = "Signal", parentSheetId = "", childSheetId = "";
    public String parentComponent = "", parentPin = "", parentJunction = "";
    public String childComponent = "", childPin = "", childJunction = "";
    public String direction = "bidirectional";

    public HierarchicalPort copy() {
        HierarchicalPort h = new HierarchicalPort(); h.id = id; h.name = name; h.parentSheetId = parentSheetId; h.childSheetId = childSheetId;
        h.parentComponent = parentComponent; h.parentPin = parentPin; h.parentJunction = parentJunction;
        h.childComponent = childComponent; h.childPin = childPin; h.childJunction = childJunction; h.direction = direction; return h;
    }
}
