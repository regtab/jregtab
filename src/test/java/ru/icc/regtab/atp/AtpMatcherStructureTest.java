package ru.icc.regtab.atp;

import org.junit.jupiter.api.Test;
import ru.icc.regtab.atp.spec.AtomicContentSpec;
import ru.icc.regtab.atp.spec.CellMatchCondition;
import ru.icc.regtab.atp.spec.CellPattern;
import ru.icc.regtab.atp.spec.CellPredicate;
import ru.icc.regtab.atp.spec.CompoundContentSpec;
import ru.icc.regtab.atp.spec.Quantifier;
import ru.icc.regtab.atp.spec.RowPattern;
import ru.icc.regtab.atp.spec.SubrowPattern;
import ru.icc.regtab.atp.spec.SubtablePattern;
import ru.icc.regtab.atp.spec.TablePattern;
import ru.icc.regtab.itm.syntax.Cell;
import ru.icc.regtab.itm.syntax.Row;
import ru.icc.regtab.itm.syntax.Subrow;
import ru.icc.regtab.itm.syntax.Subtable;
import ru.icc.regtab.itm.syntax.TableSyntax;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtpMatcherStructureTest {

    private static TableSyntax table(String[]... data) {
        var syntax = new TableSyntax(data.length, data[0].length);
        for (int r = 0; r < data.length; r++) {
            for (int c = 0; c < data[r].length; c++) {
                syntax.getCell(r, c).setText(data[r][c]);
            }
        }
        return syntax;
    }

    private static SubrowPattern valSubrow() {
        return SubrowPattern.of(CellPattern.of(AtomicContentSpec.val()));
    }

    private static TablePattern rowOf(SubrowPattern... subrows) {
        return TablePattern.of(SubtablePattern.of(RowPattern.of(Quantifier.one(), subrows)));
    }

    private static List<String> subrowIntervals(TableSyntax syntax, int row) {
        return syntax.row(row).subrows().stream()
                .map(subrow -> subrow.colStart() + ".." + subrow.colEnd())
                .toList();
    }

    private static void assertCompleteMembership(TableSyntax syntax) {
        int nextRow = 0;
        for (Subtable subtable : syntax.subtables()) {
            assertEquals(nextRow, subtable.rowStart());
            for (int r = subtable.rowStart(); r <= subtable.rowEnd(); r++) {
                assertSame(subtable, syntax.row(r).subtable());
                for (int c = 0; c < syntax.numCols(); c++) {
                    assertSame(subtable, syntax.getCell(r, c).subtable());
                }
            }
            nextRow = subtable.rowEnd() + 1;
        }
        assertEquals(syntax.numRows(), nextRow);
        for (Row row : syntax.rows()) {
            int nextCol = 0;
            for (Subrow subrow : row.subrows()) {
                assertEquals(nextCol, subrow.colStart());
                for (int c = subrow.colStart(); c <= subrow.colEnd(); c++) {
                    Cell cell = syntax.getCell(row.index(), c);
                    assertSame(subrow, cell.subrow());
                    assertTrue(subrow.cells().contains(cell));
                }
                nextCol = subrow.colEnd() + 1;
            }
            assertEquals(syntax.numCols(), nextCol);
        }
    }

    @Test
    void repeatedMatchDoesNotDuplicateSubrows() {
        var syntax = table(new String[]{"A", "B"});
        var atp = rowOf(valSubrow(), valSubrow());

        assertTrue(AtpMatcher.match(atp, syntax).isPresent());
        assertEquals(List.of("0..0", "1..1"), subrowIntervals(syntax, 0));
        assertTrue(AtpMatcher.match(atp, syntax).isPresent());
        assertEquals(List.of("0..0", "1..1"), subrowIntervals(syntax, 0));
        assertCompleteMembership(syntax);
    }

    @Test
    void matchReplacesOneNonDefaultPartitionWithAnother() {
        var syntax = table(new String[]{"A", "B", "C"});
        syntax.defineSubrow(0, 0, 1);
        syntax.defineSubrow(0, 2, 2);
        var atp = rowOf(
                valSubrow(),
                SubrowPattern.of(CellPattern.of(Quantifier.exactly(2), AtomicContentSpec.val())));

        assertTrue(AtpMatcher.match(atp, syntax).isPresent());
        assertEquals(List.of("0..0", "1..2"), subrowIntervals(syntax, 0));
        assertCompleteMembership(syntax);
    }

    @Test
    void semanticRejectionPreservesNonDefaultStructureAndReferences() {
        var syntax = table(new String[]{"left:value", "plain"});
        syntax.defineSubrow(0, 0, 0);
        syntax.defineSubrow(0, 1, 1);
        List<Subtable> oldSubtables = List.copyOf(syntax.subtables());
        List<Subrow> oldSubrows = List.copyOf(syntax.row(0).subrows());
        List<Subrow> oldRefs = syntax.allCells().stream().map(Cell::subrow).toList();
        CompoundContentSpec colonPair = CompoundContentSpec.of(
                AtomicContentSpec.val(),
                CompoundContentSpec.Segment.of(":", AtomicContentSpec.val()));
        var atp = TablePattern.of(SubtablePattern.of(RowPattern.of(Quantifier.one(),
                SubrowPattern.of(CellPattern.of(Quantifier.oneOrMore(), colonPair)),
                SubrowPattern.of(CellPattern.of(Quantifier.zeroOrMore(), colonPair)))));

        assertTrue(AtpMatcher.match(atp, syntax).isEmpty());
        assertEquals(oldSubtables, syntax.subtables());
        assertEquals(oldSubrows, syntax.row(0).subrows());
        for (int c = 0; c < syntax.numCols(); c++) {
            assertSame(oldRefs.get(c), syntax.getCell(0, c).subrow());
        }
        assertCompleteMembership(syntax);
    }

    @Test
    void failedSearchPreservesNonDefaultStructure() {
        var syntax = table(new String[]{"A", "B", "C"});
        syntax.defineSubtables(0);
        syntax.defineSubrow(0, 0, 1);
        syntax.defineSubrow(0, 2, 2);
        List<Subrow> oldSubrows = List.copyOf(syntax.row(0).subrows());
        var atp = rowOf(valSubrow(), valSubrow());

        assertTrue(AtpMatcher.match(atp, syntax).isEmpty());
        assertEquals(oldSubrows, syntax.row(0).subrows());
        assertEquals(List.of("0..1", "2..2"), subrowIntervals(syntax, 0));
        assertCompleteMembership(syntax);
    }

    @Test
    void zeroWidthMatchesLeaveCompleteNonEmptyPartitions() {
        var blankStar = SubrowPattern.of(CellPattern.of(
                new CellMatchCondition(CellPredicate.Blank.INSTANCE), Quantifier.zeroOrMore(), null));
        var rowSyntax = table(new String[]{"x", "1"});
        assertTrue(AtpMatcher.match(rowOf(valSubrow(), blankStar, valSubrow()), rowSyntax).isPresent());
        assertEquals(List.of("0..0", "1..1"), subrowIntervals(rowSyntax, 0));
        assertCompleteMembership(rowSyntax);

        var tableSyntax = table(new String[]{"A"});
        var atp = TablePattern.of(
                SubtablePattern.of(Quantifier.oneOrMore(), RowPattern.of(Quantifier.zeroOrMore(),
                        CellPattern.of(new CellMatchCondition(CellPredicate.Blank.INSTANCE),
                                Quantifier.one(), null))),
                SubtablePattern.of(RowPattern.of(CellPattern.of(AtomicContentSpec.val()))));
        assertTrue(AtpMatcher.match(atp, tableSyntax).isPresent());
        assertEquals(1, tableSyntax.subtables().size());
        assertCompleteMembership(tableSyntax);
    }

    @Test
    void incrementalBuilderRebuildsReferencesWithoutRequiringCompleteRows() {
        var syntax = new TableSyntax(1, 3);
        assertCompleteMembership(syntax);
        Subrow oldDefault = syntax.row(0).subrows().getFirst();
        Subtable subtable = syntax.subtables().getFirst();

        syntax.defineSubrow(0, 0, 0);
        assertNotSame(oldDefault, syntax.getCell(0, 0).subrow());
        assertNull(syntax.getCell(0, 1).subrow());
        assertNull(syntax.getCell(0, 2).subrow());
        assertFalse(syntax.row(0).subrows().contains(oldDefault));
        assertSame(subtable, syntax.getCell(0, 1).subtable());

        syntax.defineSubrow(0, 1, 1);
        syntax.defineSubrow(0, 2, 2);
        assertEquals(List.of("0..0", "1..1", "2..2"), subrowIntervals(syntax, 0));
        assertCompleteMembership(syntax);
    }

    @Test
    void invalidMatchedStructureDoesNotPartiallyReplaceInput() {
        var syntax = new TableSyntax(1, 3);
        syntax.defineSubrow(0, 0, 0);
        syntax.defineSubrow(0, 1, 2);
        List<Subrow> oldSubrows = List.copyOf(syntax.row(0).subrows());
        List<Subtable> oldSubtables = List.copyOf(syntax.subtables());
        List<List<Subrow>> invalid = new ArrayList<>();
        invalid.add(List.of(new Subrow(0, 0), new Subrow(2, 2)));

        assertThrows(IllegalArgumentException.class,
                () -> syntax.replaceMatchedStructure(List.of(new Subtable(0, 0)), invalid));
        assertEquals(oldSubtables, syntax.subtables());
        assertEquals(oldSubrows, syntax.row(0).subrows());
        assertCompleteMembership(syntax);
    }
}
