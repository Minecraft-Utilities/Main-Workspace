/** Page h1 typography, shared by page shells and entity headers. */
export const PAGE_TITLE_CLASS =
  "text-foreground text-2xl leading-8 font-[650] tracking-[-0.02em] sm:text-[28px] sm:leading-9";

/** Selected background and text of a row or a current page. */
const SELECTED_ROW_CLASS = "bg-selected text-selected-foreground";

/** Keeps the selected colours while a row is focused (Radix select). */
export const SELECTED_ROW_FOCUS_CLASS = "focus:bg-selected focus:text-selected-foreground";

/** Keeps the selected colours while a row is hovered (sort menu links). */
export const SELECTED_ROW_HOVER_CLASS = "hover:bg-selected hover:text-selected-foreground";

/** The current page button, which must keep the selected colours under the pointer. */
export const SELECTED_PAGE_CLASS = SELECTED_ROW_CLASS + " border-selected-border " + SELECTED_ROW_HOVER_CLASS;

/** Hit area shared by dropdown rows: select options and sort menu links. */
export const DROPDOWN_ROW_CLASS =
  "relative flex w-full cursor-default items-center gap-2 rounded-sm text-sm outline-hidden select-none";
