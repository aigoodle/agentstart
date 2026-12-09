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
export function ArtifactMarkdownImage({src, alt}: {src?: string; alt?: string}) { return <ArtifactImage src={src} alt={alt} />; }
export function ArtifactMarkdownLink({href = '', children}: {href?: string; children?: React.ReactNode}) {
 return <a href={href} onClick={event => {if(artifactReferenceId(href)){event.preventDefault();void openArtifact(href, href.includes('download=true'));}}}>{children}</a>;
}
