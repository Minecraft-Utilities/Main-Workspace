"use client";

import { cn } from "@/common/utils";
import { useId } from "react";
import { cellIndexFromPointer } from "./hover-readout";
import type { HourSlot } from "./status-utils";

const VIEW_HEIGHT = 100;
const TOP_PADDING = 8;
const DEFAULT_SCALE_MAX = 100;

function niceScaleMax(maxPing: number | null): number {
  if (maxPing == null || maxPing <= 0) {
    return DEFAULT_SCALE_MAX;
  }
  const magnitude = 10 ** Math.floor(Math.log10(maxPing));
  const step = [1, 2, 2.5, 5].find(candidate => candidate * magnitude >= maxPing) ?? 10;
  return step * magnitude;
}

/**
 * Hourly ping area chart on a zero-based scale, broken into segments wherever the service gave
 * no answer. The hovered hour is shared with the status strip, which shows the readout.
 */
export function PingChart({
  hours,
  maxPing,
  hovered,
  onHover,
}: {
  hours: HourSlot[];
  maxPing: number | null;
  hovered: number | null;
  onHover: (index: number | null) => void;
}) {
  const gradientId = useId();
  const count = hours.length;
  const scaleMax = niceScaleMax(maxPing);
  const tickFractions = [0, 0.5, 1];
  const xFor = (index: number) => index + 0.5;
  const yFor = (pingMs: number) => VIEW_HEIGHT - (pingMs / scaleMax) * (VIEW_HEIGHT - TOP_PADDING);

  const segments: { index: number; pingMs: number }[][] = [];
  let current: { index: number; pingMs: number }[] = [];
  hours.forEach((hour, index) => {
    const pingMs = hour.point?.pingMs;
    if (pingMs == null) {
      if (current.length > 0) {
        segments.push(current);
        current = [];
      }
      return;
    }
    current.push({ index, pingMs });
  });
  if (current.length > 0) {
    segments.push(current);
  }

  const hoveredPing = hovered == null ? null : hours[hovered]?.point?.pingMs;

  return (
    <div className="flex h-24 w-full gap-2">
      <div className="text-text-faint relative w-9 shrink-0 text-[10px] tabular-nums" aria-hidden>
        {tickFractions.map(fraction => (
          <span
            key={fraction}
            className="absolute right-0 -translate-y-1/2 leading-none"
            style={{ top: `${(yFor(scaleMax * fraction) / VIEW_HEIGHT) * 100}%` }}
          >
            {Math.round(scaleMax * fraction)} ms
          </span>
        ))}
      </div>
      <div
        className="border-border bg-muted/20 relative h-full min-w-0 flex-1 rounded-sm border"
        onPointerMove={event => {
          onHover(cellIndexFromPointer(event, count));
        }}
        onPointerLeave={() => {
          onHover(null);
        }}
      >
        {hours.map((hour, index) => {
          const status = hour.point?.status;
          if (status !== "offline" && status !== "degraded") {
            return null;
          }
          return (
            <span
              key={hour.time}
              className={cn(
                "pointer-events-none absolute inset-y-0 min-w-[3px]",
                status === "offline" ? "bg-danger/30" : "bg-warning/30"
              )}
              style={{ left: `${(index / count) * 100}%`, width: `${100 / count}%` }}
              aria-hidden
            />
          );
        })}
        <svg
          viewBox={`0 0 ${count} ${VIEW_HEIGHT}`}
          preserveAspectRatio="none"
          className="absolute inset-0 size-full overflow-visible"
          aria-hidden
        >
          <defs>
            <linearGradient id={gradientId} x1="0" x2="0" y1="0" y2="1">
              <stop offset="0%" className="[stop-color:var(--info)]" stopOpacity={0.35} />
              <stop offset="100%" className="[stop-color:var(--info)]" stopOpacity={0} />
            </linearGradient>
          </defs>
          {[0.5, 1].map(fraction => (
            <line
              key={fraction}
              x1={0}
              x2={count}
              y1={yFor(scaleMax * fraction)}
              y2={yFor(scaleMax * fraction)}
              className="stroke-border"
              strokeDasharray="3 4"
              vectorEffect="non-scaling-stroke"
            />
          ))}
          <line
            x1={0}
            x2={count}
            y1={VIEW_HEIGHT}
            y2={VIEW_HEIGHT}
            className="stroke-border-strong"
            vectorEffect="non-scaling-stroke"
          />
          {segments.map(segment => {
            const first = segment[0];
            const last = segment[segment.length - 1];
            if (segment.length === 1) {
              return (
                <line
                  key={first.index}
                  x1={xFor(first.index)}
                  x2={xFor(first.index)}
                  y1={yFor(first.pingMs)}
                  y2={VIEW_HEIGHT}
                  className="stroke-info"
                  strokeWidth={2}
                  vectorEffect="non-scaling-stroke"
                />
              );
            }
            const line = segment
              .map(
                (sample, sampleIndex) =>
                  `${sampleIndex === 0 ? "M" : "L"}${xFor(sample.index)},${yFor(sample.pingMs)}`
              )
              .join(" ");
            return (
              <g key={first.index}>
                <path
                  d={`${line} L${xFor(last.index)},${VIEW_HEIGHT} L${xFor(first.index)},${VIEW_HEIGHT} Z`}
                  fill={`url(#${gradientId})`}
                />
                <path
                  d={line}
                  fill="none"
                  className="stroke-info"
                  strokeWidth={1.5}
                  strokeLinejoin="round"
                  strokeLinecap="round"
                  vectorEffect="non-scaling-stroke"
                />
              </g>
            );
          })}
        </svg>
        {hovered == null ? null : (
          <span
            className="bg-foreground/50 pointer-events-none absolute inset-y-0 w-px"
            style={{ left: `${((hovered + 0.5) / count) * 100}%` }}
            aria-hidden
          >
            {hoveredPing == null ? null : (
              <span
                className="bg-info ring-card absolute left-1/2 size-2 -translate-x-1/2 -translate-y-1/2 rounded-full ring-2"
                style={{ top: `${(yFor(hoveredPing) / VIEW_HEIGHT) * 100}%` }}
              />
            )}
          </span>
        )}
      </div>
    </div>
  );
}
