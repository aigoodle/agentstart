import { defineHomeContent } from "@agentstart/sdk/home-content";
import config from "./home.json";
import presenter from "./assets/presenter.webp";
import storyboard from "./assets/storyboard.webp";
import travel from "./assets/travel.webp";
import campaign from "./assets/campaign.webp";

export const homeContent = defineHomeContent(config, { presenter, travel, campaign, storyboard });
