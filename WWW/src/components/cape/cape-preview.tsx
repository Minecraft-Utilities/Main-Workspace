import { capeRenderUrl } from "@/common/mc-utils";
import { DownloadIcon } from "lucide-react";
import type { Cape } from "mcutils-js-api";
import Image from "next/image";
import Card from "../ui/card";
import DownloadFileButton from "../ui/download-file-button";

export interface CapePreviewProps {
	cape: Cape;
}

export default function CapePreview({ cape }: CapePreviewProps) {
	const capeName = cape.name ?? "Unknown cape";
	const textureFilename = `${cape.textureId}.png`;

	return (
		<>
			<Card className="w-full overflow-hidden p-0">
				<div className="bg-stage relative flex min-h-105 items-center justify-center bg-[radial-gradient(circle_at_50%_42%,var(--stage-highlight),var(--stage)_72%)] p-4">
					<Image
						src={capeRenderUrl(cape.id)}
						alt={`${capeName} render`}
						width={452}
						height={768}
						unoptimized
						className="pixelated h-96 w-auto max-w-full object-contain"
					/>
				</div>
			</Card>

			<section className="bg-card border-border shadow-surface flex min-w-0 flex-col gap-4 rounded-lg border p-4">
				<div className="flex items-center justify-between gap-2">
					<h2 className="text-muted-foreground font-mono text-xs font-medium tracking-[0.12em] uppercase">
						Cape texture
					</h2>
					<DownloadFileButton
						href={cape.textureUrl}
						filename={textureFilename}
						label={`Download ${capeName} texture`}
					>
						<DownloadIcon className="size-4" />
					</DownloadFileButton>
				</div>
				<div className="bg-stage border-border flex items-center justify-center overflow-hidden rounded-md border p-2">
					<Image
						src={cape.textureUrl}
						alt={`${capeName} texture`}
						width={64}
						height={32}
						unoptimized
						className="pixelated h-auto max-h-40 w-full object-contain"
					/>
				</div>
				<p className="text-muted-foreground truncate font-mono text-[11px] leading-4" title={textureFilename}>
					{textureFilename}
				</p>
			</section>
		</>
	);
}
