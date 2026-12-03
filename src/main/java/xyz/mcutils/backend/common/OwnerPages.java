package xyz.mcutils.backend.common;

import org.springframework.stereotype.Component;
import xyz.mcutils.backend.exception.impl.BadRequestException;
import xyz.mcutils.backend.repository.clickhouse.CosmeticFamily;
import xyz.mcutils.backend.repository.clickhouse.OwnerRepository;
import xyz.mcutils.backend.repository.clickhouse.OwnerRepository.Order;
import xyz.mcutils.backend.repository.clickhouse.OwnerRepository.Owner;
import xyz.mcutils.backend.repository.postgres.PlayerIdRepository;
import xyz.mcutils.backend.repository.postgres.PlayerIdRepository.PlayerIdentity;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Shared paging for the cape and skin owner lists, which differ only in the entry they build.
 */
@Component
public class OwnerPages {
    public static final int OWNERS_PER_PAGE = 24;

    private final OwnerRepository ownerRepository;
    private final PlayerIdRepository playerIdRepository;

    public OwnerPages(OwnerRepository ownerRepository, PlayerIdRepository playerIdRepository) {
        this.ownerRepository = ownerRepository;
        this.playerIdRepository = playerIdRepository;
    }

    /**
     * Builds one entry of an owner list.
     */
    @FunctionalInterface
    public interface EntryFactory<T> {
        T create(UUID uuid, String username, Instant firstSeen);
    }

    /**
     * Resolves one page of owners. The owners' players are resolved with a single lookup of the page,
     * and an owner whose player no longer exists is left out.
     *
     * @param page the page to get, starting at 1
     * @param sort {@code newest} or {@code oldest}
     * @throws BadRequestException if the sort is unknown
     */
    public <T> Pagination.Page<T> page(CosmeticFamily family, long id, int page, String sort, EntryFactory<T> entryFactory) {
        Pagination<T> pagination = new Pagination<T>()
                .setItemsPerPage(OWNERS_PER_PAGE)
                .setTotalItems(this.ownerRepository.counts(family, id).uniqueOwners());
        if (pagination.isEmpty()) {
            return pagination.empty();
        }
        return pagination.getPage(page, (callback) -> {
            Order order = switch (sort.toLowerCase(Locale.ROOT)) {
                case "newest" -> Order.NEWEST_FIRST;
                case "oldest" -> Order.OLDEST_FIRST;
                default -> throw new BadRequestException("Invalid sort '%s'".formatted(sort));
            };
            List<Owner> owners = this.ownerRepository.page(family, id, order, callback.skip(), callback.limit());
            Map<Long, PlayerIdentity> players = this.playerIdRepository.findByPids(owners.stream().map(Owner::pid).toList());
            return owners.stream()
                    .filter((owner) -> players.containsKey(owner.pid()))
                    .map((owner) -> {
                        PlayerIdentity player = players.get(owner.pid());
                        return entryFactory.create(player.uuid(), player.username(), owner.at());
                    })
                    .toList();
        });
    }
}
