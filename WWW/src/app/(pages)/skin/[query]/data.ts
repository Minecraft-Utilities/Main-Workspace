import { createEntityLoader } from "@/common/entity-page";
import { mcUtilsApi } from "@/common/mc-utils";

export const getSkin = createEntityLoader(query => mcUtilsApi.skin().fetch(query));
