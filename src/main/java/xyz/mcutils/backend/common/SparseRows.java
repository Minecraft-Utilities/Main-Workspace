package xyz.mcutils.backend.common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Symbol counts for the contexts that occur in training, laid out as sorted contexts with a
 * compressed row of (symbol, count) cells each. Only contexts that were seen take space, which is
 * what makes contexts of four and five symbols affordable.
 */
final class SparseRows {
    private static final int BIN_LIMIT = 65_536;
    private static final int MAX_CELLS_PER_ROW = 64;
    private static final int EVENT_SYMBOL_BITS = 6;

    final int[] contexts;
    // starts[row] .. starts[row + 1] is the cell range of contexts[row].
    final int[] starts;
    final byte[] symbols;
    final int[] counts;

    SparseRows(int[] contexts, int[] starts, byte[] symbols, int[] counts) {
        this.contexts = contexts;
        this.starts = starts;
        this.symbols = symbols;
        this.counts = counts;
    }

    int rows() {
        return this.contexts.length;
    }

    int total(int row) {
        int total = 0;
        for (int cell = this.starts[row]; cell < this.starts[row + 1]; cell++) {
            total += this.counts[cell];
        }
        return total;
    }

    SparseRows withCounts(int[] replacement) {
        return new SparseRows(this.contexts, this.starts, this.symbols, replacement);
    }

    /**
     * Names of one length stored back to back, {@code length} symbols each.
     */
    record Group(byte[] data, int names, int length) {}

    /**
     * Receives every context with its counts as it is counted, before pruning decides whether the
     * row is kept.
     */
    @FunctionalInterface
    interface RowObserver {
        void row(int context, byte[] symbols, int[] counts, int cells);
    }

    /**
     * Counts the (context, next symbol) events of names of any length, each name followed by an
     * end token. A context is the previous {@code order} symbols, padded at the start of the name.
     *
     * <p>Events are gathered one key range at a time and sorted, so memory is bounded by
     * {@code eventsPerPass} however many names there are. The gather buffer is kept between calls,
     * so counting several orders allocates it once.
     */
    static final class Counter {
        private final int eventsPerPass;
        private long[] gathered = new long[0];

        Counter(int eventsPerPass) {
            this.eventsPerPass = eventsPerPass;
        }

        /**
         * @param minTotal rows whose counts sum to less are dropped as they are counted, so the
         *                 full table never exists in memory
         * @param observer sees each row before it is dropped, or {@code null}
         */
        SparseRows count(List<Group> groups, int order, int minTotal, RowObserver observer) {
            long space = NameModel.power(order);
            int shift = 0;
            while ((space >> shift) > BIN_LIMIT) {
                shift++;
            }
            long[] histogram = new long[(int) ((space - 1) >> shift) + 1];
            int histogramShift = shift;
            scan(groups, order, (key, symbol) -> histogram[key >> histogramShift]++);

            List<long[]> passes = new ArrayList<>();
            int bin = 0;
            long largest = 0;
            while (bin < histogram.length) {
                int first = bin;
                long events = 0;
                while (bin < histogram.length && (events == 0 || events + histogram[bin] <= this.eventsPerPass)) {
                    events += histogram[bin++];
                }
                if (events > 0) {
                    passes.add(new long[]{(long) first << shift, (long) bin << shift, events});
                    if (events <= this.eventsPerPass) {
                        largest = Math.max(largest, events);
                    }
                }
            }
            if (this.gathered.length < largest) {
                // Dropped before the larger one is allocated so the two never coexist.
                this.gathered = null;
                this.gathered = new long[(int) largest];
            }

            Builder builder = new Builder();
            RowAppender appender = new RowAppender(builder, minTotal, observer);
            for (long[] pass : passes) {
                if (pass[2] > this.eventsPerPass) {
                    countDense(groups, order, (int) pass[0], (int) pass[1], appender);
                } else {
                    countSorted(groups, order, pass[0], pass[1], appender);
                }
            }
            return builder.build();
        }

        private void countSorted(List<Group> groups, int order, long low, long high, RowAppender appender) {
            long[] buffer = this.gathered;
            int[] filled = {0};
            scan(groups, order, (key, symbol) -> {
                if (key >= low && key < high) {
                    buffer[filled[0]++] = ((long) key << EVENT_SYMBOL_BITS) | symbol;
                }
            });
            Arrays.parallelSort(buffer, 0, filled[0]);
            int events = filled[0];
            int index = 0;
            while (index < events) {
                int key = (int) (buffer[index] >>> EVENT_SYMBOL_BITS);
                appender.startRow(key);
                while (index < events && (int) (buffer[index] >>> EVENT_SYMBOL_BITS) == key) {
                    long event = buffer[index];
                    int run = 1;
                    while (index + run < events && buffer[index + run] == event) {
                        run++;
                    }
                    appender.cell((byte) (event & ((1 << EVENT_SYMBOL_BITS) - 1)), run);
                    index += run;
                }
                appender.endRow();
            }
        }

        /**
         * A single bin can hold far more events than a pass may gather, because every name starts
         * in the same all-padding context. Such bins are counted in place, which needs no buffer.
         */
        private static void countDense(List<Group> groups, int order, int low, int high, RowAppender appender) {
            int[] counts = new int[(high - low) * NameModel.CONTEXT_SYMBOLS];
            scan(groups, order, (key, symbol) -> {
                if (key >= low && key < high) {
                    counts[(key - low) * NameModel.CONTEXT_SYMBOLS + symbol]++;
                }
            });
            for (int key = low; key < high; key++) {
                boolean started = false;
                for (int symbol = 0; symbol < NameModel.CONTEXT_SYMBOLS; symbol++) {
                    int count = counts[(key - low) * NameModel.CONTEXT_SYMBOLS + symbol];
                    if (count > 0) {
                        if (!started) {
                            appender.startRow(key);
                            started = true;
                        }
                        appender.cell((byte) symbol, count);
                    }
                }
                if (started) {
                    appender.endRow();
                }
            }
        }

        private static void scan(List<Group> groups, int order, Events events) {
            int dropOldest = NameModel.power(order - 1);
            int padded = 0;
            for (int i = 0; i < order; i++) {
                padded = padded * NameModel.CONTEXT_SYMBOLS + NameModel.PAD;
            }
            for (Group group : groups) {
                int length = group.length();
                byte[] data = group.data();
                for (int name = 0; name < group.names(); name++) {
                    int base = name * length;
                    int context = padded;
                    for (int position = 0; position < length; position++) {
                        int symbol = data[base + position];
                        events.accept(context, symbol);
                        context = (context % dropOldest) * NameModel.CONTEXT_SYMBOLS + symbol;
                    }
                    events.accept(context, NameModel.END);
                }
            }
        }
    }

    /**
     * Collects one row at a time, hands it to the observer and appends it unless pruned.
     */
    private static final class RowAppender {
        private final Builder builder;
        private final int minTotal;
        private final RowObserver observer;
        private final byte[] symbols = new byte[MAX_CELLS_PER_ROW];
        private final int[] counts = new int[MAX_CELLS_PER_ROW];
        private int key;
        private int cells;
        private int total;

        RowAppender(Builder builder, int minTotal, RowObserver observer) {
            this.builder = builder;
            this.minTotal = minTotal;
            this.observer = observer;
        }

        void startRow(int key) {
            this.key = key;
            this.cells = 0;
            this.total = 0;
        }

        void cell(byte symbol, int count) {
            this.symbols[this.cells] = symbol;
            this.counts[this.cells] = count;
            this.cells++;
            this.total += count;
        }

        void endRow() {
            if (this.observer != null) {
                this.observer.row(this.key, this.symbols, this.counts, this.cells);
            }
            if (this.total < this.minTotal) {
                return;
            }
            this.builder.startRow(this.key);
            for (int cell = 0; cell < this.cells; cell++) {
                this.builder.cell(this.symbols[cell], this.counts[cell]);
            }
        }
    }

    private interface Events {
        void accept(int key, int symbol);
    }

    static void writeVarint(DataOutputStream out, int value) throws IOException {
        while ((value & ~0x7F) != 0) {
            out.writeByte((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        out.writeByte(value);
    }

    static int readVarint(DataInputStream in) throws IOException {
        int value = 0;
        int shift = 0;
        int next;
        do {
            next = in.readUnsignedByte();
            value |= (next & 0x7F) << shift;
            shift += 7;
        } while ((next & 0x80) != 0);
        return value;
    }

    static final class Builder {
        private int[] contexts = new int[1024];
        private int[] starts = new int[1025];
        private byte[] symbols = new byte[4096];
        private int[] counts = new int[4096];
        private int rows;
        private int cells;

        void startRow(int context) {
            if (this.rows == this.contexts.length) {
                this.contexts = Arrays.copyOf(this.contexts, this.rows * 2);
                this.starts = Arrays.copyOf(this.starts, this.rows * 2 + 1);
            }
            this.contexts[this.rows] = context;
            this.starts[this.rows] = this.cells;
            this.rows++;
        }

        void cell(byte symbol, int count) {
            if (this.cells == this.symbols.length) {
                this.symbols = Arrays.copyOf(this.symbols, this.cells * 2);
                this.counts = Arrays.copyOf(this.counts, this.cells * 2);
            }
            this.symbols[this.cells] = symbol;
            this.counts[this.cells] = count;
            this.cells++;
        }

        /**
         * Trims each array and drops the builder's reference to it straight away, so the oversized
         * and trimmed copies of one array never coexist with those of another.
         */
        SparseRows build() {
            this.starts[this.rows] = this.cells;
            int[] finalContexts = Arrays.copyOf(this.contexts, this.rows);
            this.contexts = null;
            int[] finalStarts = Arrays.copyOf(this.starts, this.rows + 1);
            this.starts = null;
            byte[] finalSymbols = Arrays.copyOf(this.symbols, this.cells);
            this.symbols = null;
            int[] finalCounts = Arrays.copyOf(this.counts, this.cells);
            this.counts = null;
            return new SparseRows(finalContexts, finalStarts, finalSymbols, finalCounts);
        }
    }
}
