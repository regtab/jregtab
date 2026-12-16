package ru.icc.regtab.itm.syntax;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * The syntactic layer of an ITM instance: a grid of cells with layout,
 * formatting, and content properties, organized into subtables, rows,
 * and subrows.
 * <p>
 * The constructor creates all cells and a default structure:
 * one {@link Subtable} spanning all rows, one {@link Row} per grid row,
 * and one {@link Subrow} per row spanning all columns.
 * <p>
 * The structure can be refined incrementally via {@link #defineSubtables} and
 * {@link #defineSubrow}. ATP matching replaces the complete structure via
 * {@link #replaceMatchedStructure}.
 */
public final class TableSyntax {

    private final int numRows;
    private final int numCols;
    private final Cell[][] grid;
    private final Row[] rows;
    private final List<Subtable> subtables = new ArrayList<>();

    /**
     * Creates a syntactic layer with the given dimensions.
     * All cells are pre-created with default properties.
     * A default structure is established: 1 subtable, N rows, 1 subrow per row.
     */
    public TableSyntax(int numRows, int numCols) {
        if (numRows <= 0) throw new IllegalArgumentException("numRows must be positive: " + numRows);
        if (numCols <= 0) throw new IllegalArgumentException("numCols must be positive: " + numCols);
        this.numRows = numRows;
        this.numCols = numCols;
        this.grid = new Cell[numRows][numCols];
        this.rows = new Row[numRows];

        for (int r = 0; r < numRows; r++) {
            rows[r] = new Row(r);
            Subrow subrow = new Subrow(0, numCols - 1);
            for (int c = 0; c < numCols; c++) {
                Cell cell = new Cell(new GridPosition(r, c));
                grid[r][c] = cell;
                cell.setParentRow(rows[r]);
                subrow.addCell(cell);
            }
            rows[r].addSubrow(subrow);
        }

        Subtable defaultSt = new Subtable(0, numRows - 1);
        for (int r = 0; r < numRows; r++) {
            defaultSt.addRow(rows[r]);
        }
        subtables.add(defaultSt);

        updateCellReferences();
    }

    public int numRows() { return numRows; }
    public int numCols() { return numCols; }
    public List<Subtable> subtables() { return Collections.unmodifiableList(subtables); }

    /**
     * Returns the row at the given index. Always non-null.
     */
    public Row row(int index) {
        if (index < 0 || index >= numRows) throw new IndexOutOfBoundsException("row: " + index);
        return rows[index];
    }

    /**
     * Returns all rows in order.
     */
    public List<Row> rows() { return List.of(rows); }

    /**
     * Returns the cell at (row, col). Always non-null.
     */
    public Cell getCell(int row, int col) {
        checkBounds(row, col);
        return grid[row][col];
    }

    /**
     * Returns all cells in row-major order.
     */
    public List<Cell> allCells() {
        List<Cell> cells = new ArrayList<>(numRows * numCols);
        for (int i = 0; i < numRows; i++) {
            for (int j = 0; j < numCols; j++) {
                cells.add(grid[i][j]);
            }
        }
        return cells;
    }

    /**
     * Redefines the subtable partitioning.
     * Each call replaces all subtables.
     *
     * @param boundaries starting row indices of each subtable (ascending, first must be 0).
     *                   E.g. {@code defineSubtables(0, 3)} creates two subtables:
     *                   rows 0-2 and rows 3-(numRows-1).
     */
    public void defineSubtables(int... boundaries) {
        if (boundaries.length == 0) {
            throw new IllegalArgumentException("At least one boundary is required");
        }
        if (boundaries[0] != 0) {
            throw new IllegalArgumentException("First boundary must be 0, got: " + boundaries[0]);
        }
        for (int i = 1; i < boundaries.length; i++) {
            if (boundaries[i] <= boundaries[i - 1]) {
                throw new IllegalArgumentException("Boundaries must be strictly ascending: "
                        + boundaries[i - 1] + " >= " + boundaries[i]);
            }
            if (boundaries[i] >= numRows) {
                throw new IllegalArgumentException("Boundary out of range: " + boundaries[i]);
            }
        }

        subtables.clear();
        for (int i = 0; i < boundaries.length; i++) {
            int rowStart = boundaries[i];
            int rowEnd = (i + 1 < boundaries.length) ? boundaries[i + 1] - 1 : numRows - 1;
            Subtable st = new Subtable(rowStart, rowEnd);
            for (int r = rowStart; r <= rowEnd; r++) {
                st.addRow(rows[r]);
            }
            subtables.add(st);
        }
        updateCellReferences();
    }

    /**
     * Defines a subrow within the specified row.
     * On the first call for a given row, the default (full-width) subrow is replaced.
     * Subsequent calls add additional subrows.
     * The caller must ensure that all columns are covered without overlap.
     *
     * @param rowIndex the row index
     * @param colStart first column index (inclusive)
     * @param colEnd   last column index (inclusive)
     */
    public void defineSubrow(int rowIndex, int colStart, int colEnd) {
        if (rowIndex < 0 || rowIndex >= numRows) throw new IndexOutOfBoundsException("rowIndex: " + rowIndex);
        if (colStart < 0 || colStart >= numCols) throw new IndexOutOfBoundsException("colStart: " + colStart);
        if (colEnd < colStart || colEnd >= numCols) {
            throw new IllegalArgumentException("colEnd must be in [colStart, numCols-1]: " + colEnd);
        }

        Row row = rows[rowIndex];
        boolean isDefault = row.subrows().size() == 1
                && row.subrows().getFirst().colStart() == 0
                && row.subrows().getFirst().colEnd() == numCols - 1;

        if (isDefault) {
            row.clearSubrows();
        }

        Subrow subrow = new Subrow(colStart, colEnd);
        for (int c = colStart; c <= colEnd; c++) {
            subrow.addCell(grid[rowIndex][c]);
        }
        row.addSubrow(subrow);
        updateCellReferences();
    }

    /**
     * Validates that this completed layout has ordered, non-empty intervals
     * covering every row and column exactly once.
     * <p>
     * Runs in {@code O(|ST| + |SR|)} on completed layouts and does not scan
     * cells or check their back-references. Incremental construction may
     * temporarily be incomplete; call this method explicitly before use.
     */
    public void validateLayout() {
        if (rows.length != numRows || grid.length != numRows) {
            throw new IllegalArgumentException("Invalid layout: row storage does not match numRows=" + numRows);
        }
        validateSubtables(numRows, subtables);
        for (int r = 0; r < numRows; r++) {
            if (rows[r] == null || grid[r] == null || grid[r].length != numCols) {
                throw new IllegalArgumentException("Invalid layout: inconsistent storage in row " + r);
            }
            validateSubrows(numCols, r, rows[r].subrows());
        }
    }

    /**
     * Replaces a complete structure produced by ATP matching.
     * All intervals are validated before the current structure is changed.
     */
    public void replaceMatchedStructure(List<Subtable> matchedSubtables, List<List<Subrow>> matchedSubrows) {
        Objects.requireNonNull(matchedSubtables, "matchedSubtables");
        Objects.requireNonNull(matchedSubrows, "matchedSubrows");
        if (matchedSubrows.size() != numRows) {
            throw new IllegalArgumentException("Matched subrow rows: " + matchedSubrows.size() + " != " + numRows);
        }

        validateSubtables(numRows, matchedSubtables);
        for (int r = 0; r < numRows; r++) {
            validateSubrows(numCols, r, matchedSubrows.get(r));
        }

        List<Subtable> replacementSubtables = new ArrayList<>(matchedSubtables.size());
        for (Subtable definition : matchedSubtables) {
            replacementSubtables.add(new Subtable(definition.rowStart(), definition.rowEnd()));
        }
        List<List<Subrow>> replacementSubrows = new ArrayList<>(numRows);
        for (List<Subrow> definitions : matchedSubrows) {
            List<Subrow> rowSubrows = new ArrayList<>(definitions.size());
            for (Subrow definition : definitions) {
                rowSubrows.add(new Subrow(definition.colStart(), definition.colEnd()));
            }
            replacementSubrows.add(rowSubrows);
        }

        subtables.clear();
        for (Subtable subtable : replacementSubtables) {
            for (int r = subtable.rowStart(); r <= subtable.rowEnd(); r++) {
                subtable.addRow(rows[r]);
            }
            subtables.add(subtable);
        }
        for (int r = 0; r < numRows; r++) {
            rows[r].clearSubrows();
            for (Subrow subrow : replacementSubrows.get(r)) {
                for (int c = subrow.colStart(); c <= subrow.colEnd(); c++) {
                    subrow.addCell(grid[r][c]);
                }
                rows[r].addSubrow(subrow);
            }
        }
        updateCellReferences();
    }

    private static void validateSubtables(int numRows, List<Subtable> subtables) {
        int nextRow = 0;
        for (int index = 0; index < subtables.size(); index++) {
            Subtable subtable = Objects.requireNonNull(subtables.get(index), "subtable");
            if (subtable.rowEnd() < subtable.rowStart()) {
                throw new IllegalArgumentException("Invalid layout: subtable " + index + " has empty interval ["
                        + subtable.rowStart() + ", " + subtable.rowEnd() + "]");
            }
            if (subtable.rowStart() != nextRow) {
                throw new IllegalArgumentException("Invalid layout: subtable " + index + " interval ["
                        + subtable.rowStart() + ", " + subtable.rowEnd() + "] starts at row "
                        + subtable.rowStart() + ", expected " + nextRow);
            }
            if (subtable.rowEnd() >= numRows) {
                throw new IllegalArgumentException("Invalid layout: subtable " + index + " interval ["
                        + subtable.rowStart() + ", " + subtable.rowEnd() + "] exceeds row count " + numRows);
            }
            nextRow = subtable.rowEnd() + 1;
        }
        if (nextRow != numRows) {
            throw new IllegalArgumentException("Invalid layout: subtables cover " + nextRow
                    + " rows, expected " + numRows);
        }
    }

    private static void validateSubrows(int numCols, int rowIndex, List<Subrow> subrows) {
        Objects.requireNonNull(subrows, "subrows");
        int nextCol = 0;
        for (int index = 0; index < subrows.size(); index++) {
            Subrow subrow = Objects.requireNonNull(subrows.get(index), "subrow");
            if (subrow.colEnd() < subrow.colStart()) {
                throw new IllegalArgumentException("Invalid layout: row " + rowIndex + " subrow " + index
                        + " has empty interval [" + subrow.colStart() + ", " + subrow.colEnd() + "]");
            }
            if (subrow.colStart() != nextCol) {
                throw new IllegalArgumentException("Invalid layout: row " + rowIndex + " subrow " + index
                        + " interval [" + subrow.colStart() + ", " + subrow.colEnd() + "] starts at column "
                        + subrow.colStart() + ", expected " + nextCol);
            }
            if (subrow.colEnd() >= numCols) {
                throw new IllegalArgumentException("Invalid layout: row " + rowIndex + " subrow " + index
                        + " interval [" + subrow.colStart() + ", " + subrow.colEnd()
                        + "] exceeds column count " + numCols);
            }
            nextCol = subrow.colEnd() + 1;
        }
        if (nextCol != numCols) {
            throw new IllegalArgumentException("Invalid layout: row " + rowIndex + " subrows cover "
                    + nextCol + " columns, expected " + numCols);
        }
    }

    private void updateCellReferences() {
        for (int r = 0; r < numRows; r++) {
            for (int c = 0; c < numCols; c++) {
                grid[r][c].setSubtable(null);
                grid[r][c].setSubrow(null);
            }
        }
        for (Subtable subtable : subtables) {
            for (Row row : subtable.rows()) {
                for (int c = 0; c < numCols; c++) {
                    grid[row.index()][c].setSubtable(subtable);
                }
            }
        }
        for (int r = 0; r < numRows; r++) {
            for (Subrow subrow : rows[r].subrows()) {
                for (int c = subrow.colStart(); c <= subrow.colEnd(); c++) {
                    grid[r][c].setSubrow(subrow);
                }
            }
        }
    }

    private void checkBounds(int row, int col) {
        if (row < 0 || row >= numRows) throw new IndexOutOfBoundsException("row: " + row);
        if (col < 0 || col >= numCols) throw new IndexOutOfBoundsException("col: " + col);
    }
}
