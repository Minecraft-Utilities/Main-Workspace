import { cn } from "@/common/utils";
import Link from "next/link";
import type { ReactNode } from "react";

export interface SortTabItem {
  value: string;
  label: string;
  href: string;
  icon?: ReactNode;
}

export interface SortTabsProps {
  items: SortTabItem[];
  value: string;
  label: string;
  className?: string;
}

/**
 * Link-driven sort tabs with an underlined active tab. Scrolls horizontally instead of wrapping
 * when the labels do not fit, so it stays one line on narrow screens.
 */
export function SortTabs({ items, value, label, className }: SortTabsProps) {
  return (
    <nav
      aria-label={label}
      className={cn("border-border [scrollbar-width:none] [&::-webkit-scrollbar]:hidden flex w-full items-end overflow-x-auto border-b", className)}
    >
      {items.map(item => {
        const isSelected = item.value === value;

        return (
          <Link
            key={item.value}
            href={item.href}
            aria-current={isSelected ? "page" : undefined}
            className={cn(
              "focus-visible:outline-ring inline-flex h-11 shrink-0 items-center gap-1.5 border-b-2 px-3 sm:gap-2 sm:px-4 text-[13px] font-medium whitespace-nowrap transition-colors duration-[120ms] ease-out focus-visible:outline-2 focus-visible:-outline-offset-2 [&_svg:not([class*='size-'])]:size-4",
              isSelected
                ? "border-primary text-foreground"
                : "text-muted-foreground hover:border-border-strong hover:text-foreground border-transparent"
            )}
          >
            {item.icon}
            {item.label}
          </Link>
        );
      })}
    </nav>
  );
}
