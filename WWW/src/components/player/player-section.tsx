import { cn } from "@/common/utils";
import type { ReactNode } from "react";

export interface PlayerSectionProps {
  title: string;
  /** Muted number shown after the title, e.g. the number of skins. */
  count?: number;
  /** Controls aligned to the right of the title. */
  actions?: ReactNode;
  children: ReactNode;
  className?: string;
}

/** Profile card with a small mono section label; shared by every block of the player page. */
export default function PlayerSection({ title, count, actions, children, className }: PlayerSectionProps) {
  return (
    <section
      className={cn(
        "bg-card border-border shadow-surface flex min-w-0 flex-col gap-4 rounded-lg border p-4",
        className
      )}
    >
      <div className="flex items-center justify-between gap-2">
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
