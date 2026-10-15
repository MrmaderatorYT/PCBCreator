package com.ccs.pcbcreator.core;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.Locale;
import java.util.function.Consumer;

/** Reproducible JVM microbenchmark; not a timing-sensitive unit test or Android measurement. */
public final class EditorSessionBenchmark {
    private static final int WARMUP = 12, RUNS = 60;

    private interface Editor {
        void edit(Consumer<Project> mutation);
    }

    private EditorSessionBenchmark() {}

    public static void main(String[] args) {
        System.out.println(
                "Editor snapshot benchmark / "
                        + System.getProperty("java.vm.name")
                        + " "
                        + System.getProperty("java.version"));
        System.out.println(
                "Warmup="
                        + WARMUP
                        + ", measured="
                        + RUNS
                        + "; median/p95 milliseconds; same structural validation/connectivity/copy"
                        + " semantics.");
        benchmark("100 components", fixture(100, 0));
        benchmark("1000 components + 10000 track points", fixture(1000, 10_000));
        benchmark(
                "1000 components + 10000 track points + 8 layers + 64 bus/class policies + 4000"
                    + " assembly overrides",
                richFixture());
    }

    private static Project fixture(int components, int pointCount) {
        Project p = Project.blank("Benchmark");
        for (int i = 0; i < components; i++) {
            Component c = new Component();
            c.id = "component-" + i;
            c.libraryId = "resistor_0805";
            c.reference = "R" + (i + 1);
            c.x = i % 50 * 5 + 5;
            c.y = i / 50 * 5 + 5;
            p.components.add(c);
        }
        if (pointCount > 0) {
            Track t = new Track();
            t.id = "benchmark-track";
            for (int i = 0; i < pointCount; i++) t.points.add(new Point(i % 100, (i / 100) % 100));
            p.tracks.add(t);
        }
        return p;
    }

    /** Exercises the new metadata in the same copy/validation/content/history pipeline. */
    private static Project richFixture() {
        Project p = fixture(1000, 10_000);
        Layers.setStack(p, LayerStack.nominal(8, 1.6));
        SchematicBus bus = new SchematicBus();
        bus.id = "benchmark-bus";
        bus.name = "Bench signals";
        bus.points.add(new Point(0, 0));
        bus.points.add(new Point(100, 0));
        for (int i = 0; i < 64; i++) {
            BusMember member = new BusMember();
            member.id = "benchmark-member-" + i;
            member.name = "SIGNAL_" + i;
            member.scope = NetPort.GLOBAL;
            bus.members.add(member);
            NetClass rules = new NetClass();
            rules.id = "benchmark-class-" + i;
            rules.name = "Class " + i;
            p.netClasses.add(rules);
        }
        p.buses.add(bus);
        // Resolve the authored members before assigning policies to their canonical logical nets.
        // This matches the native controller flow; orphan assignments intentionally fail preflight.
        Connectivity.rebuild(p);
        for (int i = 0; i < bus.members.size(); i++)
            p.netClassAssignments.put(bus.members.get(i).net, p.netClasses.get(i).id);
        for (Component c : p.components) {
            c.manufacturer = "Benchmark Components";
            c.mpn = "PART-" + c.reference;
            c.assemblyNotes = "Nominal fixture only";
        }
        for (int i = 0; i < 4; i++) {
            AssemblyVariant variant = new AssemblyVariant();
            variant.id = "benchmark-variant-" + i;
            variant.name = "Assembly " + i;
            for (Component c : p.components) {
                AssemblyOverride row = new AssemblyOverride();
                row.value = (i + 1) + "0k";
                row.fitted = i % 2 == 0;
                row.supplierPartNumber = "SUPPLIER-" + i + "-" + c.reference;
                variant.overrides.put(c.id, row);
            }
            p.variants.add(variant);
        }
        Connectivity.rebuild(p);
        ProjectValidator.validate(p);
        return p;
    }

    private static void benchmark(String label, Project fixture) {
        System.out.println(
                label
                        + ": snapshot estimate="
                        + ProjectContent.estimatedHeapBytes(fixture)
                        + " bytes");
        for (boolean noop : new boolean[] {true, false}) {
            Legacy legacy = new Legacy(fixture);
            EditorSession optimized = new EditorSession(fixture);
            Consumer<Project> mutation =
                    noop
                            ? p -> {}
                            : p -> {
                                if (p.tracks.isEmpty())
                                    p.components.get(p.components.size() - 1).x += .01;
                                else {
                                    Track t = p.tracks.get(0);
                                    int index = t.points.size() - 1;
                                    Point point = t.points.get(index);
                                    t.points.set(index, new Point(point.x, point.y + .01));
                                }
                            };
            double[] old = measure(legacy::edit, mutation),
                    now = measure(m -> optimized.edit("Benchmark", m), mutation);
            System.out.printf(
                    Locale.ROOT,
                    "  %s: old JSON median=%.3f p95=%.3f | structural median=%.3f p95=%.3f | median"
                        + " speedup=%.2fx | retained=%d bytes, history=%d states%n",
                    noop ? "no-op" : "content edit",
                    old[0],
                    old[1],
                    now[0],
                    now[1],
                    old[0] / now[0],
                    optimized.estimatedRetainedBytes(),
                    optimized.historySize());
        }
    }

    private static double[] measure(Editor editor, Consumer<Project> mutation) {
        for (int i = 0; i < WARMUP; i++) editor.edit(mutation);
        long[] elapsed = new long[RUNS];
        for (int i = 0; i < RUNS; i++) {
            long start = System.nanoTime();
            editor.edit(mutation);
            elapsed[i] = System.nanoTime() - start;
        }
        Arrays.sort(elapsed);
        return new double[] {
            elapsed[RUNS / 2] / 1e6, elapsed[(int) Math.ceil(RUNS * .95) - 1] / 1e6
        };
    }

    /**
     * Exact former edit pipeline, retained here solely for comparable serialization-cost timing.
     */
    private static final class Legacy {
        Project current;
        final Deque<Project> past = new ArrayDeque<>();

        Legacy(Project p) {
            ProjectValidator.validate(p);
            current = p.copy();
            Connectivity.rebuild(current);
            ProjectValidator.validate(current);
        }

        void edit(Consumer<Project> mutation) {
            Project candidate = current.copy();
            mutation.accept(candidate);
            ProjectValidator.validate(candidate);
            Connectivity.rebuild(candidate);
            ProjectValidator.validate(candidate);
            candidate.modified = current.modified;
            if (ProjectCodec.encode(candidate).equals(ProjectCodec.encode(current))) return;
            candidate.modified = Math.max(System.currentTimeMillis(), current.modified + 1);
            past.addLast(current);
            while (past.size() > 100) past.removeFirst();
            current = candidate.copy();
        }
    }
}
