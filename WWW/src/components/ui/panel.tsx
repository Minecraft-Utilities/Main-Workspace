import { cn } from "@/common/utils";
import type { ReactNode } from "react";

export interface PanelProps {
  title: string;
  /** Muted number shown after the title, e.g. the number of items in the panel. */
  count?: number;
  /** Controls aligned to the right of the title. */
  actions?: ReactNode;
  children: ReactNode;
  className?: string;
  /** Lets tables, banners and previews run to the panel edge instead of sitting in the body padding. */
  flush?: boolean;
}

/**
 * Standard content card used by entity pages. It keeps the section label, optional count and
 * actions aligned across the player, server and IP pages, and `flush` removes the body padding
 * for tables and full-bleed art.
 */
export function Panel({ title, count, actions, children, className, flush = false }: PanelProps) {
  return (
    <section
      className={cn(
        "bg-card border-border shadow-surface flex min-w-0 flex-col rounded-lg border",
        flush ? "gap-0" : "gap-4 p-4",
        className
      )}
    >
      <div className={cn("flex items-center justify-between gap-2", flush && "p-4")}>
        <h2 className="text-muted-foreground font-mono text-xs font-medium tracking-[0.12em] uppercase">
          {title}
          {count === undefined ? null : <span className="text-muted-foreground/60 ml-2">({count})</span>}
        </h2>
        {actions}
      </div>
      {children}
    </section>
  );
}
