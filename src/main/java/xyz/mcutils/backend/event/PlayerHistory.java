package xyz.mcutils.backend.event;

import xyz.mcutils.backend.model.domain.player.history.UsernameHistory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Retains the event id even for a first sighting so a late batch can still break timestamp ties.
 * Times have the same millisecond precision as events in ClickHouse.
 */
public record PlayerHistory(List<Entry<Long>> skins, List<Entry<Long>> capes, List<Entry<String>> names) {
	public static final PlayerHistory EMPTY = new PlayerHistory(List.of(), List.of(), List.of());

	public record Entry<T>(long eventId, long atMillis, T value) {
		public Instant at() {
			return Instant.ofEpochMilli(atMillis);
		}
	}

	/**
	 * Each replacement points to its chronological predecessor, including when a late name
	 * lands between two names that were already stored.
	 */
	public Set<UsernameHistory> usernameHistory() {
		Set<UsernameHistory> history = new LinkedHashSet<>();
		for (int i = names.size() - 1; i >= 0; i--) {
			Entry<String> entry = names.get(i);
			history.add(new UsernameHistory(entry.value(), i == 0 ? null : names.get(i - 1).value(), entry.at()));
		}
		return history;
	}

	/**
	 * Accepts unordered events from one player. Removing a cape does not erase its first sighting.
	 */
	public static final class Builder {
		private static final Comparator<Entry<?>> ORDER = Comparator
				.comparingLong((Entry<?> entry) -> entry.atMillis()).thenComparingLong(Entry::eventId);

		private final List<Entry<Long>> skins = new ArrayList<>();
		private final List<Entry<Long>> capes = new ArrayList<>();
		private final List<Entry<String>> names = new ArrayList<>();

		public void add(EventKind kind, long eventId, long atMillis, Long cosmeticId, String name) {
			switch (kind) {
				case SKIN -> skins.add(new Entry<>(eventId, atMillis, cosmeticId));
				case CAPE -> {
					if (cosmeticId != null) {
						capes.add(new Entry<>(eventId, atMillis, cosmeticId));
					}
				}
				case NAME -> names.add(new Entry<>(eventId, atMillis, name));
			}
		}

		public void add(StoredEvent event) {
			long atMillis = event.at().toEpochMilli();
			switch (event.payload()) {
				case EventPayload.SkinPayload skin -> add(EventKind.SKIN, event.id(), atMillis, skin.skinId(), null);
				case EventPayload.CapePayload cape -> add(EventKind.CAPE, event.id(), atMillis, cape.capeId(), null);
				case EventPayload.NamePayload name -> add(EventKind.NAME, event.id(), atMillis, null, name.name());
			}
		}

		public PlayerHistory merge(PlayerHistory previous) {
			skins.addAll(previous.skins());
			capes.addAll(previous.capes());
			names.addAll(previous.names());
			return build();
		}

		public PlayerHistory build() {
			names.sort(ORDER);
			return new PlayerHistory(firstSightings(skins), firstSightings(capes), List.copyOf(names));
		}

		private static List<Entry<Long>> firstSightings(List<Entry<Long>> entries) {
			if (entries.size() > 1) {
				entries.sort(ORDER);
				Set<Long> seen = new HashSet<>();
				entries.removeIf(entry -> !seen.add(entry.value()));
			}
			return List.copyOf(entries);
		}
	}
}
