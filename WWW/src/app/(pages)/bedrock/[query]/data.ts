import { createEntityLoader } from "@/common/entity-page";
import { mcUtilsApi } from "@/common/mc-utils";

export const getBedrockPlayer = createEntityLoader(query => mcUtilsApi.bedrock().player(query));
