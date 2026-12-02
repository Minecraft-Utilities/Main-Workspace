"use client";

import { skinPartUrl } from "@/common/skin";
import { useSelectedCape } from "@/components/provider/selected-cape-provider";
import { useSelectedSkin } from "@/components/provider/selected-skin-provider";
import Image from "next/image";

export interface PlayerHeroArtProps {
  username: string;
}

/** Full-body render of the selected skin and cape; it is positioned by the hero so it can overflow the banner. */
export default function PlayerHeroArt({ username }: PlayerHeroArtProps) {
  const { selectedSkin, hoveredSkin } = useSelectedSkin();
  const { selectedCape, hoveredCape } = useSelectedCape();
  const skin = hoveredSkin ?? selectedSkin;
  const cape = hoveredCape ?? selectedCape;

  return (
    <Image
      src={skinPartUrl(skin.parts.FULLBODY_ISO_FRONT, cape?.id, 640)}
      alt={`${username}'s full body skin`}
      width={320}
      height={320}
      priority
      style={{ width: "auto" }}
      className="pixelated h-full max-w-none object-contain object-bottom drop-shadow-[0_8px_16px_rgba(0,0,0,0.45)]"
    />
  );
}
