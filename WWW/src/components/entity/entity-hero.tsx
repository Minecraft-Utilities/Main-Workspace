import { cn } from "@/common/utils";
import type { BreadcrumbsItem } from "@/common/breadcrumbs";
import { Breadcrumbs } from "@/components/breadcrumbs";
import type { ReactNode } from "react";

export interface EntityHeroField {
  label: string;
  value: ReactNode;
}

export interface EntityHeroProps {
  title: ReactNode;
  breadcrumbs: BreadcrumbsItem[];
  fields: EntityHeroField[];
  /** Art shown beside the title, centred in a column as wide as the sidebar below it. */
  art?: ReactNode;
  /**
   * Lets tall art (a full-body render) overhang the banner into the content below; the header
   * reserves that overhang as bottom margin. Compact art such as a flag or icon stays inside the banner.
   */
  overhang?: boolean;
  badge?: ReactNode;
  /** Compact chip row shown directly under the title, above the labelled fields. */
  chips?: ReactNode;
  /** Controls aligned to the right of the breadcrumb row, such as a lookup box. */
  actions?: ReactNode;
}

/**
 * Banner shared by every entity page: breadcrumb row, art on the left matching the 20rem sidebar
 * width on lg, a large title, and small uppercase labels over their values.
 */
export function EntityHero({
  title,
  breadcrumbs,
  fields,
  art,
  overhang = false,
  badge,
  chips,
  actions,
}: EntityHeroProps) {
  return (
    <header className={cn("relative mb-8 w-full", art && overhang && "sm:mb-32")}>
      <div className="flex w-full flex-col gap-3 sm:flex-row sm:items-center sm:justify-between sm:gap-6">
        <Breadcrumbs items={breadcrumbs} className="sm:w-auto" />
        {actions ? <div className="w-full sm:max-w-sm">{actions}</div> : null}
      </div>

      <div
        className={cn(
          "relative flex w-full flex-col items-center gap-5 pt-4 text-center sm:flex-row sm:text-left",
          overhang ? "pb-8 sm:h-64 sm:gap-8 sm:py-0" : "pb-2 sm:gap-6 sm:py-6"
        )}
      >
        {art ? (
          overhang ? (
            <div className="relative h-72 w-full shrink-0 sm:h-[calc(100%+7rem)] sm:w-48 sm:self-start md:w-56 lg:w-80">
              <div className="absolute inset-x-0 top-0 bottom-0 flex justify-center sm:top-14">{art}</div>
            </div>
          ) : (
            <div className="flex shrink-0 items-center justify-center sm:px-2">{art}</div>
          )
        ) : null}

        <div className="flex max-w-full min-w-0 flex-1 flex-col items-center gap-4 sm:items-stretch sm:gap-3">
          <div className="flex max-w-full min-w-0 flex-col items-center gap-2 sm:items-start">
            <h1 className="text-foreground max-w-full text-4xl leading-tight font-[700] tracking-[-0.03em] break-words sm:text-6xl">
              {title}
            </h1>
            {badge}
          </div>

          {chips}

          <dl className="flex max-w-full flex-wrap items-start justify-center gap-x-8 gap-y-3 sm:justify-start">
            {fields.map(field => (
              <div
                key={field.label}
                className="flex max-w-full min-w-0 flex-col items-center gap-0.5 sm:items-start"
              >
                <dt className="text-primary font-mono text-[11px] font-medium tracking-[0.1em] uppercase">
                  {field.label}
                </dt>
                <dd className="text-foreground min-w-0 text-base font-semibold tabular-nums">
                  {field.value}
                </dd>
              </div>
            ))}
          </dl>
        </div>
      </div>
    </header>
  );
}
