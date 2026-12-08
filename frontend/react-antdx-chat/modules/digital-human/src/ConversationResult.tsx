import type { CSSProperties } from 'react';
import { Button, Dropdown, Select, Space, Typography } from 'antd';
import { ClockCircleOutlined, CopyOutlined, DownloadOutlined, DownOutlined, EditOutlined, SoundOutlined, UserOutlined } from '@ant-design/icons';
import type { ConversationToolbarProps, ConversationResultProps } from '@agentstart/sdk/conversations';
import { actors } from './catalog';
import { buildCaptions, exportSrt, projectDuration, restoreProject, subtitleStyles } from './model';
import { downloadText } from '@agentstart/sdk/download';
import './conversation-result.css';
export function Toolbar({ values, onChange, disabled }: ConversationToolbarProps) {
    const project = restoreProject(values.project);
    return <Space wrap><Select aria-label="会话数字人角色" disabled={disabled} value={project.actorId} onChange={actorId => onChange({ ...values, project: { ...project, actorId } })} options={actors.map(actor => ({ value: actor.id, label: actor.name }))} /><Select aria-label="会话数字人比例" disabled={disabled} value={project.ratio} onChange={ratio => onChange({ ...values, project: { ...project, ratio } })} options={['9:16', '16:9', '1:1'].map(value => ({ value }))} /></Space>;
}
/** Render each immutable project JSON with the same module-owned component. */
export function Result({ data, onEdit, onReuse, disabled }: ConversationResultProps) {
    const project = restoreProject(data.project);
    const actor = actors.find(item => item.id === project.actorId) ?? actors[0];
    const caption = buildCaptions(project.script, project.rate)[0];
    const styleName = subtitleStyles.find(item => item.color === project.subtitle.color && item.background === project.subtitle.background)?.label ?? '自定义样式';
    const metadata = [
        { label: '画面比例', value: project.ratio },
        { label: '预计时长', value: `${Math.ceil(projectDuration(project))} 秒` },
        { label: '字幕样式', value: project.subtitle.enabled ? styleName : '未启用' },
        { label: '口播语速', value: `${project.rate.toFixed(1)}×` },
    ];
    return <section className="dh-result-card" aria-label="数字人创作结果">
        <div className="dh-result-visual"><div className="dh-result-frame" style={{ aspectRatio: project.ratio.replace(':', '/'), '--dh-result-ratio': Number(project.ratio.split(':')[0]) / Number(project.ratio.split(':')[1]), background: project.background === 'original' ? undefined : project.background } as CSSProperties}>
            <img src={actor.image} alt={actor.name} /><div className="dh-result-image-shade" />
            {project.headline && <strong>{project.headline}</strong>}
            {project.subtitle.enabled && <span className="dh-result-subtitle" style={{ color: project.subtitle.color, background: project.subtitle.background, bottom: `${project.subtitle.bottom}%`, textShadow: project.subtitle.stroke ? '0 1px 3px #111, 1px 0 #111' : undefined }}>{caption?.text}</span>}
            <span className="dh-result-preview-label">方案预览</span>
        </div></div>
        <div className="dh-result-body"><div className="dh-result-heading"><div><span className="dh-result-kind"><UserOutlined /> 数字人创作</span><Typography.Title level={3}>{project.title}</Typography.Title></div><span className="dh-result-state">可继续编辑</span></div>
            <div className="dh-result-actor"><UserOutlined /><span>{actor.name}</span><span className="dh-result-actor-divider" /><SoundOutlined /><span>{project.voice || '默认音色'}</span></div>
            <div className="dh-result-script"><Typography.Paragraph ellipsis={{ rows: 3, expandable: 'collapsible', symbol: expanded => expanded ? '收起' : '展开文案' }}>{project.script}</Typography.Paragraph></div>
            <dl className="dh-result-metadata">{metadata.map(item => <div key={item.label}><dt>{item.label}</dt><dd>{item.label === '预计时长' && <ClockCircleOutlined />}{item.value}</dd></div>)}</dl>
            <div className="dh-result-actions"><Space wrap size={8}><Button type="primary" icon={<EditOutlined />} disabled={disabled} onClick={onEdit}>编辑方案</Button><Button icon={<CopyOutlined />} disabled={disabled} onClick={onReuse}>沿用参数</Button></Space><Dropdown trigger={['click']} menu={{ items: [{ key: 'project', label: '创作方案（JSON）' }, { key: 'subtitle', label: '字幕文件（SRT）' }], onClick: ({ key }) => key === 'project' ? downloadText(`${project.title}.json`, JSON.stringify(project, null, 2), 'application/json') : downloadText(`${project.title}.srt`, exportSrt(project)) }}><Button type="text" icon={<DownloadOutlined />}>导出 <DownOutlined /></Button></Dropdown></div>
            <p className="dh-result-footnote">当前为创作方案预览，人物口型视频需接入生成服务。</p>
        </div>
    </section>;
}
