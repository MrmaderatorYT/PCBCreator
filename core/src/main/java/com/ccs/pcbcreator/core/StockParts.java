package com.ccs.pcbcreator.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Additional nominal packages in millimetres. Existing IDs and definitions remain unchanged. */
final class StockParts {
    private StockParts() {}

    static void appendTo(List<Part> parts) {
        // Imperial case code, body X/Y, land pitch and land X/Y.
        chip(parts, "0402", 1, .5, 1, .55, .65);
        chip(parts, "0603", 1.6, .8, 1.6, .85, .95);
        chip(parts, "0805", 2, 1.25, 2, 1.05, 1.4);
        chip(parts, "1206", 3.2, 1.6, 3.2, 1.2, 1.8);
        chip(parts, "1210", 3.2, 2.5, 3.2, 1.2, 2.7);
        chip(parts, "2010", 5, 2.5, 5, 1.4, 2.7);
        chip(parts, "2512", 6.3, 3.2, 6.3, 1.5, 3.4);
        parts.add(
                Library.polar(
                        "resistor_din0204",
                        "Axial resistor DIN0204",
                        "Passive",
                        "R",
                        "10k",
                        7.62,
                        3.7,
                        1.9,
                        1.6,
                        .8,
                        "1",
                        "2"));
        parts.add(
                Library.polar(
                        "resistor_din0411",
                        "Axial resistor DIN0411",
                        "Passive",
                        "R",
                        "10k",
                        15.24,
                        9.9,
                        3.6,
                        2,
                        1,
                        "1",
                        "2"));
        for (int d : new int[] {6, 8, 10, 12, 16}) {
            double diameter = d == 6 ? 6.3 : d == 12 ? 12.5 : d;
            parts.add(
                    Library.polar(
                            "capacitor_electrolytic_" + d,
                            "Electrolytic capacitor "
                                    + (d == 6 ? "6.3" : d == 12 ? "12.5" : d)
                                    + " mm",
                            "Passive",
                            "C",
                            "100u",
                            d == 6 ? 2.5 : d == 8 ? 3.5 : d <= 12 ? 5 : 7.5,
                            diameter,
                            diameter,
                            2,
                            1,
                            "+",
                            "-"));
        }
        parts.add(
                Library.polar(
                        "capacitor_film_5",
                        "Film capacitor 5 mm pitch",
                        "Passive",
                        "C",
                        "100n",
                        5,
                        7.2,
                        3.5,
                        1.6,
                        .8,
                        "1",
                        "2"));
        parts.add(
                Library.polar(
                        "capacitor_film_10",
                        "Film capacitor 10 mm pitch",
                        "Passive",
                        "C",
                        "470n",
                        10,
                        12,
                        5,
                        1.8,
                        .9,
                        "1",
                        "2"));
        parts.add(
                Library.polar(
                        "led_3mm",
                        "LED 3 mm",
                        "Semiconductor",
                        "D",
                        "RED",
                        2.54,
                        3.8,
                        3.8,
                        1.6,
                        .8,
                        "K",
                        "A"));
        parts.add(
                Library.polar(
                        "led_10mm",
                        "LED 10 mm",
                        "Semiconductor",
                        "D",
                        "RED",
                        2.54,
                        11,
                        11,
                        1.8,
                        .9,
                        "K",
                        "A"));
        parts.add(
                Library.polar(
                        "diode_do35",
                        "Signal diode DO-35",
                        "Semiconductor",
                        "D",
                        "1N4148",
                        7.62,
                        4,
                        2,
                        1.6,
                        .8,
                        "K",
                        "A"));
        parts.add(
                smd(
                        "diode_sod323",
                        "Diode SOD-323",
                        "Semiconductor",
                        "D",
                        "1N4148WS",
                        1.7,
                        1.25,
                        2.3,
                        .8,
                        .9));
        parts.add(
                smd(
                        "diode_sma",
                        "Schottky diode SMA",
                        "Semiconductor",
                        "D",
                        "SS14",
                        4.5,
                        2.8,
                        4.4,
                        1.6,
                        1.8));
        parts.add(
                smd(
                        "diode_smb",
                        "Schottky diode SMB",
                        "Semiconductor",
                        "D",
                        "SS34",
                        4.6,
                        3.6,
                        4.6,
                        2.1,
                        2.3));
        parts.add(
                smd(
                        "fuse_1206",
                        "Chip fuse 1206",
                        "Protection",
                        "F",
                        "1A",
                        3.2,
                        1.6,
                        3.2,
                        1.2,
                        1.8));
        parts.add(
                smd(
                        "fuse_1812",
                        "PTC fuse 1812",
                        "Protection",
                        "F",
                        "500mA",
                        4.5,
                        3.2,
                        4.5,
                        1.5,
                        3.5));
        parts.add(
                Library.polar(
                        "crystal_hc49s",
                        "Crystal HC-49/S vertical",
                        "Passive",
                        "Y",
                        "8MHz",
                        4.88,
                        11,
                        4.7,
                        1.7,
                        .8,
                        "1",
                        "2"));
        parts.add(
                Library.polar(
                        "crystal_watch",
                        "Watch crystal 2 × 6 mm vertical",
                        "Passive",
                        "Y",
                        "32.768kHz",
                        1.5,
                        2,
                        2,
                        1.1,
                        .5,
                        "1",
                        "2"));
        parts.add(
                Library.three(
                        "npn_bc547",
                        "NPN transistor TO-92 CBE",
                        "Q",
                        "BC547",
                        new String[] {"C", "B", "E"},
                        new String[] {"passive", "input", "passive"},
                        false));
        parts.add(
                Library.three(
                        "pnp_bc557",
                        "PNP transistor TO-92 CBE",
                        "Q",
                        "BC557",
                        new String[] {"C", "B", "E"},
                        new String[] {"passive", "input", "passive"},
                        false));
        parts.add(
                Library.three(
                        "nmos_to220",
                        "N-MOSFET TO-220",
                        "Q",
                        "IRLZ44N",
                        new String[] {"G", "D", "S"},
                        new String[] {"input", "passive", "passive"},
                        true));
        parts.add(
                Library.three(
                        "lm317_to220",
                        "LM317 regulator TO-220",
                        "U",
                        "LM317",
                        new String[] {"ADJ", "OUT", "IN"},
                        new String[] {"input", "power_out", "power_in"},
                        true));
        parts.add(
                Library.three(
                        "lm7812_to220",
                        "7812 regulator TO-220",
                        "U",
                        "7812",
                        new String[] {"IN", "GND", "OUT"},
                        new String[] {"power_in", "power_in", "power_out"},
                        true));

        for (int rows : new int[] {1, 5, 7, 8, 9, 10, 12, 14, 15, 16, 20, 40})
            header(parts, rows, 1);
        for (int rows : new int[] {2, 4, 5, 6, 7, 8, 10, 13, 16, 20}) header(parts, rows, 2);
        for (int n : new int[] {3, 4, 5, 6, 8, 10, 12})
            parts.add(
                    Library.header(
                            "terminal_" + n,
                            n,
                            1,
                            5.08,
                            "Terminal block " + n + " positions",
                            "J"));

        // Reuse the original pin maps for the narrow SOIC versions.
        for (Part part : new ArrayList<>(parts)) {
            if (part.id.equals("ne555_dip8")
                    || part.id.equals("lm358_dip8")
                    || part.id.equals("74hc595_dip16")) parts.add(soic(part));
        }
        for (String model : new String[] {"ATtiny25", "ATtiny45", "ATtiny85"})
            parts.add(
                    dip(
                            model + " AVR",
                            "PB5/RESET PB3 PB4 GND PB0/MOSI PB1/MISO PB2/SCK VCC",
                            "BBBPBBBP"));
        pair(parts, "24LC256 I²C EEPROM", "A0 A1 A2 VSS SDA SCL WP VCC", "IIIPBIIP");
        pair(parts, "LM386 audio amp", "GAIN IN- IN+ GND OUT VS BYPASS GAIN", "-IIPOP--");
        pair(parts, "LM393 dual comparator", "OUT1 IN1- IN1+ GND IN2+ IN2- OUT2 VCC", "CIIPIICP");
        pair(parts, "TL072 dual op amp", "OUT1 IN1- IN1+ V- IN2+ IN2- OUT2 V+", "OIIPIIOP");
        pair(
                parts,
                "LM324 quad op amp",
                "OUT1 IN1- IN1+ V+ IN2+ IN2- OUT2 OUT3 IN3- IN3+ V- IN4+ IN4- OUT4",
                "OIIPIIOOIIPIIO");
        for (String gate : new String[] {"74HC00 NAND", "74HC08 AND", "74HC32 OR", "74HC86 XOR"})
            pair(parts, gate, "1A 1B 1Y 2A 2B 2Y GND 3Y 3A 3B 4Y 4A 4B VCC", "IIOIIOPOIIOIIP");
        for (String gate : new String[] {"74HC04 inverter", "74HC14 Schmitt inverter"})
            pair(parts, gate, "1A 1Y 2A 2Y 3A 3Y GND 4Y 4A 5Y 5A 6Y 6A VCC", "IOIOIOPOIOIOIP");
        pair(
                parts,
                "ULN2003A driver",
                "1B 2B 3B 4B 5B 6B 7B E COM 7C 6C 5C 4C 3C 2C 1C",
                "IIIIIIIP-CCCCCCC");
        parts.add(
                dip(
                        "L293D motor driver",
                        "EN12 1A 1Y GND GND 2Y 2A VCC2 EN34 3A 3Y GND GND 4Y 4A VCC1",
                        "IIOPPOIPIIOPPOIP"));
        parts.add(dip("PC817 optocoupler", "A K E C", "---C"));
    }

    private static void header(List<Part> parts, int rows, int columns) {
        String size = String.format(Locale.ROOT, "%dx%02d", columns, rows);
        parts.add(Library.header("header_" + size, rows, columns, 2.54, "Pin header " + size, "J"));
    }

    private static void chip(
            List<Part> parts, String size, double w, double h, double pitch, double x, double y) {
        if (!size.equals("0603") && !size.equals("0805"))
            parts.add(
                    smd(
                            "resistor_" + size,
                            "Resistor " + size,
                            "Passive",
                            "R",
                            "10k",
                            w,
                            h,
                            pitch,
                            x,
                            y));
        if (!size.equals("0805"))
            parts.add(
                    smd(
                            "capacitor_" + size,
                            "Capacitor " + size,
                            "Passive",
                            "C",
                            "100n",
                            w,
                            h,
                            pitch,
                            x,
                            y));
        if (w <= 3.2)
            parts.add(
                    smd(
                            "inductor_" + size,
                            "Chip inductor " + size,
                            "Passive",
                            "L",
                            "1u",
                            w,
                            h,
                            pitch,
                            x,
                            y));
        if (!size.equals("0805") && w <= 3.2 && h < 2)
            parts.add(
                    smd(
                            "led_" + size,
                            "LED " + size,
                            "Semiconductor",
                            "D",
                            "RED",
                            w,
                            h,
                            pitch,
                            x,
                            y));
    }

    private static Part smd(
            String id,
            String name,
            String category,
            String prefix,
            String value,
            double w,
            double h,
            double pitch,
            double x,
            double y) {
        boolean diode = prefix.equals("D");
        return new Part(
                id,
                name,
                category,
                prefix,
                value,
                w,
                h,
                Arrays.asList(
                        new Pin("1", diode ? "K" : "1", "passive", -6, 0),
                        new Pin("2", diode ? "A" : "2", "passive", 6, 0)),
                Arrays.asList(
                        new Pad("1", -pitch / 2, 0, x, y, 0, false),
                        new Pad("2", pitch / 2, 0, x, y, 0, false)));
    }

    private static void pair(List<Part> parts, String name, String pins, String types) {
        Part dip = dip(name, pins, types);
        parts.add(dip);
        parts.add(soic(dip));
    }

    private static Part dip(String name, String pins, String types) {
        String[] labels = pins.split(" ");
        String[] electrical = new String[labels.length];
        if (types.length() != labels.length) throw new IllegalArgumentException(name);
        for (int i = 0; i < electrical.length; i++) {
            switch (types.charAt(i)) {
                case 'I':
                    electrical[i] = "input";
                    break;
                case 'O':
                    electrical[i] = "output";
                    break;
                case 'P':
                    electrical[i] = "power_in";
                    break;
                case 'C':
                    electrical[i] = "open_collector";
                    break;
                case 'B':
                    electrical[i] = "bidirectional";
                    break;
                case '-':
                    electrical[i] = "passive";
                    break;
                default:
                    throw new IllegalArgumentException(name);
            }
        }
        String id = name.split(" ")[0].toLowerCase(Locale.ROOT) + "_dip" + labels.length;
        return Library.dip(id, name + " DIP-" + labels.length, "U", labels, electrical, 7.62);
    }

    private static Part soic(Part dip) {
        int side = dip.pins.size() / 2;
        List<Pad> pads = new ArrayList<>();
        for (int i = 0; i < dip.pins.size(); i++) {
            int row = i < side ? i : 2 * side - 1 - i;
            pads.add(
                    new Pad(
                            dip.pins.get(i).number,
                            i < side ? -2.7 : 2.7,
                            (row - (side - 1) / 2.0) * 1.27,
                            1.55,
                            .6,
                            0,
                            false));
        }
        return new Part(
                dip.id.replace("_dip", "_soic"),
                dip.name.replace("DIP-", "SOIC-"),
                dip.category,
                dip.prefix,
                dip.defaultValue,
                3.9,
                side == 4 ? 4.9 : side == 7 ? 8.65 : 9.9,
                dip.pins,
                pads);
    }
}
