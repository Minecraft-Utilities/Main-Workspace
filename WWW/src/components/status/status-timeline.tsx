"use client";

import { formatDate } from "@/common/time-utils";
import { cn } from "@/common/utils";
import { cellIndexFromPointer, HoverReadout } from "./hover-readout";
import {
  formatLatency,
  HISTORY_DAYS,
  statusFillClass,
  statusLabel,
  statusTextClass,
  TIME_ZONE_LABEL,
  type HourSlot,
} from "./status-utils";

/**
 * Hourly status strip for the last 30 days. Hours the API did not report stay transparent, so
 * they read as gaps against the muted track. The hovered hour is shared with the ping chart.
 */
export function StatusTimeline({
  hours,
  hovered,
  onHover,
}: {
  hours: HourSlot[];
  hovered: number | null;
  onHover: (index: number | null) => void;
}) {
  const hoveredHour = hovered == null ? null : hours[hovered];

  return (
    <div className="relative">
      <div
        className="bg-muted/40 relative h-6 w-full overflow-hidden rounded-sm"
        role="img"
        aria-label={`Hourly status for the last ${HISTORY_DAYS} days`}
        onPointerMove={event => {
          onHover(cellIndexFromPointer(event, hours.length));
        }}
        onPointerLeave={() => {
          onHover(null);
        }}
      >
        {hours.map((hour, index) =>
          hour.point ? (
            <span
              key={hour.time}
              className={cn("absolute inset-y-0 min-w-[3px]", statusFillClass(hour.point.status))}
              style={{ left: `${(index / hours.length) * 100}%`, width: `${100 / hours.length}%` }}
              aria-hidden
            />
          ) : null
        )}
        {hovered == null ? null : (
          <span
            className="bg-foreground pointer-events-none absolute inset-y-0 w-0.5 -translate-x-1/2"
            style={{ left: `${((hovered + 0.5) / hours.length) * 100}%` }}
            aria-hidden
          />
        )}
      </div>
      {hoveredHour == null || hovered == null ? null : (
        <HoverReadout index={hovered} count={hours.length}>
          <span className="text-foreground font-medium">
            {formatDate(new Date(hoveredHour.time), "DD MMMM YYYY HH:mm")} {TIME_ZONE_LABEL}
          </span>
          <span className="flex items-center gap-1.5">
            <span
              className={cn("size-1.5 rounded-full", statusFillClass(hoveredHour.point?.status))}
              aria-hidden
            />
            <span className={statusTextClass(hoveredHour.point?.status)}>
              {statusLabel(hoveredHour.point?.status)}
            </span>
            {hoveredHour.point?.pingMs == null ? null : (
              <span className="text-muted-foreground tabular-nums">
                · {formatLatency(hoveredHour.point.pingMs)}
              </span>
            )}
          </span>
        </HoverReadout>
      )}
    </div>
  );
}
