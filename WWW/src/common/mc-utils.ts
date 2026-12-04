import type { ErrorResponse } from "mcutils-js-api";
import { McUtils } from "mcutils-js-api";
import { env } from "./env";

/** Seconds Next.js keeps an API response before fetching it again. */
const API_REVALIDATE_SECONDS = 300;

const CACHED_FETCH_OPTIONS = { next: { revalidate: API_REVALIDATE_SECONDS } } satisfies RequestInit;

/**
 * API client. Next.js caches server-side responses for a revalidation window, so crawler traffic
 * against dynamic-param routes reuses the last response instead of hitting the API per request.
 * The `next` option is ignored by browser fetches, which stay uncached.
 */
export const mcUtilsApi = new McUtils({
  endpoint: env.NEXT_PUBLIC_API_URL,
  fetchOptions: CACHED_FETCH_OPTIONS,
});

/**
 * API client that bypasses the Next.js fetch cache, for pages that must always show live data.
 */
export const mcUtilsLiveApi = new McUtils({
  endpoint: env.NEXT_PUBLIC_API_URL,
  fetchOptions: { cache: "no-store" } satisfies RequestInit,
});

export const UNKNOWN_CAPE_LABEL = "Unknown cape";

const CAPE_PREVIEW_SKIN_ID = "1a4af718455d4aab528e7a61f86fa25e6a369d1768dcb13f7df319a713eb810b";

// Separate from isMissingEntity: a 400 here is a malformed request, not a missing resource.
/**
 * Checks whether an API error means the requested resource does not exist.
 *
 * @param error the error returned by the API client, if any
 * @returns true when the API answered 404
 */
export function isNotFoundError(error: ErrorResponse | undefined): boolean {
  return error?.code === 404 || error?.status === "404 NOT_FOUND";
}

// Entity pages also accept a 400 (unknown identifier), while server pages treat a 400 as a failed ping.
/**
 * Checks whether an API error means the requested entity is missing, which the API reports as
 * either a 404 or a 400 for an unknown identifier.
 */
export function isMissingEntity(error: ErrorResponse | undefined): boolean {
  return isNotFoundError(error) || error?.code === 400;
}

export function skinHeadUrl(playerQuery: string, size: number, part: "FACE" | "HEAD_ISO" = "FACE"): string {
  return mcUtilsApi.player().skinUrl(playerQuery, part, { size });
}

export function capeRenderUrl(capeId: string | number, size?: number): string {
  return mcUtilsApi.player().skinUrl(CAPE_PREVIEW_SKIN_ID, "FULLBODY_ISO_BACK", {
    capeId: String(capeId),
    size,
  });
}
