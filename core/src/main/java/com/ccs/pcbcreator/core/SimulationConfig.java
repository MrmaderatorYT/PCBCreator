package com.ccs.pcbcreator.core;

/** Ideal DC supply and bounded fixed-step transient settings; all times are seconds. */
public final class SimulationConfig {
 public String ground="GND",supply="VCC";
 public double voltage=5,duration=.01,timeStep=.0001;
}
