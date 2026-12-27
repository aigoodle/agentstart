import shortClip from './assets/citrus-motion-5.mp4';
import longClip from './assets/citrus-motion-10.mp4';

export { default as imageAsset } from './assets/citrus-campaign.png';
export const videoAsset = (duration: number) => duration === 10 ? longClip : shortClip;
