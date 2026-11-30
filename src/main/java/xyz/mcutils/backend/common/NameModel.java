package xyz.mcutils.backend.common;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Character model of the usernames of every length, trained once and shared. Each symbol, and the
 * end of the name, is scored from the preceding symbols (see {@link NameModelTables}); a
 * {@link NameRanking} then lists the names of one length from most to least likely.
 *
 * <p>Instances are immutable.
 */
public final class NameModel {
    public static final String ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789_";
    public static final int MIN_LENGTH = 1;
    public static final int MAX_LENGTH = 16;

    static final int SYMBOLS = ALPHABET.length();
    static final int PAD = SYMBOLS;
    static final int END = SYMBOLS;
    static final int CONTEXT_SYMBOLS = SYMBOLS + 1;
    private static final int FORMAT_VERSION = 4;

    private final NameModelTables tables;

    private NameModel(NameModelTables tables) {
        this.tables = tables;
    }

    /**
     * Derives the cost bounds for {@code length}, which is cheap next to training or loading.
     */
    public NameRanking ranking(int length) {
        if (length < MIN_LENGTH || length > MAX_LENGTH) {
            throw new IllegalArgumentException("Name length must be " + MIN_LENGTH + "-" + MAX_LENGTH + ": " + length);
        }
        return new NameRanking(length, this.tables);
    }

    public byte[] toBytes() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            out.writeInt(FORMAT_VERSION);
            this.tables.write(out);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return bytes.toByteArray();
    }

    public static NameModel fromBytes(byte[] bytes) {
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(bytes)))) {
            int version = in.readInt();
            if (version != FORMAT_VERSION) {
                throw new IllegalArgumentException("Unsupported name model format " + version);
            }
            return new NameModel(NameModelTables.read(in));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    NameModelTables tables() {
        return this.tables;
    }

    static int power(int exponent) {
        int value = 1;
        for (int i = 0; i < exponent; i++) {
            value *= CONTEXT_SYMBOLS;
        }
        return value;
    }

    /**
     * Collects real names of every length to train a model on. Single use.
     */
    public static final class Trainer {
        private static final int NAMES_PER_CHUNK = 1 << 18;

        private final int fifthMinTotal;
        private final List<SparseRows.Group> groups = new ArrayList<>();
        private final byte[][] chunks = new byte[MAX_LENGTH + 1][];
        private final int[] chunkNames = new int[MAX_LENGTH + 1];
        private long names;

        public Trainer() {
            this(NameModelTables.FIFTH_ORDER_MIN_TOTAL);
        }

        Trainer(int fifthMinTotal) {
            this.fifthMinTotal = fifthMinTotal;
        }

        /**
         * @param name a name of {@link #MIN_LENGTH} to {@link #MAX_LENGTH} symbols in the model's alphabet
         */
        public synchronized void add(String name) {
            int length = name.length();
            if (length < MIN_LENGTH || length > MAX_LENGTH) {
                throw new IllegalArgumentException("Name length must be " + MIN_LENGTH + "-" + MAX_LENGTH + ": " + name);
            }
            byte[] chunk = this.chunks[length];
            if (chunk == null) {
                chunk = new byte[NAMES_PER_CHUNK * length];
                this.chunks[length] = chunk;
            }
            int base = this.chunkNames[length] * length;
            for (int i = 0; i < length; i++) {
                int symbol = ALPHABET.indexOf(name.charAt(i));
                if (symbol < 0) {
                    throw new IllegalArgumentException("Name outside the alphabet: " + name);
                }
                chunk[base + i] = (byte) symbol;
            }
            this.names++;
            if (++this.chunkNames[length] == NAMES_PER_CHUNK) {
                this.groups.add(new SparseRows.Group(chunk, NAMES_PER_CHUNK, length));
                this.chunks[length] = null;
                this.chunkNames[length] = 0;
            }
        }

        public synchronized long names() {
            return this.names;
        }

        public synchronized NameModel build() {
            for (int length = MIN_LENGTH; length <= MAX_LENGTH; length++) {
                if (this.chunks[length] != null) {
                    this.groups.add(new SparseRows.Group(this.chunks[length], this.chunkNames[length], length));
                    this.chunks[length] = null;
                }
            }
            return new NameModel(NameModelTables.train(this.groups, this.fifthMinTotal));
        }
    }
}
