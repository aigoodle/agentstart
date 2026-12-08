import { defineHomeContent } from "@agentstart/sdk/home-content";
import config from "./home.json";
import overview from "./assets/overview.png";

export const homeContent = defineHomeContent(config, { overview });
