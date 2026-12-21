"use client";
import { imageUrl } from "mcutils-js-api";

import { skinPath } from "@/common/routes";
import { Panel } from "@/components/ui/panel";
import type { FullPlayer } from "mcutils-js-api";
import Image from "next/image";
import Link from "next/link";
import FirstSeenTooltip, { sortByFirstSeenDescending } from "../first-seen-tooltip";

/** Tiles shown before the rest is left to the dedicated skins page. */
const VISIBLE_SKINS = 20;

export interface PlayerSkinsProps {
  player: FullPlayer;
}

export default function PlayerSkins({ player }: PlayerSkinsProps) {
  const skins = sortByFirstSeenDescending(player.skinHistory ?? []);

  if (skins.length === 0) {
    return (
      <Panel title="Skin history" count={0}>
        <p className="text-muted-foreground text-sm">No skin history recorded yet.</p>
      </Panel>
    );
  }

  return (
    <Panel title="Skin history" count={skins.length}>
      <div className="grid grid-cols-[repeat(auto-fill,minmax(3rem,1fr))] gap-2 lg:grid-cols-5">
        {skins.slice(0, VISIBLE_SKINS).map(skin => {
          const skinLabel = skin.model === "SLIM" ? "Slim skin" : "Classic skin";

          return (
            <FirstSeenTooltip key={skin.textureId} title={skinLabel} firstSeen={skin.firstSeen}>
              <Link
                href={skinPath(skin.id)}
                aria-label={`View ${skinLabel}`}
                className="bg-stage border-border hover:border-border-strong focus-visible:ring-ring block aspect-square w-full max-w-14 overflow-hidden rounded-md border-2 transition-colors focus-visible:ring-2 focus-visible:outline-none"
              >
                <Image
                  unoptimized
                  src={imageUrl(skin.parts.FACE, { size: 96 })}
                  alt={`${player.username}'s ${skinLabel}`}
                  width={48}
                  height={48}
                  className="pixelated size-full object-cover"
                />
              </Link>
            </FirstSeenTooltip>
          );
        })}
      </div>
      <Link
        href={`/player/${player.uniqueId}/skins`}
        className="text-muted-foreground hover:text-foreground focus-visible:outline-ring w-fit rounded-sm text-xs font-medium transition-colors focus-visible:outline-2 focus-visible:outline-offset-2"
      >
        {skins.length > VISIBLE_SKINS ? `View all ${skins.length} skins →` : "View all skins →"}
      </Link>
    </Panel>
  );
}
