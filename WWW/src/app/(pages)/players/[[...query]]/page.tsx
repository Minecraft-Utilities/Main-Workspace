import { mcUtilsApi } from "@/common/mc-utils";
import { buildMetadata } from "@/common/seo";
import { EmptyState } from "@/components/empty-state";
import { PageHeader, PageShell } from "@/components/page-shell";
import { LeaderboardList } from "@/components/players/leaderboard-list";
import {
  LEADERBOARD_SORT_OPTIONS,
  leaderboardSortToSegment,
  parseLeaderboardSortSegment,
} from "@/components/players/leaderboard-sort-options";
import Pagination from "@/components/ui/pagination";
import { SortTabs } from "@/components/ui/sort-tabs";
import type { PlayerLeaderboardSort } from "mcutils-js-api";
import type { Metadata } from "next";

export const dynamic = "force-dynamic";

const DESCRIPTION = "Minecraft player leaderboards ranked by monthly profile views, name changes and submitted UUIDs.";

function parseLeaderboardQuery(query: string[] | undefined) {
  const rawFirst = query?.[0];
  const parsedSort = parseLeaderboardSortSegment(rawFirst);
  const sort = parsedSort ?? "MONTHLY_VIEWS";
  const parsedPage = Number(parsedSort ? (query!.length >= 2 ? query![1] : "1") : (rawFirst ?? "1"));

  return {
    sort,
    hasSort: parsedSort !== undefined,
    page: Number.isInteger(parsedPage) && parsedPage > 0 ? parsedPage : 1,
  };
}

const sortItems = (Object.keys(LEADERBOARD_SORT_OPTIONS) as PlayerLeaderboardSort[]).map(key => ({
  value: key,
  label: LEADERBOARD_SORT_OPTIONS[key].label,
  icon: LEADERBOARD_SORT_OPTIONS[key].icon,
  href: `/players/${leaderboardSortToSegment(key)}`,
}));

export async function generateMetadata(props: PageProps<"/players/[[...query]]">): Promise<Metadata> {
  const { query } = await props.params;
  const { sort, hasSort, page } = parseLeaderboardQuery(query);
  const sortSegment = hasSort ? `/${leaderboardSortToSegment(sort)}` : "";
  const path = `/players${sortSegment}${page > 1 ? `/${page}` : ""}`;

  return buildMetadata({ title: "Minecraft Player Leaderboard", description: DESCRIPTION, path });
}

export default async function PlayersPage({ params }: PageProps<"/players/[[...query]]">) {
  const { query } = await params;
  const { sort, page } = parseLeaderboardQuery(query);

  const { data: leaderboard } = await mcUtilsApi.player().leaderboard(sort, page);
  const isEmpty = !leaderboard || leaderboard.items.length === 0;

  return (
    <PageShell>
      <PageHeader description={DESCRIPTION}>Player Leaderboard</PageHeader>

      <div className="flex w-full flex-col gap-4">
        <SortTabs items={sortItems} value={sort} label="Rank players by" />

        {isEmpty ? (
          <div className="flex justify-center">
            <EmptyState title="No players found" description="Nothing is ranked here yet. Try again in a moment." />
          </div>
        ) : (
          <>
            <LeaderboardList
              entries={leaderboard.items}
              sort={sort}
              footer={
                <Pagination
                  page={page}
                  totalItems={leaderboard.totalItems}
                  itemsPerPage={leaderboard.itemsPerPage}
                  basePath={`/players/${leaderboardSortToSegment(sort)}`}
                />
              }
            />
          </>
        )}
      </div>
    </PageShell>
  );
}
