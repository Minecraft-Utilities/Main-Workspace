"use client";

import { cn } from "@/common/utils";
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover";
import { DROPDOWN_ROW_CLASS, SELECTED_ROW_HOVER_CLASS } from "@/components/ui/styles";
import { Check, ChevronDown } from "lucide-react";
import Link from "next/link";
import { useState, type ReactNode } from "react";

const SORT_TAB_CLASS =
  "focus-visible:outline-ring inline-flex h-11 shrink-0 items-center gap-1.5 border-b-2 px-3 text-[13px] font-medium whitespace-nowrap transition-colors duration-[120ms] ease-out focus-visible:outline-2 focus-visible:-outline-offset-2 [&_svg:not([class*='size-'])]:size-4 sm:gap-2 sm:px-4";

function sortTabStateClass(isSelected: boolean) {
  return isSelected
    ? "border-primary text-foreground"
    : "text-muted-foreground hover:border-border-strong hover:text-foreground border-transparent";
}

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

interface SortTabMenuProps {
  label: string;
  icon?: ReactNode;
  options: SortTabOption[];
  selected?: SortTabOption;
}

/**
 * A sort tab that opens a dropdown of links. The tab shows the chosen option next to its label and
 * closes itself on selection, since a client-side navigation keeps this component mounted.
 */
function SortTabMenu({ label, icon, options, selected }: SortTabMenuProps) {
  const [open, setOpen] = useState(false);

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger
        className={cn(SORT_TAB_CLASS, sortTabStateClass(selected !== undefined), "cursor-pointer")}
      >
        {icon}
        {label}
        {selected && <span className="text-muted-foreground font-normal">· {selected.label}</span>}
        <ChevronDown className="size-3.5 opacity-70" />
      </PopoverTrigger>
      <PopoverContent align="start" className="w-48 p-1">
        {options.map(option => (
          <Link
            key={option.value}
            href={option.href}
            onClick={() => setOpen(false)}
            className={cn(
              DROPDOWN_ROW_CLASS,
              SELECTED_ROW_HOVER_CLASS,
              "cursor-pointer justify-between px-3 py-2"
            )}
          >
            {option.label}
            {option.value === selected?.value && <Check className="size-4" />}
          </Link>
        ))}
      </PopoverContent>
    </Popover>
  );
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
      className={cn(
        "border-border -mt-4 flex w-full [scrollbar-width:none] items-end overflow-x-auto border-b [&::-webkit-scrollbar]:hidden",
        className
      )}
    >
      {items.map(item => {
        if (item.options) {
          const selectedOption = item.options.find(option => option.value === value);

          return (
            <SortTabMenu
              key={item.value}
              label={item.label}
              icon={item.icon}
              options={item.options}
              selected={selectedOption}
            />
          );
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
