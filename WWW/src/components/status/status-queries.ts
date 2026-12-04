import { mcUtilsLiveApi } from "@/common/mc-utils";
import { queryOptions } from "@tanstack/react-query";

/** Query for one service's hourly history; always live, since the history grows every hour. */
export function statusHistoryQuery(serviceId: string) {
  return queryOptions({
    queryKey: ["statusHistory", serviceId],
    queryFn: async () => {
      const result = await mcUtilsLiveApi.status().history(serviceId);
      if (result.error) {
        throw result.error;
      }
      return result.data;
    },
  });
}
