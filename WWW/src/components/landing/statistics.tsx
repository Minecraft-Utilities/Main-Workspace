"use client";

import { formatNumberWithCommas } from "@/common/utils";
import { websocketUrl } from "@/common/websocket-url";
import CountUp from "react-countup";
import useWebSocket from "react-use-websocket";

interface StatisticsValues {
  playersTracked: number;
  trackedSkins: number;
}

export interface StatisticsProps {
  /** Counts rendered on the server so they exist before the socket connects. */
  initialStatistics?: StatisticsValues;
}

export default function Statistics({ initialStatistics }: StatisticsProps) {
  const { lastJsonMessage } = useWebSocket(websocketUrl("ws/statistics"), {
    reconnectAttempts: 1000000000,
    reconnectInterval: 1000,
    retryOnError: true,
  });
  const liveStatistics = lastJsonMessage as StatisticsValues | null;

  const stats = [
    {
      label: "Players tracked",
      value: liveStatistics?.playersTracked ?? initialStatistics?.playersTracked,
      initial: initialStatistics?.playersTracked,
    },
    {
      label: "Skins tracked",
      value: liveStatistics?.trackedSkins ?? initialStatistics?.trackedSkins,
      initial: initialStatistics?.trackedSkins,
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
            ) : liveStatistics ? (
              <CountUp start={stat.initial ?? 0} end={stat.value} preserveValue />
            ) : (
              formatNumberWithCommas(stat.value)
            )}
          </dd>
        </div>
      ))}
    </dl>
  );
}
