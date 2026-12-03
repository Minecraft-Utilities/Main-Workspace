"use client";

import { mcUtilsApi } from "@/common/mc-utils";
import { formatNumberWithCommas } from "@/common/utils";
import { useEffect, useState } from "react";
import CountUp from "react-countup";

interface StatisticsValues {
  playersTracked: number;
  trackedSkins: number;
}

export interface StatisticsProps {
  /** Counts rendered on the server so they exist before the first poll completes. */
  initialStatistics?: StatisticsValues;
}

const POLL_INTERVAL_MS = 15_000;
/** Samples older than this are dropped so the velocity follows recent activity. */
const VELOCITY_WINDOW_MS = 120_000;

interface Sample {
  values: StatisticsValues;
  time: number;
}

const KEYS: (keyof StatisticsValues)[] = ["playersTracked", "trackedSkins"];

async function fetchStatistics(): Promise<StatisticsValues | undefined> {
  const { data } = await mcUtilsApi.statistics();
  return data ? { playersTracked: data.seenPlayers, trackedSkins: data.seenSkins } : undefined;
}

/**
 * Smoothly ticking counters: polls the real totals, derives a velocity from recent samples and
 * extrapolates between polls, so the numbers keep moving instead of jumping on each update.
 * Never ticks backwards, even if a poll lands below the extrapolated value.
 */
function useVelocityStatistics(initial: StatisticsValues | undefined) {
  const [displayed, setDisplayed] = useState(initial);

  useEffect(() => {
    let samples: Sample[] = initial ? [{ values: initial, time: performance.now() }] : [];
    let shown = initial;
    let frame = 0;

    const poll = async () => {
      const values = await fetchStatistics();
      if (values) {
        const now = performance.now();
        samples = [
          ...samples.filter(sample => now - sample.time <= VELOCITY_WINDOW_MS),
          { values, time: now },
        ];
      }
    };
    const interval = setInterval(poll, POLL_INTERVAL_MS);
    void poll();

    const tick = () => {
      if (samples.length > 0) {
        const oldest = samples[0];
        const latest = samples[samples.length - 1];
        const elapsed = latest.time - oldest.time;
        const sinceLatest = performance.now() - latest.time;
        const next = {} as StatisticsValues;
        for (const key of KEYS) {
          const velocity = elapsed > 0 ? (latest.values[key] - oldest.values[key]) / elapsed : 0;
          // Capped so a stalled feed can't run away from the real total.
          const projected = Math.min(sinceLatest, POLL_INTERVAL_MS * 2) * velocity + latest.values[key];
          next[key] = Math.max(shown?.[key] ?? 0, Math.floor(projected));
        }
        if (!shown || KEYS.some(key => next[key] !== shown![key])) {
          shown = next;
          setDisplayed(next);
        }
      }
      frame = requestAnimationFrame(tick);
    };
    frame = requestAnimationFrame(tick);

    return () => {
      clearInterval(interval);
      cancelAnimationFrame(frame);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  return displayed;
}

function StatisticValue({
  value,
  introDone,
  onIntroDone,
}: {
  value: number | undefined;
  introDone: boolean;
  onIntroDone: () => void;
}) {
  if (value === undefined) {
    return "...";
  }
  if (introDone) {
    return formatNumberWithCommas(value);
  }
  return <CountUp start={0} end={value} separator="," preserveValue onEnd={onIntroDone} />;
}

export default function Statistics({ initialStatistics }: StatisticsProps) {
  // The server markup carries the real counts for crawlers but stays invisible, so clients never see
  // it flash before the count-up from zero takes over after hydration.
  const [hydrated, setHydrated] = useState(false);
  const [introDone, setIntroDone] = useState(false);
  useEffect(() => {
    setHydrated(true);
  }, []);

  const statistics = useVelocityStatistics(initialStatistics);

  const stats = [
    { label: "Players tracked", value: statistics?.playersTracked },
    { label: "Skins tracked", value: statistics?.trackedSkins },
  ];

  return (
    <dl className="flex flex-wrap items-start justify-center gap-x-12 gap-y-4">
      {stats.map(stat => (
        <div key={stat.label} className="flex flex-col-reverse items-center gap-0.5">
          <dt className="text-muted-foreground text-[13px] font-medium">{stat.label}</dt>
          <dd className="text-foreground text-xl font-medium tabular-nums">
            {hydrated || stat.value === undefined ? (
              <StatisticValue
                value={stat.value}
                introDone={introDone}
                onIntroDone={() => setIntroDone(true)}
              />
            ) : (
              <span className="invisible">{formatNumberWithCommas(stat.value)}</span>
            )}
          </dd>
        </div>
      ))}
    </dl>
  );
}
