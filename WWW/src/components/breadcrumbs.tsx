import { cn } from "@/common/utils";
import {
  Breadcrumb,
  BreadcrumbItem,
  BreadcrumbLink,
  BreadcrumbList,
  BreadcrumbPage,
  BreadcrumbSeparator,
} from "@/components/ui/breadcrumb";
import { Fragment } from "react";

export interface BreadcrumbsItem {
  label: string;
  /** Omitted on the last item, which represents the current page. */
  href?: string;
}

export interface BreadcrumbsProps {
  items: BreadcrumbsItem[];
  className?: string;
}

/**
 * Renders a hierarchical trail (e.g. Home / Players / name) from the site root to the current
 * page. Every item with an href is a link; the last item is the current page and is truncated
 * rather than wrapped so long names don't break narrow layouts.
 *
 * Keep the items in sync with the `breadcrumbJsonLd` trail on the same page.
 */
export function Breadcrumbs({ items, className }: BreadcrumbsProps) {
  return (
    <Breadcrumb className={cn("w-full min-w-0", className)}>
      <BreadcrumbList>
        {items.map((item, index) => {
          const isLast = index === items.length - 1;

          return (
            <Fragment key={`${item.label}-${index}`}>
              <BreadcrumbItem className={isLast ? "min-w-0" : "shrink-0"}>
                {isLast || !item.href ? (
                  <BreadcrumbPage>{item.label}</BreadcrumbPage>
                ) : (
                  <BreadcrumbLink href={item.href}>{item.label}</BreadcrumbLink>
                )}
              </BreadcrumbItem>
              {isLast ? null : <BreadcrumbSeparator />}
            </Fragment>
          );
        })}
      </BreadcrumbList>
    </Breadcrumb>
  );
}
