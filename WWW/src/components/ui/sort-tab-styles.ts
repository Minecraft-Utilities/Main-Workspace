export const SORT_TAB_CLASS =
  "focus-visible:outline-ring inline-flex h-11 shrink-0 items-center gap-1.5 border-b-2 px-3 sm:gap-2 sm:px-4 text-[13px] font-medium whitespace-nowrap transition-colors duration-[120ms] ease-out focus-visible:outline-2 focus-visible:-outline-offset-2 [&_svg:not([class*='size-'])]:size-4";

export function sortTabStateClass(isSelected: boolean): string {
  return isSelected
    ? "border-primary text-foreground"
    : "text-muted-foreground hover:border-border-strong hover:text-foreground border-transparent";
}
