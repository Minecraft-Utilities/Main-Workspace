import { cn } from "@/common/utils";
import { ChevronLeft, ChevronRight } from "lucide-react";
import Link from "next/link";
import React from "react";
import { Button } from "./button";

type PageButtonProps = {
  page: number;
  currentPage: number;
  isActive?: boolean;
  children: React.ReactNode;
  href: string;
  onPageChange?: (page: number) => void;
};

function PageButton({ page: buttonPage, currentPage, children, href, onPageChange }: PageButtonProps) {
  const isCurrentPage = buttonPage === currentPage;

  if (isCurrentPage) {
    return (
      <Button
        variant="outline"
        size="icon"
        className="bg-selected border-selected-border text-selected-foreground hover:bg-selected hover:text-selected-foreground size-10 cursor-default rounded-sm tabular-nums"
        aria-current="page"
        aria-label={`Current page, page ${buttonPage}`}
      >
        {children}
      </Button>
    );
  }

  if (onPageChange) {
    return (
      <Button
        type="button"
        variant="ghost"
        size="icon"
        className="size-10 rounded-sm tabular-nums"
        aria-label={`Go to page ${buttonPage}`}
        onClick={() => onPageChange(buttonPage)}
      >
        {children}
      </Button>
    );
  }

  return (
    <Button
      asChild
      variant="ghost"
      size="icon"
      className="size-10 rounded-sm tabular-nums"
    >
      <Link href={href} aria-label={`Go to page ${buttonPage}`} className="flex items-center justify-center">
        {children}
      </Link>
    </Button>
  );
}

type NavigationButtonProps = {
  href: string;
  disabled: boolean;
  children: React.ReactNode;
  ariaLabel: string;
  targetPage: number;
  onPageChange?: (page: number) => void;
};

function NavigationButton({
  href,
  disabled,
  children,
  ariaLabel,
  targetPage,
  onPageChange,
}: NavigationButtonProps) {
  const className = "size-10 rounded-sm";

  if (disabled) {
    return (
      <Button variant="ghost" size="icon" disabled className={className} aria-label={ariaLabel}>
        {children}
      </Button>
    );
  }

  if (onPageChange) {
    return (
      <Button
        type="button"
        variant="ghost"
        size="icon"
        className={className}
        aria-label={ariaLabel}
        onClick={() => onPageChange(targetPage)}
      >
        {children}
      </Button>
    );
  }

  return (
    <Button asChild variant="ghost" size="icon" className={className} aria-label={ariaLabel}>
      <Link href={href}>{children}</Link>
    </Button>
  );
}

export type SimpleProps = {
  page: number;
  totalItems: number;
  itemsPerPage: number;
  basePath?: string;
  hrefForPage?: (page: number) => string;
  /** Renders buttons that call this instead of links, for lists paged in client state. */
  onPageChange?: (page: number) => void;
};

export default function Pagination({ page, totalItems, itemsPerPage, basePath, hrefForPage, onPageChange }: SimpleProps) {
  page = page === 0 ? 1 : page;
  const totalPages = itemsPerPage > 0 ? Math.ceil(totalItems / itemsPerPage) : 0;

  const href =
    hrefForPage ??
    ((targetPage: number) => (basePath != null ? `${basePath.replace(/\/$/, "")}/${targetPage}` : "#"));

  const pageNumbers: React.ReactNode[] = [];

  let startPage = Math.max(1, page - Math.floor(3 / 2));
  const endPage = Math.min(totalPages, startPage + 3 - 1);

  if (totalPages > 3 && endPage - startPage + 1 < 3) {
    startPage = endPage - 3 + 1;
  }

  for (let pageNum = startPage; pageNum <= endPage; pageNum++) {
    pageNumbers.push(
      <PageButton
        key={`page-${pageNum}`}
        page={pageNum}
        isActive={pageNum === page}
        currentPage={page}
        href={href(pageNum)}
        onPageChange={onPageChange}
      >
        {pageNum}
      </PageButton>
    );
  }

  return (
    <div className={cn("relative flex w-full items-center justify-center")}>
      <nav className="flex flex-wrap items-center justify-center gap-1.5" aria-label="Pagination navigation">
        <NavigationButton
          href={href(page - 1)}
          disabled={page <= 1}
          ariaLabel="Go to previous page"
          targetPage={page - 1}
          onPageChange={onPageChange}
        >
          <ChevronLeft className="h-4 w-4" />
        </NavigationButton>
        {pageNumbers}
        <NavigationButton
          href={href(page + 1)}
          disabled={page >= totalPages}
          ariaLabel="Go to next page"
          targetPage={page + 1}
          onPageChange={onPageChange}
        >
          <ChevronRight className="h-4 w-4" />
        </NavigationButton>
      </nav>
    </div>
  );
}
