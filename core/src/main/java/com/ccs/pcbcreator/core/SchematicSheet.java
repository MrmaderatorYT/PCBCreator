package com.ccs.pcbcreator.core;

/** A child schematic page in a bounded tree. The implicit root page has ID "". */
public final class SchematicSheet {
    public String id = Ids.newId(), name = "Sheet", parentId = "";

    public SchematicSheet copy() {
        SchematicSheet s = new SchematicSheet(); s.id = id; s.name = name; s.parentId = parentId; return s;
    }
}
