package xyz.mcutils.backend.event;

import xyz.mcutils.backend.model.domain.player.history.UsernameHistory;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A player's cosmetic first sightings, oldest first, and name log, oldest first with repeats kept.
 */
public record PlayerHistory(List<Entry<Long>> skins, List<Entry<Long>> capes, List<Entry<String>> names) {
	public static final PlayerHistory EMPTY = new PlayerHistory(List.of(), List.of(), List.of());

	public record Entry<T>(Instant at, T value) {}

	/**
	 * Each replacement points to its chronological predecessor, so a name that returns to an earlier
	 * value appears again rather than collapsing into the first occurrence.
	 */
	public Set<UsernameHistory> usernameHistory() {
		Set<UsernameHistory> history = new LinkedHashSet<>();
		for (int i = names.size() - 1; i >= 0; i--) {
			Entry<String> entry = names.get(i);
			history.add(new UsernameHistory(entry.value(), i == 0 ? null : names.get(i - 1).value(), entry.at()));
		}
		return history;
	}
}
