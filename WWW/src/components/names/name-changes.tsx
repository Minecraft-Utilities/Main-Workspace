"use client";

import { mcUtilsApi, skinHeadUrl } from "@/common/mc-utils";
import { playerPath } from "@/common/routes";
import { formatDate } from "@/common/time-utils";
import { websocketUrl } from "@/common/websocket-url";
import SimpleLink from "@/components/simple-link";
import TimeAgo from "@/components/time-ago";
import Card, { CardContent, CardHeader } from "@/components/ui/card";
import SimpleTooltip from "@/components/ui/simple-tooltip";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowRightIcon } from "lucide-react";
import type { RecentUsernameChange } from "mcutils-js-api";
import Image from "next/image";
import { useEffect, useRef } from "react";
import useWebSocket from "react-use-websocket";

const TOTAL_NAME_CHANGES_TO_SHOW = 50;
const RECENT_NAME_CHANGES_QUERY_KEY = ["recentNameChanges"] as const;

export default function NameChanges({
  nameChanges: initialNameChanges,
}: {
  nameChanges: RecentUsernameChange[];
}) {
  const queryClient = useQueryClient();
  const hasConnectedRef = useRef(false);

  const { data: nameChanges = initialNameChanges, refetch } = useQuery({
    queryKey: RECENT_NAME_CHANGES_QUERY_KEY,
    queryFn: async () => {
      const { data, error } = await mcUtilsApi.player().nameChanges();
      if (error) throw error;
      return data;
    },
    initialData: initialNameChanges,
  });

  const { lastJsonMessage } = useWebSocket<RecentUsernameChange>(websocketUrl("ws/name-changes"), {
    reconnectAttempts: Infinity,
    reconnectInterval: 1000,
    retryOnError: true,
    onOpen: () => {
      if (hasConnectedRef.current) {
        void refetch();
      } else {
        hasConnectedRef.current = true;
      }
    },
  });

  useEffect(() => {
    if (!lastJsonMessage) return;

    queryClient.setQueryData<RecentUsernameChange[]>(RECENT_NAME_CHANGES_QUERY_KEY, prev =>
      [lastJsonMessage, ...(prev ?? initialNameChanges)].slice(0, TOTAL_NAME_CHANGES_TO_SHOW)
    );
  }, [lastJsonMessage, queryClient, initialNameChanges]);

  return (
    <Card className="w-full overflow-hidden p-0">
      <CardHeader className="flex items-center justify-between gap-2">
        <span className="whitespace-nowrap">Name history</span>
        <span className="text-muted-foreground truncate tracking-normal normal-case">
          Showing latest {TOTAL_NAME_CHANGES_TO_SHOW}
        </span>
      </CardHeader>
      <CardContent className="p-0">
        <div className="divide-border/60 divide-y">
          {nameChanges.map(change => (
            <div key={change.playerId} className="flex items-center gap-2 px-3 py-2">
              <SimpleLink
                href={playerPath(change.newUsername)}
                className="bg-muted/40 size-[22px] shrink-0 overflow-hidden rounded-sm"
              >
                <Image
                  unoptimized
                  src={skinHeadUrl(change.playerId, 64)}
                  alt={change.newUsername}
                  width={22}
                  height={22}
                  className="size-[22px] rounded-sm"
                />
              </SimpleLink>

              <div className="flex min-w-0 flex-1 flex-col-reverse items-start text-sm sm:flex-row sm:items-center sm:gap-1.5">
                <span className="text-muted-foreground max-w-full truncate text-xs sm:text-sm">
                  <span className="sm:hidden">was </span>
                  {change.previousUsername}
                </span>
                <ArrowRightIcon
                  className="text-muted-foreground hidden size-3 shrink-0 sm:block"
                  aria-hidden
                />
                <SimpleLink
                  href={playerPath(change.newUsername)}
                  className="text-foreground max-w-full truncate font-medium hover:underline"
                >
                  {change.newUsername}
                </SimpleLink>
              </div>

              <SimpleTooltip
                display={`Name change seen on ${formatDate(new Date(change.timestamp), "Do MMMM, YYYY HH:mm a")}`}
              >
                <span className="text-muted-foreground shrink-0 text-xs">
                  <TimeAgo short date={new Date(change.timestamp)} />
                </span>
              </SimpleTooltip>
            </div>
          ))}
        </div>
      </CardContent>
    </Card>
  );
}
