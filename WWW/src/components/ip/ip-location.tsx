import { CopyButton } from "@/components/copy-button";
import { Panel } from "@/components/ui/panel";
import type { GeoLocation } from "mcutils-js-api";

function mapUrl(lat: number, lon: number): string {
  const dLon = 0.6;
  const dLat = 0.35;
  const bbox = [lon - dLon, lat - dLat, lon + dLon, lat + dLat].join("%2C");
  return `https://www.openstreetmap.org/export/embed.html?bbox=${bbox}&layer=mapnik&marker=${lat}%2C${lon}`;
}

export default function IpLocation({ location }: { location: GeoLocation }) {
  const { latitude, longitude } = location;

  if (latitude == null || longitude == null) {
    return null;
  }

  const coordinates = `${latitude.toFixed(4)}, ${longitude.toFixed(4)}`;

  return (
    <Panel title="Location" flush className="w-full">
      <div className="border-border relative h-72 w-full border-y">
        <iframe
          title={`Map of ${location.city ?? location.country}`}
          src={mapUrl(latitude, longitude)}
          loading="lazy"
          className="size-full border-0 [filter:invert(0.92)_hue-rotate(180deg)_saturate(0.7)_brightness(0.9)]"
        />
        <div className="from-card/40 pointer-events-none absolute inset-0 bg-gradient-to-t to-transparent" />
      </div>
      <div className="flex items-center justify-between gap-2 px-4 py-2">
        <span className="text-muted-foreground font-mono text-[11px] font-medium tracking-[0.12em] uppercase">
          Coordinates
        </span>
        <span className="flex min-w-0 items-center gap-1 text-sm tabular-nums">
          {coordinates}
          <CopyButton value={coordinates} label="Copy coordinates" variant="icon" className="size-8 shrink-0" />
        </span>
      </div>
    </Panel>
  );
}
