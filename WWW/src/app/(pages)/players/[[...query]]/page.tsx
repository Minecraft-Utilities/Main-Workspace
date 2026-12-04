import { canonicalListingPath, parseListingSegments, type ListingDefinition } from "@/common/listing";
import { mcUtilsApi } from "@/common/mc-utils";
import { buildMetadata } from "@/common/seo";
import { ErrorCard } from "@/components/error-card";
import { PageHeader, PageShell } from "@/components/page-shell";
import { PlayerList } from "@/components/players/player-list";
import { PLAYER_LIST_SORT_OPTIONS } from "@/components/players/player-list-sort-options";
import Pagination from "@/components/ui/pagination";
import { SortTabs } from "@/components/ui/sort-tabs";
import { StateBlock } from "@/components/ui/state-block";
import type { PlayerListSort } from "mcutils-js-api";
import type { Metadata } from "next";
import { notFound, permanentRedirect } from "next/navigation";

export const revalidate = 300;

const PLAYER_LISTING = {
  basePath: "/players",
  defaultSort: "MONTHLY_VIEWS",
  sorts: Object.keys(PLAYER_LIST_SORT_OPTIONS) as PlayerListSort[],
  sortToSegment: sort => sort.toLowerCase().replaceAll("_", "-"),
} satisfies ListingDefinition<PlayerListSort>;

const SORT_COPY: Record<PlayerListSort, { title: string; description: string }> = {
  MONTHLY_VIEWS: {
    title: "Most Viewed Minecraft Players This Month",
    description:
      "The Minecraft players with the most profile views this month, ranked by monthly views on MC Utils.",
  },
  NAME_CHANGES: {
    title: "Minecraft Players With the Most Name Changes",
    description: "The Minecraft players with the most recorded username changes, ranked on MC Utils.",
  },
  SUBMITTED_UUIDS: {
    title: "Minecraft Players With the Most Submitted UUIDs",
    description: "The Minecraft players with the most submitted UUIDs, ranked on MC Utils.",
  },
};

const sortItems = PLAYER_LISTING.sorts.map(key => ({
  value: key,
  label: PLAYER_LIST_SORT_OPTIONS[key].label,
  icon: PLAYER_LIST_SORT_OPTIONS[key].icon,
  href: canonicalListingPath(PLAYER_LISTING, key, 1),
}));

/** Resolves the catch-all segments, ending in a 404 for non-listing URLs and a redirect for non-canonical ones. */
function resolvePlayerListing(query: string[] | undefined) {
  const listing = parseListingSegments(PLAYER_LISTING, query);
  if (!listing) {
    notFound();
  }
  if (listing.path !== listing.requestedPath) {
    permanentRedirect(listing.path);
  }
  return listing;
}

export async function generateMetadata(props: PageProps<"/players/[[...query]]">): Promise<Metadata> {
  const { query } = await props.params;
  const { sort, page, path } = resolvePlayerListing(query);
  const copy = SORT_COPY[sort];
  const pageSuffix = page > 1 ? ` - Page ${page}` : "";

  return buildMetadata({
    title: `${copy.title}${pageSuffix}`,
    description: page > 1 ? `${copy.description} Page ${page}.` : copy.description,
    path,
  });
}

export default async function PlayersPage({ params }: PageProps<"/players/[[...query]]">) {
  const { query } = await params;
  const { sort, page } = resolvePlayerListing(query);

  const { data: players, error } = await mcUtilsApi.player().list(sort, page);

  return (
    <PageShell>
      <PageHeader>Players</PageHeader>

      <div className="flex w-full flex-col gap-4">
        <SortTabs items={sortItems} value={sort} label="Rank players by" />

        {error ? (
          <div className="flex justify-center">
            <ErrorCard title="Couldn't load players" error={error} />
          </div>
        ) : players.items.length === 0 ? (
          <div className="flex justify-center">
            <StateBlock
              title="No players found"
              description="No players are listed yet. Try again in a moment."
            />
          </div>
        ) : (
          <>
            <PlayerList
              entries={players.items}
              sort={sort}
              footer={
                <Pagination
                  page={page}
                  totalPages={players.totalPages}
                  hrefForPage={targetPage => canonicalListingPath(PLAYER_LISTING, sort, targetPage)}
                />
              }
            />
          </>
        )}
      </div>
    </PageShell>
  );
}
