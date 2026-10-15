package com.ccs.pcbcreator.core;

/** An explicit schematic graph node. Coincident drawings do not create electrical identity. */
public final class Junction {
    public String id = Ids.newId(), sheetId = "", net = "";
    public double x, y;

    public Junction copy() {
        Junction j = new Junction(); j.id = id; j.sheetId = sheetId; j.net = net; j.x = x; j.y = y; return j;
    }
}
