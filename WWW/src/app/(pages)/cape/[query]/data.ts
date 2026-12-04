import { createEntityLoader } from "@/common/entity-page";
import { mcUtilsApi } from "@/common/mc-utils";

export const getCape = createEntityLoader(query => mcUtilsApi.cape().fetch(query));
