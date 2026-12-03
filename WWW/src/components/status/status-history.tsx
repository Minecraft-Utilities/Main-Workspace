"use client";

import { mcUtilsLiveApi } from "@/common/mc-utils";
import { StateBlock } from "@/components/ui/state-block";
import { useQuery } from "@tanstack/react-query";
import { useState, type ReactNode } from "react";
import { StripFooter } from "./hover-readout";
import { PingChart } from "./ping-chart";
import { StatusTimeline } from "./status-timeline";
import { buildHourSlots, formatLatency, HISTORY_DAYS, historyWindowEnd } from "./status-utils";

function PanelShell({ children, busy = false }: { children: ReactNode; busy?: boolean }) {
  return (
    <div
      className="border-border bg-background/40 flex flex-col gap-4 border-t px-4 pt-4 pb-3.5 sm:px-5"
      aria-busy={busy || undefined}
    >
      {children}
    </div>
  );
}

function Stat({ label, value, mono = false }: { label: string; value: string; mono?: boolean }) {
  return (
    <div className="flex items-baseline gap-1.5">
      <dt className="text-text-faint">{label}</dt>
      <dd className={mono ? "text-text-secondary font-mono" : "text-foreground font-medium tabular-nums"}>
        {value}
      </dd>
    </div>
  );
}

/**
 * Loads and renders the last 30 days of a service's hourly history once its row is expanded.
 */
export function StatusHistory({ id, host, updatedAt }: { id: string; host: string; updatedAt: string }) {
  const [hovered, setHovered] = useState<number | null>(null);
  const { data, error, isPending } = useQuery({
    queryKey: ["statusHistory", id],
    queryFn: async () => {
      const result = await mcUtilsLiveApi.status().history(id);
      if (result.error) {
        throw result.error;
      }
      return result.data;
    },
  });

  if (isPending) {
    return (
      <PanelShell busy>
        <span className="sr-only" aria-live="polite">
          Loading history...
        </span>
        <div className="bg-muted h-4 w-64 max-w-full animate-pulse rounded-sm" />
        <div className="bg-muted h-6 w-full animate-pulse rounded-sm" />
        <div className="bg-muted h-24 w-full animate-pulse rounded-sm" />
      </PanelShell>
    );
  }

  if (error || !data || data.points.length === 0) {
    return (
      <PanelShell>
        <StateBlock
          variant={error ? "error" : "empty"}
          title={error ? "History unavailable" : "No history yet"}
          description={
            error
              ? "The service history could not be loaded. Try again in a moment."
              : "Hourly checks for this service will appear here once they have been recorded."
          }
          className="border-0 bg-transparent px-0 py-2 shadow-none"
        />
      </PanelShell>
    );
  }

  const hours = buildHourSlots(data.points, historyWindowEnd(updatedAt, data.points));
  const pings = data.points.flatMap(point => (point.pingMs == null ? [] : [point.pingMs]));
  const hasPings = pings.length > 0;
  const minPing = hasPings ? Math.min(...pings) : null;
  const maxPing = hasPings ? Math.max(...pings) : null;
  const averagePing = hasPings ? pings.reduce((total, value) => total + value, 0) / pings.length : null;

  return (
    <PanelShell>
      <dl className="flex flex-wrap items-baseline gap-x-5 gap-y-1 text-xs">
        <Stat label="Host" value={host} mono />
        <Stat label="Min" value={formatLatency(minPing)} />
        <Stat label="Avg" value={formatLatency(averagePing)} />
        <Stat label="Max" value={formatLatency(maxPing)} />
      </dl>
      <StatusTimeline hours={hours} hovered={hovered} onHover={setHovered} />
      <PingChart hours={hours} maxPing={maxPing} hovered={hovered} onHover={setHovered} />
      {maxPing == null ? (
        <p className="text-muted-foreground text-xs">The service did not answer during this period.</p>
      ) : null}
      <StripFooter start={`${HISTORY_DAYS} days ago`} end="Now" />
    </PanelShell>
  );
}
