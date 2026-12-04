import SimpleTooltip from "@/components/ui/simple-tooltip";
import type { ReactNode } from "react";
import TimeAgo from "../time-ago";

/** Orders history entries newest first by when they were first seen on the player. */
export function sortByFirstSeenDescending<T extends { firstSeen: string }>(entries: T[]): T[] {
  return [...entries].sort(
    (first, second) => new Date(second.firstSeen).getTime() - new Date(first.firstSeen).getTime()
  );
}

export interface FirstSeenTooltipProps {
  title: string;
  firstSeen: string;
  children: ReactNode;
}

export default function FirstSeenTooltip({ title, firstSeen, children }: FirstSeenTooltipProps) {
  return (
    <SimpleTooltip
      display={
        <div className="flex flex-col gap-2">
          <p className="text-sm font-medium">{title}</p>
          <div className="flex items-center justify-between gap-4 text-xs">
            <span className="text-muted-foreground">First Seen</span>
            <span className="font-medium">
              <TimeAgo date={new Date(firstSeen)} />
            </span>
          </div>
        </div>
      }
    >
      {children}
    </SimpleTooltip>
  );
}
