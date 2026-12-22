import { useState } from 'react';
import type { ComponentProps } from 'react';
import { Button, Image, Alert } from 'antd';
import { DownloadOutlined } from '@ant-design/icons';
import { useArtifactUrl } from '@agentstart/client/useArtifactUrl';
import { artifactReferenceId, openArtifact } from '@agentstart/client/artifacts';
import { MediaResult, ProgressLine } from './MediaResult';
export function ArtifactImage(props: ComponentProps<typeof Image>) {
 const media = useArtifactUrl(props.src);
 if (media.error) return <Alert type="error" title={media.error} />;
 return <Image {...props} src={media.url} />;
}
export function ArtifactVideo(props: ComponentProps<'video'>) {
 const media = useArtifactUrl(props.src);
 if (media.error) return <Alert type="error" title={media.error} />;
 return <video {...props} src={media.url} />;
}
export function ArtifactDownload({reference, children = '下载文件', ...props}: Omit<ComponentProps<typeof Button>, 'href'> & {reference: string}) {
 const [error, setError] = useState('');
 return <><Button {...props} icon={props.icon ?? <DownloadOutlined />} onClick={() => {void openArtifact(reference, true).catch(e => setError(e instanceof Error ? e.message : '下载失败'));}}>{children}</Button>{error && <span role="alert">{error}</span>}</>;
}
type ArtifactImageProps = {src?: string; alt?: string; title?: string};
function ArtifactImagePreview({src, alt, title, className}: ArtifactImageProps & {className: string}) {
 if (!src || !/^(?:https?:\/\/|\/(?!\/))/i.test(src)) return null;
 return <span className={className}><MediaResult files={[{ kind: 'image', url: src, alt, title }]} /></span>;
}
export function ArtifactMarkdownImage(props: ArtifactImageProps) {
 return <ArtifactImagePreview {...props} className="artifact-markdown-image" />;
}
/** Declarative <agent-image> protocol. Only these attributes reach the image component. */
export function ArtifactHtmlImage({src, alt, title, streamStatus}: ArtifactImageProps & {streamStatus?: 'loading' | 'done'}) {
 if (streamStatus === 'loading') return <ProgressLine>图片加载中…</ProgressLine>;
 return <ArtifactImagePreview src={src} alt={alt} title={title} className="artifact-html-image" />;
}
export function ArtifactMarkdownVideo({ src, title, streamStatus }: ArtifactImageProps & { streamStatus?: 'loading' | 'done' }) {
 if (streamStatus === 'loading') return <ProgressLine>视频加载中…</ProgressLine>;
 if (!src || !/^(?:https?:\/\/|\/(?!\/))/i.test(src)) return null;
 return <MediaResult files={[{ kind: 'video', url: src, alt: title }]} />;
}
export function ArtifactMarkdownLink({href = '', children}: {href?: string; children?: React.ReactNode}) {
 return <a href={href} onClick={event => {if(artifactReferenceId(href)){event.preventDefault();void openArtifact(href, href.includes('download=true'));}}}>{children}</a>;
}
