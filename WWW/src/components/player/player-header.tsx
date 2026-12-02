import { formatNumberWithCommas } from "@/common/utils";
import { Breadcrumbs } from "@/components/breadcrumbs";
import { IdChip } from "@/components/ui/id-chip";
import type { FullPlayer } from "mcutils-js-api";
import PlayerHeroArt from "./player-hero-art";

export interface PlayerHeaderProps {
  player: FullPlayer;
}

/**
 * Full-bleed profile banner. The skin render is taller than the banner so it overhangs into the content below;
 * the container reserves that overhang as bottom margin.
 * On lg the art column matches the 20rem sidebar width so the skin sits centered above the sidebar cards.
 */
export default function PlayerHeader({ player }: PlayerHeaderProps) {
  return (
    <header className="relative left-1/2 mb-8 w-screen -translate-x-1/2 sm:mb-32">
      <div className="border-border border-b-primary from-primary/20 via-card to-card absolute inset-0 border-b-2 bg-gradient-to-br" />

      <div className="absolute inset-x-0 top-4 z-10 mx-auto w-full max-w-[1200px] px-4 md:px-6">
        <Breadcrumbs
          items={[{ label: "Home", href: "/" }, { label: "Players", href: "/players" }, { label: player.username }]}
        />
      </div>

      <div className="relative mx-auto flex w-full max-w-[1200px] flex-col items-center gap-5 px-4 pt-16 pb-8 text-center sm:h-64 sm:flex-row sm:gap-8 sm:py-0 sm:text-left md:px-6">
        <div className="relative h-72 w-full shrink-0 sm:h-[calc(100%+7rem)] sm:w-48 sm:self-start md:w-56 lg:w-80">
          <div className="absolute inset-x-0 top-0 bottom-0 flex justify-center sm:top-14">
            <PlayerHeroArt username={player.username} />
          </div>
        </div>

        <div className="flex min-w-0 max-w-full flex-1 flex-col items-center gap-4 sm:items-stretch sm:gap-3">
          <div className="flex min-w-0 max-w-full flex-col gap-1">
            <h1 className="text-foreground max-w-full text-4xl leading-tight font-[700] tracking-[-0.03em] break-words sm:text-6xl">
              {player.username}
            </h1>
          </div>

          <dl className="flex max-w-full flex-wrap items-end justify-center gap-x-8 gap-y-3 sm:justify-start">
            <div className="flex flex-col items-center gap-0.5 sm:items-start">
              <dt className="text-primary font-mono text-[11px] font-medium tracking-[0.1em] uppercase">
                Views
              </dt>
              <dd className="text-foreground text-base font-semibold tabular-nums">
                {formatNumberWithCommas(player.monthlyViews)} / month
              </dd>
            </div>
            <div className="flex min-w-0 max-w-full flex-col items-center gap-0.5 sm:items-start">
              <dt className="text-primary font-mono text-[11px] font-medium tracking-[0.1em] uppercase">
                UUID
              </dt>
              <dd className="min-w-0">
                <IdChip label="UUID" value={player.uniqueId} shortenOnMobile />
              </dd>
            </div>
          </dl>
        </div>
      </div>
    </header>
  );
}
