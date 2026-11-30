package xyz.mcutils.backend.common;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NameModelTest {
    private static final String LETTERS = "abcdefghijklmnopqrstuvwxyz";
    private static final String VOWELS = "aeiou";

    private static NameModel trained(int samplesPerLength, int fifthMinTotal, int... lengths) {
        Random random = new Random(7);
        NameModel.Trainer trainer = new NameModel.Trainer(fifthMinTotal);
        for (int length : lengths) {
            for (int i = 0; i < samplesPerLength; i++) {
                StringBuilder name = new StringBuilder();
                for (int j = 0; j < length; j++) {
                    name.append(j % 2 == 0 ? LETTERS.charAt(random.nextInt(LETTERS.length())) : VOWELS.charAt(random.nextInt(VOWELS.length())));
                }
                trainer.add(name.toString());
            }
        }
        return trainer.build();
    }

    private static List<String> drain(NameRanking ranking, int pageSize) {
        List<String> all = new ArrayList<>();
        NameRanking.Cursor cursor = ranking.start();
        while (true) {
            NameRanking.Page page = ranking.next(cursor, pageSize);
            all.addAll(page.names());
            cursor = page.next();
            if (page.exhausted()) {
                return all;
            }
        }
    }

    @Test
    void listsEveryNameOnceInCostOrder() {
        NameRanking ranking = trained(5000, 10, 3, 4).ranking(3);
        List<String> names = drain(ranking, 1000);

        assertEquals(50_653, names.size());
        assertEquals(50_653, new HashSet<>(names).size());
        for (int i = 1; i < names.size(); i++) {
            int previousCost = ranking.costOf(names.get(i - 1));
            int cost = ranking.costOf(names.get(i));
            assertTrue(previousCost < cost
                            || (previousCost == cost && alphabetOrder(names.get(i - 1), names.get(i))),
                    names.get(i - 1) + " before " + names.get(i));
        }
    }

    @Test
    void fifthOrderModelListsEveryNameOnceInCostOrder() {
        NameRanking ranking = trained(20_000, 1, 4).ranking(4);
        List<String> names = drain(ranking, 1000);

        assertEquals(1_874_161, names.size());
        assertEquals(1_874_161, new HashSet<>(names).size());
        for (int i = 1; i < names.size(); i++) {
            assertTrue(ranking.costOf(names.get(i - 1)) <= ranking.costOf(names.get(i)), names.get(i - 1) + " before " + names.get(i));
        }
    }

    @Test
    void oneModelRanksEveryLength() {
        NameModel model = trained(3000, 10, 2, 3, 5);

        assertEquals(37 * 37, drain(model.ranking(2), 1000).size());
        assertEquals(50_653, drain(model.ranking(3), 1000).size());
        assertTrue(model.ranking(5).next(model.ranking(5).start(), 100).names().stream().allMatch(name -> name.length() == 5));
    }

    @Test
    void pageSizeDoesNotChangeTheSequence() {
        NameRanking ranking = trained(5000, 10, 3).ranking(3);
        List<String> reference = drain(ranking, 50_653);

        assertEquals(reference, drain(ranking, 1));
        assertEquals(reference, drain(ranking, 97));
        assertEquals(reference, drain(ranking, 4096));
    }

    @Test
    void likelyNamesComeFirst() {
        NameModel.Trainer trainer = new NameModel.Trainer();
        for (int i = 0; i < 1000; i++) {
            trainer.add("noob");
        }
        NameRanking ranking = trainer.build().ranking(4);

        assertEquals("noob", ranking.next(ranking.start(), 1).names().getFirst());
    }

    @Test
    void survivesSerialisation() {
        NameModel model = trained(3000, 1, 4, 5);
        NameModel restored = NameModel.fromBytes(model.toBytes());

        for (int length : new int[]{4, 5}) {
            NameRanking.Page expected = model.ranking(length).next(model.ranking(length).start(), 5000);
            assertEquals(expected, restored.ranking(length).next(restored.ranking(length).start(), 5000));
        }
    }

    @Test
    void resumesFromACursorInTheMiddleOfABand() {
        NameRanking ranking = trained(3000, 10, 4).ranking(4);
        NameRanking.Page first = ranking.next(ranking.start(), 12_345);
        NameRanking.Page second = ranking.next(first.next(), 777);
        List<String> whole = ranking.next(ranking.start(), 12_345 + 777).names();

        List<String> stitched = new ArrayList<>(first.names());
        stitched.addAll(second.names());
        assertEquals(whole, stitched);
        assertFalse(second.exhausted());
    }

    @Test
    void exhaustedModelStaysExhausted() {
        NameRanking ranking = trained(500, 10, 2).ranking(2);
        NameRanking.Page all = ranking.next(ranking.start(), 10_000);

        assertTrue(all.exhausted());
        assertEquals(37 * 37, all.names().size());
        NameRanking.Page again = ranking.next(all.next(), 10);
        assertTrue(again.exhausted());
        assertTrue(again.names().isEmpty());
    }

    @Test
    void rejectsNamesOutsideTheRanking() {
        NameRanking ranking = trained(100, 10, 3).ranking(3);
        Set<String> invalid = Set.of("ab", "abcd", "AB!");
        for (String name : invalid) {
            assertThrows(IllegalArgumentException.class, () -> ranking.next(new NameRanking.Cursor(0, name), 1));
        }
    }

    @Test
    void rejectsLengthsOutsideTheModel() {
        NameModel model = trained(100, 10, 3);

        assertThrows(IllegalArgumentException.class, () -> model.ranking(0));
        assertThrows(IllegalArgumentException.class, () -> model.ranking(17));
    }

    @Test
    void rankingCostsAgreeWithTheModelCostFunction() {
        NameModel model = trained(20_000, 1, 6);
        NameRanking ranking = model.ranking(6);
        NameModelTables tables = model.tables();
        NameRanking.Page page = ranking.next(ranking.start(), 300);
        double[] probabilities = new double[NameModelTables.OUTPUTS];

        int previousCost = -1;
        for (String name : page.names()) {
            int context = padContext();
            int expected = 0;
            for (int i = 0; i <= name.length(); i++) {
                int symbol = i < name.length() ? NameModel.ALPHABET.indexOf(name.charAt(i)) : NameModel.END;
                tables.probabilities(context, probabilities);
                expected += NameModelTables.cost(probabilities[symbol]);
                context = (context % NameModelTables.C4) * NameModel.CONTEXT_SYMBOLS + symbol;
            }
            int cost = ranking.costOf(name);
            assertEquals(expected, cost, name);
            assertTrue(cost >= previousCost, name + " breaks ascending cost bands");
            previousCost = cost;
        }
        NameRanking.Page more = ranking.next(page.next(), 5);
        assertTrue(ranking.costOf(more.names().getFirst()) >= previousCost);
    }

    @Test
    void stepBoundsEncloseEveryCost() {
        NameModelTables tables = trained(20_000, 1, 6).tables();
        double[] probabilities = new double[NameModelTables.OUTPUTS];
        int context = padContext();
        for (int symbol : new int[]{3, 7, 11, 2, 9, 4}) {
            tables.probabilities(context, probabilities);
            int cost = NameModelTables.cost(probabilities[symbol]);
            int context3 = context % NameModelTables.C3;
            assertTrue(tables.cheapestStep(context3, symbol) <= cost);
            assertTrue(tables.dearestStep(context3, symbol) >= cost);
            context = (context % NameModelTables.C4) * NameModel.CONTEXT_SYMBOLS + symbol;
        }
    }

    private static int padContext() {
        int context = 0;
        for (int i = 0; i < 5; i++) {
            context = context * NameModel.CONTEXT_SYMBOLS + NameModel.PAD;
        }
        return context;
    }

    private static boolean alphabetOrder(String a, String b) {
        for (int i = 0; i < a.length(); i++) {
            int difference = NameModel.ALPHABET.indexOf(a.charAt(i)) - NameModel.ALPHABET.indexOf(b.charAt(i));
            if (difference != 0) {
                return difference < 0;
            }
        }
        return false;
    }
}
