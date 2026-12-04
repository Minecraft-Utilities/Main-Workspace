import type { LucideIcon } from "lucide-react";
import { ActivityIcon, AtSignIcon, GlobeIcon, ScanFaceIcon, ShirtIcon, TrophyIcon } from "lucide-react";

export interface ToolLink {
  name: string;
  description: string;
  href: string;
  icon: LucideIcon;
}

export const TOOLS = {
  skins: { name: "Skins", description: "Trending and latest skins.", href: "/skins", icon: ScanFaceIcon },
  capes: { name: "Capes", description: "Every cape and who owns it.", href: "/capes", icon: ShirtIcon },
  names: { name: "Names", description: "Live username changes.", href: "/names", icon: AtSignIcon },
  players: {
    name: "Players",
    description: "Top players by views and name changes.",
    href: "/players",
    icon: TrophyIcon,
  },
  ip: { name: "IP lookup", description: "Location and network details.", href: "/ip", icon: GlobeIcon },
  status: { name: "Status", description: "Mojang service status.", href: "/status", icon: ActivityIcon },
} satisfies Record<string, ToolLink>;

/** Every tool in navigation order. */
export const TOOL_LINKS: ToolLink[] = Object.values(TOOLS);

export const RESOURCE_LINKS = [
  { name: "Source Code", href: "https://github.com/Minecraft-Utilities" },
  { name: "Documentation", href: "https://mc.fascinated.cc/api/swagger-ui/index.html" },
  { name: "Server Registry", href: "https://github.com/Minecraft-Utilities/ServerRegistry" },
];
