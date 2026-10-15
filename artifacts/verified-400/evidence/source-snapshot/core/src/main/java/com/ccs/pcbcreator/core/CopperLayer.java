package com.ccs.pcbcreator.core;

/** One physical copper foil. Stable IDs are independent of physical array position. */
public final class CopperLayer {
    public int id;
    public String name = "";
    public double thickness = .035;

    public CopperLayer copy() {
        CopperLayer c = new CopperLayer();
        c.id = id;
        c.name = name;
        c.thickness = thickness;
        return c;
    }
}
