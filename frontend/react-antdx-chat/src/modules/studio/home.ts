import { defineHomeContent } from "../../platform/home-content";
import config from "./home.json";
import presenter from "./assets/presenter.png";
import travel from "./assets/travel.png";
import campaign from "./assets/campaign.png";

export const homeContent = defineHomeContent(config, { presenter, travel, campaign });
