"use client";

import { CopyButton } from "@/components/ui/copy-button";
import { Panel } from "@/components/ui/panel";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import type { BedrockServer, JavaServer } from "mcutils-js-api";
import Image from "next/image";
import { useState } from "react";

type MotdVariant = "rendered" | "minimessage" | "text";

interface ServerMotdProps {
  server: JavaServer | BedrockServer;
}

export default function ServerMotd({ server }: ServerMotdProps) {
  const motd = server.motd;
  const options: { value: MotdVariant; label: string }[] = [];

  if (motd?.preview) {
    options.push({ value: "rendered", label: "Rendered" });
  }
  if (motd?.raw?.length) {
    options.push({ value: "minimessage", label: "MiniMessage" });
  }
  if (motd?.clean?.length) {
    options.push({ value: "text", label: "Plain text" });
  }

  const defaultVariant = options[0]?.value ?? "text";
  const [variant, setVariant] = useState<MotdVariant>(defaultVariant);
  const [syncedHostname, setSyncedHostname] = useState(server.hostname);

  if (server.hostname !== syncedHostname) {
    setSyncedHostname(server.hostname);
    setVariant(defaultVariant);
  }

  if (!motd || options.length === 0) {
    return null;
  }

  const activeVariant = options.some(option => option.value === variant) ? variant : options[0].value;
  const lines = activeVariant === "minimessage" ? motd.raw.join("\n") : (motd.clean ?? []).join("\n");

  return (
    <Panel
      title="MOTD"
      flush
      className="w-full"
      actions={
        options.length > 1 ? (
          <Select value={activeVariant} onValueChange={value => setVariant(value as MotdVariant)}>
            <SelectTrigger size="sm" aria-label="MOTD format" className="h-8 text-xs">
              <SelectValue />
            </SelectTrigger>
            <SelectContent align="end">
              {options.map(option => (
                <SelectItem key={option.value} value={option.value}>
                  {option.label}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        ) : undefined
      }
    >
      {activeVariant === "rendered" ? (
        <div className="bg-stage border-border flex items-center justify-center border-t bg-[radial-gradient(circle_at_50%_40%,var(--stage-highlight),var(--stage)_75%)]">
          <Image
            src={motd.preview}
            alt={`${server.hostname} MOTD preview`}
            width={768}
            height={87}
            className="pixelated h-auto w-full object-contain"
            priority
          />
        </div>
      ) : (
        <div className="border-border relative border-t">
          <pre className="text-foreground overflow-x-auto p-4 pr-12 font-mono text-xs leading-5 break-words whitespace-pre-wrap">
            {lines}
          </pre>
          <CopyButton
            variant="icon"
            value={lines}
            label="MOTD"
            className="text-muted-foreground absolute top-2 right-2"
          />
        </div>
      )}
    </Panel>
  );
}
