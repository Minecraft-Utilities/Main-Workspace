import { canonicalListingPath, parseListingSegments, type ListingDefinition } from "@/common/listing";
import { mcUtilsApi } from "@/common/mc-utils";
import { buildMetadata } from "@/common/seo";
import { ErrorCard } from "@/components/error-card";
import { MediaCard } from "@/components/media-card";
import { PageHeader, PageShell } from "@/components/page-shell";
import { SKIN_SORT_OPTIONS, TRENDING_SORTS } from "@/components/skins/skin-sort-options";
import { MediaGrid } from "@/components/ui/media-grid";
import Pagination from "@/components/ui/pagination";
import { SortTabs, type SortTabItem } from "@/components/ui/sort-tabs";
import { StateBlock } from "@/components/ui/state-block";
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

const SKIN_LISTING = {
  basePath: "/skins",
  defaultSort: "TRENDING_7D",
  sorts: Object.keys(SKIN_SORT_OPTIONS) as SkinSort[],
  sortToSegment: sort => sort.toLowerCase(),
} satisfies ListingDefinition<SkinSort>;

/** Resolves the catch-all segments, ending in a 404 for non-listing URLs and a redirect for non-canonical ones. */
function resolveSkinListing(query: string[] | undefined) {
  const listing = parseListingSegments(SKIN_LISTING, query);
  if (!listing) {
    notFound();
  }
  if (listing.path !== listing.requestedPath) {
    permanentRedirect(listing.path);
  }
  return listing;
}

const trendingOptions = TRENDING_SORTS.map(key => ({
  value: key,
  label: SKIN_SORT_OPTIONS[key].label,
  href: canonicalListingPath(SKIN_LISTING, key, 1),
}));

const sortItems: SortTabItem[] = [
  {
    value: "TRENDING",
    label: "Trending",
    icon: SKIN_SORT_OPTIONS.TRENDING_7D.icon,
    options: trendingOptions,
  },
  ...(["TOP", "LATEST"] as const).map(key => ({
    value: key,
    label: SKIN_SORT_OPTIONS[key].label,
    icon: SKIN_SORT_OPTIONS[key].icon,
    href: canonicalListingPath(SKIN_LISTING, key, 1),
  })),
];

export async function generateMetadata(props: PageProps<"/skins/[[...query]]">): Promise<Metadata> {
  const { query } = await props.params;
  const { sort, page, path } = resolveSkinListing(query);
  const seo = SORT_SEO[sort];
  const title = `${seo.label} Minecraft Skins${page > 1 ? ` - Page ${page}` : ""}`;
  const description = page > 1 ? `${seo.description} Page ${page}.` : seo.description;

  return buildMetadata({ title, description, path });
}

export default async function SkinsPage({ params }: PageProps<"/skins/[[...query]]">) {
  const { query } = await params;
  const { sort, page } = resolveSkinListing(query);

  const { data: skins, error } = await mcUtilsApi.skin().list(page, sort);

  return (
    <PageShell>
      <PageHeader>Minecraft Skins</PageHeader>

      {error ? (
        <ErrorCard title="Couldn't load skins" error={error} />
      ) : skins.items.length === 0 ? (
        <StateBlock title="No skins found" description="Try again in a moment." />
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
              totalPages={skins.totalPages}
              hrefForPage={targetPage => canonicalListingPath(SKIN_LISTING, sort, targetPage)}
            />
          </div>
        </div>
      )}
    </PageShell>
  );
}
