import { ArtifactImage, ArtifactDownload } from '@agentstart/ui/ArtifactMedia';
import { useEffect, useRef, useState } from 'react';
import { ArrowRightOutlined, CheckOutlined, DeleteOutlined, DownloadOutlined, ExpandOutlined, HistoryOutlined, PictureOutlined, PlayCircleOutlined, ReloadOutlined, ThunderboltOutlined, UploadOutlined } from '@ant-design/icons';
import { Alert, Badge, Button, ConfigProvider, Empty, Form, Input, Modal, Segmented, Select, Space, Tabs, Tag, Tooltip, Typography, Upload } from 'antd';
import { useCreationConversation } from '@agentstart/sdk/conversation-execution';
import { useModuleHistory, useOperationHistory } from '@agentstart/sdk/operation-history';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { scenarios, validateStudioInput, normalizeStudioSettings, buildStudioSnapshot, studioRatios, studioDurations } from './model';
import { imageAsset, videoAsset } from './assets';
import { studioReferences, visualFilter, visualStyles } from './references';
import type { StudioReference } from './references';
import './studio.css';

type Reference = { url: string; name: string; local: boolean };
export default function StudioPage() {
    const { location, navigate } = useWorkspaceNavigation();
    const scenario = scenarios.find(item => item.path === location.path) ?? scenarios[0];
    const history = useModuleHistory('studio', scenario.id);
    const saved = history.restored?.snapshot;
    const submitCreation = useCreationConversation('studio', scenario.id);

    const isImage = scenario.mode === 'image';
    const isRemix = scenario.mode === 'remix';
    const needsReference = scenario.mode === 'image-video' || isRemix;
    const [prompt, setPrompt] = useState(typeof saved?.prompt === 'string' ? saved.prompt : location.search.get('prompt') || scenario.prompt);
    const initialSettings = normalizeStudioSettings(scenario.id, {
        ratio: saved?.ratio ?? location.search.get('ratio'),
        duration: saved?.duration ?? location.search.get('duration'),
        style: saved?.style ?? location.search.get('style'),
    });
    const [ratio, setRatio] = useState(initialSettings.ratio);
    const [duration, setDuration] = useState(initialSettings.duration);
    const [style, setStyle] = useState<string>(initialSettings.style);
    const [reference, setReference] = useState<Reference | null>(needsReference ? { url: isRemix ? videoAsset(5) : imageAsset, name: isRemix ? '内置产品短片' : '内置产品首帧', local: false } : null);
    const [sampleId, setSampleId] = useState(typeof saved?.sampleId === 'string' && studioReferences.some(item => item.id === saved.sampleId) ? saved.sampleId : 'citrus');
    const [category, setCategory] = useState('全部');
    const { records } = useOperationHistory();
    const jobs = records.filter(record => record.moduleId === 'studio' && record.pageId === scenario.id);
    const [error, setError] = useState('');
    const [expanded, setExpanded] = useState(false);
    const [historyOpen, setHistoryOpen] = useState(false);
    const [mobilePanel, setMobilePanel] = useState('settings');
    const localUrl = useRef<string | null>(null);
    useEffect(() => { return () => { if (localUrl.current) URL.revokeObjectURL(localUrl.current); }; }, []);
    const sample = studioReferences.find(item => item.id === sampleId) ?? studioReferences[0];
    const generatedResult = isImage ? [...(history.restored?.events ?? [])].reverse().flatMap(event => event.blocks ?? []).find(block => block.data.generated === true)?.data : undefined;
    const generatedUrl = typeof generatedResult?.imageUrl === 'string' ? generatedResult.imageUrl : undefined;
    const output = generatedUrl ? { ratio: String(generatedResult?.ratio ?? ratio), style: String(generatedResult?.style ?? style), duration, prompt: String(generatedResult?.prompt ?? prompt), id: 'generated' } : { ratio, style, duration, prompt, id: 'sample' };
    const removeReference = () => { if (localUrl.current) URL.revokeObjectURL(localUrl.current); localUrl.current = null; setReference(null); };
    const demoReference = () => {
        if (localUrl.current) URL.revokeObjectURL(localUrl.current);
        localUrl.current = null;
        setReference({ url: isRemix ? videoAsset(5) : imageAsset, name: isRemix ? '内置产品短片' : '内置产品首帧', local: false });
        setError('');
    };
    const chooseReference = (item: StudioReference) => {
        setMobilePanel('preview'); setSampleId(item.id); setStyle(item.style); setRatio(item.ratio);
        setPrompt(isImage ? item.prompt : `${item.prompt} 镜头缓慢推进，保持主体稳定，光影自然变化。`);
        if (scenario.mode === 'image-video') {
            if (localUrl.current) URL.revokeObjectURL(localUrl.current);
            localUrl.current = null;
            setReference({ url: item.image, name: item.title, local: false });
        }
        setError('');
    };
    const generate = () => {
        const warning = validateStudioInput(scenario.mode, prompt, !!reference);
        if (warning) { setError(warning); return; }
        try { submitCreation(`${scenario.label} · ${prompt.trim().slice(0, 24)}`, prompt.trim(), buildStudioSnapshot(scenario.id, prompt, { ratio, style, duration, sampleId })); }
        catch (error) { setError(error instanceof Error ? error.message : '无法创建会话。'); }
    };
    const reset = () => { setMobilePanel('settings'); setPrompt(scenario.prompt); setRatio(scenario.ratio); setStyle('商业摄影'); setDuration(5); setSampleId('citrus'); setError(''); removeReference(); if (needsReference) demoReference(); };
    const media = (large = false) => isImage ? <ArtifactImage preview={false} src={generatedUrl ?? sample.image} alt={generatedUrl ? 'AI 生成图片' : sample.title + ' · 内置效果参考'} style={generatedUrl ? { objectFit: 'contain' } : { filter: visualFilter(output.style), objectPosition: sample.position }} /> : <video key={`${output.id}-${output.duration}-${large}`} src={videoAsset(output.duration)} poster={imageAsset} controls playsInline preload="metadata" aria-label="内置演示短片预览" />;
    const filteredReferences = studioReferences.filter(item => category === '全部' || item.category === category);
    return <ConfigProvider theme={{ components: { Button: { borderRadius: 9, controlHeight: 36 }, Input: { borderRadius: 9 }, Select: { borderRadius: 9 }, Segmented: { borderRadius: 9 }, Form: { itemMarginBottom: 18, labelFontSize: 12 } } }}>
        <div className="studio-workspace">
            <header className="studio-topline">
                <div className="studio-title"><span className="studio-emblem">{isImage ? <PictureOutlined /> : <PlayCircleOutlined />}</span><Typography.Title level={1}>{scenario.label}</Typography.Title><span className="studio-title-divider" /><Typography.Text type="secondary" ellipsis title={scenario.description}>{scenario.description}</Typography.Text></div>
                <Space size={8}><Tooltip title={isImage ? '通过生图应用生成图片' : '当前为本地交互演示，不会调用生成模型'}><Tag bordered={false}>{isImage ? 'AI 图片生成' : '演示模式'}</Tag></Tooltip><Button icon={<HistoryOutlined />} onClick={() => setHistoryOpen(true)}>记录{jobs.length > 0 ? ` ${jobs.length}` : ''}</Button></Space>
            </header>
            <Tabs className="studio-scenarios" activeKey={scenario.id} onChange={id => navigate(id)} items={scenarios.map(item => ({ key: item.id, label: item.label }))} tabBarExtraContent={<Typography.Text type="secondary" className="studio-workspace-label">创作工作室</Typography.Text>} />
            <div className="studio-mobile-switch"><Segmented block aria-label="工作区视图" value={mobilePanel} onChange={value => setMobilePanel(String(value))} options={[{ value: 'settings', label: '创作设置' }, { value: 'preview', label: '作品预览' }]} /></div>
            <div className={`studio-editor-layout studio-mobile-${mobilePanel}`}>
                <aside className="studio-controls">
                    <div className="studio-section-label"><Typography.Title level={2}>创作设置</Typography.Title><Tooltip title="恢复本场景的默认内容"><Button type="text" size="small" icon={<ReloadOutlined />} aria-label="重置创作设置" onClick={reset} /></Tooltip></div>
                    <Form layout="vertical" onFinish={generate}>
                        <Form.Item label={isImage ? '画面描述' : '画面与镜头描述'} required validateStatus={error && !prompt.trim() ? 'error' : undefined}>
                            <Input.TextArea aria-label="创作提示词" value={prompt} onChange={event => { setPrompt(event.target.value); setError(''); }} maxLength={2000} showCount autoSize={{ minRows: 4, maxRows: 8 }} placeholder={isImage ? '主体、场景、构图、光线与风格…' : '主体、场景、镜头运动与节奏…'} />
                        </Form.Item>
                        {needsReference && <Form.Item label={isRemix ? '参考原片' : '参考首帧'} required>
                            {reference ? <div className="studio-uploaded-reference"><div className="studio-reference-media">{isRemix ? <video src={reference.url} controls muted preload="metadata" aria-label="参考原片" /> : <img src={reference.url} alt="选择的参考首帧" />}</div><div><Typography.Text ellipsis title={reference.name}>{reference.name}</Typography.Text><Button type="text" size="small" danger icon={<DeleteOutlined />} aria-label="移除参考素材" onClick={removeReference} /></div></div> : null}
                            <Upload accept={isRemix ? 'video/*' : 'image/*'} showUploadList={false} beforeUpload={file => {
                                if (!file.type.startsWith(isRemix ? 'video/' : 'image/')) { setError('请选择正确格式的参考素材。'); return Upload.LIST_IGNORE; }
                                if (file.size > (isRemix ? 100 : 20) * 1024 * 1024) { setError(isRemix ? '视频请控制在 100MB 内。' : '图片请控制在 20MB 内。'); return Upload.LIST_IGNORE; }
                                if (localUrl.current) URL.revokeObjectURL(localUrl.current);
                                const url = URL.createObjectURL(file); localUrl.current = url; setReference({ url, name: file.name, local: true }); setError(''); return false;
                            }}><Button block icon={<UploadOutlined />}>{reference ? '更换' : '上传'}{isRemix ? '参考视频' : '参考图片'}</Button></Upload>
                            {!reference && <Button type="link" size="small" onClick={demoReference}>使用内置演示素材</Button>}
                        </Form.Item>}
                        <Form.Item label="画面比例"><Segmented block aria-label="创作画幅" value={ratio} onChange={value => { setRatio(String(value)); }} options={studioRatios} /></Form.Item>
                        {isImage ? <Form.Item label="视觉方向"><div className="studio-style-options">{visualStyles.map((value, index) => <Tooltip key={value} title={`使用${value}方向`}><Button htmlType="button" className={`studio-style-option ${style === value ? 'is-selected' : ''}`} aria-pressed={style === value} aria-label={`选择风格：${value}`} onClick={() => { setStyle(value); }}><img src={index === 1 ? studioReferences[1].image : imageAsset} alt="" style={{ filter: visualFilter(value) }} /><span>{value}{style === value && <CheckOutlined />}</span></Button></Tooltip>)}</div></Form.Item> : <Form.Item label="视频参数"><div className="studio-parameter-row"><Select aria-label="视觉方向" value={style} onChange={value => { setStyle(value); }} options={visualStyles.map(value => ({ value, label: value }))} /><Select aria-label="片段时长" value={duration} onChange={value => { setDuration(value); }} options={studioDurations.map(value => ({ value, label: `${value} 秒` }))} /></div></Form.Item>}
                        {error && <Alert role="alert" type="error" showIcon title={error} className="studio-validation" />}
                        <div className="studio-generate-action"><Button type="primary" htmlType="submit" block size="large" icon={<ThunderboltOutlined />}>提交创作，进入会话</Button></div>
                    </Form>
                    <Typography.Paragraph type="secondary" className="studio-demo-note">{isImage ? '提交后生成图片，在创作会话中查看结果并继续修改。画面比例和视觉方向会一并提交。' : '提交后在会话中查看内置样片并继续修改。当前未接入生成模型。'}</Typography.Paragraph>
                </aside>
                <section className="studio-preview-panel" aria-label="作品预览">
                    <div className="studio-preview-toolbar"><Space size={9}><Typography.Title level={2}>{generatedUrl ? '生成结果' : '效果参考'}</Typography.Title><Tag bordered={false}>{isImage ? '图片' : '视频'}</Tag></Space><Space size={4}><Tooltip title="放大预览"><Button type="text" icon={<ExpandOutlined />} aria-label="放大作品预览" onClick={() => setExpanded(true)} /></Tooltip><Tooltip title={generatedUrl ? '打开原始生成图片' : '下载内置原始素材，画幅裁切和滤镜仅在页面中预览'}><ArtifactDownload icon={<DownloadOutlined />} reference={isImage ? generatedUrl ?? sample.image : videoAsset(output.duration)}>{generatedUrl ? '下载原图' : '下载样片'}</ArtifactDownload></Tooltip></Space></div>
                    <div className={`studio-preview-stage ${isImage ? '' : 'is-video'}`}>
                        <span className="studio-stage-kind">{generatedUrl ? 'AI 生成图片' : isImage ? '画幅构图预览' : '内置产品样片'}</span>
                        <div className="studio-preview-media" style={{ aspectRatio: output.ratio.replace(':', '/'), width: `min(100%, calc((var(--studio-stage-height) - 56px) * ${Number(output.ratio.split(':')[0]) / Number(output.ratio.split(':')[1])}))`, height: 'auto', maxWidth: 820 }}>{media()}</div>
                    </div>
                    <div className="studio-preview-caption"><div><Badge status="default" /><Typography.Text>{generatedUrl ? '本次生成结果' : isImage ? sample.title : '柑橘气泡水 · 产品镜头样片'}</Typography.Text></div><Space size={6}><Tag>{output.ratio}</Tag><Tag>{isImage ? output.style : `${output.duration} 秒`}</Tag></Space></div>
                    <div className="studio-preview-prompt"><Typography.Text type="secondary" ellipsis={{ tooltip: output.prompt }}>{output.prompt}</Typography.Text></div>
                </section>
            </div>
            <section className="studio-reference-gallery" aria-label="效果参考图库">
                <div className="studio-gallery-heading"><div><Typography.Title level={2}>从一个画面开始</Typography.Title><Typography.Text type="secondary">选择参考，一键带入描述与创作参数{!isImage ? '；视频预览使用内置产品样片' : ''}。</Typography.Text></div><Segmented aria-label="参考图分类" value={category} onChange={value => setCategory(String(value))} options={['全部', ...new Set(studioReferences.map(item => item.category))]} /></div>
                <div className="studio-reference-grid">{filteredReferences.map(item => <Button key={item.id} className={`studio-gallery-card ${sampleId === item.id ? 'is-selected' : ''}`} aria-pressed={sampleId === item.id} aria-label={`使用效果参考：${item.title}`} onClick={() => chooseReference(item)}><div className="studio-gallery-image"><img src={item.image} alt="" loading="lazy" style={{ objectPosition: item.position, filter: visualFilter(item.style) }} /><span className="studio-gallery-category">{item.category}</span><span className="studio-gallery-use">{sampleId === item.id ? <CheckOutlined /> : <ArrowRightOutlined />}</span></div><div className="studio-gallery-copy"><strong>{item.title}</strong><span>{item.ratio} / {item.style}</span></div></Button>)}</div>
            </section>
            <Modal open={expanded} onCancel={() => setExpanded(false)} title={generatedUrl ? '作品预览 · AI 生成图片' : '作品预览 · 内置演示素材'} footer={null} width={1000} destroyOnHidden><div className="studio-expanded-media">{media(true)}</div></Modal>
            <Modal open={historyOpen} onCancel={() => setHistoryOpen(false)} title={`创作会话 · ${jobs.length} 项`} footer={null} width={800}>
                {jobs.length ? <div className="studio-history-grid">{jobs.map(job => <Button key={job.id} className="studio-history-card" onClick={() => navigate('conversation', { record: job.id })}><ArtifactImage preview={false} src={String([...job.events].reverse().flatMap(event => event.blocks ?? []).find(block => block.data.generated === true)?.data.imageUrl ?? (isImage ? studioReferences.find(item => item.id === job.snapshot?.sampleId)?.image ?? imageAsset : imageAsset))} alt="创作会话缩略图" /><div><Typography.Text ellipsis>{job.title}</Typography.Text><Typography.Text type="secondary">{job.status === 'running' ? '进行中' : '查看会话'} / {new Date(job.updatedAt).toLocaleString('zh-CN')}</Typography.Text></div></Button>)}</div> : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="提交创作后，会话会保存在这里和最近任务中。" />}
            </Modal>
        </div>
    </ConfigProvider>;
}
