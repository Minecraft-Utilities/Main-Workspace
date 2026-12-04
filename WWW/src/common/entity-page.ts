import { isMissingEntity } from "@/common/mc-utils";
import { absoluteUrl, breadcrumbJsonLd, buildMetadata } from "@/common/seo";
import type { BreadcrumbsItem } from "@/common/breadcrumbs";
import type { ErrorResponse, Result } from "mcutils-js-api";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { cache } from "react";

/**
 * Decodes a dynamic route segment. A malformed escape is passed on untouched, so the API answers
 * for the lookup instead of the page crashing on the decode.
 */
function decodeRouteParam(value: string): string {
  try {
    return decodeURIComponent(value);
  } catch {
    return value;
  }
}

/**
 * Creates a request-cached loader for a page that shows one entity. The route segment is decoded
 * here, once, so pages and metadata share the decoded `query` and a single API call per request.
 */
export function createEntityLoader<Entity>(fetchEntity: (query: string) => Promise<Result<Entity>>) {
  return cache(async (routeParam: string) => {
    const query = decodeRouteParam(routeParam);
    const { data: entity, error } = await fetchEntity(query);
    return { entity, error, query };
  });
}

/** Ends the request with a 404 when the API reports that the entity does not exist. */
export function notFoundIfMissing(error: ErrorResponse | undefined): void {
  if (isMissingEntity(error)) {
    notFound();
  }
}

/** Whether a route segment is a plain numeric id, as cape and skin ids are. */
export function isNumericId(query: string): boolean {
  return /^\d+$/.test(query);
}

export interface UnavailableMetadataOptions {
  title: string;
  /** Sentence naming what could not be loaded; "Try again in a moment." is appended. */
  problem: string;
  path: string;
}

/** Metadata for an entity page whose API call failed for a reason other than a missing entity. */
export function unavailableMetadata({ title, problem, path }: UnavailableMetadataOptions): Metadata {
  return buildMetadata({ title, description: `${problem} Try again in a moment.`, path, noindex: true });
}

export interface TrailItem {
  label: string;
  path: string;
  /** Name in the BreadcrumbList; defaults to `label`, and `null` leaves the item out of it. */
  schemaName?: string | null;
}

export const HOME_TRAIL_ITEM: TrailItem = { label: "Home", path: "/" };
export const PLAYERS_TRAIL_ITEM: TrailItem = { label: "Players", path: "/players", schemaName: null };
export const CAPES_TRAIL_ITEM: TrailItem = { label: "Capes", path: "/capes", schemaName: "Minecraft Capes" };
export const SKINS_TRAIL_ITEM: TrailItem = { label: "Skins", path: "/skins", schemaName: "Minecraft Skins" };
export const IP_TRAIL_ITEM: TrailItem = { label: "IP Lookup", path: "/ip" };

/**
 * Builds the breadcrumb trail of an entity page once, as the visible breadcrumbs and the matching
 * BreadcrumbList JSON-LD, so a page and its header never state it twice.
 *
 * @param items the trail from the home page to the current page, which is the last item
 */
export function buildTrail(items: TrailItem[]) {
  const breadcrumbs: BreadcrumbsItem[] = items.map((item, index) =>
    index === items.length - 1 ? { label: item.label } : { label: item.label, href: item.path }
  );
  const jsonLd = breadcrumbJsonLd(
    items
      .filter(item => item.schemaName !== null)
      .map(item => ({ name: item.schemaName ?? item.label, path: item.path }))
  );
  return { breadcrumbs, jsonLd };
}

export interface ProfileJsonLdOptions {
  path: string;
  name: string;
  identifier: string;
  image?: string;
}

/** schema.org ProfilePage for a Java or Bedrock player. */
export function profilePageJsonLd({ path, name, identifier, image }: ProfileJsonLdOptions) {
  return {
    "@context": "https://schema.org",
    "@type": "ProfilePage",
    url: absoluteUrl(path),
    mainEntity: {
      "@type": "Person",
      name,
      identifier,
      ...(image ? { image } : {}),
    },
  };
}

export interface CreativeWorkJsonLdOptions {
  path: string;
  name: string;
  image: string;
  description: string;
}

/** schema.org CreativeWork for a cape or skin. */
export function creativeWorkJsonLd({ path, name, image, description }: CreativeWorkJsonLdOptions) {
  return {
    "@context": "https://schema.org",
    "@type": "CreativeWork",
    name,
    image,
    url: absoluteUrl(path),
    description,
  };
}
