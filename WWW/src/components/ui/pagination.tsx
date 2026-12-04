import { cn } from "@/common/utils";
import { SELECTED_PAGE_CLASS } from "@/components/ui/styles";
import { ChevronLeft, ChevronRight } from "lucide-react";
import Link from "next/link";
import type { ReactNode } from "react";
import { Button } from "./button";

const PAGE_WINDOW = 3;

type PageTarget = { href: string } | { onSelect: () => void };

interface PageControlProps {
  target: PageTarget;
  label: string;
  children: ReactNode;
}

function PageControl({ target, label, children }: PageControlProps) {
  if ("href" in target) {
    return (
      <Button asChild variant="ghost" size="icon" className="size-10 rounded-sm tabular-nums">
        <Link href={target.href} aria-label={label} className="flex items-center justify-center">
          {children}
        </Link>
      </Button>
    );
  }

  return (
    <Button
      variant="ghost"
      size="icon"
      className="size-10 rounded-sm tabular-nums"
      aria-label={label}
      onClick={target.onSelect}
    >
      {children}
    </Button>
  );
}

interface PageButtonProps {
  page: number;
  currentPage: number;
  target: PageTarget;
}

function PageButton({ page, currentPage, target }: PageButtonProps) {
  if (page === currentPage) {
    return (
      <Button
        variant="outline"
        size="icon"
        className={cn(SELECTED_PAGE_CLASS, "size-10 cursor-default rounded-sm tabular-nums")}
        aria-current="page"
        aria-label={"Current page, page " + page}
      >
        {page}
      </Button>
    );
  }

  return (
    <PageControl target={target} label={"Go to page " + page}>
      {page}
    </PageControl>
  );
}

interface NavigationButtonProps {
  target: PageTarget;
  disabled: boolean;
  label: string;
  children: ReactNode;
}

function NavigationButton({ target, disabled, label, children }: NavigationButtonProps) {
  if (disabled) {
    return (
      <Button variant="ghost" size="icon" disabled className="size-10 rounded-sm" aria-label={label}>
        {children}
      </Button>
    );
  }

  return (
    <PageControl target={target} label={label}>
      {children}
    </PageControl>
  );
}

type PaginationProps = {
  page: number;
  totalPages: number;
} & ({ hrefForPage: (page: number) => string } | { onPageChange: (page: number) => void });

/**
 * Page selector that either links to each page or, with `onPageChange`, switches pages in place.
 */
export default function Pagination({ page, totalPages, ...navigation }: PaginationProps) {
  const currentPage = page === 0 ? 1 : page;
  const windowSize = Math.min(PAGE_WINDOW, totalPages);
  const startPage = Math.max(
    1,
    Math.min(currentPage - Math.floor(windowSize / 2), totalPages - windowSize + 1)
  );
  const pageNumbers = Array.from({ length: windowSize }, (_, index) => startPage + index);
  const previousPage = Math.max(1, currentPage - 1);
  const nextPage = Math.min(Math.max(1, totalPages), currentPage + 1);
  const targetFor = (targetPage: number): PageTarget =>
    "hrefForPage" in navigation
      ? { href: navigation.hrefForPage(targetPage) }
      : { onSelect: () => navigation.onPageChange(targetPage) };

  return (
    <div className="relative flex w-full items-center justify-center">
      <nav className="flex flex-wrap items-center justify-center gap-1.5" aria-label="Pagination navigation">
        <NavigationButton
          target={targetFor(previousPage)}
          disabled={currentPage <= 1}
          label="Go to previous page"
        >
          <ChevronLeft className="h-4 w-4" />
        </NavigationButton>
        {pageNumbers.map(pageNumber => (
          <PageButton
            key={pageNumber}
            page={pageNumber}
            currentPage={currentPage}
            target={targetFor(pageNumber)}
          />
        ))}
        <NavigationButton
          target={targetFor(nextPage)}
          disabled={currentPage >= totalPages}
          label="Go to next page"
        >
          <ChevronRight className="h-4 w-4" />
        </NavigationButton>
      </nav>
    </div>
  );
}
