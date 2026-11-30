package xyz.mcutils.backend.common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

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

    // Rows under this total still count towards the discounts, which are estimated from the rare
    // events a stricter floor would hide, even though the rows are dropped from the model.
    private static final int DISCOUNT_COUNT_FLOOR = 2;
    private static final double FALLBACK_DISCOUNT = 0.9;
    private static final double[] FALLBACK_DISCOUNTS = {0, FALLBACK_DISCOUNT, FALLBACK_DISCOUNT, FALLBACK_DISCOUNT};
    private static final double[] DECAY = new double[256];

    static {
        for (int i = 0; i < DECAY.length; i++) {
            DECAY[i] = Math.exp(-(double) i / COST_SCALE);
        }
    }

    static final int OUTPUTS = NameModel.CONTEXT_SYMBOLS;
    static final int CONTEXT_SYMBOLS = NameModel.CONTEXT_SYMBOLS;
    static final int C2 = CONTEXT_SYMBOLS * CONTEXT_SYMBOLS;
    static final int C3 = C2 * CONTEXT_SYMBOLS;
    static final int C4 = C3 * CONTEXT_SYMBOLS;

    private final float[] baseHistory;
    private final PackedLevel fourth;
    private final PackedLevel fifth;
    private final int[] fourthRow;
    private final short[] cheapestStep;
    private final short[] dearestStep;

    private NameModelTables(float[] baseHistory, PackedLevel fourth, PackedLevel fifth) {
        this.baseHistory = baseHistory;
        this.fourth = fourth;
        this.fifth = fifth;
        this.fourthRow = denseIndex(fourth);
        short[][] steps = stepBounds();
        this.cheapestStep = steps[0];
        this.dearestStep = steps[1];
    }

    /**
     * Fills {@code out} with the cost of each symbol and of the end of the name after the five
     * symbols of {@code context5}.
     */
    void costs(int context5, double[] scratch, int[] out) {
        probabilities(context5, scratch);
        for (int symbol = 0; symbol < OUTPUTS; symbol++) {
            out[symbol] = cost(scratch[symbol]);
        }
    }

    void probabilities(int context5, double[] out) {
        int base = (context5 % C3) * OUTPUTS;
        for (int s = 0; s < OUTPUTS; s++) {
            out[s] = this.baseHistory[base + s];
        }
        int row = this.fourthRow[context5 % C4];
        if (row >= 0) {
            this.fourth.apply(row, out);
        }
        int fifthRow = this.fifth.find(context5);
        if (fifthRow >= 0) {
            this.fifth.apply(fifthRow, out);
        }
    }

    short cheapestStep(int context3, int symbol) {
        return this.cheapestStep[context3 * OUTPUTS + symbol];
    }

    short dearestStep(int context3, int symbol) {
        return this.dearestStep[context3 * OUTPUTS + symbol];
    }

    static int cost(double probability) {
        return (int) Math.round(-Math.log(probability) * COST_SCALE);
    }

    private static int[] denseIndex(PackedLevel level) {
        int[] index = new int[C4];
        Arrays.fill(index, -1);
        for (int row = 0; row < level.rows(); row++) {
            index[level.contexts[row]] = row;
        }
        return index;
    }

    /**
     * The cheapest and costliest each symbol can be after three given symbols, over every older
     * context the model has seen and over the contexts it has not.
     */
    private short[][] stepBounds() {
        double[] mostLikely = new double[C3 * OUTPUTS];
        double[] leastLikely = new double[C3 * OUTPUTS];
        Arrays.fill(leastLikely, Double.MAX_VALUE);
        double[] history = new double[OUTPUTS];
        for (int context3 = 0; context3 < C3; context3++) {
            for (int s = 0; s < OUTPUTS; s++) {
                history[s] = this.baseHistory[context3 * OUTPUTS + s];
            }
            widen(mostLikely, leastLikely, context3, history);
        }
        for (int row = 0; row < this.fourth.rows(); row++) {
            int context3 = this.fourth.contexts[row] % C3;
            for (int s = 0; s < OUTPUTS; s++) {
                history[s] = this.baseHistory[context3 * OUTPUTS + s];
            }
            this.fourth.apply(row, history);
            widen(mostLikely, leastLikely, context3, history);
        }
        for (int row = 0; row < this.fifth.rows(); row++) {
            int context5 = this.fifth.contexts[row];
            int context3 = context5 % C3;
            for (int s = 0; s < OUTPUTS; s++) {
                history[s] = this.baseHistory[context3 * OUTPUTS + s];
            }
            int fourthRow = this.fourthRow[context5 % C4];
            if (fourthRow >= 0) {
                this.fourth.apply(fourthRow, history);
            }
            this.fifth.apply(row, history);
            widen(mostLikely, leastLikely, context3, history);
        }
        short[] cheapest = new short[C3 * OUTPUTS];
        short[] dearest = new short[C3 * OUTPUTS];
        for (int i = 0; i < cheapest.length; i++) {
            cheapest[i] = (short) cost(mostLikely[i]);
            dearest[i] = (short) cost(leastLikely[i]);
        }
        return new short[][]{cheapest, dearest};
    }

    private static void widen(double[] mostLikely, double[] leastLikely, int context3, double[] history) {
        int base = context3 * OUTPUTS;
        for (int s = 0; s < OUTPUTS; s++) {
            mostLikely[base + s] = Math.max(mostLikely[base + s], history[s]);
            leastLikely[base + s] = Math.min(leastLikely[base + s], history[s]);
        }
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

        void apply(int row, double[] out) {
            double weight = DECAY[this.backoff[row] & 0xFF];
            for (int s = 0; s < OUTPUTS; s++) {
                out[s] *= weight;
            }
            for (int cell = this.starts[row]; cell < this.starts[row + 1]; cell++) {
                out[this.symbols[cell]] = DECAY[this.costs[cell] & 0xFF];
            }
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
