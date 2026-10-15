package com.ccs.pcbcreator.core;

import java.util.*;

/** Bounded KiCad s-expression reader. Input is data; no expression evaluation is performed. */
final class SExpression {
    private static final int MAX_BYTES = 8 * 1024 * 1024, MAX_NODES = 500_000, MAX_DEPTH = 64, MAX_STRING = 65_536;
    private final String text;
    private int position, nodes;
    private SExpression(String text) { this.text = text; }

    static Node read(String text) {
        if (text == null || text.length() > MAX_BYTES) throw new IllegalArgumentException("KiCad input exceeds 8 MiB limit");
        int bytes = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 128) bytes++; else if (c < 2048) bytes += 2;
            else if (Character.isHighSurrogate(c)) {
                if (++i >= text.length() || !Character.isLowSurrogate(text.charAt(i))) throw new IllegalArgumentException("Invalid Unicode in KiCad input");
                bytes += 4;
            } else if (Character.isLowSurrogate(c)) throw new IllegalArgumentException("Invalid Unicode in KiCad input");
            else bytes += 3;
            if (bytes > MAX_BYTES) throw new IllegalArgumentException("KiCad input exceeds 8 MiB UTF-8 limit");
        }
        SExpression reader = new SExpression(text); Node root = reader.node(0); reader.space();
        if (reader.position != text.length()) reader.fail("Trailing s-expression data"); return root;
    }

    private void space() { while (position < text.length() && Character.isWhitespace(text.charAt(position))) position++; }
    private void count() {
        if (++nodes > MAX_NODES) fail("Too many KiCad syntax nodes");
        if ((nodes & 1023) == 0 && Thread.currentThread().isInterrupted()) fail("KiCad import cancelled");
    }
    private Node node(int depth) {
        if (depth > MAX_DEPTH) fail("KiCad nesting exceeds 64 levels"); count(); space();
        if (position >= text.length() || text.charAt(position++) != '(') fail("Expected opening parenthesis");
        Node out = new Node();
        while (true) {
            space(); if (position >= text.length()) fail("Unclosed s-expression");
            char c = text.charAt(position);
            if (c == ')') { position++; if (out.items.isEmpty()) fail("Empty s-expression"); return out; }
            if (c == '(') out.items.add(node(depth + 1)); else out.items.add(atom());
        }
    }
    private String atom() {
        count();
        if (text.charAt(position) != '"') {
            int start = position;
            while (position < text.length()) {
                char c = text.charAt(position);
                if (Character.isWhitespace(c) || c == '(' || c == ')') break;
                if (c < 32 || c == '"') fail("Invalid bare token"); position++;
                if (position - start > MAX_STRING) fail("KiCad token too long");
            }
            if (start == position) fail("Missing token"); return text.substring(start, position);
        }
        position++; StringBuilder out = new StringBuilder();
        while (position < text.length()) {
            char c = text.charAt(position++); if (c == '"') return out.toString();
            if (c == '\\') {
                if (position >= text.length()) fail("Incomplete quoted escape"); c = text.charAt(position++);
                switch (c) { case '\\': case '"': break; case 'n': c = '\n'; break; case 'r': c = '\r'; break; case 't': c = '\t'; break; default: fail("Unsupported quoted escape"); }
            } else if (c < 32 && c != '\n' && c != '\t' && c != '\r') fail("Control character in quoted text");
            out.append(c); if (out.length() > MAX_STRING) fail("KiCad string too long");
        }
        fail("Unclosed quoted text"); return null;
    }
    private void fail(String message) { throw new IllegalArgumentException(message + " at KiCad character " + position); }

    static final class Node {
        final List<Object> items = new ArrayList<>();
        String name() { return atom(0); }
        String atom(int index) {
            if (index >= items.size() || !(items.get(index) instanceof String)) throw new IllegalArgumentException("Missing token in " + (items.isEmpty() ? "s-expression" : items.get(0)));
            return (String) items.get(index);
        }
        double number(int index) {
            try { double value = Double.parseDouble(atom(index)); if (!Double.isFinite(value)) throw new NumberFormatException(); return value; }
            catch (NumberFormatException invalid) { throw new IllegalArgumentException("Invalid finite number in " + name()); }
        }
        int integer(int index) {
            String value = atom(index);
            if (!value.matches("[+-]?[0-9]+")) throw new IllegalArgumentException("Expected integer in " + name());
            try { return Integer.parseInt(value); } catch (NumberFormatException invalid) { throw new IllegalArgumentException("Integer overflow in " + name()); }
        }
        List<Node> children(String name) {
            List<Node> result = new ArrayList<>();
            for (Object item : items) if (item instanceof Node && ((Node) item).name().equals(name)) result.add((Node) item);
            return result;
        }
        Node optional(String name) {
            List<Node> found = children(name);
            if (found.size() > 1) throw new IllegalArgumentException("Duplicate " + name + " field in " + name());
            return found.isEmpty() ? null : found.get(0);
        }
        Node required(String name) { Node child = optional(name); if (child == null) throw new IllegalArgumentException("Missing " + name + " in " + name()); return child; }
        boolean hasAtom(String value) { return items.contains(value); }
    }
}
