package xyz.mcutils.backend.common;

import org.springframework.data.domain.PageRequest;
import xyz.mcutils.backend.exception.impl.BadRequestException;

import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * Shared paging for the cape and skin owner lists, which differ only in the queries they run.
 */
public final class OwnerPages {
    public static final int OWNERS_PER_PAGE = 24;

    private OwnerPages() {}

    /**
     * Builds the LIKE pattern, escaped with {@code !}, matching uppercased usernames that start with the prefix.
     * Uppercase so the {@code upper(username) text_pattern_ops} index serves prefixes.
     *
     * @param prefix the username prefix, or null for all owners
     */
    public static String likePattern(String prefix) {
        return (prefix == null ? "" : prefix.strip().toUpperCase(Locale.ROOT)
                .replace("!", "!!").replace("%", "!%").replace("_", "!_")) + "%";
    }

    /**
     * Resolves one page of owners.
     *
     * @param totalOwners the number of owners matching the filter
     * @param page        the page to get, starting at 1
     * @param sort        {@code newest}, {@code oldest} or {@code username}
     * @param newest      loads a page ordered by first seen, descending
     * @param oldest      loads a page ordered by first seen, ascending
     * @param byUsername  loads a page ordered by username
     * @throws BadRequestException if the sort is unknown
     */
    public static <T> Pagination.Page<T> page(long totalOwners, int page, String sort,
                                              Function<PageRequest, List<T>> newest,
                                              Function<PageRequest, List<T>> oldest,
                                              Function<PageRequest, List<T>> byUsername) {
        Pagination<T> pagination = new Pagination<T>()
                .setItemsPerPage(OWNERS_PER_PAGE)
                .setTotalItems(totalOwners);
        if (pagination.isEmpty()) {
            return pagination.empty();
        }
        return pagination.getPage(page, (callback) -> {
            PageRequest pageRequest = PageRequest.of(page - 1, callback.limit());
            return switch (sort.toLowerCase(Locale.ROOT)) {
                case "newest" -> newest.apply(pageRequest);
                case "oldest" -> oldest.apply(pageRequest);
                case "username" -> byUsername.apply(pageRequest);
                default -> throw new BadRequestException("Invalid sort '%s'".formatted(sort));
            };
        });
    }
}
