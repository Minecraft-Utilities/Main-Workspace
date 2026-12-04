import { EyeIcon, FingerprintIcon, TagsIcon } from "lucide-react";
import type { PlayerListSort } from "mcutils-js-api";
import type { ReactNode } from "react";

/** Presentation data for every players list sort: the tab label and its icon. */
export const PLAYER_LIST_SORT_OPTIONS = {
  MONTHLY_VIEWS: { label: "Monthly views", icon: <EyeIcon /> },
  NAME_CHANGES: { label: "Name changes", icon: <TagsIcon /> },
  SUBMITTED_UUIDS: { label: "Submitted UUIDs", icon: <FingerprintIcon /> },
} satisfies Record<PlayerListSort, { label: string; icon: ReactNode }>;
