package com.ccs.pcbcreator.core;

/** Collision-resistant object IDs without global mutable counters. */
final class Ids { private Ids(){} static String newId(){return java.util.UUID.randomUUID().toString();} }
