"use client";

import { cn } from "@/common/utils";
import { useIsMobile } from "@/components/context/viewport-context";
import { Tooltip as TooltipPrimitive } from "radix-ui";
import type { ReactNode } from "react";

const triggerClassName = "flex w-full items-center justify-center";

interface SimpleTooltipProps {
  children: ReactNode;
  display: ReactNode | string;
  side?: "top" | "right" | "bottom" | "left";
  className?: string;
}

/**
 * Lightweight tooltip used across the site. Mobile has no hover, so below the breakpoint the
 * trigger renders on its own instead of opening a tooltip nobody can dismiss.
 */
export default function SimpleTooltip({ children, display, side = "top", className }: SimpleTooltipProps) {
  const isMobile = useIsMobile();

  if (isMobile) {
    return (
      <div>
        <div className={cn(triggerClassName, className)}>{children}</div>
      </div>
    );
  }

  return (
    <TooltipPrimitive.Provider delayDuration={0} skipDelayDuration={0}>
      <TooltipPrimitive.Root delayDuration={0}>
        {/* The outer div is the flex item, so the full-width inner wrapper sizes to it instead of to the row. */}
        <TooltipPrimitive.Trigger asChild>
          <div>
            <div className={cn(triggerClassName, className)}>{children}</div>
          </div>
        </TooltipPrimitive.Trigger>
        <TooltipPrimitive.Portal>
          <TooltipPrimitive.Content
            side={side}
            sideOffset={6}
            className="bg-popover text-popover-foreground border-border-strong shadow-overlay z-50 max-w-[400px] rounded-sm border px-2.5 py-1.5 text-[13px]"
          >
            {typeof display === "string" ? <p className="text-wrap">{display}</p> : display}
          </TooltipPrimitive.Content>
        </TooltipPrimitive.Portal>
      </TooltipPrimitive.Root>
    </TooltipPrimitive.Provider>
  );
}
