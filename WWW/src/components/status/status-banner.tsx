import { cn } from "@/common/utils";
import TimeAgo from "@/components/time-ago";
import {
  CircleCheckIcon,
  CircleHelpIcon,
  CircleXIcon,
  TriangleAlertIcon,
  type LucideIcon,
} from "lucide-react";
import type { ServiceStatus } from "mcutils-js-api";
import { overallStatus, type OverallStatus } from "./status-utils";

type OverallStyle = {
  title: string;
  icon: LucideIcon;
  className: string;
  mutedClassName: string;
};

const OVERALL_STYLES: Record<OverallStatus, OverallStyle> = {
  OPERATIONAL: {
    title: "All Systems Operational",
    icon: CircleCheckIcon,
    className: "border-success-border bg-success text-primary-foreground",
    mutedClassName: "text-primary-foreground/80",
  },
  DEGRADED: {
    title: "Partially Degraded Service",
    icon: TriangleAlertIcon,
    className: "border-warning-border bg-warning text-primary-foreground",
    mutedClassName: "text-primary-foreground/80",
  },
  OUTAGE: {
    title: "Major Outage",
    icon: CircleXIcon,
    className: "border-danger-border bg-danger text-primary-foreground",
    mutedClassName: "text-primary-foreground/80",
  },
  UNKNOWN: {
    title: "No Recent Data",
    icon: CircleHelpIcon,
    className: "border-border bg-muted text-foreground",
    mutedClassName: "text-muted-foreground",
  },
};

/**
 * Solid page-level banner summarizing every service, in the classic status page style.
 */
export function StatusBanner({ services, updatedAt }: { services: ServiceStatus[]; updatedAt: string }) {
  const style = OVERALL_STYLES[overallStatus(services)];
  const Icon = style.icon;

  return (
    <div
      role="status"
      className={cn(
        "shadow-surface flex w-full flex-wrap items-center justify-between gap-x-4 gap-y-1 rounded-lg border px-4 py-3.5 sm:px-5 sm:py-4",
        style.className
      )}
    >
      <p className="flex items-center gap-2.5 text-base font-semibold sm:text-lg">
        <Icon className="size-5 shrink-0" aria-hidden />
        {style.title}
      </p>
      <span className={cn("text-xs", style.mutedClassName)}>
        Updated <TimeAgo date={new Date(updatedAt)} short />
      </span>
    </div>
  );
}
