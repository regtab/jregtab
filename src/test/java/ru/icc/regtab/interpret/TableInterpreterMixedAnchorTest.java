package ru.icc.regtab.interpret;

import org.junit.jupiter.api.Test;
import ru.icc.regtab.atp.AtpMatcher;
import ru.icc.regtab.atp.spec.TablePattern;
import ru.icc.regtab.itm.InterpretableTable;
import ru.icc.regtab.itm.semantics.TableSemantics;
import ru.icc.regtab.itm.syntax.TableSyntax;
import ru.icc.regtab.recordset.Recordset;
import ru.icc.regtab.rtl.RtlCompiler;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TableInterpreterMixedAnchorTest {

    private static final String NAMED_THEN_ANONYMOUS = """
            [ [VAL: 'ND'->AVP, ()->REC] ]
            [ [VAL: ()->REC] ]
            """;

    private static Recordset run(TableInterpreter interpreter, String rtl, String... values) {
        TableSyntax syntax = new TableSyntax(values.length, 1);
        for (int r = 0; r < values.length; r++) {
            syntax.getCell(r, 0).setText(values[r]);
        }
        TablePattern pattern = RtlCompiler.compile(rtl);
        InterpretableTable itm = AtpMatcher.match(pattern, syntax).orElseThrow();
        return pattern.transform(interpreter.interpret(itm));
    }

    private static Recordset run(String rtl, String... values) {
        return run(new TableInterpreter(), rtl, values);
    }

    private static List<List<String>> rows(Recordset rs) {
        return rs.records().stream()
                .map(record -> record.schema().attributes().stream().map(record::get).toList())
                .toList();
    }

    @Test
    void namedThenAnonymous_preservesBothValues() {
        Recordset rs = run(NAMED_THEN_ANONYMOUS, "0", "8");

        assertEquals(List.of("ND", "$a_1"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("0", null),
                Arrays.asList(null, "8")), rows(rs));
    }

    @Test
    void anonymousThenNamed_keepsNamedAttributeFirstAndInputRecordOrder() {
        Recordset rs = run("""
                [ [VAL: ()->REC] ]
                [ [VAL: 'ND'->AVP, ()->REC] ]
                """, "8", "0");

        assertEquals(List.of("ND", "$a_1"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList(null, "8"),
                Arrays.asList("0", null)), rows(rs));
    }

    @Test
    void namedAndMultipleAnonymous_useOneAnonymousAnchorAttribute() {
        Recordset rs = run("""
                [ [VAL: 'ND'->AVP, ()->REC] ]
                [ [VAL: ()->REC] ]
                [ [VAL: ()->REC] ]
                [ [VAL: ()->REC] ]
                """, "0", "8", "9", "10");

        assertEquals(List.of("ND", "$a_1"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("0", null),
                Arrays.asList(null, "8"),
                Arrays.asList(null, "9"),
                Arrays.asList(null, "10")), rows(rs));
    }

    @Test
    void allNamed_doNotAddAnonymousAnchorAttribute() {
        Recordset rs = run("""
                [ [VAL: 'ND'->AVP, ()->REC] ]
                [ [VAL: 'ND'->AVP, ()->REC] ]
                """, "0", "8");

        assertEquals(List.of("ND"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                List.of("0"),
                List.of("8")), rows(rs));
    }

    @Test
    void allAnonymous_useOneAnonymousAnchorAttribute() {
        Recordset rs = run("""
                [ [VAL: ()->REC] ]
                [ [VAL: ()->REC] ]
                """, "0", "8");

        assertEquals(List.of("$a_1"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                List.of("0"),
                List.of("8")), rows(rs));
    }

    @Test
    void differentNamedAnchorAttributes_areStillRejected() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> run("""
                [ [VAL: 'ND'->AVP, ()->REC] ]
                [ [VAL: 'OTHER'->AVP, ()->REC] ]
                """, "0", "8"));

        assertTrue(e.getMessage().contains("not recordset-consistent"), e.getMessage());
    }

    @Test
    void emptyLiveAnchors_keepSingleAnonymousAttributeWithoutRecords() {
        InterpretableTable itm = new InterpretableTable(
                new TableSyntax(1, 1),
                new TableSemantics(Set.of(), Set.of(), List.of()));

        Recordset rs = new TableInterpreter().interpret(itm);

        assertEquals(List.of("$a_1"), rs.schema().attributes());
        assertTrue(rs.records().isEmpty());
    }

    @Test
    void customMissingValueHandler_fillsOnlyMissingFields() {
        TableInterpreter interpreter = new TableInterpreter()
                .withMissingValueHandler(attribute -> "<" + attribute + ">");

        Recordset rs = run(interpreter, NAMED_THEN_ANONYMOUS, "0", "8");

        assertEquals(List.of("ND", "$a_1"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("0", "<$a_1>"),
                Arrays.asList("<ND>", "8")), rows(rs));
    }
}
