import { cn } from "@/common/utils";
import { ChevronRightIcon } from "lucide-react";
import Link from "next/link";
import type { ComponentProps } from "react";

/**
 * Landmark wrapper for a breadcrumb trail; announced to assistive tech as "Breadcrumb".
 */
function Breadcrumb(props: ComponentProps<"nav">) {
  return <nav aria-label="Breadcrumb" data-slot="breadcrumb" {...props} />;
}

function BreadcrumbList({ className, ...props }: ComponentProps<"ol">) {
  return (
    <ol
      data-slot="breadcrumb-list"
      className={cn(
        "text-muted-foreground flex min-w-0 flex-nowrap items-center gap-1 text-[13px] leading-5 font-medium",
        className
      )}
      {...props}
    />
  );
}

function BreadcrumbItem({ className, ...props }: ComponentProps<"li">) {
  return (
    <li
      data-slot="breadcrumb-item"
      className={cn("inline-flex min-w-0 items-center gap-1", className)}
      {...props}
    />
  );
}

function BreadcrumbLink({ className, ...props }: ComponentProps<typeof Link>) {
  return (
    <Link
      data-slot="breadcrumb-link"
      className={cn(
        "hover:text-foreground hover:bg-muted/60 focus-visible:outline-ring -mx-1.5 block max-w-40 truncate rounded-md px-1.5 py-0.5 transition-colors duration-[120ms] focus-visible:outline-2 focus-visible:outline-offset-2",
        className
      )}
      {...props}
    />
  );
}

function BreadcrumbPage({ className, ...props }: ComponentProps<"span">) {
  return (
    <span
      data-slot="breadcrumb-page"
      aria-current="page"
      className={cn("text-foreground block truncate px-0.5 font-semibold", className)}
      {...props}
    />
  );
}

function BreadcrumbSeparator({ className, ...props }: ComponentProps<"li">) {
  return (
    <li
      data-slot="breadcrumb-separator"
      role="presentation"
      aria-hidden="true"
      className={cn("text-muted-foreground/50 shrink-0 [&>svg]:size-3.5", className)}
      {...props}
    >
      <ChevronRightIcon />
    </li>
  );
}

export { Breadcrumb, BreadcrumbItem, BreadcrumbLink, BreadcrumbList, BreadcrumbPage, BreadcrumbSeparator };
