package ru.icc.regtab.interpret;

import ru.icc.regtab.itm.InterpretableTable;
import ru.icc.regtab.itm.semantics.Diagnostic;
import ru.icc.regtab.itm.semantics.TableSemantics;
import ru.icc.regtab.itm.semantics.WorkingState;
import ru.icc.regtab.itm.semantics.action.InterpretationAction;
import ru.icc.regtab.itm.semantics.item.CellDerivedItem;
import ru.icc.regtab.itm.semantics.item.ContextDerivedItem;
import ru.icc.regtab.itm.semantics.item.Item;
import ru.icc.regtab.itm.semantics.item.ItemType;
import ru.icc.regtab.itm.semantics.operation.*;
import ru.icc.regtab.itm.semantics.provider.ItemProvider;
import ru.icc.regtab.recordset.Record;
import ru.icc.regtab.recordset.Recordset;
import ru.icc.regtab.recordset.Schema;

import java.util.*;

/**
 * Table interpreter: derives a recordset from an InterpretableTable
 * by executing 4 phases (Sec. 3.3).
 * <p>
 * Working state completion applies the actions in operation-type order
 * {@code FILL/PREFIX/SUFFIX → AVP → REC → CONCAT → JOIN}: records are folded by concatenation
 * before they are multiplied by joins. Preconditions violated by {@code CONCAT}/{@code JOIN}
 * leave the working state unchanged and are reported through {@link #diagnostics()}
 * (or raise an exception under {@link #withStrictPreconditions(boolean) strict preconditions}).
 */
public final class TableInterpreter {

    private static final String DEFAULT_ANONYMOUS_ATTRIBUTE_TEMPLATE = "$a_%i";

    private SchemaConstructionStrategy strategy = SchemaConstructionStrategy.RECORD_FIRST;
    private ActionApplicationStrategy actionApplicationStrategy = ActionApplicationStrategy.ROW_FIRST;
    private MissingValueHandler missingValueHandler = MissingValueHandler.NULL_HANDLER;
    private List<RecordsetTransformation> transformations = List.of();
    private String anonymousAttributeTemplate = DEFAULT_ANONYMOUS_ATTRIBUTE_TEMPLATE;
    private boolean strictPreconditions = false;
    private List<Diagnostic> diagnostics = List.of();

    public TableInterpreter withStrategy(SchemaConstructionStrategy strategy) {
        this.strategy = Objects.requireNonNull(strategy);
        return this;
    }

    public TableInterpreter withActionApplicationStrategy(ActionApplicationStrategy actionApplicationStrategy) {
        this.actionApplicationStrategy = Objects.requireNonNull(actionApplicationStrategy);
        return this;
    }

    public TableInterpreter withMissingValueHandler(MissingValueHandler handler) {
        this.missingValueHandler = Objects.requireNonNull(handler);
        return this;
    }

    public TableInterpreter withTransformations(List<RecordsetTransformation> transformations) {
        this.transformations = List.copyOf(Objects.requireNonNull(transformations));
        return this;
    }

    /**
     * Sets the template for generating anonymous attribute names.
     * The placeholder {@code %i} is replaced by the positional index.
         * <p>Example: {@code "A%i"} produces {@code "A1"}, {@code "A2"}, etc.
     * If a generated name is already present in the attribute domain, including
     * original attribute-item names replaced by string operations, subsequent
     * indices are tried until a fresh name is found.
     * <p>Default: {@code "$a_%i"}.
     */
    public TableInterpreter withAnonymousAttributeTemplate(String template) {
        Objects.requireNonNull(template, "template");
        if (!template.contains("%i")) {
            throw new IllegalArgumentException("Template must contain the placeholder %i: " + template);
        }
        this.anonymousAttributeTemplate = template;
        return this;
    }

    /**
     * Strict preconditions: a {@code CONCAT} / {@code JOIN} action whose precondition is violated
     * (e.g. a named attribute shared by two records being concatenated) raises an
     * {@link IllegalStateException} instead of having no effect. Default: {@code false} —
     * by the formal model the operation has no effect, and the violation is reported through
     * {@link #diagnostics()}.
     */
    public TableInterpreter withStrictPreconditions(boolean strict) {
        this.strictPreconditions = strict;
        return this;
    }

    /**
     * Diagnostics of the most recent {@link #interpret(InterpretableTable)} call: every
     * {@code CONCAT} / {@code JOIN} action that had no effect — a violated precondition (key
     * mismatch, a named attribute shared by two concatenated records, an empty record product),
     * or, for actions written on the anchor's own content spec (not inherited), an anchor without
     * a record or provided items none of which has a record ({@code REC} missing).
     * Empty if nothing was skipped (or before the first call).
     */
    public List<Diagnostic> diagnostics() {
        return diagnostics;
    }

    /**
     * Interprets the given table and returns the resulting recordset.
     */
    public Recordset interpret(InterpretableTable table) {
        Objects.requireNonNull(table, "table");
        table.syntax().validateLayout();
        TableSemantics sem = table.semantics();

        // Phase 1: Working state initialization
        WorkingState ws = initWorkingState(sem);

        // Phase 2: Working state completion
        completeWorkingState(ws, sem.actions());
        diagnostics = List.copyOf(ws.diagnostics());

        // Phase 3: Recordset extraction
        Recordset recordset = extractRecordset(ws, sem);

        // Phase 4: Recordset transformation
        recordset = transformRecordset(recordset);

        return recordset;
    }

    // --- Phase 1: Working state initialization ---

    private WorkingState initWorkingState(TableSemantics sem) {
        WorkingState ws = new WorkingState(strictPreconditions);

        for (CellDerivedItem item : sem.cellDerivedItems()) {
            switch (item.type()) {
                case VALUE -> ws.initVal(item, item.str());
                case ATTRIBUTE -> ws.initAttr(item, item.str());
                case AUXILIARY -> { /* no init needed */ }
            }
        }
        for (ContextDerivedItem item : sem.contextDerivedItems()) {
            switch (item.type()) {
                case VALUE -> ws.initVal(item, item.str());
                case ATTRIBUTE -> ws.initAttr(item, item.str());
                case AUXILIARY -> { /* no init needed */ }
            }
        }
        return ws;
    }

    // --- Phase 2: Working state completion ---

    private void completeWorkingState(WorkingState ws, List<InterpretationAction> actions) {
        List<InterpretationAction> strActions = new ArrayList<>();
        List<InterpretationAction> avpActions = new ArrayList<>();
        List<InterpretationAction> recActions = new ArrayList<>();
        List<InterpretationAction> concatActions = new ArrayList<>();
        List<InterpretationAction> joinActions = new ArrayList<>();

        for (InterpretationAction action : actions) {
            switch (action.operation()) {
                case FillOperation ignored -> strActions.add(action);
                case PrefixOperation ignored -> strActions.add(action);
                case SuffixOperation ignored -> strActions.add(action);
                case AvpOperation ignored -> avpActions.add(action);
                case RecOperation ignored -> recActions.add(action);
                case ConcatOperation ignored -> concatActions.add(action);
                case JoinOperation ignored -> joinActions.add(action);
            }
        }

        Comparator<InterpretationAction> cmp = actionApplicationStrategy.actionComparator();
        strActions.sort(cmp);
        avpActions.sort(cmp);
        recActions.sort(cmp);
        concatActions.sort(cmp);
        joinActions.sort(cmp);

        for (InterpretationAction action : strActions) applyAction(ws, action);
        for (InterpretationAction action : avpActions) applyAction(ws, action);
        for (InterpretationAction action : recActions) applyAction(ws, action);
        for (InterpretationAction action : concatActions) applyAction(ws, action);
        for (InterpretationAction action : joinActions) applyAction(ws, action);
    }

    private void applyAction(WorkingState ws, InterpretationAction action) {
        Item anchor = action.anchor();
        boolean stringOperation = action.operation() instanceof FillOperation
                || action.operation() instanceof PrefixOperation
                || action.operation() instanceof SuffixOperation;
        if (!stringOperation) {
            if (anchor instanceof CellDerivedItem cell && cell.type() != ItemType.VALUE) return;
            if (anchor instanceof ContextDerivedItem item && item.type() != ItemType.VALUE) return;
        }
        List<? extends Item> items;
        if (action.providers().size() == 1) {
            items = action.providers().getFirst().provide(anchor);
        } else {
            List<Item> collected = new ArrayList<>();
            for (ItemProvider provider : action.providers()) {
                collected.addAll(provider.provide(anchor));
            }
            items = collected;
        }

        switch (action.operation()) {
            case FillOperation op -> ws.applyFill(anchor, items, op.delimiter());
            case PrefixOperation op -> ws.applyPrefix(anchor, items, op.delimiter());
            case SuffixOperation op -> ws.applySuffix(anchor, items, op.delimiter());
            // Empty items (e.g. lenient inherited provider on incompatible anchor) → skip
            case AvpOperation ignored  -> { if (!items.isEmpty()) ws.applyAvp(anchor, items); }
            case RecOperation ignored  -> ws.applyRec((CellDerivedItem) anchor, items);
            case ConcatOperation op -> {
                if (items.isEmpty()) break;
                checkRecords(ws, action, items, "CONCAT");
                ws.applyConcat((CellDerivedItem) anchor, items, op.key());
            }
            case JoinOperation op -> {
                if (items.isEmpty()) break;
                checkRecords(ws, action, items, "JOIN");
                ws.applyJoin((CellDerivedItem) anchor, items, op.key());
            }
        }
    }

    /**
     * Makes the silent "not applicable" cases of {@code CONCAT}/{@code JOIN} visible for
     * <em>explicit</em> actions: an anchor without a record, or provided items none of which has
     * a record — both usually a forgotten {@code REC}. Inherited actions reach anchors that were
     * never meant to carry records, so for them these cases are routine and not reported. An
     * anchor whose record was folded away by an earlier {@code CONCAT} (ι ∈ C) is routine as well:
     * its own {@code CONCAT} is applied after the one that consumed it.
     */
    private static void checkRecords(WorkingState ws, InterpretationAction action,
                                     List<? extends Item> items, String operation) {
        if (action.inherited()) return;
        CellDerivedItem anchor = (CellDerivedItem) action.anchor();
        if (!ws.hasRec(anchor)) {
            if (!ws.isConcatenated(anchor)) {
                ws.report(anchor, operation, "anchor has no record — REC missing?");
            }
            return;
        }
        for (Item item : items) {
            if (item instanceof CellDerivedItem c && c != anchor && (ws.hasRec(c) || ws.isConcatenated(c))) {
                return;
            }
        }
        ws.report(anchor, operation, "none of the provided items has a record — REC missing on the provider side?");
    }

    // --- Phase 3: Recordset extraction ---

    private Recordset extractRecordset(WorkingState ws, TableSemantics sem) {
        if (!ws.isRecordsetConsistent()) {
            throw new IllegalStateException("Working state is not recordset-consistent");
        }

        Map<CellDerivedItem, List<List<Item>>> allRec = ws.allRec();
        List<CellDerivedItem> anchors = new ArrayList<>(allRec.keySet());
        ExtractionPlan plan = constructExtractionPlan(ws, sem, anchors, allRec);
        List<Record> records = generateRecords(ws, anchors, allRec, plan);

        return new Recordset(plan.schema(), records);
    }

    private record ExtractionPlan(
            Schema schema,
            Map<String, Integer> schemaAttributes,
            Map<Integer, Integer> anonymousPositions,
            List<Integer> anchors) {

        int occurrenceIndex(WorkingState ws, int anchor, int position, Item item) {
            if (position == 0) return anchors.get(anchor);
            String attribute = ws.assoc(item);
            return attribute != null ? schemaAttributes.get(attribute) : anonymousPositions.get(position);
        }
    }

    @FunctionalInterface
    private interface SchemaOccurrenceVisitor {
        void visit(int anchor, int record, int position);
    }

    private void visitSchemaOccurrences(
            List<CellDerivedItem> anchors,
            Map<CellDerivedItem, List<List<Item>>> allRec,
            SchemaOccurrenceVisitor visitor) {
        switch (strategy) {
            case RECORD_FIRST -> {
                for (int a = 0; a < anchors.size(); a++) {
                    List<List<Item>> records = allRec.get(anchors.get(a));
                    for (int r = 0; r < records.size(); r++) {
                        List<Item> sequence = records.get(r);
                        for (int i = 1; i < sequence.size(); i++) visitor.visit(a, r, i);
                    }
                }
            }
            case POSITION_FIRST -> {
                int maxLen = 0;
                for (CellDerivedItem anchor : anchors) {
                    for (List<Item> sequence : allRec.get(anchor)) maxLen = Math.max(maxLen, sequence.size());
                }
                for (int i = 1; i < maxLen; i++) {
                    for (int a = 0; a < anchors.size(); a++) {
                        List<List<Item>> records = allRec.get(anchors.get(a));
                        for (int r = 0; r < records.size(); r++) {
                            if (i < records.get(r).size()) visitor.visit(a, r, i);
                        }
                    }
                }
            }
        }
    }

    private ExtractionPlan constructExtractionPlan(
            WorkingState ws,
            TableSemantics sem,
            List<CellDerivedItem> anchors,
            Map<CellDerivedItem, List<List<Item>>> allRec) {
        List<String> schemaAttrs = new ArrayList<>();
        Map<Integer, Integer> anonymousPositions = new HashMap<>();
        Set<String> attributeDomain = new HashSet<>(ws.allAttr().values());
        for (CellDerivedItem item : sem.cellDerivedItems()) {
            if (item.type() == ItemType.ATTRIBUTE) attributeDomain.add(item.str());
        }
        for (ContextDerivedItem item : sem.contextDerivedItems()) {
            if (item.type() == ItemType.ATTRIBUTE) attributeDomain.add(item.str());
        }
        for (var avp : ws.allAvp().values()) {
            attributeDomain.add(avp.attribute());
        }

        String namedAnchorAttribute = null;
        boolean hasAnonymousAnchors = false;
        for (CellDerivedItem anchor : anchors) {
            String attribute = ws.assoc(anchor);
            if (attribute == null) hasAnonymousAnchors = true;
            else if (namedAnchorAttribute == null) namedAnchorAttribute = attribute;
        }

        String a1 = namedAnchorAttribute != null ? namedAnchorAttribute : freshAnonymousAttribute(1, attributeDomain);
        schemaAttrs.add(a1);
        int anonymousAnchorIndex = 0;
        if (namedAnchorAttribute != null && hasAnonymousAnchors) {
            schemaAttrs.add(freshAnonymousAttribute(1, attributeDomain));
            anonymousAnchorIndex = 1;
        }
        List<Integer> anchorIndices = new ArrayList<>(anchors.size());
        for (CellDerivedItem anchor : anchors) {
            anchorIndices.add(namedAnchorAttribute != null && ws.assoc(anchor) == null ? anonymousAnchorIndex : 0);
        }

        Set<String> inSchema = new LinkedHashSet<>(schemaAttrs);
        visitSchemaOccurrences(anchors, allRec, (anchor, record, position) -> {
            Item item = allRec.get(anchors.get(anchor)).get(record).get(position);
            String attribute = ws.assoc(item);
            if (attribute != null) {
                if (inSchema.add(attribute)) schemaAttrs.add(attribute);
            } else if (!anonymousPositions.containsKey(position)) {
                String anonymous = freshAnonymousAttribute(position + 1, attributeDomain);
                anonymousPositions.put(position, schemaAttrs.size());
                schemaAttrs.add(anonymous);
                inSchema.add(anonymous);
            }
        });

        Map<String, Integer> schemaAttributes = new HashMap<>();
        for (int i = 0; i < schemaAttrs.size(); i++) schemaAttributes.put(schemaAttrs.get(i), i);
        return new ExtractionPlan(new Schema(schemaAttrs), schemaAttributes, anonymousPositions, anchorIndices);
    }

    private String freshAnonymousAttribute(int index, Set<String> attributeDomain) {
        for (int i = index; ; i++) {
            String candidate = anonymousAttribute(i);
            if (attributeDomain.add(candidate)) return candidate;
        }
    }

    private String anonymousAttribute(int index) {
        return anonymousAttributeTemplate.replace("%i", Integer.toString(index));
    }

    private List<Record> generateRecords(
            WorkingState ws,
            List<CellDerivedItem> anchors,
            Map<CellDerivedItem, List<List<Item>>> allRec,
            ExtractionPlan plan) {
        List<Record> records = new ArrayList<>();
        List<String> attrs = plan.schema().attributes();
        for (int a = 0; a < anchors.size(); a++) {
            for (List<Item> sequence : allRec.get(anchors.get(a))) {
                String[] values = new String[attrs.size()];
                for (int i = 0; i < values.length; i++) {
                    values[i] = missingValueHandler.handle(attrs.get(i));
                }
                for (int position = 0; position < sequence.size(); position++) {
                    Item item = sequence.get(position);
                    values[plan.occurrenceIndex(ws, a, position, item)] = ws.val(item);
                }
                records.add(new Record(plan.schema(), values));
            }
        }
        return records;
    }

    // --- Phase 4: Recordset transformation ---

    private Recordset transformRecordset(Recordset recordset) {
        for (RecordsetTransformation t : transformations) {
            recordset = t.withAnonymousAttributeTemplate(anonymousAttributeTemplate).apply(recordset);
        }
        return recordset;
    }

}
