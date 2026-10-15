package com.ccs.pcbcreator.core;

/** One minimum-length missing physical connection for a logical net. */
public final class Connection {
 public final String net;public final Point from,to;
 public Connection(String net,Point from,Point to){this.net=net;this.from=from;this.to=to;}
}
