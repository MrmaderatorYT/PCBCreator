package com.ccs.pcbcreator.core;

/** Immutable diagnostic in board millimetres; ERROR diagnostics block fabrication. */
public final class Issue {
    public final String severity, code, message, objectId;
    public final double x, y;

    public Issue(String severity, String code, String message, String objectId, double x, double y) {
        this.severity = severity;
        this.code = code;
        this.message = message;
        this.objectId = objectId == null ? "" : objectId;
        this.x = x;
        this.y = y;
    }

    public boolean isError() { return "ERROR".equals(severity); }
    @Override public String toString() { return severity + " " + code + ": " + message; }
}
