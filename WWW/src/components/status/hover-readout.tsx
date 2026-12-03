import { cn } from "@/common/utils";
import type { CSSProperties, ReactNode } from "react";

/**
 * Floating label above the hovered cell of a strip of `count` equal-width cells. Near the edges
 * it anchors to the cell's outer side instead of centering, so it never spills out of the row.
 */
export function HoverReadout({
  index,
  count,
  children,
  className,
}: {
  index: number;
  count: number;
  children: ReactNode;
  className?: string;
}) {
  const center = (index + 0.5) / count;
  let style: CSSProperties;
  let alignClass: string;
  if (center < 0.2) {
    style = { left: `${(index / count) * 100}%` };
    alignClass = "";
  } else if (center > 0.8) {
    style = { right: `${(1 - (index + 1) / count) * 100}%` };
    alignClass = "";
  } else {
    style = { left: `${center * 100}%` };
    alignClass = "-translate-x-1/2";
  }

  return (
    <span
      style={style}
      className={cn(
        "bg-popover border-border-strong text-popover-foreground pointer-events-none absolute bottom-full z-30 mb-2 flex flex-col gap-0.5 rounded-md border px-2.5 py-1.5 text-left text-xs leading-4 font-normal whitespace-nowrap shadow-lg",
        alignClass,
        className
      )}
    >
      {children}
    </span>
  );
}

/**
 * Thin footer under a strip: left and right labels with an optional centered one, joined by
 * hairlines in the classic status page style.
 */
export function StripFooter({
  start,
  middle,
  end,
}: {
  start: ReactNode;
  middle?: ReactNode;
  end: ReactNode;
}) {
  return (
    <span className="text-text-faint flex items-center gap-3 text-xs leading-4">
      <span className="shrink-0">{start}</span>
      <span className="bg-border h-px min-w-4 flex-1" aria-hidden />
      {middle == null ? null : (
        <>
          <span className="shrink-0">{middle}</span>
          <span className="bg-border h-px min-w-4 flex-1" aria-hidden />
        </>
      )}
      <span className="shrink-0">{end}</span>
    </span>
  );
}
