import { useState } from 'react';
import { Image, Modal, Tag } from 'antd';
import { ThunderboltOutlined, ToolOutlined, OpenAIOutlined } from '@ant-design/icons';
import { ArtifactImage, ArtifactVideo } from '@agentstart/ui/ArtifactMedia';
import { normalizeMessageData, messageDataTags, type SubmissionTag } from '@agentstart/sdk/submission';
import './submission.css';

const icons = { parameter: null, skill: <ThunderboltOutlined />, tool: <ToolOutlined />, mode: <OpenAIOutlined /> };
export function MessagePrompt({ input, value }: { input: string; value?: unknown }) {
    return <div className="message-prompt">
        {input && <div className="message-text">{input}</div>}
        <SubmissionDetails value={value} />
    </div>;
}

export default function SubmissionDetails({ value }: { value?: unknown }) {
    const [preview, setPreview] = useState<SubmissionTag>();
    const data = normalizeMessageData(value);
    const submission = data ? { tags: messageDataTags(data), images: data.attachments.filter(item => 'artifactId' in item) } : undefined;
    if (!submission || !submission.tags.length && !submission.images.length) return null;
    return <div className="submission-details">
        {!!submission.images.length && <div className="submission-images" aria-label="本次发送的图片"><Image.PreviewGroup>{submission.images.map(file => <ArtifactImage key={file.artifactId} src={file.url} alt={file.filename} width={96} height={72} style={{ objectFit: 'cover', borderRadius: 8 }} />)}</Image.PreviewGroup></div>}
        {!!submission.tags.length && <div className="submission-tags" aria-label="本次发送的参数与技能">{submission.tags.map((tag, index) => <Tag key={`${tag.kind}-${tag.label}-${index}`} variant="filled" icon={icons[tag.kind]}>{tag.videoArtifactId
                ? <button type="button" className="submission-video-preview" aria-label={'预览视频 ' + tag.value} onClick={() => setPreview(tag)}>{tag.label}：{tag.value} · 预览</button>
                : <>{tag.label}：{tag.value}</>}</Tag>)}</div>}
        {preview?.videoArtifactId && <Modal title={preview.value} open onCancel={() => setPreview(undefined)} footer={null} width={640}>
            <ArtifactVideo src={'/agent-start/artifacts/' + preview.videoArtifactId + '/content'} controls playsInline
                aria-label={preview.value} style={{ width: '100%', maxHeight: '65dvh' }} />
        </Modal>}
    </div>;
}
