package ru.icc.regtab.atp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import ru.icc.regtab.atp.match.MatchResult;
import ru.icc.regtab.atp.match.SyntaxMatcher;
import ru.icc.regtab.atp.spec.*;
import ru.icc.regtab.itm.syntax.TableSyntax;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for SyntaxMatcher (Algorithms 1 & 2).
 */
class SyntaxMatcherTest {

    /** Helper: creates a simple table with text content. */
    private static TableSyntax table(String[][] data) {
        int rows = data.length;
        int cols = data[0].length;
        var syntax = new TableSyntax(rows, cols);
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                syntax.getCell(r, c).setText(data[r][c]);
            }
        }
        return syntax;
    }

    @Test
    void simpleExactMatch_oneSubtableOneRowTwoCells() {
        var syntax = table(new String[][]{{"A", "B"}});
        var atp = TablePattern.of(
                SubtablePattern.of(
                        RowPattern.of(
                                CellPattern.of(AtomicContentSpec.val()),
                                CellPattern.of(AtomicContentSpec.val())
                        )
                )
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(2, result.matchedPairs().size());
        assertEquals("A", result.matchedPairs().get(0).cell().text());
        assertEquals("B", result.matchedPairs().get(1).cell().text());
    }

    @Test
    void matchFails_tooFewCells() {
        var syntax = table(new String[][]{{"A"}});
        var atp = TablePattern.of(
                SubtablePattern.of(
                        RowPattern.of(
                                CellPattern.of(AtomicContentSpec.val()),
                                CellPattern.of(AtomicContentSpec.val())
                        )
                )
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertFalse(result.success());
    }

    @Test
    void matchFails_tooManyCells() {
        var syntax = table(new String[][]{{"A", "B", "C"}});
        var atp = TablePattern.of(
                SubtablePattern.of(
                        RowPattern.of(
                                CellPattern.of(AtomicContentSpec.val()),
                                CellPattern.of(AtomicContentSpec.val())
                        )
                )
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertFalse(result.success());
    }

    @Test
    void skipCellNotInMatchedPairs() {
        var syntax = table(new String[][]{{"A", "B", "C"}});
        var atp = TablePattern.of(
                SubtablePattern.of(
                        RowPattern.of(
                                CellPattern.of(AtomicContentSpec.val()),
                                CellPattern.skip(),
                                CellPattern.of(AtomicContentSpec.val())
                        )
                )
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(2, result.matchedPairs().size());
        assertEquals("A", result.matchedPairs().get(0).cell().text());
        assertEquals("C", result.matchedPairs().get(1).cell().text());
    }

    @Test
    void oneOrMoreCells_greedy() {
        var syntax = table(new String[][]{{"A", "B", "C", "D"}});
        var atp = TablePattern.of(
                SubtablePattern.of(
                        RowPattern.of(
                                CellPattern.of(AtomicContentSpec.val()),
                                CellPattern.of(Quantifier.oneOrMore(), AtomicContentSpec.val())
                        )
                )
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(4, result.matchedPairs().size());
    }

    @Test
    void zeroOrMoreCells_consumesAll() {
        var syntax = table(new String[][]{{"A", "B"}});
        var atp = TablePattern.of(
                SubtablePattern.of(
                        RowPattern.of(
                                CellPattern.of(Quantifier.zeroOrMore(), AtomicContentSpec.val())
                        )
                )
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(2, result.matchedPairs().size());
    }

    @Test
    void zeroOrMoreCells_matchesEmpty() {
        var syntax = table(new String[][]{{"A"}});
        var atp = TablePattern.of(
                SubtablePattern.of(
                        RowPattern.of(
                                CellPattern.of(AtomicContentSpec.val()),
                                CellPattern.of(Quantifier.zeroOrMore(), AtomicContentSpec.val())
                        )
                )
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(1, result.matchedPairs().size());
    }

    // ---- zero-width subrows / subtables: empty matches, as `*` in regex ----

    private static final CellMatchCondition BLANK_COND =
            new CellMatchCondition(CellPredicate.Blank.INSTANCE);

    /** { [BLANK]* } with the given quantifier. */
    private static SubrowPattern blankStarSubrow(Quantifier q) {
        return SubrowPattern.of(q, CellPattern.of(BLANK_COND, Quantifier.zeroOrMore(), null));
    }

    private static SubrowPattern valSubrow() {
        return SubrowPattern.of(CellPattern.of(AtomicContentSpec.val()));
    }

    private static TablePattern rowOf(SubrowPattern... subrows) {
        return TablePattern.of(SubtablePattern.of(RowPattern.of(Quantifier.one(), subrows)));
    }

    private static long emptySubrows(MatchResult r) {
        return r.matchedSubrows().stream().filter(m -> m.isEmpty()).count();
    }

    @Test
    void emptySubrow_midRow() {
        var syntax = table(new String[][]{{"x", "1"}});
        var atp = rowOf(valSubrow(), blankStarSubrow(Quantifier.one()), valSubrow());

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(2, result.matchedPairs().size());
        assertEquals(3, result.matchedSubrows().size());
        var empty = result.matchedSubrows().get(1);
        assertTrue(empty.isEmpty());
        assertEquals(1, empty.colStart());
        assertEquals(0, empty.width());
        assertTrue(AtpMatcher.match(atp, syntax).isPresent());
    }

    @Test
    void emptySubrow_tail() {
        var syntax = table(new String[][]{{"x", "1"}});
        var atp = rowOf(valSubrow(), valSubrow(), blankStarSubrow(Quantifier.one()));

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        var empty = result.matchedSubrows().get(2);
        assertTrue(empty.isEmpty());
        assertEquals(2, empty.colStart());   // == numCols: matched at the end of the row
        assertTrue(AtpMatcher.match(atp, syntax).isPresent());
    }

    @Test
    @Timeout(5)
    void emptySubrow_repeatedPlus_doesNotLoop() {
        var syntax = table(new String[][]{{"x", "1"}});
        var atp = rowOf(valSubrow(), blankStarSubrow(Quantifier.oneOrMore()), valSubrow(),
                blankStarSubrow(Quantifier.oneOrMore()));

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(2, emptySubrows(result));   // one empty iteration per `+`, never repeated
        assertTrue(AtpMatcher.match(atp, syntax).isPresent());
    }

    @Test
    @Timeout(5)
    void emptySubrow_repeatedStar_doesNotLoop() {
        var syntax = table(new String[][]{{"x", "1"}});
        var atp = rowOf(valSubrow(), blankStarSubrow(Quantifier.zeroOrMore()), valSubrow(),
                blankStarSubrow(Quantifier.zeroOrMore()));

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(2, emptySubrows(result));
        assertTrue(AtpMatcher.match(atp, syntax).isPresent());
    }

    @Test
    void emptySubrow_exactlyN_matchesEmptyOnce() {
        var syntax = table(new String[][]{{"x", "1"}});
        var atp = rowOf(valSubrow(), blankStarSubrow(Quantifier.exactly(3)), valSubrow());

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(1, emptySubrows(result));
    }

    @Test
    void emptySubrow_exactlyZero_consumesNothing() {
        var syntax = table(new String[][]{{"x", "1"}});
        var atp = rowOf(valSubrow(), blankStarSubrow(Quantifier.exactly(0)), valSubrow());

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(2, result.matchedPairs().size());
        assertEquals(2, result.matchedSubrows().size());   // {0}: no iteration recorded at all
        assertTrue(AtpMatcher.match(atp, syntax).isPresent());
    }

    @Test
    void emptySubrow_stillConsumesBlanksWhenPresent() {
        var syntax = table(new String[][]{{"x", "", "", "1"}});
        var atp = rowOf(valSubrow(), blankStarSubrow(Quantifier.oneOrMore()), valSubrow());

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        var blanks = result.matchedSubrows().get(1);
        assertEquals(1, blanks.colStart());
        assertEquals(2, blanks.colEnd());
        assertEquals(1, emptySubrows(result));   // the greedy `+` ends with one empty iteration
        assertTrue(AtpMatcher.match(atp, syntax).isPresent());
    }

    @Test
    @Timeout(5)
    void emptySubtable_allRowsOptional() {
        var syntax = table(new String[][]{{"A"}});
        var atp = TablePattern.of(
                SubtablePattern.of(Quantifier.oneOrMore(),
                        RowPattern.of(Quantifier.zeroOrMore(),
                                CellPattern.of(BLANK_COND, Quantifier.one(), null))),
                SubtablePattern.of(RowPattern.of(CellPattern.of(AtomicContentSpec.val())))
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertTrue(result.matchedSubtables().get(0).isEmpty());
        assertEquals(0, result.matchedSubtables().get(0).height());
        assertTrue(AtpMatcher.match(atp, syntax).isPresent());
    }

    @Test
    void backtracking_oneOrMoreThenFixed() {
        // 4 cells: oneOrMore should consume 3, leaving 1 for the fixed pattern
        var syntax = table(new String[][]{{"A", "B", "C", "D"}});
        var atp = TablePattern.of(
                SubtablePattern.of(
                        RowPattern.of(
                                CellPattern.of(Quantifier.oneOrMore(), AtomicContentSpec.val()),
                                CellPattern.of(AtomicContentSpec.val())
                        )
                )
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(4, result.matchedPairs().size());
        // Last matched pair should be "D" (the fixed cell)
        assertEquals("D", result.matchedPairs().getLast().cell().text());
    }

    @Test
    void backtracking_zeroOrOneThenFixed() {
        // 1 cell: zeroOrOne consumes it greedily, then backtracks to give it to the fixed pattern
        var syntax = table(new String[][]{{"A"}});
        var atp = TablePattern.of(
                SubtablePattern.of(
                        RowPattern.of(
                                CellPattern.of(Quantifier.zeroOrOne(), AtomicContentSpec.val()),
                                CellPattern.of(AtomicContentSpec.val())
                        )
                )
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(1, result.matchedPairs().size());
        assertEquals("A", result.matchedPairs().getFirst().cell().text());
    }

    @Test
    void cellMatchCondition_filtersRows() {
        var syntax = table(new String[][]{{"A", "1"}, {"B", "2"}, {"C", "3"}});

        // Pattern: oneOrMore subtables with one row where first cell is not blank
        var atp = TablePattern.of(
                SubtablePattern.of(Quantifier.oneOrMore(),
                        RowPattern.of(
                                CellPattern.of(AtomicContentSpec.val()),
                                CellPattern.of(AtomicContentSpec.val())
                        )
                )
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(6, result.matchedPairs().size());
    }

    @Test
    void cellMatchCondition_failsOnMismatch() {
        var syntax = table(new String[][]{{"A", "B"}});
        var cond = new CellMatchCondition(new CellPredicate.Custom("equalsX", c -> c.text().equals("X")));

        var atp = TablePattern.of(
                SubtablePattern.of(
                        RowPattern.of(
                                CellPattern.of(cond, Quantifier.one(), AtomicContentSpec.val()),
                                CellPattern.of(AtomicContentSpec.val())
                        )
                )
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertFalse(result.success());
    }

    @Test
    void multipleRowTypes_twoRowsPerSubtable() {
        var syntax = table(new String[][]{
                {"H1", "H2"},
                {"D1", "D2"},
                {"H3", "H4"},
                {"D3", "D4"}
        });

        var atp = TablePattern.of(
                SubtablePattern.of(Quantifier.oneOrMore(),
                        RowPattern.of(CellPattern.of(AtomicContentSpec.val()), CellPattern.of(AtomicContentSpec.val())),
                        RowPattern.of(CellPattern.skip(), CellPattern.of(AtomicContentSpec.val()))
                )
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        // 2 subtables × (2 val + 1 val) = 6 matched pairs
        assertEquals(6, result.matchedPairs().size());
    }

    @Test
    void exactlyQuantifier_rows() {
        var syntax = table(new String[][]{
                {"A"}, {"B"}, {"C"}
        });

        var atp = TablePattern.of(
                SubtablePattern.of(
                        RowPattern.of(Quantifier.exactly(3),
                                CellPattern.of(AtomicContentSpec.val())
                        )
                )
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(3, result.matchedPairs().size());
    }

    @Test
    void exactlyQuantifier_tooFew() {
        var syntax = table(new String[][]{
                {"A"}, {"B"}
        });

        var atp = TablePattern.of(
                SubtablePattern.of(
                        RowPattern.of(Quantifier.exactly(3),
                                CellPattern.of(AtomicContentSpec.val())
                        )
                )
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertFalse(result.success());
    }

    // -------- T1–T7: table-level λ and conjunction semantics --------

    @Test
    void T1_tableLambda_absent_noEffect() {
        var syntax = table(new String[][]{{"A", "B"}, {"C", "D"}});
        var atp = TablePattern.of(
                SubtablePattern.of(Quantifier.oneOrMore(),
                        RowPattern.of(CellPattern.of(AtomicContentSpec.val()),
                                      CellPattern.of(AtomicContentSpec.val()))
                )
        );
        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(4, result.matchedPairs().size());
    }

    @Test
    void T2_tableLambda_cellLevelOnly_rejectsNonMatching() {
        var syntax = table(new String[][]{{"abc", "2"}});
        var numeric = new CellMatchCondition(new CellPredicate.RegexMatched("\\d+"));
        var atp = TablePattern.of(
                SubtablePattern.of(
                        RowPattern.of(
                                CellPattern.of(numeric, Quantifier.one(), AtomicContentSpec.val()),
                                CellPattern.of(AtomicContentSpec.val())
                        )
                )
        );
        assertFalse(SyntaxMatcher.match(atp, syntax).success());
    }

    @Test
    void T3_tableLambda_onTable_allNonBlank_succeeds() {
        var notBlank = new CellMatchCondition(CellPredicate.NotBlank.INSTANCE);
        var syntax = table(new String[][]{{"A", "B"}});
        var atp = new TablePattern(notBlank,
                List.of(SubtablePattern.of(
                        RowPattern.of(CellPattern.of(AtomicContentSpec.val()),
                                      CellPattern.of(AtomicContentSpec.val())))),
                List.of());
        assertTrue(SyntaxMatcher.match(atp, syntax).success());
    }

    @Test
    void T3b_tableLambda_onTable_blankCellPresent_fails() {
        var notBlank = new CellMatchCondition(CellPredicate.NotBlank.INSTANCE);
        var syntax = table(new String[][]{{"A", ""}});
        var atp = new TablePattern(notBlank,
                List.of(SubtablePattern.of(
                        RowPattern.of(CellPattern.of(AtomicContentSpec.val()),
                                      CellPattern.of(AtomicContentSpec.val())))),
                List.of());
        assertFalse(SyntaxMatcher.match(atp, syntax).success());
    }

    @Test
    void T4_tableLambda_tableAndCell_conjunctionBothPass() {
        var notBlank = new CellMatchCondition(CellPredicate.NotBlank.INSTANCE);
        var numeric  = new CellMatchCondition(new CellPredicate.RegexMatched("\\d+"));
        var syntax = table(new String[][]{{"42"}});
        var atp = new TablePattern(notBlank,
                List.of(SubtablePattern.of(
                        RowPattern.of(CellPattern.of(numeric, Quantifier.one(), AtomicContentSpec.val())))),
                List.of());
        assertTrue(SyntaxMatcher.match(atp, syntax).success());
    }

    @Test
    void T4b_tableLambda_tableAndCell_tableLambdaFails() {
        var notBlank = new CellMatchCondition(CellPredicate.NotBlank.INSTANCE);
        var numeric  = new CellMatchCondition(new CellPredicate.RegexMatched("\\d+"));
        var syntax = table(new String[][]{{"", "2"}});
        var atp = new TablePattern(notBlank,
                List.of(SubtablePattern.of(
                        RowPattern.of(
                                CellPattern.of(numeric, Quantifier.one(), AtomicContentSpec.val()),
                                CellPattern.of(AtomicContentSpec.val())))),
                List.of());
        assertFalse(SyntaxMatcher.match(atp, syntax).success());
    }

    @Test
    void T5_tableLambda_threeAncestorLevels_allPass() {
        var notBlank = new CellMatchCondition(CellPredicate.NotBlank.INSTANCE);
        var numeric  = new CellMatchCondition(new CellPredicate.RegexMatched("\\d+"));
        var syntax = table(new String[][]{{"1", "2"}});
        var rowPat     = RowPattern.of(numeric, Quantifier.one(),
                CellPattern.of(AtomicContentSpec.val()), CellPattern.of(AtomicContentSpec.val()));
        var subtablePat = new SubtablePattern(numeric, Quantifier.one(), List.of(rowPat));
        var atp = new TablePattern(notBlank, List.of(subtablePat), List.of());
        assertTrue(SyntaxMatcher.match(atp, syntax).success());
    }

    @Test
    void T5b_tableLambda_threeAncestorLevels_midLevelFails() {
        var notBlank = new CellMatchCondition(CellPredicate.NotBlank.INSTANCE);
        var numeric  = new CellMatchCondition(new CellPredicate.RegexMatched("\\d+"));
        var syntax = table(new String[][]{{"1", "abc"}});
        var rowPat     = RowPattern.of(numeric, Quantifier.one(),
                CellPattern.of(AtomicContentSpec.val()), CellPattern.of(AtomicContentSpec.val()));
        var subtablePat = new SubtablePattern(numeric, Quantifier.one(), List.of(rowPat));
        var atp = new TablePattern(notBlank, List.of(subtablePat), List.of());
        assertFalse(SyntaxMatcher.match(atp, syntax).success());
    }

    @Test
    void T6_tableLambda_contradictingConditions_fails() {
        // λ_table = NOT_BLANK, λ_cell = BLANK: non-blank cell fails cell λ; blank cell fails table pre-check
        var notBlank = new CellMatchCondition(CellPredicate.NotBlank.INSTANCE);
        var blank    = new CellMatchCondition(CellPredicate.Blank.INSTANCE);
        var syntax = table(new String[][]{{"A"}});
        var atp = new TablePattern(notBlank,
                List.of(SubtablePattern.of(
                        RowPattern.of(CellPattern.of(blank, Quantifier.one(), AtomicContentSpec.val())))),
                List.of());
        assertFalse(SyntaxMatcher.match(atp, syntax).success());
    }

    @Test
    void T7_tableLambda_preCheck_rejectsBeforeStructuralMatch() {
        // Table λ = BLANK; cells are "A","B" (non-blank). The structural pattern [VAL][VAL]
        // would succeed without a pre-check. Pre-check must reject immediately.
        var blank = new CellMatchCondition(CellPredicate.Blank.INSTANCE);
        var syntax = table(new String[][]{{"A", "B"}});
        var atp = new TablePattern(blank,
                List.of(SubtablePattern.of(
                        RowPattern.of(CellPattern.of(AtomicContentSpec.val()),
                                      CellPattern.of(AtomicContentSpec.val())))),
                List.of());
        assertFalse(SyntaxMatcher.match(atp, syntax).success());
    }

    @Test
    void conditionalContentSpec_branchSelection() {
        var syntax = table(new String[][]{{"ABC", ""}});

        var cond = new ConditionalContentSpec(
                new CellMatchCondition(new CellPredicate.Custom("notEmpty", c -> !c.text().isEmpty())),
                AtomicContentSpec.val(),
                AtomicContentSpec.skip()
        );

        var atp = TablePattern.of(
                SubtablePattern.of(
                        RowPattern.of(
                                CellPattern.of(cond),
                                CellPattern.of(cond)
                        )
                )
        );

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        // Only "ABC" matches positive branch (val), "" matches negative (skip)
        assertEquals(1, result.matchedPairs().size());
        assertEquals("ABC", result.matchedPairs().getFirst().cell().text());
    }

    @Test
    void hierarchicalBacktracking_nestedSubtable() {
        var syntax = table(new String[][]{{"A"}, {"X"}});
        var x = new CellMatchCondition(new CellPredicate.Custom("X", c -> c.text().equals("X")));
        var atp = TablePattern.of(
                SubtablePattern.of(RowPattern.of(Quantifier.oneOrMore(), CellPattern.of(AtomicContentSpec.val()))),
                SubtablePattern.of(RowPattern.of(CellPattern.of(x, Quantifier.one(), AtomicContentSpec.val()))));

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(2, result.matchedSubtables().size());
        assertEquals(0, result.matchedSubtables().get(0).rowStart());
        assertEquals(0, result.matchedSubtables().get(0).rowEnd());
        assertEquals(1, result.matchedSubtables().get(1).rowStart());
        assertEquals(1, result.matchedSubtables().get(1).rowEnd());
        assertEquals(List.of("A", "X"), result.matchedPairs().stream().map(p -> p.cell().text()).toList());
    }

    @Test
    void hierarchicalBacktracking_nestedSubrow() {
        var syntax = table(new String[][]{{"A", "B"}});
        var b = new CellMatchCondition(new CellPredicate.Custom("B", c -> c.text().equals("B")));
        var atp = TablePattern.of(SubtablePattern.of(RowPattern.of(Quantifier.one(),
                SubrowPattern.of(CellPattern.of(Quantifier.oneOrMore(), AtomicContentSpec.val())),
                SubrowPattern.of(CellPattern.of(b, Quantifier.one(), AtomicContentSpec.val())))));

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(2, result.matchedSubrows().size());
        assertEquals(0, result.matchedSubrows().get(0).colStart());
        assertEquals(0, result.matchedSubrows().get(0).colEnd());
        assertEquals(1, result.matchedSubrows().get(1).colStart());
        assertEquals(1, result.matchedSubrows().get(1).colEnd());
        assertEquals(List.of("A", "B"), result.matchedPairs().stream().map(p -> p.cell().text()).toList());
    }

    @Test
    void hierarchicalBacktracking_genuineNonMatchStillFails() {
        var x = new CellMatchCondition(new CellPredicate.Custom("X", c -> c.text().equals("X")));
        var atp = TablePattern.of(
                SubtablePattern.of(RowPattern.of(Quantifier.oneOrMore(), CellPattern.of(AtomicContentSpec.val()))),
                SubtablePattern.of(RowPattern.of(CellPattern.of(x, Quantifier.one(), AtomicContentSpec.val()))));
        assertFalse(SyntaxMatcher.match(atp, table(new String[][]{{"A"}, {"Y"}})).success());
    }

    @Test
    void hierarchicalBacktracking_completeMatchesKeepGreedyOrder() {
        var syntax = table(new String[][]{{"A", "B"}});
        var second = new SubrowPattern(null, Quantifier.one(),
                List.of(CellPattern.of(Quantifier.zeroOrMore(), AtomicContentSpec.val())));
        var atp = TablePattern.of(SubtablePattern.of(RowPattern.of(Quantifier.one(),
                SubrowPattern.of(CellPattern.of(Quantifier.oneOrMore(), AtomicContentSpec.val())),
                second)));
        assertEquals(Quantifier.one(),
                atp.subtablePatterns().get(0).rowPatterns().get(0).subrowPatterns().get(1).quantifier());
        var matches = new java.util.ArrayList<MatchResult>();
        SyntaxMatcher.forEachMatch(atp, syntax, candidate -> {
            matches.add(candidate);
            return false;
        });
        assertEquals(2, matches.size());
        assertTrue(matches.get(0).matchedSubrows().get(1).isEmpty(),
                () -> "first candidate subrows=" + matches.get(0).matchedSubrows());
        assertEquals(1, matches.get(0).matchedSubrows().get(0).colEnd());
        assertEquals(0, matches.get(1).matchedSubrows().get(0).colEnd());
        assertEquals(1, matches.get(1).matchedSubrows().get(1).colEnd());
        for (MatchResult match : matches) {
            assertEquals(List.of("A", "B"), match.matchedPairs().stream().map(p -> p.cell().text()).toList());
        }
    }

    @Test
    void hierarchicalBacktracking_fastPathFallbackKeepsFirstGreedyMatch() {
        var syntax = table(new String[][]{{"X"}, {"A"}, {"X"}});
        var x = new CellMatchCondition(new CellPredicate.Custom("X", c -> c.text().equals("X")));
        var atp = TablePattern.of(
                SubtablePattern.of(Quantifier.zeroOrMore(),
                        RowPattern.of(Quantifier.oneOrMore(), CellPattern.of(AtomicContentSpec.val()))),
                SubtablePattern.of(
                        RowPattern.of(CellPattern.of(x, Quantifier.one(), AtomicContentSpec.val())),
                        RowPattern.of(Quantifier.zeroOrMore(), CellPattern.of(AtomicContentSpec.val()))));
        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(2, result.matchedSubtables().size());
        assertEquals(1, result.matchedSubtables().get(0).rowEnd());
        assertEquals(2, result.matchedSubtables().get(1).rowStart());
    }

    private static TablePattern repeatedSubtables(int count) {
        return TablePattern.of(SubtablePattern.of(
                Quantifier.exactly(count),
                RowPattern.of(Quantifier.oneOrMore(), CellPattern.of(AtomicContentSpec.val()))));
    }

    private static TablePattern repeatedSubrows(int count) {
        return TablePattern.of(SubtablePattern.of(RowPattern.of(
                Quantifier.one(),
                SubrowPattern.of(
                        Quantifier.exactly(count),
                        CellPattern.of(Quantifier.oneOrMore(), AtomicContentSpec.val())))));
    }

    @Test
    void hierarchicalBacktracking_fastPathUnmetMinimumForSubtables() {
        var syntax = table(new String[][]{{"A"}, {"B"}});
        var atp = repeatedSubtables(2);

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(2, result.matchedSubtables().size());
        assertEquals(0, result.matchedSubtables().get(0).rowStart());
        assertEquals(0, result.matchedSubtables().get(0).rowEnd());
        assertEquals(1, result.matchedSubtables().get(1).rowStart());
        assertEquals(1, result.matchedSubtables().get(1).rowEnd());
        assertEquals(List.of("A", "B"), result.matchedPairs().stream().map(p -> p.cell().text()).toList());

        assertTrue(AtpMatcher.match(atp, syntax).isPresent());
        assertEquals(2, syntax.subtables().size());
        assertEquals(0, syntax.subtables().get(0).rowStart());
        assertEquals(0, syntax.subtables().get(0).rowEnd());
        assertEquals(1, syntax.subtables().get(1).rowStart());
        assertEquals(1, syntax.subtables().get(1).rowEnd());
    }

    @Test
    void hierarchicalBacktracking_fastPathUnmetMinimumForSubrows() {
        var syntax = table(new String[][]{{"A", "B"}});
        var atp = repeatedSubrows(2);

        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(2, result.matchedSubrows().size());
        assertEquals(0, result.matchedSubrows().get(0).colStart());
        assertEquals(0, result.matchedSubrows().get(0).colEnd());
        assertEquals(1, result.matchedSubrows().get(1).colStart());
        assertEquals(1, result.matchedSubrows().get(1).colEnd());
        assertEquals(List.of("A", "B"), result.matchedPairs().stream().map(p -> p.cell().text()).toList());

        assertTrue(AtpMatcher.match(atp, syntax).isPresent());
        assertEquals(2, syntax.rows().get(0).subrows().size());
        assertEquals(0, syntax.rows().get(0).subrows().get(0).colStart());
        assertEquals(0, syntax.rows().get(0).subrows().get(0).colEnd());
        assertEquals(1, syntax.rows().get(0).subrows().get(1).colStart());
        assertEquals(1, syntax.rows().get(0).subrows().get(1).colEnd());
    }

    @Test
    void hierarchicalBacktracking_fastPathUnmetMinimumStillEnforcesMinimum() {
        var subtableSyntax = table(new String[][]{{"A"}, {"B"}});
        var subtables = repeatedSubtables(3);
        assertFalse(SyntaxMatcher.match(subtables, subtableSyntax).success());
        assertTrue(AtpMatcher.match(subtables, subtableSyntax).isEmpty());
        assertEquals(1, subtableSyntax.subtables().size());
        assertEquals(0, subtableSyntax.subtables().get(0).rowStart());
        assertEquals(1, subtableSyntax.subtables().get(0).rowEnd());

        var subrowSyntax = table(new String[][]{{"A", "B"}});
        var subrows = repeatedSubrows(3);
        assertFalse(SyntaxMatcher.match(subrows, subrowSyntax).success());
        assertTrue(AtpMatcher.match(subrows, subrowSyntax).isEmpty());
        assertEquals(1, subrowSyntax.rows().get(0).subrows().size());
        assertEquals(0, subrowSyntax.rows().get(0).subrows().get(0).colStart());
        assertEquals(1, subrowSyntax.rows().get(0).subrows().get(0).colEnd());
    }

    private static CompoundContentSpec colonPair() {
        return CompoundContentSpec.of(
                AtomicContentSpec.val(),
                CompoundContentSpec.Segment.of(":", AtomicContentSpec.val()));
    }

    @Test
    void semanticFailureRetriesNextCompleteMatch() {
        var syntax = table(new String[][]{{"left:value", "plain"}});
        var atp = TablePattern.of(SubtablePattern.of(RowPattern.of(Quantifier.one(),
                SubrowPattern.of(CellPattern.of(Quantifier.oneOrMore(), colonPair())),
                SubrowPattern.of(CellPattern.of(Quantifier.zeroOrMore(), AtomicContentSpec.val())))));

        var itm = AtpMatcher.match(atp, syntax).orElseThrow();
        assertEquals(List.of("left", "value", "plain"), itm.semantics().cellDerivedItems().stream()
                .sorted(java.util.Comparator.comparingInt((ru.icc.regtab.itm.semantics.item.CellDerivedItem item) -> item.cell().col())
                        .thenComparingInt(ru.icc.regtab.itm.semantics.item.CellDerivedItem::index))
                .map(item -> item.str())
                .toList());
        assertEquals(2, syntax.rows().get(0).subrows().size());
        assertEquals(0, syntax.rows().get(0).subrows().get(0).colEnd());
        assertEquals(1, syntax.rows().get(0).subrows().get(1).colStart());
    }

    @Test
    void rejectingAllSemanticCandidatesLeavesInputUnchanged() {
        var syntax = table(new String[][]{{"left:value", "plain"}});
        var atp = TablePattern.of(SubtablePattern.of(RowPattern.of(Quantifier.one(),
                SubrowPattern.of(CellPattern.of(Quantifier.oneOrMore(), colonPair())),
                SubrowPattern.of(CellPattern.of(Quantifier.zeroOrMore(), colonPair())))));
        assertTrue(AtpMatcher.match(atp, syntax).isEmpty());
        assertEquals(1, syntax.subtables().size());
        assertEquals(1, syntax.rows().get(0).subrows().size());
        assertEquals(0, syntax.rows().get(0).subrows().get(0).colStart());
        assertEquals(1, syntax.rows().get(0).subrows().get(0).colEnd());
    }

    @Test
    void compoundWithOnlySkippedComponentsKeepsCurrentClassification() {
        var syntax = table(new String[][]{{"-"}});
        var allSkip = CompoundContentSpec.of(
                AtomicContentSpec.skip(),
                CompoundContentSpec.Segment.of("-", AtomicContentSpec.skip()));
        var atp = TablePattern.of(SubtablePattern.of(RowPattern.of(CellPattern.of(allSkip))));
        MatchResult result = SyntaxMatcher.match(atp, syntax);
        assertTrue(result.success());
        assertEquals(1, result.matchedPairs().size());
        assertTrue(AtpMatcher.match(atp, syntax).orElseThrow().semantics().cellDerivedItems().isEmpty());
    }
}
