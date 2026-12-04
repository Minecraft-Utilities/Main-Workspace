import { KeyValueList } from "@/components/ui/key-value-list";
import { Panel } from "@/components/ui/panel";
import type { AsnLookup } from "mcutils-js-api";

export default function IpNetwork({ asn }: { asn: AsnLookup }) {
  return (
    <Panel title="Network" className="w-full">
      <KeyValueList
        groups={[
          {
            items: [
              { label: "Organization", value: asn.asnOrg, copyValue: asn.asnOrg },
              {
                label: "ASN",
                value: asn.asn,
                copyValue: asn.asn,
                tooltip: "The autonomous system number that announces this address.",
              },
              {
                label: "CIDR",
                value: asn.cidr,
                copyValue: asn.cidr,
                tooltip: "The network block this address belongs to.",
              },
            ],
          },
        ]}
      />
    </Panel>
  );
}
