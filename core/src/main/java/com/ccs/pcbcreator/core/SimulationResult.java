package com.ccs.pcbcreator.core;

import java.util.*;

/** Analysis snapshot: currents are amperes, voltages volts and trace times seconds. */
public final class SimulationResult {
 public final Map<String,Double> nodeVoltages=new LinkedHashMap<>();
 /** Passive currents are positive pin 1 to 2; diode/LED currents positive anode pin 2 to cathode pin 1. */
 public final Map<String,Double> componentCurrents=new LinkedHashMap<>();
 public final List<Double> times=new ArrayList<>();
 public final Map<String,List<Double>> traces=new LinkedHashMap<>();
 public final List<String> notes=new ArrayList<>();
}
