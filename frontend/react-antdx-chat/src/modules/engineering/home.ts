import { defineHomeContent } from "../../platform/home-content";
import config from "./home.json";
import overview from "../../../docs/screenshots/engineering.png";

export const homeContent = defineHomeContent(config, { overview });
