import type { CSSProperties } from 'react';
import { Button, Image, Select, Space, Tag } from 'antd';
import { DownloadOutlined, EditOutlined, ReloadOutlined } from '@ant-design/icons';
import type { ConversationToolbarProps, ConversationResultProps } from '../../platform/conversations';
import { studioReferences, visualFilter, visualStyles } from './references';
import { videoAsset, imageAsset } from './assets';
import '../../platform/ui/creation-result.css';
function Toolbar({ values, onChange, disabled }: ConversationToolbarProps) {
    return <Space wrap><Select aria-label="会话画面比例" disabled={disabled} value={String(values.ratio ?? '9:16')} onChange={ratio => onChange({ ...values, ratio })} options={['9:16', '16:9', '1:1', '3:4'].map(value => ({ value }))} /><Select aria-label="会话视觉风格" disabled={disabled} value={String(values.style ?? '商业摄影')} onChange={style => onChange({ ...values, style })} options={visualStyles.map(value => ({ value }))} />{values.mode !== 'image' && <Select aria-label="会话片段时长" disabled={disabled} value={values.duration === 10 ? 10 : 5} onChange={duration => onChange({ ...values, duration })} options={[{ value: 5, label: '5 秒' }, { value: 10, label: '10 秒' }]} />}</Space>;
}
function Result({ data, onEdit, onReuse, disabled }: ConversationResultProps) {
    const sample = studioReferences.find(item => item.id === data.sampleId) ?? studioReferences[0];
    const image = data.mode === 'image';
    return <section className="creation-result" aria-label={image ? '图片创作结果' : '视频创作结果'}>
        <div className="creation-result-media" style={{ aspectRatio: String(data.ratio ?? '9:16').replace(':', '/'), '--creation-ratio': Number(String(data.ratio ?? '9:16').split(':')[0]) / Number(String(data.ratio ?? '9:16').split(':')[1]) } as CSSProperties}>{image ? <Image src={sample.image} alt={sample.title} style={{ filter: visualFilter(String(data.style)) }} /> : <video src={videoAsset(Number(data.duration))} poster={imageAsset} controls playsInline preload="metadata" aria-label="视频创作样片" />}</div>
        <div className="creation-result-caption"><Space wrap><Tag>内置样片演示</Tag><Tag>{String(data.ratio)}</Tag><Tag>{String(data.style)}</Tag></Space><p>{String(data.prompt ?? '')}</p><Space wrap><Button icon={<EditOutlined />} disabled={disabled} onClick={onEdit}>编辑这一版</Button><Button icon={<ReloadOutlined />} disabled={disabled} onClick={onReuse}>沿用这一版参数</Button><Button icon={<DownloadOutlined />} href={image ? sample.image : videoAsset(Number(data.duration))} download>下载样片</Button></Space></div>
    </section>;
}
export { Result, Toolbar };
