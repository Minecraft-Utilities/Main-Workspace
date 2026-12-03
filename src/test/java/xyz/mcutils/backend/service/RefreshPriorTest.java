package xyz.mcutils.backend.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RefreshPriorTest {
    private static final long POPULAR_SKIN = 7;
    private static final long OTHER_SKIN = 8;
    private static final double MEAN = 1.05;

    private final PopularSkins popularSkins = mock(PopularSkins.class);
    private final RefreshPrior prior = new RefreshPrior(this.popularSkins, MEAN);

    RefreshPriorTest() {
        when(this.popularSkins.contains(POPULAR_SKIN)).thenReturn(true);
    }

    @Test
    void multiplierCombinesCapeAndSkinPopularityOverTheMean() {
        assertEquals(4.27 * 0.15 / MEAN, this.prior.multiplier(POPULAR_SKIN, true), 1e-9);
        assertEquals(4.27 * 0.95 / MEAN, this.prior.multiplier(OTHER_SKIN, true), 1e-9);
        assertEquals(0.15 / MEAN, this.prior.multiplier(POPULAR_SKIN, false), 1e-9);
        assertEquals(0.95 / MEAN, this.prior.multiplier(OTHER_SKIN, false), 1e-9);
    }

    @Test
    void averagePlayerOfTheMeasuredPopulationGetsOne() {
        // Joint shares from a prod sample: 12.9% capes, 34% popular skins, anti-correlated, so the overlap is below the 4.4% independence would give.
        double capeAndPopular = 0.0118;
        double capeOnly = 0.129 - capeAndPopular;
        double popularOnly = 0.34 - capeAndPopular;
        double neither = 1 - capeAndPopular - capeOnly - popularOnly;
        double average = capeAndPopular * this.prior.multiplier(POPULAR_SKIN, true)
                + capeOnly * this.prior.multiplier(OTHER_SKIN, true)
                + popularOnly * this.prior.multiplier(POPULAR_SKIN, false)
                + neither * this.prior.multiplier(OTHER_SKIN, false);
        assertEquals(1.0, average, 0.01);
    }
}
