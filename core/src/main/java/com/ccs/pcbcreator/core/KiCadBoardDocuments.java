package com.ccs.pcbcreator.core;

import static com.ccs.pcbcreator.core.KiCadExporter.n;
import static com.ccs.pcbcreator.core.KiCadExporter.q;

import java.util.*;

/**
 * Native PCB/project/rule bundle. A checked companion policy manifest retains authored identities.
 */
final class KiCadBoardDocuments {
    private static final int MAX_TEXT = 16 * 1024 * 1024;

    private KiCadBoardDocuments() {}

    static boolean hasAuthoredRules(Project p) {
        Rules r = p.rules, d = new Rules();
        return !p.differentialPairs.isEmpty()
                ||!p.netClasses.isEmpty()
                || !p.netClassAssignments.isEmpty()
                || r.clearance != d.clearance
                || r.minTrack != d.minTrack
                || r.minDrill != d.minDrill
                || r.edgeClearance != d.edgeClearance;
    }

    static Map<String, String> write(Project original) {
        Project p = KiCadExporter.prepared(original);
        Map<String, String> files = new LinkedHashMap<>();
        files.put("project.kicad_pcb", KiCadPairs.pcb(KiCadExporter.pcbGeometry(p, true),p));
        files.put("project.kicad_pro", project(p));
        files.put("project.kicad_dru", rules(p));
        return Collections.unmodifiableMap(files);
    }

    static void stackup(StringBuilder out, Project p) {
        if (p.stackup == null) return;
        out.append("(stackup\n");
        for (int i = 0; i < p.stackup.copper.size(); i++) {
            CopperLayer c = p.stackup.copper.get(i);
            out.append("      (layer ")
                    .append(q(Layers.nativeName(c.id)))
                    .append(" (type \"copper\") (thickness ")
                    .append(n(c.thickness))
                    .append("))\n");
            if (i < p.stackup.dielectric.size()) {
                DielectricLayer d = p.stackup.dielectric.get(i);
                out.append("      (layer ")
                        .append(q("dielectric " + (i + 1)))
                        .append(" (type ")
                        .append(q(d.type == DielectricLayer.Type.CORE ? "core" : "prepreg"))
                        .append(") (thickness ")
                        .append(n(d.thickness))
                        .append(") (material ")
                        .append(q(d.material))
                        .append(") (epsilon_r ")
                        .append(n(d.epsilonR))
                        .append(") (loss_tangent ")
                        .append(n(d.lossTangent))
                        .append("))\n");
            }
        }
        out.append("    (dielectric_constraints no))");
    }

    private static Map<String, Object> nativeClass(String name, Rules r, int priority) {
        return ProjectCodec.map(
                "name",
                name,
                "clearance",
                r.clearance,
                "track_width",
                r.minTrack,
                "via_drill",
                r.minDrill,
                "via_diameter",
                r.minDrill + .2,
                "microvia_diameter",
                r.minDrill + .2,
                "microvia_drill",
                r.minDrill,
                "diff_pair_width",
                r.minTrack,
                "diff_pair_gap",
                r.clearance,
                "diff_pair_via_gap",
                r.clearance,
                "wire_width",
                6,
                "bus_width",
                12,
                "line_style",
                0,
                "pcb_color",
                "rgba(0, 0, 0, 0.000)",
                "schematic_color",
                "rgba(0, 0, 0, 0.000)",
                "priority",
                priority);
    }

    private static Map<String, Object> policy(String id, String name, Rules r) {
        return ProjectCodec.map(
                "id",
                id,
                "name",
                name,
                "clearance",
                r.clearance,
                "minTrack",
                r.minTrack,
                "minDrill",
                r.minDrill,
                "edgeClearance",
                r.edgeClearance);
    }

    static String project(Project p) {
        NetRules.of(p);
        List<Object> classes = new ArrayList<>(), manifest = new ArrayList<>();
        classes.add(nativeClass("Default", p.rules, Integer.MAX_VALUE));
        manifest.add(policy("Default", "Default", p.rules));
        int priority = 1;
        double clearance = p.rules.clearance,
                width = p.rules.minTrack,
                drill = p.rules.minDrill,
                edge = p.rules.edgeClearance;
        for (NetClass c : p.netClasses) {
            className(c.name);
            classes.add(nativeClass(c.name, c.rules, priority++));
            manifest.add(policy(c.id, c.name, c.rules));
            clearance = Math.min(clearance, c.rules.clearance);
            width = Math.min(width, c.rules.minTrack);
            drill = Math.min(drill, c.rules.minDrill);
            edge = Math.min(edge, c.rules.edgeClearance);
        }
        Map<String, Object> assignments = new TreeMap<>();
        for (Map.Entry<String, String> e : p.netClassAssignments.entrySet())
            for (NetClass c : p.netClasses)
                if (c.id.equals(e.getValue()))
                    assignments.put(e.getKey(), Collections.singletonList(c.name));
        Map<String, Object> root =
                ProjectCodec.map(
                        "meta",
                        ProjectCodec.map("filename", "project.kicad_pro", "version", 1),
                        "board",
                        ProjectCodec.map(
                                "design_settings",
                                ProjectCodec.map(
                                        "rules",
                                        ProjectCodec.map(
                                                "min_clearance",
                                                clearance,
                                                "min_track_width",
                                                width,
                                                "min_through_hole_diameter",
                                                drill,
                                                "min_copper_edge_clearance",
                                                edge,
                                                "min_via_annular_width",
                                                .1,
                                                "min_via_diameter",
                                                drill + .2,
                                                "min_hole_to_hole",
                                                clearance))),
                        "net_settings",
                        ProjectCodec.map(
                                "meta",
                                ProjectCodec.map("version", 4),
                                "classes",
                                classes,
                                "netclass_assignments",
                                assignments,
                                "netclass_patterns",
                                Collections.emptyList()),
                        "pcbcreator",
                        ProjectCodec.map(
                                "format",
                                "net-policy-v1",
                                "policies",
                                manifest,
                                "assignments",
                                new TreeMap<>(p.netClassAssignments)));
        if(!p.variants.isEmpty())root.put("schematic", ProjectCodec.map("variants",KiCadAssemblyNative.roster(p)));
        KiCadPairs.write(root,p);return Json.write(root);
    }

    /** Class membership conditions avoid ambiguous wildcard matching of net names. */
    private static String membership(Project p, String name, String object) {
        if (!name.equals("Default")) return object + ".hasNetclass('" + name + "')";
        if (p.netClasses.isEmpty()) return "";
        StringBuilder out = new StringBuilder("!(");
        for (int i = 0; i < p.netClasses.size(); i++) {
            if (i > 0) out.append(" || ");
            out.append(object)
                    .append(".hasNetclass('")
                    .append(p.netClasses.get(i).name)
                    .append("')");
        }
        return out.append(')').toString();
    }

    private static void className(String name) {
        if (!name.matches("[A-Za-z0-9 _.:/-]{1,64}"))
            throw new IllegalArgumentException(
                    "KiCad native class conditions require plain names without quotes, wildcard"
                        + " syntax or control characters");
    }

    static String rules(Project p) {
        NetRules.of(p);
        StringBuilder out =
                new StringBuilder(
                        "(version 1)\n"
                            + "# PCBCreator complete net policies; edit in PCBCreator or retain all"
                            + " three companion files.\n");
        List<Map.Entry<String, Rules>> policies = new ArrayList<>();
        policies.add(new AbstractMap.SimpleImmutableEntry<>("Default", p.rules));
        for (NetClass c : p.netClasses) {
            className(c.name);
            policies.add(new AbstractMap.SimpleImmutableEntry<>(c.name, c.rules));
        }
        for (Map.Entry<String, Rules> e : policies) {
            String condition = membership(p, e.getKey(), "A");
            Rules r = e.getValue();
            out.append("(rule ")
                    .append(q("PCBCreator minima " + e.getKey()))
                    .append("\n (constraint track_width (min ")
                    .append(n(r.minTrack))
                    .append("mm))\n (constraint hole_size (min ")
                    .append(n(r.minDrill))
                    .append("mm))\n (constraint edge_clearance (min ")
                    .append(n(r.edgeClearance))
                    .append("mm))\n");
            if (!condition.isEmpty()) out.append(" (condition ").append(q(condition)).append(")\n");
            out.append(")\n");
        }
        policies.sort(Comparator.comparingDouble(e -> e.getValue().clearance));
        for (Map.Entry<String, Rules> e : policies) {
            String a = membership(p, e.getKey(), "A"), b = membership(p, e.getKey(), "B");
            String condition = a.isEmpty() ? "" : "(" + a + ") || (" + b + ")";
            out.append("(rule ")
                    .append(q("PCBCreator pair " + e.getKey()))
                    .append("\n (constraint clearance (min ")
                    .append(n(e.getValue().clearance))
                    .append("mm))\n (constraint hole_clearance (min ")
                    .append(n(e.getValue().clearance))
                    .append("mm))\n (constraint hole_to_hole (min ")
                    .append(n(e.getValue().clearance))
                    .append("mm))\n");
            if (!condition.isEmpty()) out.append(" (condition ").append(q(condition)).append(")\n");
            out.append(")\n");
            if (out.length() > MAX_TEXT)
                throw new IllegalArgumentException("KiCad net rule export exceeds its text budget");
        }
        out.append(KiCadPairs.rules(p));
        if(out.length()>MAX_TEXT)throw new IllegalArgumentException("KiCad pair rule text budget exceeded");return out.toString();
    }

    static void readPolicies(Project p, String project, String dru) {
        Map<String, Object> root = ProjectCodec.object(Json.parse(project), "KiCad project");
        Map<String, Object> metadata =
                ProjectCodec.object(
                        ProjectCodec.required(root, "pcbcreator"), "supported policy manifest");
        if (!"net-policy-v1".equals(ProjectCodec.str(metadata, "format")))
            throw new IllegalArgumentException("Unsupported KiCad rule policy format");
        List<?> classes = ProjectCodec.list(metadata, "policies", NetRules.MAX_CLASSES + 1);
        if (classes.isEmpty()) throw new IllegalArgumentException("Missing Default net policy");
        for (int i = 0; i < classes.size(); i++) {
            Map<String, Object> m = ProjectCodec.object(classes.get(i), "net policy");
            Rules r = new Rules();
            r.clearance = ProjectCodec.num(m, "clearance");
            r.minTrack = ProjectCodec.num(m, "minTrack");
            r.minDrill = ProjectCodec.num(m, "minDrill");
            r.edgeClearance = ProjectCodec.num(m, "edgeClearance");
            String id = ProjectCodec.str(m, "id"), name = ProjectCodec.str(m, "name");
            if (i == 0) {
                if (!id.equals("Default") || !name.equals("Default"))
                    throw new IllegalArgumentException("First policy must be Default");
                p.rules = r;
            } else {
                NetClass c = new NetClass();
                c.id = id;
                c.name = name;
                c.rules = r;
                p.netClasses.add(c);
            }
        }
        Map<String, Object> assignments =
                ProjectCodec.object(
                        ProjectCodec.required(metadata, "assignments"), "policy assignments");
        for (Map.Entry<String, Object> e : assignments.entrySet()) {
            if (!(e.getValue() instanceof String))
                throw new IllegalArgumentException("Invalid class assignment");
            p.netClassAssignments.put(e.getKey(), (String) e.getValue());
        }
        KiCadPairs.read(metadata,p);ProjectValidator.validate(p);
        Map<String, Object> expected =
                ProjectCodec.object(Json.parse(project(p)), "expected native project");
        if (!ProjectCodec.required(root, "net_settings").equals(expected.get("net_settings"))
                || !ProjectCodec.required(root, "board").equals(expected.get("board")))
            throw new IllegalArgumentException(
                    "Native KiCad net settings contradict the authored complete policies");
        Map<String, Object> expectedMetadata = ProjectCodec.object(expected.get("pcbcreator"), "expected policy manifest");
        if (!Objects.equals(metadata.get("nativeCouplingMetrics"), expectedMetadata.get("nativeCouplingMetrics")))
            throw new IllegalArgumentException("Native projection allowance contradicts authored coupled geometry");if (!rules(p).equals(dru))
            throw new IllegalArgumentException(
                    "Edited or unsupported KiCad custom rules cannot be imported without policy"
                        + " loss");
    }
}
