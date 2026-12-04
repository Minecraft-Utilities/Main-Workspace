import type { ServiceStatusState, StatusPoint } from "mcutils-js-api";

/**
 * A service, day or hour state. The backend omits null fields, so an unknown state arrives as
 * either `null` or `undefined`; always compare with `== null`.
 */
type ServiceStatusValue = ServiceStatusState | null | undefined;

export type OverallStatus = "OPERATIONAL" | "DEGRADED" | "OUTAGE" | "UNKNOWN";

export const HISTORY_DAYS = 30;
const HISTORY_HOURS = HISTORY_DAYS * 24;
const HOUR_MS = 60 * 60 * 1000;

export const HISTORY_START_LABEL = `${HISTORY_DAYS} days ago`;
export const DAILY_END_LABEL = "Today";
export const HOURLY_END_LABEL = "Now";
export const TIME_ZONE_LABEL = "UTC";

const STATUS_LABELS: Record<ServiceStatusState, string> = {
  online: "Operational",
  degraded: "Degraded",
  offline: "Outage",
};

const STATUS_FILL_CLASSES: Record<ServiceStatusState, string> = {
  online: "bg-success",
  degraded: "bg-warning",
  offline: "bg-danger",
};

const STATUS_TEXT_CLASSES: Record<ServiceStatusState, string> = {
  online: "text-success-foreground",
  degraded: "text-warning-foreground",
  offline: "text-danger-foreground",
};

const UNKNOWN_FILL_CLASS = "bg-muted-foreground/20";
const UNKNOWN_TEXT_CLASS = "text-muted-foreground";

export function statusFillClass(status: ServiceStatusValue): string {
  if (status == null) {
    return UNKNOWN_FILL_CLASS;
  }
  return STATUS_FILL_CLASSES[status];
}

export function statusTextClass(status: ServiceStatusValue): string {
  if (status == null) {
    return UNKNOWN_TEXT_CLASS;
  }
  return STATUS_TEXT_CLASSES[status];
}

export function statusLabel(status: ServiceStatusValue): string {
  if (status == null) {
    return "No data";
  }
  return STATUS_LABELS[status];
}

/**
 * Summarizes the individual service states into the banner state: any outage wins, then any
 * degradation, then any healthy service. A snapshot without an answer for any service is
 * reported as unknown rather than healthy.
 */
export function overallStatus(services: { status?: ServiceStatusValue }[]): OverallStatus {
  if (services.some(service => service.status === "offline")) {
    return "OUTAGE";
  }
  if (services.some(service => service.status === "degraded")) {
    return "DEGRADED";
  }
  if (services.some(service => service.status === "online")) {
    return "OPERATIONAL";
  }
  return "UNKNOWN";
}

/** End of the chart window: the hour of the newest reported point. */
export function historyWindowEnd(points: StatusPoint[]): number {
  return points.reduce((latest, point) => Math.max(latest, new Date(point.time).getTime()), 0);
}

export type HourSlot = {
  time: number;
  point: StatusPoint | null;
};

/**
 * Lays the reported points onto every hour of the 30 day window ending at `endHour`, leaving
 * `point` null for hours without a check.
 */
export function buildHourSlots(points: StatusPoint[], endHour: number): HourSlot[] {
  const byTime = new Map(points.map(point => [new Date(point.time).getTime(), point]));
  const startHour = endHour - (HISTORY_HOURS - 1) * HOUR_MS;
  return Array.from({ length: HISTORY_HOURS }, (_, index) => {
    const time = startHour + index * HOUR_MS;
    return { time, point: byTime.get(time) ?? null };
  });
}

export function formatLatency(pingMs: number | null | undefined): string {
  return pingMs == null ? "—" : `${Math.round(pingMs)} ms`;
}

export function formatUptime(uptimePercent: number | null | undefined): string {
  if (uptimePercent == null) {
    return "—";
  }
  // Two decimals below 100 so 99.95% doesn't round up to a misleading 100%.
  if (uptimePercent >= 100) {
    return "100%";
  }
  return `${(Math.floor(uptimePercent * 100) / 100).toFixed(2)}%`;
}
