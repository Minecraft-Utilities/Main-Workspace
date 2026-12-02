import type { FullPlayer } from "mcutils-js-api";
import PlayerSection from "./player-section";

export interface PlayerLocatorColorProps {
  player: FullPlayer;
}

/** Hue (0-360) of a `#rrggbb` colour. */
function hueOf(hex: string): number {
  const red = parseInt(hex.slice(1, 3), 16) / 255;
  const green = parseInt(hex.slice(3, 5), 16) / 255;
  const blue = parseInt(hex.slice(5, 7), 16) / 255;
  const max = Math.max(red, green, blue);
  const delta = max - Math.min(red, green, blue);

  if (delta === 0) {
    return 0;
  }
  if (max === red) {
    return (((green - blue) / delta + 6) % 6) * 60;
  }
  return max === green ? ((blue - red) / delta + 2) * 60 : ((red - green) / delta + 4) * 60;
}

export default function PlayerLocatorColor({ player }: PlayerLocatorColorProps) {
  const color = player.locatorBarColor;

  if (!color || !/^#[0-9a-f]{6}$/i.test(color)) {
    return null;
  }

  return (
    <PlayerSection title="Locator bar color">
      <div className="relative flex h-4 items-center">
        <div className="h-1.5 w-full rounded-full bg-[linear-gradient(to_right,#f44,#fa4,#ee4,#4e4,#4ee,#44f,#e4e,#f44)] opacity-60" />
        <span
          className="border-foreground absolute top-1/2 size-4 -translate-x-1/2 -translate-y-1/2 rounded-sm border-2"
          style={{ left: `${(hueOf(color) / 360) * 100}%`, backgroundColor: color }}
        />
      </div>
      <span
        className="w-fit rounded-sm px-2 py-1 font-mono text-xs font-semibold text-black"
        style={{ backgroundColor: color }}
      >
        {color.toUpperCase()}
      </span>
    </PlayerSection>
  );
}
