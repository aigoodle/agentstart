import { useState } from 'react';
import type { ComponentProps } from 'react';
import { Button, Image, Alert } from 'antd';
import { DownloadOutlined } from '@ant-design/icons';
import { useArtifactUrl } from '@agentstart/client/useArtifactUrl';
import { artifactReferenceId, openArtifact } from '@agentstart/client/artifacts';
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
 if (!src) return null;
 return <span className={className} style={{display: 'inline-flex', flexDirection: 'column', gap: 8, maxWidth: '100%', marginBlock: 8}}>
  <ArtifactImage src={src} alt={alt || '生成的图片'} title={title} style={{maxWidth: '100%', maxHeight: 520, objectFit: 'contain', borderRadius: 8}} />
  {artifactReferenceId(src) && <ArtifactDownload reference={src} size="small" type="link" style={{alignSelf: 'flex-start'}}>下载图片</ArtifactDownload>}
 </span>;
}
export function ArtifactMarkdownImage(props: ArtifactImageProps) {
 return <ArtifactImagePreview {...props} className="artifact-markdown-image" />;
}
/** Declarative <agent-image> protocol. Only these attributes reach the image component. */
export function ArtifactHtmlImage({src, alt, title, streamStatus}: ArtifactImageProps & {streamStatus?: 'loading' | 'done'}) {
 if (streamStatus === 'loading') return <span className="artifact-html-image" role="status">图片加载中…</span>;
 // Custom tags must never turn an arbitrary protocol or HTML attribute into executable content.
 if (!src || !(/^(?:https?:\/\/|\/(?!\/))/i.test(src))) return null;
 return <ArtifactImagePreview src={src} alt={alt} title={title} className="artifact-html-image" />;
}
export function ArtifactMarkdownLink({href = '', children}: {href?: string; children?: React.ReactNode}) {
 return <a href={href} onClick={event => {if(artifactReferenceId(href)){event.preventDefault();void openArtifact(href, href.includes('download=true'));}}}>{children}</a>;
}
/** One registry for every chat surface; future media tags belong here. */
export const ARTIFACT_MEDIA_COMPONENTS = {
 img: ArtifactMarkdownImage,
 a: ArtifactMarkdownLink,
 video: ArtifactVideo,
 'agent-image': ArtifactHtmlImage,
};
