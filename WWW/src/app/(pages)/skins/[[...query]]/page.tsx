import { mcUtilsApi } from "@/common/mc-utils";
import { buildMetadata } from "@/common/seo";
import { EmptyState } from "@/components/empty-state";
import { MediaCard } from "@/components/media-card";
import { PageHeader, PageShell } from "@/components/page-shell";
import { isSkinSort, SKIN_SORT_OPTIONS, TRENDING_SORTS } from "@/components/skins/skin-sort-options";
import { MediaGrid } from "@/components/ui/media-grid";
import Pagination from "@/components/ui/pagination";
import { SortTabs, type SortTabItem } from "@/components/ui/sort-tabs";
import { imageUrl, type SkinSort } from "mcutils-js-api";
import type { Metadata } from "next";
import { notFound, permanentRedirect } from "next/navigation";

export const revalidate = 300;

const SORT_SEO = {
  TRENDING_24H: {
    label: "Trending (24 Hours)",
    description: "Browse the Minecraft skins trending with players over the past 24 hours, refreshed hourly.",
  },
  TRENDING_7D: {
    label: "Trending (7 Days)",
    description: "Browse the Minecraft skins trending with players over the past 7 days, refreshed hourly.",
  },
  TOP: {
    label: "Top",
    description: "Browse the most owned Minecraft skins, ranked by how many players wear them.",
  },
  LATEST: {
    label: "Latest",
    description: "Browse the newest Minecraft skins added to MC Utils.",
  },
} satisfies Record<SkinSort, { label: string; description: string }>;

function parsePageSegment(segment: string): number | null {
  if (!/^\d+$/.test(segment)) {
    return null;
  }

  const page = Number(segment);
  return Number.isSafeInteger(page) && page > 0 ? page : null;
}

/**
 * Resolves the optional catch-all segments into a sort and a page. Anything that is not a known
 * sort or a positive page number resolves to null so the caller can 404 instead of quietly
 * rendering page one for a URL that does not exist.
 */
function parseListingQuery(query: string[] | undefined): { sort: SkinSort; page: number } | null {
  const first = query?.[0];

  if (first === undefined) {
    return { sort: "TRENDING_7D", page: 1 };
  }

  if (query!.length > 2) {
    return null;
  }

  const upperFirst = first.toUpperCase();

  if (isSkinSort(upperFirst)) {
    if (query!.length === 1) {
      return { sort: upperFirst, page: 1 };
    }

    const page = parsePageSegment(query![1]);
    return page === null ? null : { sort: upperFirst, page };
  }

  if (query!.length === 2) {
    return null;
  }

  const page = parsePageSegment(first);
  return page === null ? null : { sort: "TRENDING_7D", page };
}

/**
 * Builds the single canonical URL for a listing, because the default sort lives at /skins and page
 * one never carries a page segment.
 */
function listingPath(sort: SkinSort, page: number): string {
  const base = sort === "TRENDING_7D" ? "/skins" : `/skins/${sort.toLowerCase()}`;
  return page > 1 ? `${base}/${page}` : base;
}

const trendingOptions = TRENDING_SORTS.map(key => ({
  value: key,
  label: SKIN_SORT_OPTIONS[key].label,
  href: listingPath(key, 1),
}));

const sortItems: SortTabItem[] = [
  { value: "TRENDING", label: "Trending", icon: SKIN_SORT_OPTIONS.TRENDING_7D.icon, options: trendingOptions },
  ...(["TOP", "LATEST"] as const).map(key => ({
    value: key,
    label: SKIN_SORT_OPTIONS[key].label,
    icon: SKIN_SORT_OPTIONS[key].icon,
    href: listingPath(key, 1),
  })),
];

export async function generateMetadata(props: PageProps<"/skins/[[...query]]">): Promise<Metadata> {
  const { query } = await props.params;
  const listing = parseListingQuery(query);

  if (!listing) {
    notFound();
  }

  const { sort, page } = listing;
  const seo = SORT_SEO[sort];
  const title = `${seo.label} Minecraft Skins${page > 1 ? ` - Page ${page}` : ""}`;
  const description = page > 1 ? `${seo.description} Page ${page}.` : seo.description;

  return buildMetadata({ title, description, path: listingPath(sort, page) });
}

export default async function SkinsPage({ params }: PageProps<"/skins/[[...query]]">) {
  const { query } = await params;
  const listing = parseListingQuery(query);

  if (!listing) {
    notFound();
  }

  const { sort, page } = listing;
  const requestedPath = `/skins${query?.length ? `/${query.join("/")}` : ""}`;

  if (requestedPath !== listingPath(sort, page)) {
    permanentRedirect(listingPath(sort, page));
  }

  const { data: skins } = await mcUtilsApi.skin().list(page, sort);
  const isEmpty = !skins || skins.items.length === 0;

  return (
    <PageShell>
      <PageHeader description={SORT_SEO[sort].description}>Minecraft Skins</PageHeader>

      {isEmpty ? (
        <EmptyState title="No skins found" description="Try again in a moment." />
      ) : (
        <div className="flex w-full flex-col gap-6">
          <SortTabs items={sortItems} value={sort} label="Sort skins" />

          <MediaGrid>
            {skins.items.map((skin, index) => (
              <div key={skin.id} className="relative">
                <MediaCard
                  href={`/skin/${skin.id}`}
                  imageUrl={imageUrl(skin.parts.FULLBODY_ISO_FRONT, { size: 768 })}
                  alt={`Minecraft skin ${skin.id}`}
                  count={skin.uniqueOwners}
                />
                {sort === "TOP" ? (
                  <span className="bg-highlight text-background pointer-events-none absolute top-2 left-2 rounded-sm px-1.5 py-0.5 text-[11px] leading-4 font-semibold tabular-nums">
                    #{index + 1 + (page - 1) * skins.itemsPerPage}
                  </span>
                ) : null}
              </div>
            ))}
          </MediaGrid>

          <div className="flex justify-center">
            <Pagination
              page={page}
              totalItems={skins.totalItems}
              itemsPerPage={skins.itemsPerPage}
              hrefForPage={targetPage => listingPath(sort, targetPage)}
            />
          </div>
        </div>
      )}
    </PageShell>
  );
}
