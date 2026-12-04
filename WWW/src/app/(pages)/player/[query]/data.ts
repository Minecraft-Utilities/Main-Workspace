import { createEntityLoader } from "@/common/entity-page";
import { mcUtilsApi } from "@/common/mc-utils";

export const getPlayer = createEntityLoader(query => mcUtilsApi.player().fetch(query, "FULL"));
