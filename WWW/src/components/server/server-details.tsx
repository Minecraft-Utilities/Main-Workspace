import { cn } from "@/common/utils";
import SimpleTooltip from "@/components/simple-tooltip";
import { Panel } from "@/components/ui/panel";
import { Info } from "lucide-react";
import type { BedrockServer, JavaServer, Platform } from "mcutils-js-api";

export interface ServerDetailsProps {
  server: JavaServer | BedrockServer;
  edition: Platform;
}

interface StatusFlag {
  label: string;
  enabled: boolean;
  tooltip: string;
}

function StatusPill({ flag }: { flag: StatusFlag }) {
  return (
    <li className="border-border/60 bg-muted/30 flex min-w-0 items-center justify-between gap-2 rounded-md border px-3 py-2">
      <span className="text-muted-foreground flex min-w-0 items-center gap-1.5 text-[13px] font-medium">
        <span className="truncate">{flag.label}</span>
        <SimpleTooltip display={flag.tooltip} side="top" className="w-auto">
          <Info className="text-text-faint size-3.5 shrink-0" aria-hidden />
        </SimpleTooltip>
      </span>
      <span
        className={cn(
          "inline-flex shrink-0 items-center gap-1.5 rounded-full px-2 py-0.5 text-xs font-medium",
          flag.enabled ? "bg-emerald-500/15 text-emerald-300" : "bg-muted text-muted-foreground"
        )}
      >
        <span className={cn("size-1.5 rounded-full", flag.enabled ? "bg-emerald-400" : "bg-muted-foreground/60")} />
        {flag.enabled ? "Yes" : "No"}
      </span>
    </li>
  );
}

/** Chat policy and status flags rendered as a grid of status pills. */
export function ServerDetails({ server, edition }: ServerDetailsProps) {
  if (edition !== "JAVA") {
    return null;
  }

  const javaServer = server as JavaServer;
  const flags: StatusFlag[] = [
    {
      label: "Chat reports blocked",
      enabled: Boolean(javaServer.preventsChatReports),
      tooltip:
        "When enabled, the server hides the report option for players by declaring that chat cannot be reported to Mojang.",
    },
    {
      label: "Secure chat",
      enabled: Boolean(javaServer.enforcesSecureChat),
      tooltip:
        "When enabled, the server only accepts clients that support signed chat, so other players can verify who sent each message.",
    },
    {
      label: "Chat previews",
      enabled: Boolean(javaServer.previewsChat),
      tooltip:
        "When enabled, the server receives chat messages as they are typed and sends back a styled preview. Messages are transmitted to the server before being sent.",
    },
    {
      label: "Mojang blocked",
      enabled: Boolean(javaServer.mojangBlocked),
      tooltip: "When enabled, Mojang services cannot reach this server address.",
    },
    {
      label: "Modded",
      enabled: Boolean(javaServer.modded),
      tooltip: "When enabled, the server advertises Forge or NeoForge data when players connect.",
    },
  ];

  return (
    <Panel title="Details" className="w-full">
      <ul className="grid grid-cols-1 gap-2">
        {flags.map(flag => (
          <StatusPill key={flag.label} flag={flag} />
        ))}
      </ul>
    </Panel>
  );
}
