package ru.icc.regtab.atp;

import ru.icc.regtab.itm.InterpretableTable;
import ru.icc.regtab.atp.match.MatchResult;
import ru.icc.regtab.atp.match.MatchedSubrow;
import ru.icc.regtab.atp.match.MatchedSubtable;
import ru.icc.regtab.atp.match.SemanticConstructor;
import ru.icc.regtab.atp.match.SyntaxMatcher;
import ru.icc.regtab.atp.spec.TablePattern;
import ru.icc.regtab.itm.semantics.item.ContextDerivedItem;
import ru.icc.regtab.itm.syntax.Subrow;
import ru.icc.regtab.itm.syntax.Subtable;
import ru.icc.regtab.itm.syntax.TableSyntax;

import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Facade for matching an Abstract Table Pattern (ATP) against an ITM instance.
 * <p>
 * Given a {@link TablePattern} and a {@link TableSyntax} whose syntactic layer
 * is populated, this class determines whether the table belongs to the class
 * described by the pattern. If matching succeeds, the semantic layer is
 * populated automatically and an {@link InterpretableTable} is returned.
 * <p>
 * Usage:
 * <pre>{@code
 * TablePattern atp = TablePattern.of(
 *     SubtablePattern.of(Quantifier.oneOrMore(),
 *         RowPattern.of(
 *             CellPattern.of(AtomicContentSpec.val(ActionSpec.rec(...))),
 *             CellPattern.of(AtomicContentSpec.val())
 *         )
 *     )
 * );
 *
 * Optional<InterpretableTable> itm = AtpMatcher.match(atp, syntax);
 * itm.ifPresent(t -> {
 *     Recordset rs = TableInterpreter.interpret(t);
 *     // ...
 * });
 * }</pre>
 */
public final class AtpMatcher {

    private AtpMatcher() {}

    /**
     * Matches an ATP instance against an ITM syntactic layer.
     * On success, populates the semantic layer and returns an InterpretableTable.
     * On failure, returns empty.
     *
     * @param atp    the Abstract Table Pattern
     * @param syntax the ITM syntactic layer (populated)
     * @return InterpretableTable if match succeeds, empty otherwise
     */
    public static Optional<InterpretableTable> match(TablePattern atp, TableSyntax syntax) {
        return match(atp, syntax, Set.of());
    }

    /**
     * Matches an ATP instance against an ITM syntactic layer with context items.
     *
     * @param atp          the Abstract Table Pattern
     * @param syntax       the ITM syntactic layer (populated)
     * @param contextItems context-derived items to include in the semantic layer
     * @return InterpretableTable if match succeeds, empty otherwise
     */
    public static Optional<InterpretableTable> match(
            TablePattern atp, TableSyntax syntax, Set<ContextDerivedItem> contextItems) {
        Objects.requireNonNull(atp, "atp");
        Objects.requireNonNull(syntax, "syntax");
        Objects.requireNonNull(contextItems, "contextItems");

        InterpretableTable[] selected = new InterpretableTable[1];
        SyntaxMatcher.forEachMatch(atp, syntax, candidate -> {
            try {
                // Construction happens before the input is modified. A soft semantic
                // failure rejects this candidate and resumes the complete search.
                InterpretableTable itm = SemanticConstructor.construct(
                        syntax, candidate.matchedPairs(), contextItems);
                applyMatchedStructure(syntax, candidate);
                selected[0] = itm;
                return true;
            } catch (SemanticConstructor.MatchException e) {
                return false;
            }
        });
        return Optional.ofNullable(selected[0]);
    }

    private static void applyMatchedStructure(TableSyntax syntax, MatchResult result) {
        // Empty (zero-width) matches are not materialized: they cover no cells.
        List<Subtable> subtables = result.matchedSubtables().stream()
                .filter(m -> !m.isEmpty())
                .sorted(Comparator.comparingInt(MatchedSubtable::rowStart)
                        .thenComparingInt(MatchedSubtable::rowEnd))
                .map(m -> new Subtable(m.rowStart(), m.rowEnd()))
                .toList();
        List<List<Subrow>> subrows = new ArrayList<>(syntax.numRows());
        for (int r = 0; r < syntax.numRows(); r++) {
            subrows.add(new ArrayList<>());
        }
        result.matchedSubrows().stream()
                .filter(m -> !m.isEmpty())
                .sorted(Comparator.comparingInt(MatchedSubrow::rowIndex)
                        .thenComparingInt(MatchedSubrow::colStart))
                .forEach(m -> subrows.get(m.rowIndex()).add(new Subrow(m.colStart(), m.colEnd())));
        syntax.replaceMatchedStructure(subtables, subrows);
    }
}
