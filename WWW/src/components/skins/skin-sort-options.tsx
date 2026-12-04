import { Award, Clock, TrendingUpIcon } from "lucide-react";
import type { SkinSort } from "mcutils-js-api";
import type { ReactNode } from "react";

export const SKIN_SORT_OPTIONS = {
  TRENDING_24H: { label: "Past 24 hours", icon: <TrendingUpIcon /> },
  TRENDING_7D: { label: "Past 7 days", icon: <TrendingUpIcon /> },
  TOP: { label: "Top", icon: <Award /> },
  LATEST: { label: "Latest", icon: <Clock /> },
} satisfies Record<SkinSort, { label: string; icon: ReactNode }>;

export const TRENDING_SORTS = ["TRENDING_7D", "TRENDING_24H"] as const satisfies SkinSort[];

export function isSkinSort(value: string | undefined): value is SkinSort {
  return value !== undefined && Object.keys(SKIN_SORT_OPTIONS).includes(value);
}
