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

export const dynamic = "force-dynamic";

const DESCRIPTION = "Browse Minecraft players by monthly views, name changes and submitted UUIDs.";

function parsePlayerListQuery(query: string[] | undefined) {
  const rawFirst = query?.[0];
  const parsedSort = parsePlayerListSortSegment(rawFirst);
  const sort = parsedSort ?? "MONTHLY_VIEWS";
  const parsedPage = Number(parsedSort ? (query!.length >= 2 ? query![1] : "1") : (rawFirst ?? "1"));

  return {
    sort,
    hasSort: parsedSort !== undefined,
    page: Number.isInteger(parsedPage) && parsedPage > 0 ? parsedPage : 1,
  };
}

const sortItems = (Object.keys(PLAYER_LIST_SORT_OPTIONS) as PlayerListSort[]).map(key => ({
  value: key,
  label: PLAYER_LIST_SORT_OPTIONS[key].label,
  icon: PLAYER_LIST_SORT_OPTIONS[key].icon,
  href: `/players/${playerListSortToSegment(key)}`,
}));

export async function generateMetadata(props: PageProps<"/players/[[...query]]">): Promise<Metadata> {
  const { query } = await props.params;
  const { sort, hasSort, page } = parsePlayerListQuery(query);
  const sortSegment = hasSort ? `/${playerListSortToSegment(sort)}` : "";
  const path = `/players${sortSegment}${page > 1 ? `/${page}` : ""}`;

  return buildMetadata({ title: "Minecraft Players", description: DESCRIPTION, path });
}

export default async function PlayersPage({ params }: PageProps<"/players/[[...query]]">) {
  const { query } = await params;
  const { sort, page } = parsePlayerListQuery(query);

  const { data: players } = await mcUtilsApi.player().list(sort, page);
  const isEmpty = !players || players.items.length === 0;

  return (
    <PageShell>
      <PageHeader description={DESCRIPTION}>Players</PageHeader>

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
                  basePath={`/players/${playerListSortToSegment(sort)}`}
                />
              }
            />
          </>
        )}
      </div>
    </PageShell>
  );
}
