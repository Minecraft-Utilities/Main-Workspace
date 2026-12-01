import { EyeIcon, FingerprintIcon, TagsIcon } from "lucide-react";
import type { PlayerLeaderboardSort } from "mcutils-js-api";
import type { ReactNode } from "react";

/**
 * Presentation data for every leaderboard sort: the tab label, its icon, and the unit the ranked
 * value is counted in (singular and plural).
 */
export const LEADERBOARD_SORT_OPTIONS = {
  MONTHLY_VIEWS: { label: "Monthly views", icon: <EyeIcon />, unit: { singular: "view", plural: "views" } },
  NAME_CHANGES: {
    label: "Name changes",
    icon: <TagsIcon />,
    unit: { singular: "name change", plural: "name changes" },
  },
  SUBMITTED_UUIDS: {
    label: "Submitted UUIDs",
    icon: <FingerprintIcon />,
    unit: { singular: "UUID", plural: "UUIDs" },
  },
} satisfies Record<PlayerLeaderboardSort, { label: string; icon: ReactNode; unit: { singular: string; plural: string } }>;

/**
 * Converts a sort to its URL segment, e.g. `MONTHLY_VIEWS` becomes `monthly-views`.
 */
export function leaderboardSortToSegment(sort: PlayerLeaderboardSort): string {
  return sort.toLowerCase().replaceAll("_", "-");
}

/**
 * Parses a URL segment such as `monthly-views` back into a sort.
 *
 * @returns the matching sort, or undefined when the segment is not a leaderboard sort
 */
export function parseLeaderboardSortSegment(segment: string | undefined): PlayerLeaderboardSort | undefined {
  const candidate = segment?.toUpperCase().replaceAll("-", "_");
  return (Object.keys(LEADERBOARD_SORT_OPTIONS) as PlayerLeaderboardSort[]).find(sort => sort === candidate);
}
