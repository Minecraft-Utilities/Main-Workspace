import { mcUtilsApi } from "@/common/mc-utils";
import { buildMetadata } from "@/common/seo";
import { EmptyState } from "@/components/empty-state";
import { PageHeader, PageShell } from "@/components/page-shell";
import { PlayerList } from "@/components/players/player-list";
import {
  PLAYER_LIST_SORT_OPTIONS,
  playerListSortToSegment,
  parsePlayerListSortSegment,
} from "@/components/players/player-list-sort-options";
import Pagination from "@/components/ui/pagination";
import { SortTabs } from "@/components/ui/sort-tabs";
import type { PlayerListSort } from "mcutils-js-api";
import type { Metadata } from "next";
import { notFound, permanentRedirect } from "next/navigation";

export const revalidate = 300;

const DEFAULT_SORT: PlayerListSort = "MONTHLY_VIEWS";

const SORT_COPY: Record<PlayerListSort, { title: string; description: string }> = {
  MONTHLY_VIEWS: {
    title: "Most Viewed Minecraft Players This Month",
    description: "The Minecraft players with the most profile views this month, ranked by monthly views on MC Utils.",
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

/**
 * Builds the canonical path of a players list page. The default sort carries no segment, and page 1
 * has no page segment, so each list has exactly one URL.
 */
function playerListPath(sort: PlayerListSort, page: number) {
  const segments = sort === DEFAULT_SORT ? [] : [playerListSortToSegment(sort)];
  if (page > 1) {
    segments.push(String(page));
  }
  return segments.length > 0 ? `/players/${segments.join("/")}` : "/players";
}

/**
 * Reads the sort and page from the catch-all segments. Unknown sorts, stray segments and pages that
 * are not positive whole numbers are not players list pages, so they end in a 404.
 */
function parsePlayerListQuery(query: string[] | undefined) {
  const requestedPath = `/players${query?.length ? `/${query.join("/")}` : ""}`;

  if (!query || query.length === 0) {
    return { sort: DEFAULT_SORT, page: 1, requestedPath };
  }

  if (query.length > 2) {
    notFound();
  }

  const parsedSort = parsePlayerListSortSegment(query[0]);
  if (!parsedSort && query.length > 1) {
    notFound();
  }

  const sort = parsedSort ?? DEFAULT_SORT;
  const rawPage = parsedSort ? query[1] : query[0];

  if (rawPage === undefined) {
    return { sort, page: 1, requestedPath };
  }

  if (!/^[1-9]\d*$/.test(rawPage)) {
    notFound();
  }

  const page = Number(rawPage);
  if (!Number.isSafeInteger(page)) {
    notFound();
  }

  return { sort, page, requestedPath };
}

/** Sends every non-canonical spelling of a list URL to the one canonical URL for that list. */
function redirectToCanonicalPath(sort: PlayerListSort, page: number, requestedPath: string) {
  const path = playerListPath(sort, page);
  if (path !== requestedPath) {
    permanentRedirect(path);
  }
  return path;
}

const sortItems = (Object.keys(PLAYER_LIST_SORT_OPTIONS) as PlayerListSort[]).map(key => ({
  value: key,
  label: PLAYER_LIST_SORT_OPTIONS[key].label,
  icon: PLAYER_LIST_SORT_OPTIONS[key].icon,
  href: playerListPath(key, 1),
}));

export async function generateMetadata(props: PageProps<"/players/[[...query]]">): Promise<Metadata> {
  const { query } = await props.params;
  const { sort, page, requestedPath } = parsePlayerListQuery(query);
  const path = redirectToCanonicalPath(sort, page, requestedPath);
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
  const { sort, page, requestedPath } = parsePlayerListQuery(query);
  redirectToCanonicalPath(sort, page, requestedPath);

  const { data: players } = await mcUtilsApi.player().list(sort, page);
  const isEmpty = !players || players.items.length === 0;

  return (
    <PageShell>
      <PageHeader description={SORT_COPY[sort].description}>Players</PageHeader>

      <div className="flex w-full flex-col gap-4">
        <SortTabs items={sortItems} value={sort} label="Rank players by" />

        {isEmpty ? (
          <div className="flex justify-center">
            <EmptyState title="No players found" description="No players are listed yet. Try again in a moment." />
          </div>
        ) : (
          <>
            <PlayerList
              entries={players.items}
              sort={sort}
              footer={
                <Pagination
                  page={page}
                  totalItems={players.totalItems}
                  itemsPerPage={players.itemsPerPage}
                  hrefForPage={targetPage => playerListPath(sort, targetPage)}
                />
              }
            />
          </>
        )}
      </div>
    </PageShell>
  );
}
