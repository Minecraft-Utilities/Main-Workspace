"use client";

import { formatDate } from "@/common/time-utils";
import { cn } from "@/common/utils";
import type { StatusDay } from "mcutils-js-api";
import { useState } from "react";
import { HoverReadout } from "./hover-readout";
import {
  cellIndexFromPointer,
  formatUptime,
  statusFillClass,
  statusLabel,
  statusTextClass,
} from "./status-utils";

/**
 * One bar per UTC day, oldest first, tinted by the day's worst status. Hovering reveals the
 * day's date, status and uptime.
 */
export function StatusDayBars({ days }: { days: StatusDay[] }) {
  const [hovered, setHovered] = useState<number | null>(null);

  if (days.length === 0) {
    return (
      <span className="bg-muted/50 block h-8 w-full rounded-sm" aria-label="No daily history recorded" />
    );
  }

  const hoveredDay = hovered == null ? null : days[hovered];

  return (
    <span className="relative block">
      <span
        className="flex h-8 items-stretch gap-[3px] sm:gap-1"
        role="img"
        aria-label={`Daily status for the last ${days.length} days`}
        onPointerMove={event => {
          setHovered(cellIndexFromPointer(event, days.length));
        }}
        onPointerLeave={() => {
          setHovered(null);
        }}
      >
        {days.map((day, index) => (
          <span
            key={day.date}
            className={cn(
              "min-w-0 flex-1 rounded-[2px] transition-[opacity,filter] duration-100",
              statusFillClass(day.status),
              hovered != null && (index === hovered ? "brightness-125" : "opacity-60")
            )}
          />
        ))}
      </span>
      {hoveredDay == null || hovered == null ? null : (
        <HoverReadout index={hovered} count={days.length}>
          <span className="text-foreground font-medium">
            {formatDate(new Date(hoveredDay.date), "Do MM, YYYY")}
          </span>
          <span className="flex items-center gap-1.5">
            <span className={cn("size-1.5 rounded-full", statusFillClass(hoveredDay.status))} aria-hidden />
            <span className={statusTextClass(hoveredDay.status)}>{statusLabel(hoveredDay.status)}</span>
            {hoveredDay.uptimePercent == null ? null : (
              <span className="text-muted-foreground">· {formatUptime(hoveredDay.uptimePercent)} uptime</span>
            )}
          </span>
        </HoverReadout>
      )}
    </span>
  );
}
