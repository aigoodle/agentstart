import config from './catalog.json';
import presenter from './assets/brand-presenter.png';
import travel from './assets/travel-presenter.png';
export const actors = [
    { id: 'presenter', name: '知夏 · 品牌讲述', description: '柔和棚拍，自然亲和', image: presenter },
    { id: 'travel', name: '小野 · 旅行分享', description: '户外场景，温暖随性', image: travel },
];
export const templates = config.templates;
export const templateCategories = config.categories;
