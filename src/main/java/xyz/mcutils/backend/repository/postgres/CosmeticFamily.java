package xyz.mcutils.backend.repository.postgres;

/**
 * The two cosmetic families whose ownership is tracked. {@link #code()} is what the {@code kind} column of
 * {@code cosmetic_read} stores, so the values must never change for existing rows.
 */
public enum CosmeticFamily {
    SKIN((short) 1),
    CAPE((short) 2);

    private final short code;

    CosmeticFamily(short code) {
        this.code = code;
    }

    public short code() {
        return this.code;
    }
}
