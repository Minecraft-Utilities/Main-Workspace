package xyz.mcutils.backend.common;

import java.util.ArrayList;
import java.util.List;

/**
 * The names of one length listed from most to least likely under a {@link NameModel}, without
 * materialising the name space.
 *
 * <p>A name's cost is the sum of its symbol costs plus the cost of ending there, {@code -ln(p)}
 * scaled and rounded to an integer, so names group into exact integer cost bands and a position is
 * a (cost, last name) pair that can be resumed in {@code O(length)}. Within a band names are
 * ordered by alphabet index. Cursors are only meaningful for the model they came from.
 */
public final class NameRanking {
    private static final int C4 = NameModelTables.C4;
    private static final int START_CONTEXT = padded(5);

    private final int length;
    private final NameModelTables tables;

    NameRanking(int length, NameModelTables tables) {
        this.length = length;
        this.tables = tables;
        tables.prepareRest(length);
    }

    public int length() {
        return this.length;
    }

    public Cursor start() {
        return new Cursor(this.tables.minRest(this.length, this.tables.state(START_CONTEXT)), null);
    }

    /**
     * Returns up to {@code limit} names following {@code from}, in ascending cost order. The page
     * is shorter than {@code limit} only when the model has no further names.
     */
    public Page next(Cursor from, int limit) {
        int lastBand = this.tables.maxRest(this.length, this.tables.state(START_CONTEXT));
        List<String> names = new ArrayList<>(limit);
        int band = from.cost();
        String after = from.lastName();
        int emittedBand = band;
        String emitted = after;
        Walk walk = new Walk(limit, names);
        while (names.size() < limit && band <= lastBand) {
            int before = names.size();
            walk.run(band, after == null ? null : symbolsOf(after));
            if (names.size() > before) {
                emittedBand = band;
                emitted = names.getLast();
            }
            if (names.size() < limit) {
                band++;
                after = null;
            }
        }
        if (names.size() < limit) {
            return new Page(names, new Cursor(lastBand + 1, null), true);
        }
        return new Page(names, new Cursor(emittedBand, emitted), false);
    }

    int costOf(String name) {
        int[] costs = new int[NameModelTables.OUTPUTS];
        int context = START_CONTEXT;
        int total = 0;
        for (int symbol : symbolsOf(name)) {
            int state = this.tables.state(context);
            this.tables.costs(context, state, costs);
            total += costs[symbol];
            context = nextContext(context, symbol);
        }
        int state = this.tables.state(context);
        this.tables.costs(context, state, costs);
        return total + costs[NameModel.END];
    }

    private static int padded(int symbols) {
        int value = 0;
        for (int i = 0; i < symbols; i++) {
            value = value * NameModel.CONTEXT_SYMBOLS + NameModel.PAD;
        }
        return value;
    }

    private static int nextContext(int context, int symbol) {
        return (context % C4) * NameModel.CONTEXT_SYMBOLS + symbol;
    }

    private int[] symbolsOf(String name) {
        if (name.length() != this.length) {
            throw new IllegalArgumentException("Expected a name of length " + this.length + ": " + name);
        }
        int[] symbols = new int[this.length];
        for (int i = 0; i < this.length; i++) {
            symbols[i] = NameModel.ALPHABET.indexOf(name.charAt(i));
            if (symbols[i] < 0) {
                throw new IllegalArgumentException("Name outside the alphabet: " + name);
            }
        }
        return symbols;
    }

    /**
     * A position in the ranked name list: the band being walked and the last name returned from
     * it, or {@code null} at the start of the band.
     */
    public record Cursor(int cost, String lastName) {}

    public record Page(List<String> names, Cursor next, boolean exhausted) {}

    /**
     * Depth-first walk over the names of exactly one cost band, pruned by the exact cheapest and
     * costliest way to finish a prefix. When a seek is given, names up to and including it are
     * skipped.
     */
    private final class Walk {
        private final int limit;
        private final List<String> out;
        private final char[] name = new char[length];
        private final int[][] costs = new int[length + 1][NameModelTables.OUTPUTS];
        private int[] seek;

        Walk(int limit, List<String> out) {
            this.limit = limit;
            this.out = out;
        }

        void run(int band, int[] seek) {
            this.seek = seek;
            int rootState = tables.state(START_CONTEXT);
            if (band >= tables.minRest(length, rootState) && band <= tables.maxRest(length, rootState)) {
                descend(0, START_CONTEXT, rootState, band, seek != null);
            }
        }

        private boolean descend(int position, int context, int state, int budget, boolean seeking) {
            if (position == length) {
                if (!seeking) {
                    this.out.add(new String(this.name));
                    return this.out.size() >= this.limit;
                }
                return false;
            }
            int[] stepCosts = this.costs[position];
            tables.costs(context, state, stepCosts);
            int childSteps = length - position - 1;
            short[] minChild = tables.minRestAt(childSteps);
            short[] maxChild = tables.maxRestAt(childSteps);
            int context4 = context % C4;
            int nextBase = (context4 % NameModelTables.C3) * NameModel.CONTEXT_SYMBOLS;
            int override = tables.childStart[context4];
            int overrideEnd = tables.childStart[context4 + 1];
            int firstSymbol = seeking ? this.seek[position] : 0;
            while (override < overrideEnd && (tables.childSymbol[override] & 0xFF) < firstSymbol) {
                override++;
            }
            for (int symbol = firstSymbol; symbol < NameModel.SYMBOLS; symbol++) {
                while (override < overrideEnd && (tables.childSymbol[override] & 0xFF) < symbol) {
                    override++;
                }
                int left = budget - stepCosts[symbol];
                if (left < 0) {
                    continue;
                }
                int childState = override < overrideEnd && (tables.childSymbol[override] & 0xFF) == symbol
                        ? C4 + override
                        : nextBase + symbol;
                if (left < minChild[childState] || left > maxChild[childState]) {
                    continue;
                }
                int next = context4 * NameModel.CONTEXT_SYMBOLS + symbol;
                this.name[position] = NameModel.ALPHABET.charAt(symbol);
                boolean onSeekPath = seeking && symbol == firstSymbol;
                if (descend(position + 1, next, childState, left, onSeekPath)) {
                    return true;
                }
            }
            return false;
        }
    }
}
