package xyz.mcutils.backend.repository.clickhouse;

import xyz.mcutils.backend.event.EventKind;

/**
 * The two cosmetic families whose ownership is tracked, each with its own set of derived tables. The
 * table names are fixed constants spliced into SQL, never request input.
 */
public enum CosmeticFamily {
    SKIN("skin_owners", "skin_heads", "skin_totals", "skin_firsts"),
    CAPE("cape_owners", "cape_heads", "cape_totals", "cape_firsts");

    private final String ownersTable;
    private final String headsTable;
    private final String totalsTable;
    private final String firstsTable;

    CosmeticFamily(String ownersTable, String headsTable, String totalsTable, String firstsTable) {
        this.ownersTable = ownersTable;
        this.headsTable = headsTable;
        this.totalsTable = totalsTable;
        this.firstsTable = firstsTable;
    }

	public short code() {
		return switch (this) {
			case SKIN -> EventKind.SKIN.code();
			case CAPE -> EventKind.CAPE.code();
		};
	}

    public String ownersTable() {
        return this.ownersTable;
    }

    /**
     * The highest ordinal after each batch that added owners; see {@code V2__derived_tables.sql}.
     */
    public String headsTable() {
        return this.headsTable;
    }

    public String totalsTable() {
        return this.totalsTable;
    }

    public String firstsTable() {
        return this.firstsTable;
    }
}
