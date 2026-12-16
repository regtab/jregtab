package ru.icc.regtab.itm.syntax;

import org.junit.jupiter.api.Test;
import ru.icc.regtab.atp.AtpMatcher;
import ru.icc.regtab.atp.match.SyntaxMatcher;
import ru.icc.regtab.atp.spec.ActionSpec;
import ru.icc.regtab.atp.spec.AtomicContentSpec;
import ru.icc.regtab.atp.spec.CellPattern;
import ru.icc.regtab.atp.spec.Quantifier;
import ru.icc.regtab.atp.spec.RowPattern;
import ru.icc.regtab.atp.spec.SubrowPattern;
import ru.icc.regtab.atp.spec.SubtablePattern;
import ru.icc.regtab.atp.spec.TablePattern;
import ru.icc.regtab.interpret.TableInterpreter;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TableSyntaxValidationTest {

    private static TableSyntax table(String... cells) {
        var syntax = new TableSyntax(1, cells.length);
        for (int c = 0; c < cells.length; c++) {
            syntax.getCell(0, c).setText(cells[c]);
        }
        return syntax;
    }

    private static SubrowPattern valSubrow() {
        return SubrowPattern.of(CellPattern.of(AtomicContentSpec.val()));
    }

    private static TablePattern rowOf(SubrowPattern... subrows) {
        return TablePattern.of(SubtablePattern.of(RowPattern.of(Quantifier.one(), subrows)));
    }

    private static List<List<Subrow>> fullWidthSubrows(int rows, int cols) {
        List<List<Subrow>> result = new ArrayList<>(rows);
        for (int r = 0; r < rows; r++) {
            result.add(List.of(new Subrow(0, cols - 1)));
        }
        return result;
    }

    @Test
    void defaultAndIncrementalLayoutsValidateAndMatch() {
        var syntax = table("A", "B", "C");
        syntax.validateLayout();
        syntax.defineSubrow(0, 0, 0);
        var incomplete = assertThrows(IllegalArgumentException.class, syntax::validateLayout);
        assertTrue(incomplete.getMessage().contains("row 0"));
        assertTrue(incomplete.getMessage().contains("cover 1 columns, expected 3"));
        syntax.defineSubrow(0, 1, 1);
        assertThrows(IllegalArgumentException.class, syntax::validateLayout);
        syntax.defineSubrow(0, 2, 2);
        syntax.validateLayout();

        assertTrue(AtpMatcher.match(rowOf(valSubrow(), valSubrow(), valSubrow()), syntax).isPresent());
        syntax.validateLayout();
        for (Cell cell : syntax.allCells()) {
            assertTrue(syntax.row(0).subrows().contains(cell.subrow()));
            assertTrue(syntax.subtables().contains(cell.subtable()));
        }
    }

    @Test
    void invalidRowsAreRejectedByValidateAndBothMatchingFacadesWithoutMutation() {
        var gap = table("A", "B", "C");
        gap.defineSubrow(0, 0, 0);
        gap.defineSubrow(0, 2, 2);
        List<Subrow> before = List.copyOf(gap.row(0).subrows());
        var atp = rowOf(valSubrow(), valSubrow(), valSubrow());
        var error = assertThrows(IllegalArgumentException.class, gap::validateLayout);
        assertTrue(error.getMessage().contains("row 0"));
        assertTrue(error.getMessage().contains("interval [2, 2]"));
        assertTrue(error.getMessage().contains("expected 1"));
        assertThrows(IllegalArgumentException.class, () -> AtpMatcher.match(atp, gap));
        assertThrows(IllegalArgumentException.class, () -> SyntaxMatcher.match(atp, gap));
        assertEquals(before, gap.row(0).subrows());

        var overlap = table("A", "B", "C");
        overlap.defineSubrow(0, 0, 1);
        overlap.defineSubrow(0, 1, 2);
        error = assertThrows(IllegalArgumentException.class, overlap::validateLayout);
        assertTrue(error.getMessage().contains("row 0"));
        assertTrue(error.getMessage().contains("interval [1, 2]"));
        assertTrue(error.getMessage().contains("expected 2"));

        var outOfRange = new TableSyntax(1, 3);
        outOfRange.row(0).clearSubrows();
        outOfRange.row(0).addSubrow(new Subrow(0, 3));
        error = assertThrows(IllegalArgumentException.class, outOfRange::validateLayout);
        assertTrue(error.getMessage().contains("row 0"));
        assertTrue(error.getMessage().contains("interval [0, 3]"));
        assertTrue(error.getMessage().contains("column count 3"));

        var emptyRow = new TableSyntax(1, 3);
        emptyRow.row(0).clearSubrows();
        error = assertThrows(IllegalArgumentException.class, emptyRow::validateLayout);
        assertTrue(error.getMessage().contains("row 0"));
        assertTrue(error.getMessage().contains("cover 0 columns, expected 3"));
    }

    @Test
    void subtableValidationReportsExpectedCoverageAndBoundsAtomically() {
        var syntax = new TableSyntax(1, 3);
        List<Subtable> oldSubtables = List.copyOf(syntax.subtables());
        List<Subrow> oldSubrows = List.copyOf(syntax.row(0).subrows());
        var error = assertThrows(IllegalArgumentException.class,
                () -> syntax.replaceMatchedStructure(List.of(), fullWidthSubrows(1, 3)));
        assertTrue(error.getMessage().contains("cover 0 rows, expected 1"));
        assertEquals(oldSubtables, syntax.subtables());
        assertEquals(oldSubrows, syntax.row(0).subrows());

        error = assertThrows(IllegalArgumentException.class, () -> syntax.replaceMatchedStructure(
                List.of(new Subtable(0, 1)), fullWidthSubrows(1, 3)));
        assertTrue(error.getMessage().contains("interval [0, 1]"));
        assertTrue(error.getMessage().contains("row count 1"));

        var threeRows = new TableSyntax(3, 1);
        error = assertThrows(IllegalArgumentException.class, () -> threeRows.replaceMatchedStructure(
                List.of(new Subtable(0, 0), new Subtable(2, 2)), fullWidthSubrows(3, 1)));
        assertTrue(error.getMessage().contains("starts at row 2, expected 1"));
    }

    @Test
    void interpretationRevalidatesChangedSyntaxAndKeepsReferencesConsistent() {
        var syntax = table("A", "B");
        var atp = TablePattern.of(SubtablePattern.of(RowPattern.of(
                CellPattern.of(AtomicContentSpec.val(ActionSpec.rec())),
                CellPattern.of(AtomicContentSpec.val()))));
        var itm = AtpMatcher.match(atp, syntax).orElseThrow();
        var interpreter = new TableInterpreter();
        assertEquals(1, interpreter.interpret(itm).size());

        syntax.defineSubrow(0, 0, 0);
        var error = assertThrows(IllegalArgumentException.class, () -> interpreter.interpret(itm));
        assertTrue(error.getMessage().contains("row 0"));
        assertTrue(error.getMessage().contains("cover 1 columns, expected 2"));
        assertSame(syntax.row(0).subrows().getFirst(), syntax.getCell(0, 0).subrow());
        assertNull(syntax.getCell(0, 1).subrow());
        assertTrue(syntax.subtables().contains(syntax.getCell(0, 1).subtable()));
        assertEquals(1, syntax.row(0).subrows().size());
    }
}
