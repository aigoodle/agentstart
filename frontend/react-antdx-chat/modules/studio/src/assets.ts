export const imageAsset = `${import.meta.env.BASE_URL}demo/citrus-campaign.png`;
export const videoAsset = (duration: number) =>
    `${import.meta.env.BASE_URL}demo/citrus-motion-${duration === 10 ? 10 : 5}.mp4`;
