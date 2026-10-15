package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Free-form authored references remain unambiguous through grouped CSV and its raw JSON list. */
public final class AssemblyReferenceTest {
    @Test
    public void whitespaceQuotesAndUnicodeReferencesSurviveOneGroupedRow() {
        Project p = fixture("R 1", "R\t2", "R\n3", "R\"4", "R Ω");
        List<List<String>> rows = csv(AssemblyExporter.bom(p, ""));
        assertEquals(2, rows.size());
        int references = rows.get(0).indexOf("ReferenceListJSON");
        assertTrue(references >= 0);
        List<String> sorted = new ArrayList<>(Arrays.asList("R 1", "R\t2", "R\n3", "R\"4", "R Ω"));
        sorted.sort(String::compareTo);
        assertEquals(sorted, Json.parse(rows.get(1).get(references)));
        assertEquals("5", rows.get(1).get(rows.get(0).indexOf("Quantity")));
        assertEquals(String.join(" ", sorted), rows.get(1).get(0));
        assertEquals("FITTED", rows.get(1).get(rows.get(0).indexOf("Fit")));
    }

    @Test
    public void formulaNeutralizationDoesNotRewriteRawReferenceIdentityOrDnpGrouping() {
        Project p = fixture("  =SUM(1,2)", "+P2", "@P3");
        p.components.get(2).fitted = false;
        List<List<String>> rows = csv(AssemblyExporter.bom(p, ""));
        assertEquals(3, rows.size());
        int list = rows.get(0).indexOf("ReferenceListJSON");
        int fit = rows.get(0).indexOf("Fit");
        int quantity = rows.get(0).indexOf("Quantity");
        List<String> recovered = new ArrayList<>();
        for (int i = 1; i < rows.size(); i++) {
            List<?> exact = (List<?>) Json.parse(rows.get(i).get(list));
            assertEquals(Integer.parseInt(rows.get(i).get(quantity)), exact.size());
            for (Object ref : exact) recovered.add((String) ref);
            assertTrue(
                    "Readable formula prefixes remain neutralized",
                    rows.get(i).get(0).startsWith("'"));
            if (rows.get(i).get(fit).equals("DNP")) assertEquals(Arrays.asList("@P3"), exact);
        }
        recovered.sort(String::compareTo);
        assertEquals(Arrays.asList("  =SUM(1,2)", "+P2", "@P3"), recovered);
    }

    private static Project fixture(String... references) {
        Project p = Project.blank("Reference identity");
        for (int i = 0; i < references.length; i++) {
            Component c = new Component();
            c.id = "reference-" + i;
            c.libraryId = "resistor_0805";
            c.reference = references[i];
            c.value = "10k";
            p.components.add(c);
        }
        ProjectValidator.validate(p);
        return p;
    }

    /** Independent quoted-CSV interpretation, including embedded LF/tab/escaped quote cells. */
    private static List<List<String>> csv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '"') {
                if (quoted && i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    cell.append('"');
                    i++;
                } else quoted = !quoted;
            } else if (ch == ',' && !quoted) {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (ch == '\n' && !quoted) {
                if (cell.length() > 0 && cell.charAt(cell.length() - 1) == '\r')
                    cell.setLength(cell.length() - 1);
                row.add(cell.toString());
                rows.add(row);
                row = new ArrayList<>();
                cell.setLength(0);
            } else cell.append(ch);
        }
        assertFalse(quoted);
        assertTrue(row.isEmpty() && cell.length() == 0);
        return rows;
    }
}
