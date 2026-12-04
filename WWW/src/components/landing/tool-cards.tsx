import { TOOLS } from "@/components/tool-links";
import Card, { CardContent } from "@/components/ui/card";
import Link from "next/link";

const LANDING_TOOLS = [TOOLS.capes, TOOLS.skins, TOOLS.names, TOOLS.ip];

export default function ToolCards() {
  return (
    <div className="grid w-full grid-cols-1 gap-3 sm:grid-cols-2 sm:gap-4 lg:grid-cols-4">
      {LANDING_TOOLS.map(tool => (
        <Link
          key={tool.href}
          href={tool.href}
          className="group focus-visible:outline-ring block rounded-lg focus-visible:outline-2 focus-visible:outline-offset-2"
        >
          <Card className="group-hover:border-border-strong group-focus-visible:border-border-strong h-full transition-[transform,border-color] duration-[120ms] ease-out group-hover:-translate-y-0.5">
            <CardContent className="flex h-full flex-row items-start gap-3 sm:flex-col">
              <tool.icon className="text-muted-foreground mt-0.5 size-5 shrink-0 sm:mt-0" aria-hidden />
              <div className="flex flex-col gap-1">
                <p className="text-foreground text-sm font-semibold">{tool.name}</p>
                <p className="text-text-secondary text-[13px] leading-snug">{tool.description}</p>
              </div>
            </CardContent>
          </Card>
        </Link>
      ))}
    </div>
  );
}
