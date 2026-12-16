package ru.icc.regtab.atp.match;

import ru.icc.regtab.atp.spec.AtomicContentSpec;
import ru.icc.regtab.atp.spec.CellMatchCondition;
import ru.icc.regtab.atp.spec.CellPattern;
import ru.icc.regtab.atp.spec.CompoundContentSpec;
import ru.icc.regtab.atp.spec.ConditionalContentSpec;
import ru.icc.regtab.atp.spec.ContentSpec;
import ru.icc.regtab.atp.spec.DelimitedContentSpec;
import ru.icc.regtab.atp.spec.ItemDerivationDirective;
import ru.icc.regtab.atp.spec.Quantifier;
import ru.icc.regtab.atp.spec.RowPattern;
import ru.icc.regtab.atp.spec.SubrowPattern;
import ru.icc.regtab.atp.spec.SubtablePattern;
import ru.icc.regtab.atp.spec.TablePattern;
import ru.icc.regtab.itm.syntax.Cell;
import ru.icc.regtab.itm.syntax.Row;
import ru.icc.regtab.itm.syntax.TableSyntax;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Syntactic layer matching exactly following the formal algorithms from the paper.
 * <p>
 * Empty matches: a subrow (or subtable) pattern whose children all matched zero
 * elements matches the empty sequence, like {@code *} in regular expressions. Such an
 * iteration is recorded as an empty {@link MatchedSubrow}/{@link MatchedSubtable}, is
 * never repeated by {@code +}/{@code *}/{@code {n}}, and is tried at the end of the
 * sequence as well, so a trailing {@code { [BLANK]* }} matches a row without blanks.
 */
public final class SyntaxMatcher {

    private SyntaxMatcher() {
    }

    public static MatchResult match(TablePattern atp, TableSyntax syntax) {
        MatchResult[] selected = new MatchResult[1];
        forEachMatch(atp, syntax, candidate -> {
            selected[0] = candidate;
            return true;
        });
        return selected[0] == null ? MatchResult.failure() : selected[0];
    }

    /**
     * Lazily enumerates complete matches in deterministic greedy order. Returning
     * {@code false} from the visitor resumes hierarchical backtracking. Each result
     * owns an immutable snapshot of the matched pairs and structure.
     */
    public static boolean forEachMatch(
            TablePattern atp,
            TableSyntax syntax,
            java.util.function.Predicate<MatchResult> visitor) {
        java.util.Objects.requireNonNull(atp, "atp");
        java.util.Objects.requireNonNull(syntax, "syntax");
        java.util.Objects.requireNonNull(visitor, "visitor");
        syntax.validateLayout();
        List<Row> rows = syntax.rows();
        if (!rowsSatisfyCondition(rows, 0, rows.size(), atp.condition())) {
            return false;
        }

        MatchState fastState = new MatchState();
        MatchOutcome fast = matchFastPatterns(
                atp.subtablePatterns(), rows, 0, fastState, StructureKind.ROW_SEQUENCE, -1);
        boolean skipFirst = false;
        if (fast.success() && fast.nextIndex() == rows.size()) {
            skipFirst = true;
            if (visitor.test(MatchResult.success(
                    fastState.matchedPairs, fastState.matchedSubtables, fastState.matchedSubrows))) {
                return true;
            }
        } else if (!fast.success() && !fast.backtrack()) {
            return false;
        }

        MatchState state = new MatchState();
        AlternativeCursor cursor = matchAllPatterns(
                atp.subtablePatterns(), rows, 0, state, StructureKind.ROW_SEQUENCE, -1);
        while (true) {
            Integer next = cursor.next();
            if (next == null) {
                return false;
            }
            if (next != rows.size()) {
                continue;
            }
            if (skipFirst) {
                skipFirst = false;
                continue;
            }
            if (visitor.test(MatchResult.success(
                    state.matchedPairs, state.matchedSubtables, state.matchedSubrows))) {
                return true;
            }
        }
    }

    private static <P, E> MatchOutcome matchFastPatterns(
            List<P> patterns,
            List<E> elements,
            int elementIndex,
            MatchState state,
            StructureKind structureKind,
            int rowIndex) {

        int i = elementIndex;

        for (int j = 0; j < patterns.size(); j++) {
            P pattern = patterns.get(j);
            Quantifier quantifier = quantifierOf(pattern);
            int min = quantifier.min();
            int max = quantifier.max();
            Deque<StackEntry> stack = new ArrayDeque<>();

            // No "i < n" guard: a pattern that can match empty (a subrow/subtable whose
            // children are all optional) must be tried at the end of the sequence too;
            // cell and row dispatchers fail on their own when i >= n.
            while (stack.size() < max) {
                MatchSnapshot saved = state.snapshot();
                MatchOutcome dispatched = dispatchFastPattern(pattern, elements, i, state, structureKind, rowIndex);
                if (dispatched.backtrack()) {
                    return dispatched;
                }
                if (!dispatched.success()) {
                    state.restore(saved);
                    break;
                }
                stack.push(new StackEntry(i, saved));
                if (dispatched.nextIndex() == i) {
                    // Empty iteration: as in regex engines, an empty match is never repeated
                    // and satisfies any remaining lower bound ((a*)+ and (a*){3} match "").
                    min = 0;
                    break;
                }
                i = dispatched.nextIndex();
            }

            if (stack.size() < min) {
                return MatchOutcome.backtrack(i);
            }

            if (j < patterns.size() - 1 && !stack.isEmpty()) {
                MatchOutcome next = matchFastPatterns(
                        patterns.subList(j + 1, patterns.size()),
                        elements,
                        i,
                        state,
                        structureKind,
                        rowIndex);
                if (next.backtrack() || !next.success()) {
                    return MatchOutcome.backtrack(i);
                }
                return next;
            }
        }

        return MatchOutcome.success(i);
    }

    private static <P, E> MatchOutcome dispatchFastPattern(
            P pattern,
            List<E> elements,
            int elementIndex,
            MatchState state,
            StructureKind structureKind,
            int rowIndex) {

        if (pattern instanceof SubtablePattern subtablePattern) {
            return dispatchSubtablePattern(subtablePattern, castRows(elements), elementIndex, state);
        }
        if (pattern instanceof RowPattern rowPattern) {
            return dispatchRowPattern(rowPattern, castRows(elements), elementIndex, state);
        }
        if (pattern instanceof SubrowPattern subrowPattern) {
            return dispatchSubrowPattern(subrowPattern, castCells(elements), elementIndex, rowIndex, state);
        }
        if (pattern instanceof CellPattern cellPattern) {
            return dispatchCellPattern(cellPattern, castCells(elements), elementIndex, state);
        }
        throw new IllegalArgumentException("Unsupported ATP pattern type for " + structureKind + ": " + pattern.getClass().getName());
    }

    private static MatchOutcome dispatchSubtablePattern(
            SubtablePattern pattern,
            List<Row> rows,
            int rowIndex,
            MatchState state) {

        MatchSnapshot saved = state.snapshot();
        MatchOutcome inner = matchFastPatterns(pattern.rowPatterns(), rows, rowIndex, state, StructureKind.ROW_SEQUENCE, -1);
        if (inner.backtrack()) {
            return inner;
        }
        if (!inner.success()) {
            state.restore(saved);
            return MatchOutcome.failure(rowIndex);
        }

        if (!rowsSatisfyCondition(rows, rowIndex, inner.nextIndex(), pattern.condition())) {
            state.restore(saved);
            return MatchOutcome.failure(rowIndex);
        }

        state.matchedSubtables.add(inner.nextIndex() == rowIndex
                ? MatchedSubtable.empty(pattern, rowIndex)
                : new MatchedSubtable(pattern, rowIndex, inner.nextIndex() - 1));
        return inner;
    }

    private static MatchOutcome dispatchRowPattern(
            RowPattern pattern,
            List<Row> rows,
            int rowIndex,
            MatchState state) {

        if (rowIndex >= rows.size()) {
            return MatchOutcome.failure(rowIndex);
        }

        Row row = rows.get(rowIndex);
        if (!rowSatisfiesCondition(row, pattern.condition())) {
            return MatchOutcome.failure(rowIndex);
        }

        List<Cell> cells = cellsOf(row);
        MatchSnapshot saved = state.snapshot();
        MatchOutcome inner = matchFastPatterns(pattern.subrowPatterns(), cells, 0, state, StructureKind.CELL_SEQUENCE, row.index());
        if (inner.backtrack()) {
            return inner;
        }
        if (!inner.success() || inner.nextIndex() != cells.size()) {
            state.restore(saved);
            return MatchOutcome.failure(rowIndex);
        }

        return MatchOutcome.success(rowIndex + 1);
    }

    private static MatchOutcome dispatchSubrowPattern(
            SubrowPattern pattern,
            List<Cell> cells,
            int cellIndex,
            int rowIndex,
            MatchState state) {

        MatchSnapshot saved = state.snapshot();
        MatchOutcome inner = matchFastPatterns(pattern.cellPatterns(), cells, cellIndex, state, StructureKind.CELL_SEQUENCE, rowIndex);
        if (inner.backtrack()) {
            return inner;
        }
        if (!inner.success()) {
            state.restore(saved);
            return MatchOutcome.failure(cellIndex);
        }

        if (!cellsSatisfyCondition(cells, cellIndex, inner.nextIndex(), pattern.condition())) {
            state.restore(saved);
            return MatchOutcome.failure(cellIndex);
        }

        int next = inner.nextIndex();
        if (next == cellIndex) {
            // Zero-width subrow: record where it matched (cells.size() at the end of the row).
            int col = cellIndex < cells.size() ? cells.get(cellIndex).col() : cells.size();
            state.matchedSubrows.add(MatchedSubrow.empty(pattern, rowIndex, col));
        } else {
            state.matchedSubrows.add(new MatchedSubrow(
                    pattern,
                    rowIndex,
                    cells.get(cellIndex).col(),
                    cells.get(next - 1).col()));
        }
        return inner;
    }

    private static MatchOutcome dispatchCellPattern(
            CellPattern pattern,
            List<Cell> cells,
            int cellIndex,
            MatchState state) {

        if (cellIndex >= cells.size()) {
            return MatchOutcome.failure(cellIndex);
        }

        Cell cell = cells.get(cellIndex);
        if (pattern.condition() != null && !pattern.condition().test(cell)) {
            return MatchOutcome.failure(cellIndex);
        }

        ContentSpec contentSpec = pattern.contentSpec();
        if (contentSpec != null && resolveIdd(contentSpec, cell) != ItemDerivationDirective.SKIP) {
            state.matchedPairs.add(new MatchedPair(pattern, cell));
        }

        return MatchOutcome.success(cellIndex + 1);
    }

    private static <P, E> AlternativeCursor matchAllPatterns(
            List<P> patterns,
            List<E> elements,
            int elementIndex,
            MatchState state,
            StructureKind structureKind,
            int rowIndex) {
        if (patterns.isEmpty()) {
            return new OnceCursor(elementIndex);
        }
        return new MatchSequenceCursor<>(patterns, elements, 0, elementIndex, state, structureKind, rowIndex);
    }

    private static <P, E> AlternativeCursor dispatchAllPattern(
            P pattern,
            List<E> elements,
            int elementIndex,
            MatchState state,
            StructureKind structureKind,
            int rowIndex) {
        if (pattern instanceof SubtablePattern subtablePattern) {
            return dispatchAllSubtablePattern(subtablePattern, castRows(elements), elementIndex, state);
        }
        if (pattern instanceof RowPattern rowPattern) {
            return dispatchAllRowPattern(rowPattern, castRows(elements), elementIndex, state);
        }
        if (pattern instanceof SubrowPattern subrowPattern) {
            return dispatchAllSubrowPattern(subrowPattern, castCells(elements), elementIndex, rowIndex, state);
        }
        if (pattern instanceof CellPattern cellPattern) {
            MatchOutcome outcome = dispatchCellPattern(cellPattern, castCells(elements), elementIndex, state);
            return new OnceCursor(outcome.success() ? Integer.valueOf(outcome.nextIndex()) : null);
        }
        throw new IllegalArgumentException("Unsupported ATP pattern type for " + structureKind + ": " + pattern.getClass().getName());
    }

    private static AlternativeCursor dispatchAllSubtablePattern(
            SubtablePattern pattern,
            List<Row> rows,
            int rowIndex,
            MatchState state) {
        AlternativeCursor inner = matchAllPatterns(
                pattern.rowPatterns(), rows, rowIndex, state, StructureKind.ROW_SEQUENCE, -1);
        return new AlternativeCursor() {
            @Override
            public Integer next() {
                while (true) {
                    Integer next = inner.next();
                    if (next == null) {
                        return null;
                    }
                    if (!rowsSatisfyCondition(rows, rowIndex, next, pattern.condition())) {
                        continue;
                    }
                    state.matchedSubtables.add(next == rowIndex
                            ? MatchedSubtable.empty(pattern, rowIndex)
                            : new MatchedSubtable(pattern, rowIndex, next - 1));
                    return next;
                }
            }
        };
    }

    private static AlternativeCursor dispatchAllRowPattern(
            RowPattern pattern,
            List<Row> rows,
            int rowIndex,
            MatchState state) {
        if (rowIndex >= rows.size() || !rowSatisfiesCondition(rows.get(rowIndex), pattern.condition())) {
            return new OnceCursor(null);
        }
        List<Cell> cells = cellsOf(rows.get(rowIndex));
        AlternativeCursor inner = matchAllPatterns(
                pattern.subrowPatterns(), cells, 0, state, StructureKind.CELL_SEQUENCE, rowIndex);
        return new AlternativeCursor() {
            @Override
            public Integer next() {
                while (true) {
                    Integer next = inner.next();
                    if (next == null) {
                        return null;
                    }
                    if (next == cells.size()) {
                        return rowIndex + 1;
                    }
                }
            }
        };
    }

    private static AlternativeCursor dispatchAllSubrowPattern(
            SubrowPattern pattern,
            List<Cell> cells,
            int cellIndex,
            int rowIndex,
            MatchState state) {
        AlternativeCursor inner = matchAllPatterns(
                pattern.cellPatterns(), cells, cellIndex, state, StructureKind.CELL_SEQUENCE, rowIndex);
        return new AlternativeCursor() {
            @Override
            public Integer next() {
                while (true) {
                    Integer next = inner.next();
                    if (next == null) {
                        return null;
                    }
                    if (!cellsSatisfyCondition(cells, cellIndex, next, pattern.condition())) {
                        continue;
                    }
                    if (next == cellIndex) {
                        int col = cellIndex < cells.size() ? cells.get(cellIndex).col() : cells.size();
                        state.matchedSubrows.add(MatchedSubrow.empty(pattern, rowIndex, col));
                    } else {
                        state.matchedSubrows.add(new MatchedSubrow(
                                pattern,
                                rowIndex,
                                cells.get(cellIndex).col(),
                                cells.get(next - 1).col()));
                    }
                    return next;
                }
            }
        };
    }

    private interface AlternativeCursor {
        Integer next();
    }

    private static final class OnceCursor implements AlternativeCursor {
        private Integer value;

        private OnceCursor(Integer value) {
            this.value = value;
        }

        @Override
        public Integer next() {
            Integer result = value;
            value = null;
            return result;
        }
    }

    private static final class MatchSequenceCursor<P, E> implements AlternativeCursor {
        private final List<P> patterns;
        private final List<E> elements;
        private final int patternIndex;
        private final MatchState state;
        private final StructureKind structureKind;
        private final int rowIndex;
        private final RepeatCursor<P, E> repeat;
        private AlternativeCursor rest;
        private boolean done;

        private MatchSequenceCursor(
                List<P> patterns,
                List<E> elements,
                int patternIndex,
                int elementIndex,
                MatchState state,
                StructureKind structureKind,
                int rowIndex) {
            this.patterns = patterns;
            this.elements = elements;
            this.patternIndex = patternIndex;
            this.state = state;
            this.structureKind = structureKind;
            this.rowIndex = rowIndex;
            this.repeat = new RepeatCursor<>(
                    patterns.get(patternIndex), elements, elementIndex, state, structureKind, rowIndex);
        }

        @Override
        public Integer next() {
            if (done) {
                return null;
            }
            while (true) {
                if (rest != null) {
                    Integer next = rest.next();
                    if (next != null) {
                        return next;
                    }
                    rest = null;
                }
                Integer next = repeat.next();
                if (next == null) {
                    done = true;
                    return null;
                }
                rest = matchAllPatterns(
                        patterns.subList(patternIndex + 1, patterns.size()),
                        elements,
                        next,
                        state,
                        structureKind,
                        rowIndex);
            }
        }
    }

    private static final class RepeatCursor<P, E> implements AlternativeCursor {
        private final P pattern;
        private final List<E> elements;
        private final MatchState state;
        private final StructureKind structureKind;
        private final int rowIndex;
        private final int min;
        private final int max;
        private final ArrayDeque<RepeatFrame> frames = new ArrayDeque<>();
        private Integer pending;
        private boolean done;

        private RepeatCursor(
                P pattern,
                List<E> elements,
                int elementIndex,
                MatchState state,
                StructureKind structureKind,
                int rowIndex) {
            this.pattern = pattern;
            this.elements = elements;
            this.state = state;
            this.structureKind = structureKind;
            this.rowIndex = rowIndex;
            Quantifier quantifier = quantifierOf(pattern);
            this.min = quantifier.min();
            this.max = quantifier.max();
            if (max == 0) {
                pending = elementIndex;
                return;
            }
            MatchSnapshot before = state.snapshot();
            AlternativeCursor dispatched = dispatchAllPattern(
                    pattern, elements, elementIndex, state, structureKind, rowIndex);
            MatchSnapshot resume = state.snapshot();
            frames.push(new RepeatFrame(elementIndex, 0, before, resume, dispatched));
        }

        @Override
        public Integer next() {
            if (done) {
                return null;
            }
            if (pending != null) {
                Integer result = pending;
                pending = null;
                done = true;
                return result;
            }
            while (!frames.isEmpty()) {
                RepeatFrame frame = frames.peek();
                state.restore(frame.resume);
                Integer next = frame.dispatch.next();
                if (next != null) {
                    frame.resume = state.snapshot();
                    if (next == frame.position) {
                        // A zero-progress candidate is emitted once and never repeated.
                        return next;
                    }
                    int count = frame.count + 1;
                    if (count < max) {
                        MatchSnapshot before = state.snapshot();
                        AlternativeCursor dispatched = dispatchAllPattern(
                                pattern, elements, next, state, structureKind, rowIndex);
                        MatchSnapshot resume = state.snapshot();
                        frames.push(new RepeatFrame(next, count, before, resume, dispatched));
                    } else {
                        return next;
                    }
                } else {
                    frames.pop();
                    state.restore(frame.state);
                    if (frame.count >= min) {
                        return frame.position;
                    }
                }
            }
            done = true;
            return null;
        }
    }

    private static final class RepeatFrame {
        private final int position;
        private final int count;
        private final MatchSnapshot state;
        private MatchSnapshot resume;
        private final AlternativeCursor dispatch;

        private RepeatFrame(
                int position,
                int count,
                MatchSnapshot state,
                MatchSnapshot resume,
                AlternativeCursor dispatch) {
            this.position = position;
            this.count = count;
            this.state = state;
            this.resume = resume;
            this.dispatch = dispatch;
        }
    }

    private static boolean rowsSatisfyCondition(
            List<Row> rows,
            int fromInclusive,
            int toExclusive,
            CellMatchCondition condition) {

        if (condition == null) {
            return true;
        }
        for (int i = fromInclusive; i < toExclusive; i++) {
            if (!rowSatisfiesCondition(rows.get(i), condition)) {
                return false;
            }
        }
        return true;
    }

    private static boolean rowSatisfiesCondition(Row row, CellMatchCondition condition) {
        if (condition == null) {
            return true;
        }
        for (Cell cell : cellsOf(row)) {
            if (!condition.test(cell)) {
                return false;
            }
        }
        return true;
    }

    private static boolean cellsSatisfyCondition(
            List<Cell> cells,
            int fromInclusive,
            int toExclusive,
            CellMatchCondition condition) {

        if (condition == null) {
            return true;
        }
        for (int i = fromInclusive; i < toExclusive; i++) {
            if (!condition.test(cells.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static List<Cell> cellsOf(Row row) {
        List<Cell> cells = new ArrayList<>();
        row.subrows().forEach(subrow -> cells.addAll(subrow.cells()));
        return cells;
    }

    private static ItemDerivationDirective resolveIdd(ContentSpec spec, Cell cell) {
        return switch (spec) {
            case AtomicContentSpec atomic -> atomic.idd();
            case DelimitedContentSpec delimited -> delimited.atomicSpec().idd();
            case CompoundContentSpec ignored -> ItemDerivationDirective.VAL;
            case ConditionalContentSpec conditional -> {
                ContentSpec branch = conditional.condition().test(cell)
                        ? conditional.positive()
                        : conditional.negative();
                yield resolveIdd(branch, cell);
            }
        };
    }

    private static Quantifier quantifierOf(Object pattern) {
        return switch (pattern) {
            case SubtablePattern p -> p.quantifier();
            case RowPattern p -> p.quantifier();
            case SubrowPattern p -> p.quantifier();
            case CellPattern p -> p.quantifier();
            default -> Quantifier.one();
        };
    }

    @SuppressWarnings("unchecked")
    private static List<Row> castRows(List<?> elements) {
        return (List<Row>) elements;
    }

    @SuppressWarnings("unchecked")
    private static List<Cell> castCells(List<?> elements) {
        return (List<Cell>) elements;
    }

    private enum StructureKind {
        ROW_SEQUENCE,
        CELL_SEQUENCE
    }

    private record MatchOutcome(boolean success, int nextIndex, boolean backtrack) {
        private static MatchOutcome success(int nextIndex) {
            return new MatchOutcome(true, nextIndex, false);
        }

        private static MatchOutcome failure(int nextIndex) {
            return new MatchOutcome(false, nextIndex, false);
        }

        private static MatchOutcome backtrack(int nextIndex) {
            return new MatchOutcome(false, nextIndex, true);
        }
    }

    private record StackEntry(int index, MatchSnapshot snapshot) {
    }

    private record MatchSnapshot(
            int matchedPairsSize,
            int matchedSubtablesSize,
            int matchedSubrowsSize) {
    }

    private static final class MatchState {
        private final List<MatchedPair> matchedPairs = new ArrayList<>();
        private final List<MatchedSubtable> matchedSubtables = new ArrayList<>();
        private final List<MatchedSubrow> matchedSubrows = new ArrayList<>();

        private MatchSnapshot snapshot() {
            return new MatchSnapshot(
                    matchedPairs.size(),
                    matchedSubtables.size(),
                    matchedSubrows.size());
        }

        private void restore(MatchSnapshot snapshot) {
            trimToSize(matchedPairs, snapshot.matchedPairsSize());
            trimToSize(matchedSubtables, snapshot.matchedSubtablesSize());
            trimToSize(matchedSubrows, snapshot.matchedSubrowsSize());
        }

        private static <T> void trimToSize(List<T> list, int size) {
            while (list.size() > size) {
                list.removeLast();
            }
        }
    }
}
