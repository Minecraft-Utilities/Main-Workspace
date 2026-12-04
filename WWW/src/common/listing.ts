/** URL shape of a paginated, sortable listing served from an optional catch-all route. */
export interface ListingDefinition<Sort extends string> {
  basePath: string;
  defaultSort: Sort;
  sorts: readonly Sort[];
  /** Path segment that selects a sort, e.g. `monthly-views`. */
  sortToSegment: (sort: Sort) => string;
}

export interface ParsedListing<Sort extends string> {
  sort: Sort;
  page: number;
  /** The single URL that serves this listing: no segment for the default sort or for page one. */
  path: string;
  /** The URL as requested; differs from `path` for every non-canonical spelling. */
  requestedPath: string;
}

function normalizeSegment(segment: string): string {
  return segment.toUpperCase().replaceAll("-", "_");
}

function parsePageSegment(segment: string): number | null {
  if (!/^[1-9]\d*$/.test(segment)) {
    return null;
  }
  const page = Number(segment);
  return Number.isSafeInteger(page) ? page : null;
}

/** Builds the canonical path of a listing page. */
export function canonicalListingPath<Sort extends string>(
  listing: ListingDefinition<Sort>,
  sort: Sort,
  page: number
): string {
  const segments = sort === listing.defaultSort ? [] : [listing.sortToSegment(sort)];
  if (page > 1) {
    segments.push(String(page));
  }
  return segments.length > 0 ? `${listing.basePath}/${segments.join("/")}` : listing.basePath;
}

/**
 * Reads the sort and page from the catch-all segments.
 *
 * @returns null when the segments are not a listing page: an unknown sort, a stray segment, or a
 * page that is not a positive whole number
 */
export function parseListingSegments<Sort extends string>(
  listing: ListingDefinition<Sort>,
  segments: string[] | undefined
): ParsedListing<Sort> | null {
  if (!segments || segments.length === 0) {
    return { sort: listing.defaultSort, page: 1, path: listing.basePath, requestedPath: listing.basePath };
  }
  if (segments.length > 2) {
    return null;
  }

  const requestedPath = `${listing.basePath}/${segments.join("/")}`;
  const [first, second] = segments;

  const normalizedFirst = normalizeSegment(first);
  const requestedSort = listing.sorts.find(sort => sort === normalizedFirst);
  if (requestedSort === undefined && second !== undefined) {
    return null;
  }

  const sort = requestedSort ?? listing.defaultSort;
  const pageSegment = requestedSort === undefined ? first : second;
  const page = pageSegment === undefined ? 1 : parsePageSegment(pageSegment);
  if (page === null) {
    return null;
  }

  return { sort, page, path: canonicalListingPath(listing, sort, page), requestedPath };
}
