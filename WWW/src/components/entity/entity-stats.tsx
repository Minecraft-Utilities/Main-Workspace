import type { ReactNode } from "react";

export interface EntityStat {
  label: string;
  value: ReactNode;
}

export interface EntityStatsProps {
  stats: EntityStat[];
}

/**
 * Headline numbers for an entity, as one slim strip under the header.
 *
 * The grid gaps sit on a border-coloured background and every cell paints its own card background,
 * so the hairlines stay continuous across rows on mobile where two columns wrap; from sm up every stat sits in one row, whatever the count.
 */
export default function EntityStats({ stats }: EntityStatsProps) {
  return (
    <div className="bg-card border-border shadow-surface overflow-hidden rounded-lg border">
      <dl className={"bg-border grid grid-cols-2 gap-px sm:auto-cols-fr sm:grid-flow-col sm:grid-cols-none"}>
        {stats.map(stat => (
          <div
            key={stat.label}
            className="bg-card flex min-w-0 flex-col gap-0.5 px-4 py-3 max-sm:last:odd:col-span-2"
          >
            <dt className="text-muted-foreground font-mono text-[10px] leading-4 font-medium tracking-[0.12em] uppercase">
              {stat.label}
            </dt>
            <dd className="text-foreground truncate text-sm leading-5 font-semibold tabular-nums">
              {stat.value}
            </dd>
          </div>
        ))}
      </dl>
    </div>
  );
}
