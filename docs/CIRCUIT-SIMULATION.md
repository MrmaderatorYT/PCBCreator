# Circuit simulation

`CircuitSimulator.dc(Project, SimulationConfig)` and `transientAnalysis(Project, SimulationConfig)` run an independently authored Java 11 circuit solver. It uses the logical schematic nets derived from wire endpoints; routing and manufacturing rules are separate. It does not emulate Arduino execution or provide active IC, MOSFET, BJT or switching-device models.

Configuration chooses distinct named supply and ground nets, an ideal supply voltage within ±100 V, transient duration up to 10 seconds and a fixed time step of at least 1 ns. Defaults are GND, VCC, 5 V, 10 ms and 100 µs. Both named nets must exist. Every supported passive device must have both pins connected. Unsupported parts and unknown values cause an explicit failure; connector/header parts can remain as inert terminals. Circuit node count is limited to 128 and transient output to 10,000 points including t=0. A computation budget of 80 million counted operations bounds factorization, solving and nonlinear residual work; exceeding it returns an error rather than incomplete traces.

## Equations and numerical method

Modified nodal analysis has one unknown voltage for each non-ground net and one additional unknown for ideal-source current. The ideal source stamps its incidence entries into the supply-node row and the additional voltage-constraint row. Each resistor stamps the usual two-terminal conductance matrix `g = 1/R`. DC capacitors stamp no current and therefore require a separate DC conductive path for intermediate nodes; otherwise the matrix is singular.

Transient capacitors use backward Euler: `I[n] = C/dt × (V[n] - V[n-1])`. The companion model stamps conductance `C/dt` and its previous-voltage history current into the right-hand side. Initial capacitor voltages are exactly zero. Initial nodal topology collapses zero-voltage capacitor connections, avoiding redundant parallel-capacitor constraint rows. A nonzero ideal voltage source directly across a zero-initial-voltage capacitor is rejected as inconsistent; the model has no impulsive ideal-source current representation. Add physical source/series resistance to such circuits.

Linear systems use LU factorization with scaled partial pivoting. Constant-step linear transient analysis reuses its LU factorization; only a shorter final step requires another factorization. No artificial leakage to ground conceals floating circuits. Singular or ill-conditioned matrices are explicit errors.

Diodes use the Shockley equation `I = Is × (exp(V/(n Vt)) - 1)` and its analytic conductance derivative. Newton iterations stamp the linearized diode companion model. A forward-junction step limit and backtracking residual line search prevent explosive exponent proposals. Convergence requires both small variable updates and a small equation residual. There are at most 120 Newton iterations per operating point; values beyond the generic exponential model range, failed line searches or non-convergence are errors. Reverse breakdown and all dynamic semiconductor effects are absent.

The implemented methods are derived from their equations. The primary reference consulted for convergence and first-order transient integration is the [ngspice 43 manual](https://ngspice.sourceforge.io/docs/ngspice-43-manual.pdf), sections 1.4 and 11.1 (`MAXORD=1` backward Euler). This solver is not ngspice and does not claim ngspice model coverage or numerical equivalence.

## Models, values and results

Supported devices are library resistor, capacitor, diode and LED parts. Resistors span 1 µΩ to 1 TΩ and capacitors 1 fF to 1000 F. SI prefixes are case-sensitive: `m` means milli and `M` means mega. The parser accepts `10k`, `4k7`, `4M7`, `100nF`, `2.2 µF`, `1meg`, exponent notation and explicit Ω/Ohm units. Trailing unknown text, incompatible explicit component units, zero and nonfinite values are rejected.

Generic silicon diode parameters are `Is = 1e-12 A`, `n = 1.8`, `Vt = 0.025852 V` at nominal 300 K. Generic LED parameters are `Is = 1e-20 A`, `n = 2.0` at the same temperature. Supported diode/LED value labels identify permitted generic models; `1N4148`, `1N4007` and RED/GREEN/BLUE/WHITE/YELLOW do not load calibrated vendor/color data. LED colors therefore share the same generic model. There is no reverse breakdown, junction capacitance, reverse recovery, series resistance, self-heating, device rating check, parasitic inductance, AC analysis or adaptive time-step control.

`SimulationResult.nodeVoltages` gives the final voltages in volts, keyed by net. `componentCurrents` gives amperes, keyed by component reference. R/C positive current flows pin 1 to pin 2. Diode/LED positive current flows anode pin 2 to cathode pin 1. `$SUPPLY` is the ideal-source branch current, positive into the source; a delivering source has negative current. `times` and `traces` contain transient output in seconds/volts for all circuit nodes, including the zero ground trace and ideal supply trace. `notes` describe model and analysis limitations.

Choose a time step much smaller than the fastest RC time constant. Backward Euler is numerically damping and does not estimate truncation error. A successful bounded calculation is evidence that the implemented equations converged, not validation of vendor behavior or circuit safety.

## Verification

`CircuitSimulatorTest` checks a 10 kΩ/10 kΩ DC divider and source-current sign, RC charging and parallel-capacitor initialization against the exact discrete backward-Euler recurrence and continuous analytic solution, diode/LED Shockley current and Kirchhoff current balance, reverse-biased leakage, finite nonlinear transient traces, SI prefix case, singular floating capacitor nodes, unsupported IC rejection, inconsistent ideal-source capacitor initialization, output bounds and partial final steps. Tests use actual project wire topology and library pin polarity. Ten simulation tests currently pass alongside the twelve core model tests.
