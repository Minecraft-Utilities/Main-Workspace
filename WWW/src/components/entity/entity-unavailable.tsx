import { PageShell } from "@/components/page-shell";
import { Button } from "@/components/ui/button";
import { StateBlock } from "@/components/ui/state-block";
import Link from "next/link";

export interface EntityUnavailableProps {
  title: string;
  description: string;
  actionHref: string;
  actionLabel: string;
}

/** Page body for an entity the API could not load, with a way back to browsing. */
export function EntityUnavailable({ title, description, actionHref, actionLabel }: EntityUnavailableProps) {
  return (
    <PageShell>
      <StateBlock
        variant="error"
        title={title}
        description={description}
        action={
          <Button asChild variant="secondary">
            <Link href={actionHref}>{actionLabel}</Link>
          </Button>
        }
      />
    </PageShell>
  );
}
