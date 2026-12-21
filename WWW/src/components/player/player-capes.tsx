"use client";
import { imageUrl } from "mcutils-js-api";

import { UNKNOWN_CAPE_LABEL } from "@/common/mc-utils";
import { Panel } from "@/components/ui/panel";
import type { FullPlayer } from "mcutils-js-api";
import Image from "next/image";
import Link from "next/link";
import FirstSeenTooltip, { sortByFirstSeenDescending } from "./first-seen-tooltip";

export interface PlayerCapesProps {
  player: FullPlayer;
}

const CAPE_ASPECT_RATIO = 480 / 768;

export default function PlayerCapes({ player }: PlayerCapesProps) {
  const capes = sortByFirstSeenDescending(player.capeHistory ?? []);

  if (capes.length === 0) {
    return (
      <Panel title="Minecraft capes" count={0}>
        <p className="text-muted-foreground text-sm">No capes recorded yet.</p>
      </Panel>
    );
  }

  return (
    <Panel title="Minecraft capes" count={capes.length}>
      <div className="grid grid-cols-6 gap-2">
        {capes.map(cape => {
          const capeLabel = cape.name ? `${cape.name} Cape` : UNKNOWN_CAPE_LABEL;

          return (
            <FirstSeenTooltip key={cape.textureId} title={capeLabel} firstSeen={cape.firstSeen}>
              <Link
                href={`/cape/${cape.id}`}
                aria-label={`View ${capeLabel}`}
                className="bg-stage border-border hover:border-border-strong focus-visible:ring-ring block overflow-hidden rounded-md border-2 transition-colors focus-visible:ring-2 focus-visible:outline-none"
              >
                <Image
                  unoptimized
                  src={imageUrl(cape.parts.FRONT, { size: 128 })}
                  alt={`${player.username}'s ${capeLabel}`}
                  width={64 * CAPE_ASPECT_RATIO}
                  height={64}
                  className="pixelated h-auto w-full object-cover"
                  style={{ aspectRatio: CAPE_ASPECT_RATIO }}
                />
              </Link>
            </FirstSeenTooltip>
          );
        })}
      </div>
    </Panel>
  );
}
