package ru.icc.regtab.interpret;

import org.junit.jupiter.api.Test;
import ru.icc.regtab.recordset.Record;
import ru.icc.regtab.recordset.Recordset;
import ru.icc.regtab.recordset.Schema;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class DelimitedFieldSplitTest {

    @Test
    void replacesWholeSchemaAndPadsWithEmptyStrings() {
        Recordset out = new DelimitedFieldSplit("/").apply(input());

        assertEquals(List.of("$a_1", "$a_2", "$a_3", "$a_4", "$a_5"), out.schema().attributes());
        assertEquals(List.of("a", "b", "p", "", ""), values(out.get(0)));
        assertEquals(List.of("c", "", "q", "r", "s"), values(out.get(1)));
        assertEquals(List.of("", "", "", "", ""), values(out.get(2)));
        assertEquals(List.of("", "", "t", "", ""), values(out.get(3)));
    }

    @Test
    void selectionLimitsSplittingAndMissingFieldsBecomeEmptyStrings() {
        Recordset out = new DelimitedFieldSplit("/", Set.of("X")).apply(input());

        assertEquals(List.of("$a_1", "$a_2", "$a_3"), out.schema().attributes());
        assertEquals(List.of("a", "b", "p"), values(out.get(0)));
        assertEquals(List.of("c", "", "q/r/s"), values(out.get(1)));
        assertEquals(List.of("", "", ""), values(out.get(2)));
        assertEquals(List.of("", "", "t"), values(out.get(3)));
    }

    @Test
    void noSplitReturnsInput() {
        Schema schema = new Schema(List.of("X"));
        Recordset in = new Recordset(schema, List.of(new Record(schema, new String[]{null})));

        assertSame(in, new DelimitedFieldSplit("/").apply(in));
    }

    private static Recordset input() {
        Schema schema = new Schema(List.of("X", "Y"));
        return new Recordset(schema, List.of(
                new Record(schema, new String[]{"a/b", "p"}),
                new Record(schema, new String[]{"c", "q/r/s"}),
                new Record(schema, new String[]{null, null}),
                new Record(schema, new String[]{"", "t"})));
    }

    private static List<String> values(Record record) {
        List<String> values = new ArrayList<>();
        for (String attribute : record.schema().attributes()) {
            values.add(record.get(attribute));
        }
        return values;
    }
}
