package com.ccs.pcbcreator.core;

import java.util.LinkedHashMap;
import java.util.Map;

/** Authored assembly option over the same board geometry and pin identities. */
public final class AssemblyVariant {
    public String id = Ids.newId(), name = "Variant", description = "";
    public final Map<String, AssemblyOverride> overrides = new LinkedHashMap<>();

    public AssemblyVariant copy() {
        AssemblyVariant v = new AssemblyVariant();
        v.id = id;
        v.name = name;
        v.description = description;
        for (Map.Entry<String, AssemblyOverride> entry : overrides.entrySet()) {
            v.overrides.put(entry.getKey(), entry.getValue().copy());
        }
        return v;
    }
}
