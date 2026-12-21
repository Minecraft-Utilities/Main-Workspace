package xyz.mcutils.backend.common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/**
 * The statistics behind a {@link NameModel}: how likely each symbol, or the end of the name, is
 * given the preceding symbols. Shared by every name length.
 *
 * <p>Orders up to three are folded into one dense distribution per three-symbol context. Orders
 * four and five are sparse and applied on top by interpolation; order five keeps only contexts seen
 * often enough to be worth their memory. Every order uses modified Kneser-Ney discounts
 * (Chen and Goodman, 1999) estimated from its own counts of counts.
 *
 * <p>The sparse orders are kept as {@link PackedLevel}s: a quantised cost per cell instead of
 * counts, so a lookup needs no counts and each cell takes two bytes.
 */
final class NameModelTables {
    static final int FIFTH_ORDER_MIN_TOTAL = 3;
    static final int COST_SCALE = 16;
    static final int EVENTS_PER_PASS = 16_000_000;
    private static final int BLOCK = 1 << 14;

    // Rows under this total still count towards the discounts, which are estimated from the rare
    // events a stricter floor would hide, even though the rows are dropped from the model.
    private static final int DISCOUNT_COUNT_FLOOR = 2;
    private static final double FALLBACK_DISCOUNT = 0.9;
    private static final double[] FALLBACK_DISCOUNTS = {0, FALLBACK_DISCOUNT, FALLBACK_DISCOUNT, FALLBACK_DISCOUNT};
    static final int OUTPUTS = NameModel.CONTEXT_SYMBOLS;
    static final int CONTEXT_SYMBOLS = NameModel.CONTEXT_SYMBOLS;
    static final int C2 = CONTEXT_SYMBOLS * CONTEXT_SYMBOLS;
    static final int C3 = C2 * CONTEXT_SYMBOLS;
    static final int C4 = C3 * CONTEXT_SYMBOLS;

    private final float[] baseHistory;
    private final short[] baseCost;
    private final PackedLevel fourth;
    private final PackedLevel fifth;
    private final int[] fourthRow;
    // Fifth-order rows grouped by their four-symbol context, so a lookup scans the few rows of one
    // context instead of searching every row.
    private final int[] fifthStart;
    private final int[] fifthRows;
    // One bit per oldest symbol present in each fourth-order row, so a fifth-order lookup needs no scan.
    private final long[] fifthMask;
    // The fifth-order rows are sorted by (oldest symbol, context4), which is also the order of
    // (context4 of the context that precedes it, symbol), so row i is the i-th child override and
    // childStart[context4] .. childStart[context4 + 1] are the overridden children of context4.
    final int[] childStart;
    final byte[] childSymbol;
    private volatile short[][] restMin = new short[0][];
    private volatile short[][] restMax = new short[0][];

    private NameModelTables(float[] baseHistory, PackedLevel fourth, PackedLevel fifth) {
        this.baseHistory = baseHistory;
        this.baseCost = new short[baseHistory.length];
        for (int i = 0; i < baseHistory.length; i++) {
            this.baseCost[i] = (short) cost(baseHistory[i]);
        }
        this.fourth = fourth;
        this.fifth = fifth;
        this.fourthRow = denseIndex(fourth);
        this.fifthStart = new int[fourth.rows() + 1];
        this.fifthRows = new int[fifth.rows()];
        this.fifthMask = new long[fourth.rows()];
        groupFifth();
        this.childStart = new int[C4 + 1];
        this.childSymbol = new byte[fifth.rows()];
        indexChildren();
    }

    /**
     * Fills {@code out} with the cost of each symbol and of the end of the name after the five
     * symbols of {@code context5}. Each order adds its backoff cost to every symbol and replaces
     * the cost of the symbols it has a cell for, which is the interpolated probability in
     * {@code -ln(p)} units, so no logarithm is taken per lookup.
     */
    void costs(int context5, int[] out) {
        costs(context5, state(context5), out);
    }

    void costs(int context5, int state, int[] out) {
        int row = this.fourthRow[context5 % C4];
        stepCosts(context5 % C3, row, state < C4 ? -1 : state - C4, out);
    }

    private void stepCosts(int context3, int fourthRow, int fifthRow, int[] out) {
        int base = context3 * OUTPUTS;
        if (fourthRow < 0) {
            for (int symbol = 0; symbol < OUTPUTS; symbol++) {
                out[symbol] = this.baseCost[base + symbol];
            }
            return;
        }
        int fourthWeight = this.fourth.backoff[fourthRow] & 0xFF;
        if (fifthRow < 0) {
            for (int symbol = 0; symbol < OUTPUTS; symbol++) {
                out[symbol] = this.baseCost[base + symbol] + fourthWeight;
            }
            for (int cell = this.fourth.starts[fourthRow]; cell < this.fourth.starts[fourthRow + 1]; cell++) {
                out[this.fourth.symbols[cell]] = this.fourth.costs[cell] & 0xFF;
            }
            return;
        }
        int fifthWeight = this.fifth.backoff[fifthRow] & 0xFF;
        int weight = fourthWeight + fifthWeight;
        for (int symbol = 0; symbol < OUTPUTS; symbol++) {
            out[symbol] = this.baseCost[base + symbol] + weight;
        }
        for (int cell = this.fourth.starts[fourthRow]; cell < this.fourth.starts[fourthRow + 1]; cell++) {
            out[this.fourth.symbols[cell]] = (this.fourth.costs[cell] & 0xFF) + fifthWeight;
        }
        for (int cell = this.fifth.starts[fifthRow]; cell < this.fifth.starts[fifthRow + 1]; cell++) {
            out[this.fifth.symbols[cell]] = this.fifth.costs[cell] & 0xFF;
        }
    }

    private int findFifth(int fourthRow, int oldest) {
        long mask = this.fifthMask[fourthRow];
        long bit = 1L << oldest;
        if ((mask & bit) == 0) {
            return -1;
        }
        int slot = this.fifthStart[fourthRow] + Long.bitCount(mask & (bit - 1));
        return this.fifthRows[slot];
    }

    /**
     * The state a five-symbol context is bounded under. Contexts without a fifth-order row of their
     * own cost the same whatever their oldest symbol, so they share the state of their four-symbol
     * context; every fifth-order row is a state of its own.
     */
    int state(int context5) {
        int context4 = context5 % C4;
        int row = this.fourthRow[context4];
        if (row < 0) {
            return context4;
        }
        int fifthRow = findFifth(row, context5 / C4);
        return fifthRow < 0 ? context4 : C4 + fifthRow;
    }

    /**
     * The exact cheapest and costliest way to finish a name from {@code state} with {@code steps}
     * more symbols and then its end, which is what lets a walk prune every prefix that cannot reach
     * its band. The levels are derived on first use up to the longest name asked for.
     */
    short minRest(int steps, int state) {
        return this.restMin[steps][state];
    }

    short maxRest(int steps, int state) {
        return this.restMax[steps][state];
    }

    short[] minRestAt(int steps) {
        return this.restMin[steps];
    }

    short[] maxRestAt(int steps) {
        return this.restMax[steps];
    }

    synchronized void prepareRest(int maxSteps) {
        if (this.restMin.length > maxSteps) {
            return;
        }
        int have = this.restMin.length;
        short[][] minimum = Arrays.copyOf(this.restMin, maxSteps + 1);
        short[][] maximum = Arrays.copyOf(this.restMax, maxSteps + 1);
        int states = C4 + this.fifth.rows();
        int blocks = (states + BLOCK - 1) / BLOCK;
        for (int steps = have; steps <= maxSteps; steps++) {
            short[] lowest = new short[states];
            short[] highest = new short[states];
            short[] lowerBefore = steps == 0 ? null : minimum[steps - 1];
            short[] higherBefore = steps == 0 ? null : maximum[steps - 1];
            IntStream.range(0, blocks).parallel().forEach(block -> {
                int[] stepCosts = new int[OUTPUTS];
                int end = Math.min(states, (block + 1) * BLOCK);
                for (int state = block * BLOCK; state < end; state++) {
                    deriveRest(state, stepCosts, lowerBefore, higherBefore, lowest, highest);
                }
            });
            minimum[steps] = lowest;
            maximum[steps] = highest;
        }
        this.restMax = maximum;
        this.restMin = minimum;
    }

    private void deriveRest(int state, int[] stepCosts, short[] lowerBefore, short[] higherBefore,
                            short[] lowest, short[] highest) {
        int context4;
        if (state < C4) {
            context4 = state;
            int row = this.fourthRow[context4];
            stepCosts(context4 % C3, row, -1, stepCosts);
        } else {
            int fifthRow = state - C4;
            context4 = this.fifth.contexts[fifthRow] % C4;
            stepCosts(context4 % C3, this.fourthRow[context4], fifthRow, stepCosts);
        }
        if (lowerBefore == null) {
            lowest[state] = (short) stepCosts[NameModel.END];
            highest[state] = (short) stepCosts[NameModel.END];
            return;
        }
        int nextBase = (context4 % C3) * CONTEXT_SYMBOLS;
        int override = this.childStart[context4];
        int overrideEnd = this.childStart[context4 + 1];
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;
        for (int symbol = 0; symbol < NameModel.SYMBOLS; symbol++) {
            int child = nextBase + symbol;
            if (override < overrideEnd && this.childSymbol[override] == symbol) {
                child = C4 + override++;
            }
            low = Math.min(low, stepCosts[symbol] + lowerBefore[child]);
            high = Math.max(high, stepCosts[symbol] + higherBefore[child]);
        }
        lowest[state] = (short) low;
        highest[state] = (short) high;
    }

    static int cost(double probability) {
        return (int) Math.round(-Math.log(probability) * COST_SCALE);
    }

    private void groupFifth() {
        int[] fourthOf = new int[this.fifth.rows()];
        for (int row = 0; row < fourthOf.length; row++) {
            fourthOf[row] = this.fourthRow[this.fifth.contexts[row] % C4];
            this.fifthStart[fourthOf[row] + 1]++;
        }
        for (int row = 0; row < this.fourth.rows(); row++) {
            this.fifthStart[row + 1] += this.fifthStart[row];
        }
        int[] filled = new int[this.fourth.rows()];
        for (int row = 0; row < fourthOf.length; row++) {
            int slot = this.fifthStart[fourthOf[row]] + filled[fourthOf[row]]++;
            this.fifthRows[slot] = row;
            this.fifthMask[fourthOf[row]] |= 1L << (this.fifth.contexts[row] / C4);
        }
    }

    private void indexChildren() {
        for (int row = 0; row < this.fifth.rows(); row++) {
            int context5 = this.fifth.contexts[row];
            int oldest = context5 / C4;
            int context4 = context5 % C4;
            this.childStart[oldest * C3 + context4 / CONTEXT_SYMBOLS + 1]++;
            this.childSymbol[row] = (byte) (context4 % CONTEXT_SYMBOLS);
        }
        for (int context4 = 0; context4 < C4; context4++) {
            this.childStart[context4 + 1] += this.childStart[context4];
        }
    }

    private static int[] denseIndex(PackedLevel level) {
        int[] index = new int[C4];
        Arrays.fill(index, -1);
        for (int row = 0; row < level.rows(); row++) {
            index[level.contexts[row]] = row;
        }
        return index;
    }

    void write(DataOutputStream out) throws IOException {
        for (float value : this.baseHistory) {
            out.writeFloat(value);
        }
        this.fourth.write(out);
        this.fifth.write(out);
    }

    static NameModelTables read(DataInputStream in) throws IOException {
        float[] history = new float[C3 * OUTPUTS];
        for (int i = 0; i < history.length; i++) {
            history[i] = in.readFloat();
        }
        PackedLevel fourth = PackedLevel.read(in);
        PackedLevel fifth = PackedLevel.read(in);
        return new NameModelTables(history, fourth, fifth);
    }

    /**
     * Rows of one order as sorted contexts, each with the cost of the row's backoff weight and a
     * (symbol, cost) byte pair per cell. A cell's cost is the full interpolated probability, so
     * looking a row up needs no counts; symbols without a cell get the lower-order probability
     * times the backoff weight. Costs are {@code -ln(p)} in steps of {@code 1 / COST_SCALE},
     * clamped to a byte.
     */
    private static final class PackedLevel {
        final int[] contexts;
        final int[] starts;
        final byte[] backoff;
        final byte[] symbols;
        final byte[] costs;

        PackedLevel(int[] contexts, int[] starts, byte[] backoff, byte[] symbols, byte[] costs) {
            this.contexts = contexts;
            this.starts = starts;
            this.backoff = backoff;
            this.symbols = symbols;
            this.costs = costs;
        }

        int rows() {
            return this.contexts.length;
        }

        int find(int context) {
            int index = Arrays.binarySearch(this.contexts, context);
            return index >= 0 ? index : -1;
        }

        void write(DataOutputStream out) throws IOException {
            out.writeInt(rows());
            int previous = 0;
            for (int row = 0; row < rows(); row++) {
                SparseRows.writeVarint(out, this.contexts[row] - previous);
                previous = this.contexts[row];
                out.writeByte(this.starts[row + 1] - this.starts[row]);
                out.writeByte(this.backoff[row]);
                for (int cell = this.starts[row]; cell < this.starts[row + 1]; cell++) {
                    out.writeByte(this.symbols[cell]);
                    out.writeByte(this.costs[cell]);
                }
            }
        }

        static PackedLevel read(DataInputStream in) throws IOException {
            int rows = in.readInt();
            int[] contexts = new int[rows];
            int[] starts = new int[rows + 1];
            byte[] backoff = new byte[rows];
            byte[] symbols = new byte[1024];
            byte[] costs = new byte[1024];
            int cells = 0;
            int previous = 0;
            for (int row = 0; row < rows; row++) {
                previous += SparseRows.readVarint(in);
                contexts[row] = previous;
                starts[row] = cells;
                int rowCells = in.readUnsignedByte();
                backoff[row] = in.readByte();
                if (cells + rowCells > symbols.length) {
                    int capacity = Math.max(symbols.length * 2, cells + rowCells);
                    symbols = Arrays.copyOf(symbols, capacity);
                    costs = Arrays.copyOf(costs, capacity);
                }
                for (int cell = 0; cell < rowCells; cell++) {
                    symbols[cells] = in.readByte();
                    costs[cells] = in.readByte();
                    cells++;
                }
            }
            starts[rows] = cells;
            return new PackedLevel(contexts, starts, backoff, Arrays.copyOf(symbols, cells), Arrays.copyOf(costs, cells));
        }
    }

    /**
     * Build-time rows holding counts, applied by modified Kneser-Ney discounting. Row totals are
     * kept apart from the cells so they stay valid for the whole row.
     */
    private record CountLevel(int[] contexts, int[] starts, int[] totals, byte[] symbols, int[] counts,
                              double[] discount) {
        static CountLevel of(SparseRows rows, double[] discount) {
            int[] totals = new int[rows.rows()];
            for (int row = 0; row < totals.length; row++) {
                totals[row] = rows.total(row);
            }
            return new CountLevel(rows.contexts, rows.starts, totals, rows.symbols, rows.counts, discount);
        }

        int rows() {
            return this.contexts.length;
        }

        double keptMass(int row) {
            double inverse = 1.0 / this.totals[row];
            double mass = 0;
            for (int cell = this.starts[row]; cell < this.starts[row + 1]; cell++) {
                mass += (this.counts[cell] - this.discount[Math.min(this.counts[cell], 3)]) * inverse;
            }
            return mass;
        }

        void apply(int row, double[] out) {
            double inverse = 1.0 / this.totals[row];
            double backoff = 1.0 - keptMass(row);
            for (int s = 0; s < OUTPUTS; s++) {
                out[s] *= backoff;
            }
            for (int cell = this.starts[row]; cell < this.starts[row + 1]; cell++) {
                out[this.symbols[cell]] += (this.counts[cell] - this.discount[Math.min(this.counts[cell], 3)]) * inverse;
            }
        }
    }

    /**
     * Counts the training names and derives the tables from them.
     *
     * <p>Order five is pruned while it is counted, and its continuation counts for order four are
     * gathered from the rows as they go by, so the unpruned table never exists. The caller's
     * {@code groups} are cleared once counted to free the training symbols before the dense tables
     * are derived.
     */
    static NameModelTables train(List<SparseRows.Group> groups, int fifthMinTotal) {
        SparseRows.Counter counter = new SparseRows.Counter(EVENTS_PER_PASS);
        SparseRows fourth = counter.count(groups, 4, 1, null);
        int[] fourthRowIndex = new int[C4];
        Arrays.fill(fourthRowIndex, -1);
        for (int row = 0; row < fourth.rows(); row++) {
            fourthRowIndex[fourth.contexts[row]] = row;
        }
        int[] continuation = new int[fourth.counts.length];
        long[] fifthCountOfCounts = new long[5];
        SparseRows fifthCounted = counter.count(groups, 5, Math.min(fifthMinTotal, DISCOUNT_COUNT_FLOOR),
                (context, symbols, counts, cells) -> {
                    int row = fourthRowIndex[context % C4];
                    for (int cell = 0; cell < cells; cell++) {
                        if (counts[cell] <= 4) {
                            fifthCountOfCounts[counts[cell]]++;
                        }
                        for (int target = fourth.starts[row]; target < fourth.starts[row + 1]; target++) {
                            if (fourth.symbols[target] == symbols[cell]) {
                                continuation[target]++;
                                break;
                            }
                        }
                    }
                });
        groups.clear();
        return derive(fourth, continuation, fifthCounted, fifthCountOfCounts, fifthMinTotal);
    }

    private static NameModelTables derive(SparseRows fourthRaw, int[] continuation, SparseRows fifthCounted,
                                          long[] fifthCountOfCounts, int fifthMinTotal) {
        int[] raw3 = new int[C3 * OUTPUTS];
        int[] cont3 = new int[C3 * OUTPUTS];
        for (int row = 0; row < fourthRaw.rows(); row++) {
            int base = (fourthRaw.contexts[row] % C3) * OUTPUTS;
            for (int cell = fourthRaw.starts[row]; cell < fourthRaw.starts[row + 1]; cell++) {
                raw3[base + fourthRaw.symbols[cell]] += fourthRaw.counts[cell];
                cont3[base + fourthRaw.symbols[cell]]++;
            }
        }
        int[] raw2 = marginal(raw3, C2);
        int[] raw1 = marginal(raw2, CONTEXT_SYMBOLS);
        int[] cont2 = distinct(raw3, C2);
        int[] cont1 = distinct(raw2, CONTEXT_SYMBOLS);
        int[] cont0 = distinct(raw1, 1);
        double[][] denseDiscount = {
                discounts(countOfCounts(cont0)),
                discounts(countOfCounts(cont1)),
                discounts(countOfCounts(cont2)),
                discounts(countOfCounts(cont3))};
        float[] baseHistory = fold(cont0, cont1, cont2, cont3, denseDiscount);

        CountLevel fourth = CountLevel.of(fourthRaw.withCounts(continuation), discounts(countOfCounts(continuation)));
        CountLevel fifth = CountLevel.of(filter(fifthCounted, fifthMinTotal), discounts(fifthCountOfCounts));
        int[] fourthRowIndex = new int[C4];
        Arrays.fill(fourthRowIndex, -1);
        for (int row = 0; row < fourth.rows(); row++) {
            fourthRowIndex[fourth.contexts()[row]] = row;
        }
        PackedLevel packedFourth = pack(fourth, (context, out) -> fillBase(baseHistory, context, out));
        PackedLevel packedFifth = pack(fifth, (context, out) -> {
            fillBase(baseHistory, context, out);
            int row = fourthRowIndex[context % C4];
            if (row >= 0) {
                fourth.apply(row, out);
            }
        });
        return new NameModelTables(baseHistory, packedFourth, packedFifth);
    }

    private static void fillBase(float[] baseHistory, int context, double[] out) {
        int base = (context % C3) * OUTPUTS;
        for (int s = 0; s < OUTPUTS; s++) {
            out[s] = baseHistory[base + s];
        }
    }

    private static SparseRows filter(SparseRows rows, int minTotal) {
        SparseRows.Builder builder = new SparseRows.Builder();
        for (int row = 0; row < rows.rows(); row++) {
            if (rows.total(row) < minTotal) {
                continue;
            }
            builder.startRow(rows.contexts[row]);
            for (int cell = rows.starts[row]; cell < rows.starts[row + 1]; cell++) {
                builder.cell(rows.symbols[cell], rows.counts[cell]);
            }
        }
        return builder.build();
    }

    private interface Lower {
        void fill(int context, double[] out);
    }

    /**
     * Quantises each cell's full interpolated probability, and the row's backoff weight, so a
     * packed lookup reproduces the interpolation without the counts.
     */
    private static PackedLevel pack(CountLevel level, Lower lower) {
        int rows = level.rows();
        byte[] backoff = new byte[rows];
        byte[] costs = new byte[level.counts().length];
        double[] full = new double[OUTPUTS];
        for (int row = 0; row < rows; row++) {
            lower.fill(level.contexts()[row], full);
            level.apply(row, full);
            for (int cell = level.starts()[row]; cell < level.starts()[row + 1]; cell++) {
                costs[cell] = quantise(full[level.symbols()[cell]]);
            }
            backoff[row] = quantise(1.0 - level.keptMass(row));
        }
        return new PackedLevel(level.contexts(), level.starts(), backoff, level.symbols(), costs);
    }

    private static byte quantise(double probability) {
        long steps = Math.round(-Math.log(probability) * COST_SCALE);
        return (byte) Math.max(0, Math.min(255, steps));
    }

    /**
     * Modified Kneser-Ney discounts D1, D2 and D3+ from the counts of counts n1 to n4. Falls back to
     * a single fixed discount when the counts are too few to give sensible values.
     */
    private static double[] discounts(long[] countOfCounts) {
        double n1 = countOfCounts[1];
        double n2 = countOfCounts[2];
        double n3 = countOfCounts[3];
        double n4 = countOfCounts[4];
        if (n1 == 0 || n2 == 0 || n3 == 0 || n4 == 0) {
            return FALLBACK_DISCOUNTS;
        }
        double y = n1 / (n1 + 2 * n2);
        double[] discount = {0, 1 - 2 * y * n2 / n1, 2 - 3 * y * n3 / n2, 3 - 4 * y * n4 / n3};
        for (int k = 1; k <= 3; k++) {
            if (!(discount[k] > 0.05 && discount[k] < k)) {
                return FALLBACK_DISCOUNTS;
            }
        }
        return discount;
    }

    private static long[] countOfCounts(int[] counts) {
        long[] out = new long[5];
        for (int count : counts) {
            if (count >= 1 && count <= 4) {
                out[count]++;
            }
        }
        return out;
    }

    private static int[] marginal(int[] counts, int contexts) {
        int[] out = new int[contexts * OUTPUTS];
        int sourceContexts = counts.length / OUTPUTS;
        for (int context = 0; context < sourceContexts; context++) {
            int base = (context % contexts) * OUTPUTS;
            for (int s = 0; s < OUTPUTS; s++) {
                out[base + s] += counts[context * OUTPUTS + s];
            }
        }
        return out;
    }

    private static int[] distinct(int[] counts, int contexts) {
        int[] out = new int[contexts * OUTPUTS];
        int sourceContexts = counts.length / OUTPUTS;
        for (int context = 0; context < sourceContexts; context++) {
            int base = (context % contexts) * OUTPUTS;
            for (int s = 0; s < OUTPUTS; s++) {
                if (counts[context * OUTPUTS + s] > 0) {
                    out[base + s]++;
                }
            }
        }
        return out;
    }

    /**
     * Interpolates the orders 0 to 3 into one distribution per three-symbol context, starting from
     * a uniform distribution under order 0.
     */
    private static float[] fold(int[] order0, int[] order1, int[] order2, int[] order3, double[][] discount) {
        double[] root = new double[OUTPUTS];
        Arrays.fill(root, 1.0 / OUTPUTS);
        discountRow(order0, 0, root, discount[0]);
        float[] out = new float[C3 * OUTPUTS];
        double[] row = new double[OUTPUTS];
        for (int context = 0; context < C3; context++) {
            System.arraycopy(root, 0, row, 0, OUTPUTS);
            discountRow(order1, (context % CONTEXT_SYMBOLS) * OUTPUTS, row, discount[1]);
            discountRow(order2, (context % C2) * OUTPUTS, row, discount[2]);
            discountRow(order3, context * OUTPUTS, row, discount[3]);
            for (int s = 0; s < OUTPUTS; s++) {
                out[context * OUTPUTS + s] = (float) row[s];
            }
        }
        return out;
    }

    private static void discountRow(int[] counts, int base, double[] row, double[] discount) {
        long total = 0;
        double removed = 0;
        for (int s = 0; s < OUTPUTS; s++) {
            int count = counts[base + s];
            total += count;
            if (count > 0) {
                removed += discount[Math.min(count, 3)];
            }
        }
        if (total == 0) {
            return;
        }
        double backoff = removed / total;
        for (int s = 0; s < OUTPUTS; s++) {
            int count = counts[base + s];
            double kept = count > 0 ? (count - discount[Math.min(count, 3)]) / total : 0;
            row[s] = kept + backoff * row[s];
        }
    }
}
