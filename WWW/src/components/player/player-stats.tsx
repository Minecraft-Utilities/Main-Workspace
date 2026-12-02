import { formatDate } from "@/common/time-utils";
import { formatNumberWithCommas } from "@/common/utils";
import type { FullPlayer } from "mcutils-js-api";

export interface PlayerStatsProps {
  player: FullPlayer;
}

/** Headline numbers recorded for the player, as one slim strip under the username history. */
export default function PlayerStats({ player }: PlayerStatsProps) {
  const items = [
    {
      label: "First seen",
      value: formatDate(new Date(player.firstSeen), "Do MMMM, YYYY"),
      divider: "",
    },
    {
      label: "Skins",
      value: formatNumberWithCommas(player.skinHistory?.length ?? 0),
      // Second mobile column, so it takes the divider on both layouts.
      divider: "border-l",
    },
    {
      label: "Capes",
      value: formatNumberWithCommas(player.capeHistory?.length ?? 0),
      // First mobile column, second from sm up, so it only leads a row above the sm breakpoint.
      divider: "sm:border-l",
    },
    {
      label: "Submitted UUIDs",
      value: formatNumberWithCommas(player.submittedUuids),
      // Always a trailing column (second on mobile, fourth from sm up), so the divider is unconditional.
      divider: "border-l",
    },
  ];

  return (
    <div className="bg-card border-border shadow-surface overflow-hidden rounded-lg border">
      <dl className="grid grid-cols-2 sm:grid-cols-4">
        {items.map(item => (
          <div
            key={item.label}
            className={`border-border flex min-w-0 flex-col gap-0.5 px-4 py-3 ${item.divider}`}
          >
            <dt className="text-muted-foreground font-mono text-[10px] leading-4 font-medium tracking-[0.12em] uppercase">
              {item.label}
            </dt>
            <dd className="text-foreground text-sm leading-5 font-semibold tabular-nums">{item.value}</dd>
          </div>
        ))}
      </dl>
    </div>
  );
}
