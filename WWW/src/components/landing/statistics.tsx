"use client";

import { mcUtilsApi } from "@/common/mc-utils";
import { formatNumberWithCommas } from "@/common/utils";
import { useQuery } from "@tanstack/react-query";
import type { Statistics as StatisticsResponse } from "mcutils-js-api";
import { useEffect, useState } from "react";
import CountUp from "react-countup";

const REFETCH_INTERVAL_MS = 5 * 60 * 1000;
const TICK_INTERVAL_MS = 1000;

export interface StatisticsProps {
  /** Statistics fetched on the server and when they were fetched, so the counters exist before the first client fetch. */
  initialStatistics?: { data: StatisticsResponse; fetchedAt: number };
}

/**
 * Live landing page counters. The server reports each total with its recent growth rate, and the
 * client ticks the displayed value up at that rate until the next fetch.
 */
export default function Statistics({ initialStatistics }: StatisticsProps) {
  const { data, dataUpdatedAt } = useQuery({
    queryKey: ["statistics"],
    queryFn: async () => {
      const { data: statistics, error } = await mcUtilsApi.statistics();
      if (error) {
        throw error;
      }
      return statistics;
    },
    initialData: initialStatistics?.data,
    initialDataUpdatedAt: initialStatistics?.fetchedAt,
    refetchInterval: REFETCH_INTERVAL_MS,
  });

  // The server markup carries the real counts for crawlers but stays invisible, so clients never see
  // it flash before the count-up from zero takes over after hydration.
  const [hydrated, setHydrated] = useState(false);
  const [now, setNow] = useState(() => dataUpdatedAt);
  useEffect(() => {
    setHydrated(true);
    const interval = setInterval(() => setNow(Date.now()), TICK_INTERVAL_MS);
    return () => clearInterval(interval);
  }, []);

  const elapsedSeconds = Math.max(0, now - dataUpdatedAt) / 1000;
  const stats = [
    {
      label: "Players tracked",
      value: data && Math.floor(data.seenPlayers + data.playersPerSecond * elapsedSeconds),
    },
    {
      label: "Skins tracked",
      value: data && Math.floor(data.seenSkins + data.skinsPerSecond * elapsedSeconds),
    },
  ];

  return (
    <dl className="flex flex-wrap items-start justify-center gap-x-12 gap-y-4">
      {stats.map(stat => (
        <div key={stat.label} className="flex flex-col-reverse items-center gap-0.5">
          <dt className="text-muted-foreground text-[13px] font-medium">{stat.label}</dt>
          <dd className="text-foreground text-xl font-medium tabular-nums">
            {stat.value === undefined ? (
              "..."
            ) : hydrated ? (
              <CountUp start={0} end={stat.value} duration={1} separator="," preserveValue />
            ) : (
              <span className="invisible">{formatNumberWithCommas(stat.value)}</span>
            )}
          </dd>
        </div>
      ))}
    </dl>
  );
}
