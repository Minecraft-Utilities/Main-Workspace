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

    /**
     * Resolves one page of owners.
     *
     * @param totalOwners the number of owners in the list
     * @param page        the page to get, starting at 1
     * @param sort        {@code newest} or {@code oldest}
     * @param newest      loads a page ordered by first seen, descending
     * @param oldest      loads a page ordered by first seen, ascending
     * @throws BadRequestException if the sort is unknown
     */
    public static <T> Pagination.Page<T> page(long totalOwners, int page, String sort,
                                              Function<PageRequest, List<T>> newest,
                                              Function<PageRequest, List<T>> oldest) {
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
                default -> throw new BadRequestException("Invalid sort '%s'".formatted(sort));
            };
        });
    }
}
