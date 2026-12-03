"use client";

import { cn } from "@/common/utils";
import { SquareMinusIcon, SquarePlusIcon } from "lucide-react";
import type { ServiceStatus } from "mcutils-js-api";
import { useId, useState } from "react";
import { StripFooter } from "./hover-readout";
import { StatusDayBars } from "./status-day-bars";
import { StatusHistory } from "./status-history";
import { formatLatency, formatUptime, HISTORY_DAYS, statusLabel, statusTextClass } from "./status-utils";

/**
 * One service in the status list: name, current state and a 30 day strip. The whole row toggles
 * the hourly history, which is fetched on first expand.
 */
export function ServiceRow({ service, updatedAt }: { service: ServiceStatus; updatedAt: string }) {
  const [expanded, setExpanded] = useState(false);
  const panelId = useId();
  const ExpandIcon = expanded ? SquareMinusIcon : SquarePlusIcon;
  const hasData = service.status != null;

  return (
    <li className="group/row">
      <button
        type="button"
        aria-expanded={expanded}
        aria-controls={panelId}
        onClick={() => {
          setExpanded(value => !value);
        }}
        className={cn(
          "hover:bg-muted/30 focus-visible:ring-border-strong flex w-full cursor-pointer flex-col gap-2.5 px-4 pt-4 pb-3.5 text-left transition-colors group-first/row:rounded-t-lg focus-visible:ring-2 focus-visible:outline-none focus-visible:ring-inset sm:px-5",
          !expanded && "group-last/row:rounded-b-lg"
        )}
      >
        <span className="flex items-center justify-between gap-3">
          <span className="flex min-w-0 items-center gap-2">
            <ExpandIcon className="text-text-faint size-3.5 shrink-0" aria-hidden />
            <span className="text-foreground truncate text-sm font-semibold" title={service.host}>
              {service.name}
            </span>
          </span>
          <span className="flex shrink-0 items-center gap-3 text-sm">
            {service.pingMs == null ? null : (
              <span className="text-muted-foreground text-xs tabular-nums">
                {formatLatency(service.pingMs)}
              </span>
            )}
            <span className={cn("font-medium", statusTextClass(service.status))}>
              {statusLabel(service.status)}
            </span>
          </span>
        </span>
        <StatusDayBars days={service.days} />
        <StripFooter
          start={`${HISTORY_DAYS} days ago`}
          middle={
            hasData && service.uptimePercent != null
              ? `${formatUptime(service.uptimePercent)} uptime`
              : "No data"
          }
          end="Today"
        />
      </button>
      <div id={panelId} hidden={!expanded}>
        {expanded ? <StatusHistory id={service.id} host={service.host} updatedAt={updatedAt} /> : null}
      </div>
    </li>
  );
}
