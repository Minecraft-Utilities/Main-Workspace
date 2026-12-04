import { mcUtilsApi } from "@/common/mc-utils";
import type { OwnerSort } from "mcutils-js-api";

export type OwnerKind = "cape" | "skin";

/** Fetches one page of the players who own a cape or use a skin. */
export function fetchOwners(
  kind: OwnerKind,
  id: number | string,
  options: { page: number; sort: OwnerSort }
) {
  return kind === "cape" ? mcUtilsApi.cape().owners(id, options) : mcUtilsApi.skin().owners(id, options);
}
