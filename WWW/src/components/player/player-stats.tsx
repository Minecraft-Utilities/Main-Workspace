import { formatDate } from "@/common/time-utils";
import { formatNumberWithCommas } from "@/common/utils";
import EntityStats from "@/components/entity/entity-stats";
import type { FullPlayer } from "mcutils-js-api";

export interface PlayerStatsProps {
  player: FullPlayer;
}

/** Headline numbers recorded for the player, as one slim strip above the username history. */
export default function PlayerStats({ player }: PlayerStatsProps) {
  return (
    <EntityStats
      stats={[
        { label: "First seen", value: formatDate(new Date(player.firstSeen), "Do MMMM, YYYY") },
        { label: "Skins", value: formatNumberWithCommas(player.skinHistory?.length ?? 0) },
        { label: "Capes", value: formatNumberWithCommas(player.capeHistory?.length ?? 0) },
        { label: "Submitted UUIDs", value: formatNumberWithCommas(player.submittedUuids) },
      ]}
    />
  );
}
