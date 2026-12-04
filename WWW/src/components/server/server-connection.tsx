import { isSrvRecord, type ServerEntry } from "@/common/server";
import TimeAgo from "@/components/time-ago";
import { CopyButton } from "@/components/ui/copy-button";
import { Panel } from "@/components/ui/panel";
import Link from "next/link";
import type { ReactNode } from "react";

interface ConnectionField {
  label: string;
  value: ReactNode;
  copyValue?: string;
}

function ConnectionFieldItem({ field }: { field: ConnectionField }) {
  return (
    <div className="min-w-0">
      <dt className="text-muted-foreground font-mono text-[11px] font-medium tracking-[0.12em] uppercase">
        {field.label}
      </dt>
      <dd className="text-foreground mt-1 flex min-w-0 items-center gap-1 text-sm tabular-nums">
        <span className="min-w-0 truncate">{field.value}</span>
        {field.copyValue ? (
          <CopyButton
            value={field.copyValue}
            label={field.label}
            variant="icon"
            className="-my-2 size-8 shrink-0"
          />
        ) : null}
      </dd>
    </div>
  );
}

/** Connection details for the server, with the resolved IP linked to the IP lookup page. */
export function ServerConnection({ entry }: { entry: ServerEntry }) {
  const { server } = entry;

  const fields: ConnectionField[] = [
    { label: "Hostname", value: server.hostname, copyValue: server.hostname },
    {
      label: "IP address",
      value: (
        <Link
          href={`/ip/${encodeURIComponent(server.ip)}`}
          className="text-link focus-visible:outline-ring rounded-sm hover:underline focus-visible:outline-2 focus-visible:outline-offset-2"
        >
          {server.ip}
        </Link>
      ),
      copyValue: server.ip,
    },
    { label: "Port", value: String(server.port) },
    {
      label: "Version",
      value:
        entry.edition === "JAVA"
          ? `${entry.server.version.protocolName ?? entry.server.version.name} (${entry.server.version.protocol})`
          : entry.server.version.name,
    },
    ...(entry.edition === "JAVA" && entry.server.modded
      ? [{ label: "Mods", value: `${entry.server.forgeData?.mods?.length ?? 0} mods` }]
      : []),
    ...(entry.edition === "BEDROCK" && entry.server.gamemode?.name
      ? [{ label: "Gamemode", value: entry.server.gamemode.name }]
      : []),
    { label: "SRV record", value: server.records.some(isSrvRecord) ? "Yes" : "No" },
    ...(server.location?.country ? [{ label: "Location", value: server.location.country }] : []),
    { label: "Cached", value: server.cached ? <TimeAgo date={new Date(server.cachedTime)} /> : "No" },
  ];

  return (
    <Panel title="Connection" className="w-full">
      <dl className="grid grid-cols-2 gap-x-4 gap-y-4 sm:grid-cols-3">
        {fields.map(field => (
          <ConnectionFieldItem key={field.label} field={field} />
        ))}
      </dl>
    </Panel>
  );
}
