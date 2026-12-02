"use client";
import { imageUrl } from "mcutils-js-api";

import type { FullPlayer } from "mcutils-js-api";
import Image from "next/image";
import Link from "next/link";
import SimpleTooltip from "../simple-tooltip";
import TimeAgo from "../time-ago";
import PlayerSection from "./player-section";

export interface PlayerCapesProps {
  player: FullPlayer;
}

export const CAPE_ASPECT_RATIO = 480 / 768;

export default function PlayerCapes({ player }: PlayerCapesProps) {
  const capes = [...(player.capeHistory ?? [])].sort(
    (a, b) => new Date(b.firstSeen).getTime() - new Date(a.firstSeen).getTime()
  );

  if (capes.length === 0) {
    return (
      <PlayerSection title="Minecraft capes" count={0}>
        <p className="text-muted-foreground text-sm">No capes recorded yet.</p>
      </PlayerSection>
    );
  }

  return (
    <PlayerSection title="Minecraft capes" count={capes.length}>
      <div className="grid grid-cols-6 gap-2">
        {capes.map(cape => {
          const capeLabel = cape.name ? `${cape.name} Cape` : "Unknown Cape";

          return (
            <SimpleTooltip
              key={cape.textureId}
              display={
                <div className="flex flex-col gap-2">
                  <p className="text-sm font-medium">{capeLabel}</p>
                  <div className="flex items-center justify-between gap-4 text-xs">
                    <span className="text-muted-foreground">First Seen</span>
                    <span className="font-medium">
                      <TimeAgo date={new Date(cape.firstSeen)} />
                    </span>
                  </div>
                </div>
              }
            >
              <Link
                href={`/cape/${cape.id}`}
                aria-label={`View ${capeLabel}`}
                className="bg-stage border-border hover:border-border-strong focus-visible:ring-ring block overflow-hidden rounded-md border-2 transition-colors focus-visible:ring-2 focus-visible:outline-none"
              >
                <Image
                  src={imageUrl(cape.parts.FRONT, { size: 128 })}
                  alt={`${player.username}'s ${capeLabel}`}
                  width={64 * CAPE_ASPECT_RATIO}
                  height={64}
                  className="pixelated aspect-[480/768] h-auto w-full object-cover"
                />
              </Link>
            </SimpleTooltip>
          );
        })}
      </div>
    </PlayerSection>
  );
}
