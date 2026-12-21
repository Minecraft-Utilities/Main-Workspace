import { skinHeadUrl } from "@/common/mc-utils";
import { playerPath } from "@/common/routes";
import { cn } from "@/common/utils";
import SimpleLink from "@/components/simple-link";
import Card from "@/components/ui/card";
import type { PlayerListEntry, PlayerListSort } from "mcutils-js-api";
import Image from "next/image";
import type { ReactNode } from "react";
import { PLAYER_LIST_SORT_OPTIONS } from "./player-list-sort-options";

const numberFormat = new Intl.NumberFormat("en-US");

const PODIUM_RANK_STYLES: Record<number, string> = {
  1: "text-highlight-foreground bg-highlight-surface border-highlight-border",
  2: "text-text-secondary bg-control-active border-border-strong",
  3: "text-warning-foreground bg-warning-surface border-warning-border",
};

/**
 * Ranked table of players for one sort inside a single rounded panel: a column header
 * row, one row per player and a footer slot for pagination. The top three ranks get gold, silver
 * and bronze badges.
 */
export function PlayerList({
  entries,
  sort,
  footer,
}: {
  entries: PlayerListEntry[];
  sort: PlayerListSort;
  footer?: ReactNode;
}) {
  const { label } = PLAYER_LIST_SORT_OPTIONS[sort];

  return (
    <Card className="w-full overflow-hidden p-0">
      <div className="bg-muted/40 border-border text-muted-foreground flex items-center gap-3 border-b px-3 py-2.5 text-[11px] font-semibold tracking-wider uppercase sm:gap-4 sm:px-5">
        <span className="w-10 shrink-0 text-center">Rank</span>
        <span className="min-w-0 flex-1">Player</span>
        <span className="shrink-0 text-right">{label}</span>
      </div>

      <ol className="divide-border/60 divide-y">
        {entries.map(entry => {
          const podiumStyle = PODIUM_RANK_STYLES[entry.rank];
          const profileHref = playerPath(entry.player.uniqueId);

          return (
            <li
              key={entry.player.uniqueId}
              className="hover:bg-control-hover/60 flex items-center gap-3 px-3 py-2.5 transition-colors duration-[120ms] sm:gap-4 sm:px-5"
            >
              <span className="flex w-10 shrink-0 justify-center">
                <span
                  className={cn(
                    "inline-flex h-7 min-w-8 items-center justify-center rounded-sm border border-transparent px-1.5 font-mono text-sm font-semibold tabular-nums",
                    podiumStyle ?? "text-muted-foreground font-medium"
                  )}
                >
                  {entry.rank}
                </span>
              </span>

              <SimpleLink href={profileHref} className="flex min-w-0 flex-1 items-center gap-3">
                <Image
                  unoptimized
                  src={skinHeadUrl(entry.player.uniqueId, 80)}
                  alt=""
                  width={40}
                  height={40}
                  className="bg-muted/40 size-9 shrink-0 rounded-sm sm:size-10"
                />
                <span className="text-foreground min-w-0 truncate text-sm font-semibold hover:underline sm:text-[15px]">
                  {entry.player.username}
                </span>
              </SimpleLink>

              <span className="text-primary-hover shrink-0 text-right font-mono text-sm font-bold tabular-nums sm:text-base">
                {numberFormat.format(entry.value)}
              </span>
            </li>
          );
        })}
      </ol>

      {footer ? <div className="border-border bg-muted/20 border-t px-3 py-3">{footer}</div> : null}
    </Card>
  );
}
