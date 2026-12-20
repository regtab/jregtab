package ru.icc.regtab.interpret;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import ru.icc.regtab.atp.AtpMatcher;
import ru.icc.regtab.itm.syntax.TableSyntax;
import ru.icc.regtab.recordset.Recordset;
import ru.icc.regtab.rtl.RtlCompiler;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TableInterpreterOccurrenceAssociationTest {

    private static Recordset run(String rtl, String[][] input) {
        return run(new TableInterpreter(), rtl, input);
    }

    private static Recordset run(TableInterpreter interpreter, String rtl, String[][] input) {
        TableSyntax syntax = new TableSyntax(input.length, input[0].length);
        for (int r = 0; r < input.length; r++) {
            for (int c = 0; c < input[r].length; c++) {
                syntax.getCell(r, c).setText(input[r][c]);
            }
        }
        var pattern = RtlCompiler.compile(rtl);
        var itm = AtpMatcher.match(pattern, syntax).orElseThrow();
        return pattern.transform(interpreter.interpret(itm));
    }

    private static List<List<String>> rows(Recordset rs) {
        return rs.records().stream()
                .map(record -> rs.schema().attributes().stream().map(record::get).toList())
                .toList();
    }

    @ParameterizedTest
    @EnumSource(SchemaConstructionStrategy.class)
    void reusedLiveAnchor_keepsOccurrenceValues(SchemaConstructionStrategy strategy) {
        Recordset rs = run(new TableInterpreter().withStrategy(strategy),
                "[ [VAL: ()->REC] [VAL: LT->REC] ]", new String[][]{{"A", "B"}});

        assertEquals(List.of("$a_1", "$a_2"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("A", null),
                Arrays.asList("B", "A")), rows(rs));
    }

    @ParameterizedTest
    @EnumSource(SchemaConstructionStrategy.class)
    void reusedAnonymousItem_atDifferentPositions(SchemaConstructionStrategy strategy) {
        Recordset rs = run(new TableInterpreter().withStrategy(strategy),
                "[ [VAL: 'X'->REC] [VAL: ('X','X')->REC] ]", new String[][]{{"A", "B"}});

        assertEquals(List.of("$a_1", "$a_2", "$a_3"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("A", "X", null),
                Arrays.asList("B", "X", "X")), rows(rs));
    }

    @Test
    void anonymousAnchorRecord_preservesNamedLiveAnchorOccurrence() {
        Recordset rs = run("[ [VAL: 'ND'->AVP, ()->REC] [VAL: LT->REC] ]", new String[][]{{"A", "B"}});

        assertEquals(List.of("ND", "$a_1"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("A", null),
                Arrays.asList("A", "B")), rows(rs));
    }

    @Test
    void mixedAnchors_keepCanonicalOutput() {
        Recordset rs = run("""
                [ [VAL: 'ND'->AVP, ()->REC] ]
                [ [VAL: ()->REC] ]
                """, new String[][]{{"0"}, {"8"}});

        assertEquals(List.of("ND", "$a_1"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("0", null),
                Arrays.asList(null, "8")), rows(rs));
    }

    @Test
    void sameAnonymousItemAtSamePosition_preservesDuplicateRecords() {
        Recordset rs = run("[ [VAL: 'X'->REC] ]+", new String[][]{{"A"}, {"A"}});

        assertEquals(List.of("$a_1", "$a_2"), rs.schema().attributes());
        assertEquals(List.of(List.of("A", "X"), List.of("A", "X")), rows(rs));
    }

    @Test
    void freshNames_avoidCollisionsWithCustomTemplate() {
        String rtl = "[ [VAL: 'X'->REC] [ATTR] ]";
        Recordset defaults = run(rtl, new String[][]{{"A", "$a_1"}});
        Recordset custom = run(new TableInterpreter().withAnonymousAttributeTemplate("A%i"),
                rtl, new String[][]{{"A", "A1"}});

        assertEquals(List.of("$a_2", "$a_3"), defaults.schema().attributes());
        assertEquals(List.of(List.of("A", "X")), rows(defaults));
        assertEquals(List.of("A2", "A3"), custom.schema().attributes());
        assertEquals(List.of(List.of("A", "X")), rows(custom));
    }

    @Test
    void missingHandlerAndEmptyState_keepTheirSemantics() {
        Recordset withHandler = run(new TableInterpreter().withMissingValueHandler(a -> "<" + a + ">"),
                "[ [VAL: ()->REC] [VAL: LT->REC] ]", new String[][]{{"A", "B"}});
        Recordset empty = run("[ [VAL] ]", new String[][]{{"A"}});

        assertEquals(List.of("$a_1", "$a_2"), withHandler.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("A", "<$a_2>"),
                Arrays.asList("B", "A")), rows(withHandler));
        assertEquals(List.of("$a_1"), empty.schema().attributes());
        assertEquals(List.of(), empty.records());
    }

    @Test
    void workedExample_isUnchanged() {
        Recordset rs = run("""
                [ [] [VAL: 'AIRLINE'->AVP]+ ]
                [ [VAL: 'AIRPORT'->AVP]
                  [VAL: (COL, ROW, CL)->REC, 'ND'->AVP " " VAL: 'MON'->AVP]+ ]+
                """, new String[][]{
                {"", "CA", "HU"},
                {"IKT", "0 Jan", "8 Feb"},
                {"SVO", "31 Jan", "40 Feb"}
        });

        assertEquals(List.of("ND", "AIRLINE", "AIRPORT", "MON"), rs.schema().attributes());
        assertEquals(List.of(
                List.of("0", "CA", "IKT", "Jan"),
                List.of("8", "HU", "IKT", "Feb"),
                List.of("31", "CA", "SVO", "Jan"),
                List.of("40", "HU", "SVO", "Feb")), rows(rs));
    }
}
