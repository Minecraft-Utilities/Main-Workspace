"use client";
import { imageUrl } from "mcutils-js-api";

import type { FullPlayer } from "mcutils-js-api";
import Image from "next/image";
import Link from "next/link";
import SimpleTooltip from "../../simple-tooltip";
import TimeAgo from "../../time-ago";
import PlayerSection from "../player-section";

/** Tiles shown before the rest is left to the dedicated skins page. */
const VISIBLE_SKINS = 20;

export interface PlayerSkinsProps {
  player: FullPlayer;
}

export default function PlayerSkins({ player }: PlayerSkinsProps) {
  const skins = [...(player.skinHistory ?? [])].sort(
    (a, b) => new Date(b.firstSeen).getTime() - new Date(a.firstSeen).getTime()
  );

  if (skins.length === 0) {
    return (
      <PlayerSection title="Skin history" count={0}>
        <p className="text-muted-foreground text-sm">No skin history recorded yet.</p>
      </PlayerSection>
    );
  }

  return (
    <PlayerSection title="Skin history" count={skins.length}>
      <div className="grid grid-cols-[repeat(auto-fill,minmax(3rem,1fr))] gap-2 lg:grid-cols-5">
        {skins.slice(0, VISIBLE_SKINS).map(skin => {
          const skinLabel = skin.model === "SLIM" ? "Slim skin" : "Classic skin";

          return (
            <SimpleTooltip
              key={skin.textureId}
              display={
                <div className="flex flex-col gap-2">
                  <p className="text-sm font-medium">{skinLabel}</p>
                  <div className="flex items-center justify-between gap-4 text-xs">
                    <span className="text-muted-foreground">First Seen</span>
                    <span className="font-medium">
                      <TimeAgo date={new Date(skin.firstSeen)} />
                    </span>
                  </div>
                </div>
              }
            >
              <Link
                href={`/skin/${skin.id}`}
                aria-label={`View ${skinLabel}`}
                className="bg-stage border-border hover:border-border-strong focus-visible:ring-ring block aspect-square w-full max-w-14 overflow-hidden rounded-md border-2 transition-colors focus-visible:ring-2 focus-visible:outline-none"
              >
                <Image
                  src={imageUrl(skin.parts.FACE, { size: 96 })}
                  alt={`${player.username}'s ${skinLabel}`}
                  width={48}
                  height={48}
                  className="pixelated size-full object-cover"
                />
              </Link>
            </SimpleTooltip>
          );
        })}
      </div>
      <Link
        href={`/player/${player.uniqueId}/skins`}
        className="text-muted-foreground hover:text-foreground focus-visible:outline-ring w-fit rounded-sm text-xs font-medium transition-colors focus-visible:outline-2 focus-visible:outline-offset-2"
      >
        {skins.length > VISIBLE_SKINS ? `View all ${skins.length} skins →` : "View all skins →"}
      </Link>
    </PlayerSection>
  );
}
