"use client";

import Background from "@/components/background";
import { usePathname } from "next/navigation";

const BACKGROUNDS_BY_SECTION: Record<string, string> = {
  bedrock: "/media/backgrounds/player.webp",
  cape: "/media/backgrounds/cape.jpg",
  capes: "/media/backgrounds/capes.webp",
  names: "/media/backgrounds/names.webp",
  player: "/media/backgrounds/player.webp",
  players: "/media/backgrounds/player.webp",
  skin: "/media/backgrounds/skin.webp",
  skins: "/media/backgrounds/skins.webp",
};

/**
 * Header backdrop chosen by the first path segment; sections without an entry use the default.
 * Server pages render their own, because their image comes from the server's registry entry.
 */
export default function RouteBackground() {
  const section = usePathname().split("/")[1];

  if (section === "server") {
    return null;
  }

  return <Background url={BACKGROUNDS_BY_SECTION[section]} />;
}
