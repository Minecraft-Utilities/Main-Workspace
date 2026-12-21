"use client";

import { skinPartUrl } from "@/common/skin";
import { useSelectedSkin } from "@/components/provider/selected-skin-provider";
import Image from "next/image";

export interface PlayerHeroArtProps {
  username: string;
}

/** Bust render of the selected skin; it is positioned by the hero so it can overflow the banner. */
export default function PlayerHeroArt({ username }: PlayerHeroArtProps) {
  const { selectedSkin, hoveredSkin } = useSelectedSkin();
  const skin = hoveredSkin ?? selectedSkin;

  return (
    <Image
      unoptimized
      src={skinPartUrl(skin.parts.BUST_ISO, undefined, 640)}
      alt={`${username}'s skin`}
      width={320}
      height={320}
      priority
      style={{ width: "auto" }}
      className="pixelated h-full max-w-none object-contain object-bottom drop-shadow-[0_8px_16px_rgba(0,0,0,0.45)]"
    />
  );
}
