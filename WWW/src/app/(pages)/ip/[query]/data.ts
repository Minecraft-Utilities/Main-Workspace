import { createEntityLoader } from "@/common/entity-page";
import { mcUtilsApi } from "@/common/mc-utils";

export const getIp = createEntityLoader(query => mcUtilsApi.ipLookup(query));
