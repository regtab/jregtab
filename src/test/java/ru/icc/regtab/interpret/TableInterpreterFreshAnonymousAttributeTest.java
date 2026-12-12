package ru.icc.regtab.interpret;

import org.junit.jupiter.api.Test;
import ru.icc.regtab.atp.AtpMatcher;
import ru.icc.regtab.atp.spec.TablePattern;
import ru.icc.regtab.itm.InterpretableTable;
import ru.icc.regtab.itm.syntax.TableSyntax;
import ru.icc.regtab.recordset.Recordset;
import ru.icc.regtab.rtl.RtlCompiler;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TableInterpreterFreshAnonymousAttributeTest {

    private static final String MIXED_COLLISION = """
            [ [VAL: '$a_1'->AVP, ()->REC] ]
            [ [VAL: ()->REC] ]
            """;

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
        TablePattern pattern = RtlCompiler.compile(rtl);
        InterpretableTable itm = AtpMatcher.match(pattern, syntax).orElseThrow();
        return pattern.transform(interpreter.interpret(itm));
    }

    private static List<List<String>> recordValues(Recordset rs) {
        return rs.records().stream()
                .map(record -> record.schema().attributes().stream().map(record::get).toList())
                .toList();
    }

    private static void assertOriginalAttributeNameRemainsOccupied(String operation) {
        Recordset rs = run("""
                [ [VAL: 'ND'->AVP, ()->REC] [ATTR: RT->%s] [VAL] ]
                [ [VAL: ()->REC] [ATTR: RT->%s] [VAL] ]
                """.formatted(operation, operation),
                new String[][]{{"0", "$a_1", "X"}, {"8", "$a_1", "X"}});

        assertEquals(List.of("ND", "$a_2"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("0", null),
                Arrays.asList(null, "8")), recordValues(rs));
    }

    @Test
    void mixedAnchorCollision_usesNextFreeName() {
        Recordset rs = run(MIXED_COLLISION, new String[][]{{"0"}, {"8"}});

        assertEquals(List.of("$a_1", "$a_2"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("0", null),
                Arrays.asList(null, "8")), recordValues(rs));
    }

    @Test
    void multipleOccupiedNames_skipAllOfThem() {
        Recordset rs = run("""
                [ [VAL: '$a_1'->AVP, ()->REC] [ATTR] ]
                [ [VAL: ()->REC] [ATTR] ]
                """, new String[][]{{"0", "$a_2"}, {"8", "$a_2"}});

        assertEquals(List.of("$a_1", "$a_3"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("0", null),
                Arrays.asList(null, "8")), recordValues(rs));
    }

    @Test
    void unvisitedAttributeItem_stillReservesItsName() {
        Recordset rs = run("""
                [ [VAL: 'ND'->AVP, ()->REC] [ATTR] ]
                [ [VAL: ()->REC] [ATTR] ]
                """, new String[][]{{"0", "$a_1"}, {"8", "$a_1"}});

        assertEquals(List.of("ND", "$a_2"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("0", null),
                Arrays.asList(null, "8")), recordValues(rs));
    }

    @Test
    void fillModifiedAttributeItem_originalNameStillReservesFreshName() {
        assertOriginalAttributeNameRemainsOccupied("FILL");
    }

    @Test
    void prefixModifiedAttributeItem_originalNameStillReservesFreshName() {
        assertOriginalAttributeNameRemainsOccupied("PREFIX");
    }

    @Test
    void suffixModifiedAttributeItem_originalNameStillReservesFreshName() {
        assertOriginalAttributeNameRemainsOccupied("SUFFIX");
    }

    @Test
    void allAnonymousWithCollision_useOneFreshAnchorAttribute() {
        Recordset rs = run("""
                [ [VAL: ()->REC] [ATTR] ]
                [ [VAL: ()->REC] [ATTR] ]
                """, new String[][]{{"0", "$a_1"}, {"8", "$a_1"}});

        assertEquals(List.of("$a_2"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                List.of("0"),
                List.of("8")), recordValues(rs));
    }

    @Test
    void mixedAnchorsAndAnonymousPosition_useDistinctFreshNames() {
        Recordset rs = run("""
                [ [VAL: '$a_1'->AVP, RT->REC] [VAL] ]
                [ [VAL: RT->REC] [VAL] ]
                """, new String[][]{{"0", "x"}, {"8", "y"}});

        assertEquals(List.of("$a_1", "$a_2", "$a_3"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("0", null, "x"),
                Arrays.asList(null, "8", "y")), recordValues(rs));
    }

    @Test
    void anonymousPositionAcrossRecords_reusesFreshName() {
        Recordset rs = run("""
                [ [VAL: RT->REC] [VAL] [ATTR] ]
                [ [VAL: RT->REC] [VAL] [ATTR] ]
                """, new String[][]{{"0", "x", "$a_1"}, {"8", "y", "$a_1"}});

        assertEquals(List.of("$a_2", "$a_3"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("0", "x"),
                Arrays.asList("8", "y")), recordValues(rs));
    }

    @Test
    void emptyAnchors_useFreshNameWithAndWithoutCollision() {
        Recordset withoutCollision = run("[ [VAL] ]", new String[][]{{"0"}});
        Recordset withCollision = run("[ [ATTR] ]", new String[][]{{"$a_1"}});

        assertEquals(List.of("$a_1"), withoutCollision.schema().attributes());
        assertTrue(withoutCollision.records().isEmpty());
        assertEquals(List.of("$a_2"), withCollision.schema().attributes());
        assertTrue(withCollision.records().isEmpty());
    }

    @Test
    void customTemplate_usesNextFreeName() {
        TableInterpreter interpreter = new TableInterpreter().withAnonymousAttributeTemplate("A%i");

        Recordset rs = run(interpreter, """
                [ [VAL: 'A1'->AVP, ()->REC] ]
                [ [VAL: ()->REC] ]
                """, new String[][]{{"0"}, {"8"}});

        assertEquals(List.of("A1", "A2"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("0", null),
                Arrays.asList(null, "8")), recordValues(rs));
    }

    @Test
    void noCollision_preservesCanonicalResult() {
        Recordset rs = run("""
                [ [VAL: 'ND'->AVP, ()->REC] ]
                [ [VAL: ()->REC] ]
                """, new String[][]{{"0"}, {"8"}});

        assertEquals(List.of("ND", "$a_1"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("0", null),
                Arrays.asList(null, "8")), recordValues(rs));
    }

    @Test
    void missingHandlerWithCollision_fillsOnlyMissingFields() {
        TableInterpreter interpreter = new TableInterpreter()
                .withMissingValueHandler(attribute -> "<" + attribute + ">");

        Recordset rs = run(interpreter, MIXED_COLLISION, new String[][]{{"0"}, {"8"}});

        assertEquals(List.of("$a_1", "$a_2"), rs.schema().attributes());
        assertEquals(Arrays.asList(
                Arrays.asList("0", "<$a_2>"),
                Arrays.asList("<$a_1>", "8")), recordValues(rs));
    }
}
