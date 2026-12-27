import { ChatFileCard, InlinePanel } from './ChatFileCard';
import { ArtifactHtmlImage, ArtifactMarkdownImage, ArtifactMarkdownLink, ArtifactMarkdownVideo } from './ArtifactMediaViews';

export * from './ChatFileCard';
export * from './fileCards';
export type { BusinessCardData } from './filePreview';
export * from './ArtifactMediaViews';
export * from './MediaResult';
export { artifactMessageMarkdown } from '@agentstart/client/artifacts';

/** The same media renderers are used by every chat surface. */
export const ARTIFACT_MEDIA_COMPONENTS = {
    img: ArtifactMarkdownImage,
    a: ArtifactMarkdownLink,
    video: ArtifactMarkdownVideo,
    'agent-video': ArtifactMarkdownVideo,
    'agent-file': ChatFileCard,
    'build-panel': InlinePanel,
    'agent-image': ArtifactHtmlImage,
};
