"use client";

import { cn } from "@/common/utils";
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover";
import { SORT_TAB_CLASS, sortTabStateClass } from "@/components/ui/sort-tab-styles";
import type { SortTabOption } from "@/components/ui/sort-tabs";
import { Check, ChevronDown } from "lucide-react";
import Link from "next/link";
import { useState, type ReactNode } from "react";

export interface SortTabMenuProps {
  label: string;
  icon?: ReactNode;
  options: SortTabOption[];
  selected?: SortTabOption;
}

/**
 * A sort tab that opens a dropdown of links. The tab shows the chosen option next to its label and
 * closes itself on selection, since a client-side navigation keeps this component mounted.
 */
export function SortTabMenu({ label, icon, options, selected }: SortTabMenuProps) {
  const [open, setOpen] = useState(false);

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger className={cn(SORT_TAB_CLASS, sortTabStateClass(selected !== undefined), "cursor-pointer")}>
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
            className="hover:bg-accent-surface flex items-center justify-between rounded-md px-3 py-2 text-[13px]"
          >
            {option.label}
            {option.value === selected?.value && <Check className="size-4" />}
          </Link>
        ))}
      </PopoverContent>
    </Popover>
  );
}
