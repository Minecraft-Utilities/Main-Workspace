import dayjs from "dayjs";
import advancedFormat from "dayjs/plugin/advancedFormat.js";
import localeData from "dayjs/plugin/localeData.js";
import utc from "dayjs/plugin/utc.js";

dayjs.extend(utc);
dayjs.extend(advancedFormat);
dayjs.extend(localeData);

const JUST_NOW = "just now";
const JUST_NOW_THRESHOLD_SECONDS = 5;

const TIME_UNITS = [
  { unit: "year", short: "y", seconds: 60 * 60 * 24 * 365 },
  { unit: "month", short: "mo", seconds: 60 * 60 * 24 * 30 },
  { unit: "day", short: "d", seconds: 60 * 60 * 24 },
  { unit: "hour", short: "h", seconds: 60 * 60 },
  { unit: "minute", short: "m", seconds: 60 },
  { unit: "second", short: "s", seconds: 1 },
] as const;

function getOrdinalSuffix(value: number): string {
  if (value > 3 && value < 21) {
    return "th";
  }
  switch (value % 10) {
    case 1:
      return "st";
    case 2:
      return "nd";
    case 3:
      return "rd";
    default:
      return "th";
  }
}

dayjs.localeData().ordinal = (value: number) => `${value}${getOrdinalSuffix(value)}`;

/**
 * Returns the elapsed time in at most two short units, e.g. "1d, 4h ago".
 */
export function timeAgo(input: Date, maxUnits: number = 2): string {
  const deltaSeconds = Math.floor((Date.now() - new Date(input).getTime()) / 1000);

  if (deltaSeconds <= JUST_NOW_THRESHOLD_SECONDS) {
    return JUST_NOW;
  }

  const result: string[] = [];
  let remainingSeconds = deltaSeconds;

  for (const { short, seconds } of TIME_UNITS) {
    const count = Math.floor(remainingSeconds / seconds);
    if (count > 0) {
      result.push(`${count}${short}`);
      remainingSeconds -= count * seconds;
    }
    if (result.length === maxUnits) {
      break;
    }
  }

  return `${result.join(", ")} ago`;
}

/**
 * Returns the elapsed time as a single rounded unit, e.g. "3m ago" (compact) or
 * "6 months ago" (long).
 */
export function timeAgoRounded(input: Date, compact: boolean = true): string {
  const deltaSeconds = Math.floor((Date.now() - new Date(input).getTime()) / 1000);

  if (deltaSeconds <= JUST_NOW_THRESHOLD_SECONDS) {
    return JUST_NOW;
  }

  const { unit, short, seconds } =
    TIME_UNITS.find(entry => deltaSeconds >= entry.seconds) ?? TIME_UNITS[TIME_UNITS.length - 1];
  const count = Math.max(1, Math.round(deltaSeconds / seconds));

  return compact ? `${count}${short} ago` : `${count} ${unit}${count === 1 ? "" : "s"} ago`;
}

/**
 * Formats a UTC date using one of the supported display formats.
 */
export function formatDate(
  date: Date,
  format:
    | "MMMM YYYY"
    | "DD MMMM YYYY"
    | "DD-MM-YYYY"
    | "dddd, DD MMM, YYYY"
    | "DD MMMM YYYY HH:mm"
    | "DD/MM/YYYY, HH:mm:ss"
    | "Do MMMM, YYYY"
    | "Do MMMM, YYYY HH:mm"
    | "Do MM, YYYY HH:mm a"
    | "Do MMMM, YYYY HH:mm a"
    | "Do MM, YYYY" = "MMMM YYYY"
): string {
  const formatMap = {
    "MMMM YYYY": "MMMM YYYY",
    "DD MMMM YYYY": "D MMMM YYYY",
    "DD-MM-YYYY": "DD-MM-YYYY",
    "dddd, DD MMM, YYYY": "dddd, D MMM, YYYY",
    "DD MMMM YYYY HH:mm": "D MMMM YYYY HH:mm",
    "DD/MM/YYYY, HH:mm:ss": "DD/MM/YYYY, HH:mm:ss",
    "Do MMMM, YYYY": "Do MMMM, YYYY",
    "Do MMMM, YYYY HH:mm": "Do MMMM, YYYY HH:mm",
    "Do MMMM, YYYY HH:mm a": "Do MMMM, YYYY HH:mm a",
    "Do MM, YYYY": "Do MM, YYYY",
    "Do MM, YYYY HH:mm a": "Do MM, YYYY HH:mm a",
  };

  return dayjs(date)
    .utc()
    .format(formatMap[format] ?? "MMM D, YYYY");
}
