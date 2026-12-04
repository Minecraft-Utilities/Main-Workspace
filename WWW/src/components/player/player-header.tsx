import { cn } from "@/common/utils";
import { Breadcrumbs, type BreadcrumbsItem } from "@/components/breadcrumbs";
import type { ReactNode } from "react";
import PlayerHeroArt from "./player-hero-art";

export interface PlayerHeaderField {
  label: string;
  value: ReactNode;
}

export interface PlayerHeaderProps {
  username: string;
  breadcrumbs: BreadcrumbsItem[];
  fields: PlayerHeaderField[];
  /** Renders the skin render beside the name. Requires the selected skin and cape providers above the header. */
  showArt: boolean;
  badge?: ReactNode;
}

/**
 * Profile banner. The skin render is taller than the banner so it overhangs into the content below;
 * the container reserves that overhang as bottom margin.
 * On lg the art column matches the 20rem sidebar width so the skin sits centered above the sidebar cards.
 */
export default function PlayerHeader({ username, breadcrumbs, fields, showArt, badge }: PlayerHeaderProps) {
  return (
    <header className={cn("relative mb-8 w-full", showArt && "sm:mb-32")}>
      <Breadcrumbs items={breadcrumbs} />

      <div className="relative flex w-full flex-col items-center gap-5 pt-4 pb-8 text-center sm:h-64 sm:flex-row sm:gap-8 sm:py-0 sm:text-left">
        {showArt ? (
          <div className="relative h-72 w-full shrink-0 sm:h-[calc(100%+7rem)] sm:w-48 sm:self-start md:w-56 lg:w-80">
            <div className="absolute inset-x-0 top-0 bottom-0 flex justify-center sm:top-14">
              <PlayerHeroArt username={username} />
            </div>
          </div>
        ) : null}

        <div className="flex min-w-0 max-w-full flex-1 flex-col items-center gap-4 sm:items-stretch sm:gap-3">
          <div className="flex min-w-0 max-w-full flex-col items-center gap-2 sm:items-start">
            <h1 className="text-foreground max-w-full text-4xl leading-tight font-[700] tracking-[-0.03em] break-words sm:text-6xl">
              {username}
            </h1>
            {badge}
          </div>

          <dl className="flex max-w-full flex-wrap items-end justify-center gap-x-8 gap-y-3 sm:justify-start">
            {fields.map((field) => (
              <div key={field.label} className="flex min-w-0 max-w-full flex-col items-center gap-0.5 sm:items-start">
                <dt className="text-primary font-mono text-[11px] font-medium tracking-[0.1em] uppercase">
                  {field.label}
                </dt>
                <dd className="text-foreground min-w-0 text-base font-semibold tabular-nums">{field.value}</dd>
              </div>
            ))}
          </dl>
        </div>
      </div>
    </header>
  );
}
