import { defineHomeContent } from '@agentstart/sdk/home-content';
import config from './home.json';
import presenter from './assets/brand-presenter.png';
import travel from './assets/travel-presenter.png';
export const homeContent = defineHomeContent(config, { presenter, travel });
