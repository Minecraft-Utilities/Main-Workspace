package xyz.mcutils.backend.repository.clickhouse;

/**
 * The two cosmetic families whose ownership is tracked, each with its own set of derived tables. The
 * table names are fixed constants spliced into SQL, never request input.
 */
public enum CosmeticFamily {
    SKIN("skin_owners", "skin_totals", "skin_firsts"),
    CAPE("cape_owners", "cape_totals", "cape_firsts");

    private final String ownersTable;
    private final String totalsTable;
    private final String firstsTable;

    CosmeticFamily(String ownersTable, String totalsTable, String firstsTable) {
        this.ownersTable = ownersTable;
        this.totalsTable = totalsTable;
        this.firstsTable = firstsTable;
    }

    public String ownersTable() {
        return this.ownersTable;
    }

    public String totalsTable() {
        return this.totalsTable;
    }

    public String firstsTable() {
        return this.firstsTable;
    }
}
