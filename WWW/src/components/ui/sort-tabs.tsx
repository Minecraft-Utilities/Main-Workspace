import { cn } from "@/common/utils";
import { SortTabMenu } from "@/components/ui/sort-tab-menu";
import { SORT_TAB_CLASS, sortTabStateClass } from "@/components/ui/sort-tab-styles";
import Link from "next/link";
import type { ReactNode } from "react";

export interface SortTabOption {
  value: string;
  label: string;
  href: string;
}

export interface SortTabItem {
  value: string;
  label: string;
  icon?: ReactNode;
  /** Link target for a plain tab. Ignored when `options` is set. */
  href?: string;
  /** Turns the tab into a dropdown of these choices; `value` of the tabs matches when any option does. */
  options?: SortTabOption[];
}

export interface SortTabsProps {
  items: SortTabItem[];
  value: string;
  label: string;
  className?: string;
}

/**
 * Link-driven sort tabs with an underlined active tab. A tab with `options` opens a dropdown
 * instead of linking. Scrolls horizontally instead of wrapping when the labels do not fit, so it
 * stays one line on narrow screens.
 */
export function SortTabs({ items, value, label, className }: SortTabsProps) {
  return (
    <nav
      aria-label={label}
      className={cn("border-border [scrollbar-width:none] [&::-webkit-scrollbar]:hidden flex w-full items-end overflow-x-auto border-b", className)}
    >
      {items.map(item => {
        if (item.options) {
          const selectedOption = item.options.find(option => option.value === value);

          return <SortTabMenu key={item.value} label={item.label} icon={item.icon} options={item.options} selected={selectedOption} />;
        }

        const isSelected = item.value === value;

        return (
          <Link
            key={item.value}
            href={item.href!}
            aria-current={isSelected ? "page" : undefined}
            className={cn(SORT_TAB_CLASS, sortTabStateClass(isSelected))}
          >
            {item.icon}
            {item.label}
          </Link>
        );
      })}
    </nav>
  );
}
