"use client";

import { mcUtilsApi } from "@/common/mc-utils";
import { formatDate } from "@/common/time-utils";
import { formatNumberWithCommas } from "@/common/utils";
import EntityOwnersPagination from "@/components/entity/entity-owners-pagination";
import TimeAgo from "@/components/time-ago";
import Card, { CardContent, CardHeader } from "@/components/ui/card";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { StateBlock } from "@/components/ui/state-block";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import type { CapeOwnerPage, OwnerSort } from "mcutils-js-api";
import Link from "next/link";
import { useState } from "react";

const OWNER_SORT_OPTIONS: { value: OwnerSort; label: string }[] = [
  { value: "newest", label: "Newest" },
  { value: "oldest", label: "Oldest" },
  { value: "username", label: "A-Z" },
];

const EMPTY_DESCRIPTION: Record<EntityOwnersProps["kind"], string> = {
  cape: "Nobody has been seen wearing this cape yet.",
  skin: "Nobody has been seen using this skin yet.",
};

export type OwnerPage = CapeOwnerPage & { page: number };

export interface EntityOwnersProps {
  kind: "cape" | "skin";
  id: number | string;
  /** Owner count shown until the first page of owners loads. */
  initialTotal?: number;
  /** First page of owners rendered on the server, so the list is in the HTML without JavaScript. */
  initialData?: OwnerPage;
}

/**
 * Sortable and paginated list of the players who own a cape or use a skin.
 *
 * Sorting and paging each fetch a page from the paginated owners endpoint, so the list
 * does not carry every owner of a large entity in the page payload.
 */
export default function EntityOwners({ kind, id, initialTotal = 0, initialData }: EntityOwnersProps) {
  const [sort, setSort] = useState<OwnerSort>("newest");
  const [page, setPage] = useState(1);
  const isInitialPage = page === 1 && sort === "newest";

  const { data, error } = useQuery({
    queryKey: [`${kind}Owners`, String(id), page, sort],
    queryFn: async () => {
      const options = { page, sort };
      const result =
        kind === "cape"
          ? await mcUtilsApi.cape().owners(id, options)
          : await mcUtilsApi.skin().owners(id, options);
      if (result.error) {
        throw result.error;
      }
      return { ...result.data, page };
    },
    placeholderData: keepPreviousData,
    initialData: isInitialPage ? initialData : undefined,
  });

  const totalItems = data?.totalItems ?? initialTotal;
  const currentPage = data?.page ?? page;
  const itemsPerPage = data?.itemsPerPage ?? 0;
  const firstItem = data?.items.length ? (currentPage - 1) * itemsPerPage + 1 : 0;
  const lastItem = data ? Math.min(currentPage * itemsPerPage, totalItems) : 0;
  const range = `${formatNumberWithCommas(firstItem)}-${formatNumberWithCommas(lastItem)} of ${formatNumberWithCommas(totalItems)}`;

  return (
    <Card className="h-fit w-full overflow-hidden p-0">
      <CardHeader className="h-auto min-h-11 flex-wrap justify-between gap-2 py-1">
        <div className="flex min-w-0 items-center gap-2">
          <span>Owners</span>
          <span className="text-muted-foreground truncate text-xs font-medium tabular-nums">
            {formatNumberWithCommas(totalItems)}
          </span>
        </div>
        <div className="flex items-center gap-2">
          <Select
            value={sort}
            onValueChange={value => {
              setSort(value as OwnerSort);
              setPage(1);
            }}
          >
            <SelectTrigger className="min-w-32 shrink-0" aria-label="Sort owners">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {OWNER_SORT_OPTIONS.map(option => (
                <SelectItem key={option.value} value={option.value}>
                  {option.label}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </div>
      </CardHeader>

      <CardContent className="p-0">
        {error && !data ? (
          <div className="p-4">
            <StateBlock
              variant="error"
              title="Owners unavailable"
              description="The owner list could not be loaded. Try again in a moment."
              className="border-0 bg-transparent px-0 shadow-none"
            />
          </div>
        ) : !data ? (
          <p role="status" className="text-muted-foreground px-4 py-8 text-center text-sm">
            Loading owners...
          </p>
        ) : data.items.length === 0 ? (
          <div className="p-4">
            <StateBlock
              variant="empty"
              title="No owners recorded yet"
              description={EMPTY_DESCRIPTION[kind]}
              className="border-0 bg-transparent px-0 shadow-none"
            />
          </div>
        ) : (
          <ul className="grid md:grid-cols-2">
            {data.items.map(owner => (
              <li key={owner.uuid} className="border-border/60 border-b md:odd:border-r">
                <Link
                  href={`/player/${encodeURIComponent(owner.username)}`}
                  className="group hover:bg-control-hover focus-visible:outline-ring flex min-w-0 items-center gap-3 px-4 py-2 transition-colors duration-[120ms] ease-out focus-visible:outline-2 focus-visible:outline-offset-[-2px]"
                >
                  <img
                    src={mcUtilsApi.player().skinUrl(owner.uuid, "FACE", { size: 64 })}
                    alt=""
                    onError={event => {
                      event.currentTarget.style.visibility = "hidden";
                    }}
                    width={32}
                    height={32}
                    loading="lazy"
                    className="pixelated bg-stage size-8 shrink-0 rounded-sm object-contain"
                  />
                  <span className="text-foreground group-hover:text-link min-w-0 flex-1 truncate text-sm font-medium">
                    {owner.username}
                  </span>
                  <time
                    dateTime={owner.firstSeen}
                    title={formatDate(new Date(owner.firstSeen), "Do MMMM, YYYY HH:mm a")}
                    className="text-muted-foreground shrink-0 text-xs tabular-nums"
                  >
                    <TimeAgo short date={new Date(owner.firstSeen)} />
                  </time>
                </Link>
              </li>
            ))}
          </ul>
        )}

        {data && data.items.length > 0 ? (
          <div className="border-border border-t px-4 py-3">
            <p className="text-muted-foreground mb-2 text-center text-xs tabular-nums">{range}</p>
            {data.totalPages > 1 ? (
              <EntityOwnersPagination
                page={currentPage}
                totalItems={data.totalItems}
                itemsPerPage={data.itemsPerPage}
                hrefForPage={targetPage => `/${kind}/${id}?page=${targetPage}&sort=${sort}`}
                onPageChange={setPage}
              />
            ) : null}
          </div>
        ) : null}
      </CardContent>
    </Card>
  );
}
