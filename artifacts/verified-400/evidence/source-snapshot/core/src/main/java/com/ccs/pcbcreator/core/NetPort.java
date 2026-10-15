package com.ccs.pcbcreator.core;

/** Persistent global or sheet-local net label anchored to a pin or an explicit junction. */
public final class NetPort {
    public String id = Ids.newId(), componentId = "", pin = "", name = "GND";

    public static final String GLOBAL = "GLOBAL", LOCAL = "LOCAL";
    public String sheetId = "", junctionId = "", scope = GLOBAL;

    public NetPort copy() {
        NetPort port = new NetPort();
        port.id = id; port.sheetId = sheetId; port.junctionId = junctionId; port.scope = scope; port.componentId = componentId; port.pin = pin; port.name = name;
        return port;
    }
}
