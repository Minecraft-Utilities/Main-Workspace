"use client";

import { Button } from "@/components/ui/button";
import { ChevronLeft, ChevronRight } from "lucide-react";
import Link from "next/link";
import type { MouseEvent, ReactNode } from "react";

export interface EntityOwnersPaginationProps {
  page: number;
  totalItems: number;
  itemsPerPage: number;
  hrefForPage: (targetPage: number) => string;
  onPageChange: (targetPage: number) => void;
}

interface PageLinkProps {
  href: string;
  label: string;
  onNavigate: (event: MouseEvent<HTMLAnchorElement>) => void;
  children: ReactNode;
}

function PageLink({ href, label, onNavigate, children }: PageLinkProps) {
  return (
    <Button asChild variant="ghost" size="icon" className="size-10 rounded-sm tabular-nums">
      <Link href={href} prefetch={false} aria-label={label} onClick={onNavigate}>
        {children}
      </Link>
    </Button>
  );
}

/**
 * Owner pagination that emits followable links while paging in place for JavaScript users, so the
 * list does not need a full navigation to change page.
 */
export default function EntityOwnersPagination({
  page,
  totalItems,
  itemsPerPage,
  hrefForPage,
  onPageChange,
}: EntityOwnersPaginationProps) {
  const totalPages = itemsPerPage > 0 ? Math.ceil(totalItems / itemsPerPage) : 0;

  let startPage = Math.max(1, page - Math.floor(3 / 2));
  const endPage = Math.min(totalPages, startPage + 3 - 1);
  if (totalPages > 3 && endPage - startPage + 1 < 3) {
    startPage = endPage - 3 + 1;
  }

  const pageNumbers = Array.from(
    { length: Math.max(0, endPage - startPage + 1) },
    (_, index) => startPage + index
  );
  const navigate = (targetPage: number) => (event: MouseEvent<HTMLAnchorElement>) => {
    event.preventDefault();
    onPageChange(targetPage);
  };

  return (
    <nav className="flex flex-wrap items-center justify-center gap-1.5" aria-label="Owner pages">
      {page <= 1 ? (
        <Button
          variant="ghost"
          size="icon"
          disabled
          className="size-10 rounded-sm"
          aria-label="Go to previous page"
        >
          <ChevronLeft className="h-4 w-4" />
        </Button>
      ) : (
        <PageLink href={hrefForPage(page - 1)} label="Go to previous page" onNavigate={navigate(page - 1)}>
          <ChevronLeft className="h-4 w-4" />
        </PageLink>
      )}

      {pageNumbers.map(pageNumber =>
        pageNumber === page ? (
          <Button
            key={pageNumber}
            variant="outline"
            size="icon"
            className="bg-selected border-selected-border text-selected-foreground hover:bg-selected hover:text-selected-foreground size-10 cursor-default rounded-sm tabular-nums"
            aria-current="page"
            aria-label={`Current page, page ${pageNumber}`}
          >
            {pageNumber}
          </Button>
        ) : (
          <PageLink
            key={pageNumber}
            href={hrefForPage(pageNumber)}
            label={`Go to page ${pageNumber}`}
            onNavigate={navigate(pageNumber)}
          >
            {pageNumber}
          </PageLink>
        )
      )}

      {page >= totalPages ? (
        <Button
          variant="ghost"
          size="icon"
          disabled
          className="size-10 rounded-sm"
          aria-label="Go to next page"
        >
          <ChevronRight className="h-4 w-4" />
        </Button>
      ) : (
        <PageLink href={hrefForPage(page + 1)} label="Go to next page" onNavigate={navigate(page + 1)}>
          <ChevronRight className="h-4 w-4" />
        </PageLink>
      )}
    </nav>
  );
}
