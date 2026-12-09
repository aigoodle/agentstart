import { Image, Tag } from 'antd';
import { ThunderboltOutlined, ToolOutlined, SettingOutlined, AppstoreOutlined } from '@ant-design/icons';
import { ArtifactImage } from '@agentstart/ui/ArtifactMedia';
import { normalizeMessageData, messageDataTags } from '@agentstart/sdk/submission';
import './submission.css';

const colors = { parameter: 'blue', skill: 'purple', tool: 'orange', mode: 'cyan' };
const icons = { parameter: <SettingOutlined />, skill: <ThunderboltOutlined />, tool: <ToolOutlined />, mode: <AppstoreOutlined /> };
export default function SubmissionDetails({ value }: { value?: unknown }) {
    const data = normalizeMessageData(value);
    const submission = data ? { tags: messageDataTags(data), images: data.attachments } : undefined;
    if (!submission || !submission.tags.length && !submission.images.length) return null;
    return <div className="submission-details">
        {!!submission.images.length && <div className="submission-images" aria-label="本次发送的图片"><Image.PreviewGroup>{submission.images.map(file => <ArtifactImage key={file.artifactId} src={file.url} alt={file.filename} width={96} height={72} style={{ objectFit: 'cover', borderRadius: 8 }} />)}</Image.PreviewGroup></div>}
        {!!submission.tags.length && <div className="submission-tags" aria-label="本次发送的参数与技能">{submission.tags.map((tag, index) => <Tag key={`${tag.kind}-${tag.label}-${index}`} color={colors[tag.kind]} icon={icons[tag.kind]}>{tag.label}：{tag.value}</Tag>)}</div>}
    </div>;
}
