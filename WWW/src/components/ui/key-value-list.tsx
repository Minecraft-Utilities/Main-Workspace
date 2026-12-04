import { cn } from "@/common/utils";
import { Info } from "lucide-react";
import type { ReactNode } from "react";
import { CopyButton } from "./copy-button";
import SimpleTooltip from "./simple-tooltip";
import { copyLabelText } from "./use-copy-to-clipboard";

export interface KeyValueItem {
  label: string;
  value: ReactNode;
  /** Shows a row copy button, hidden until hover or focus, always visible on touch. */
  copyValue?: string;
  tooltip?: string;
}

export interface KeyValueGroup {
  /** Optional subheading above the group's rows, rendered in uppercase. */
  title?: string;
  items: KeyValueItem[];
}

export interface KeyValueListProps {
  groups: KeyValueGroup[];
  className?: string;
}

/**
 * Label/value rows for entity cards. The fixed label column keeps every value starting at the
 * same x-position across rows and across the cards on a page.
 */
export function KeyValueList({ groups, className }: KeyValueListProps) {
  const visibleGroups = groups.filter(group => group.items.length > 0);

  return (
    <div className={cn("flex flex-col gap-4", className)}>
      {visibleGroups.map((group, groupIndex) => (
        <section key={group.title ?? groupIndex} className="flex flex-col">
          {group.title ? (
            <h3
              className={cn(
                "text-muted-foreground font-mono text-[11px] font-medium tracking-[0.12em] uppercase",
                groupIndex > 0 && "mt-2"
              )}
            >
              {group.title}
            </h3>
          ) : null}
          <dl className="grid grid-cols-[9rem_minmax(0,1fr)] gap-x-4">
            {group.items.map(item => {
              const isLastRow = item === group.items[group.items.length - 1];

              return (
                <div
                  key={item.label}
                  className={cn(
                    "group/row border-border/50 col-span-2 grid grid-cols-subgrid items-center border-b py-2",
                    isLastRow && "border-b-0"
                  )}
                >
                  <dt className="text-muted-foreground flex min-w-0 items-center gap-1.5 text-[13px] leading-5 font-medium">
                    <span className="min-w-0">{item.label}</span>
                    {item.tooltip ? (
                      <SimpleTooltip display={item.tooltip} side="right" className="w-auto">
                        <Info className="text-text-faint size-3.5 shrink-0" aria-hidden />
                      </SimpleTooltip>
                    ) : null}
                  </dt>
                  <dd className="text-foreground flex min-w-0 items-center gap-1.5 text-[13px] leading-5 tabular-nums">
                    <span className="min-w-0 break-words">{item.value}</span>
                    {item.copyValue ? (
                      <SimpleTooltip display={copyLabelText(item.label)} side="right" className="w-auto">
                        <CopyButton
                          value={item.copyValue}
                          label={item.label}
                          variant="icon"
                          className="-my-2.5 size-10 shrink-0 opacity-0 transition-opacity duration-[120ms] group-focus-within/row:opacity-100 group-hover/row:opacity-100 md:my-0 md:size-7 [@media(hover:none)]:opacity-100"
                        />
                      </SimpleTooltip>
                    ) : null}
                  </dd>
                </div>
              );
            })}
          </dl>
        </section>
      ))}
    </div>
  );
}
