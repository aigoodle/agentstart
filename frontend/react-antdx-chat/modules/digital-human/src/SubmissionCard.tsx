import { useRef, useState } from 'react';
import { Image, Modal } from 'antd';
import { RightOutlined, PictureOutlined, VideoCameraOutlined } from '@ant-design/icons';
import { useArtifactUrl } from '@agentstart/client/useArtifactUrl';
import type { ConversationSubmissionProps } from '@agentstart/sdk/conversations';
import { actors } from './catalog';
import { modeLabels, roleLabels, type MediaInput } from './chat-media';
import { distinct, references } from './creative-brief';
import { portraitSource } from './materials';
import { buildCaptions, generationSeconds, speechPace, restoreProject, speakerName, subtitleStyles, type DigitalHumanProject } from './model';
import ProjectFrame from './ProjectFrame';
import './submission-card.css';

function ReferenceMedia({ item, compact }: { item: MediaInput; compact?: boolean }) {
    const video = item.kind === 'video';
    const { url, error } = useArtifactUrl(compact && video ? undefined : portraitSource(item.artifactId));
    const [failed, setFailed] = useState(false);
    if (compact) return <span className="dh-reference-thumb" title={item.name}>
        {video ? <VideoCameraOutlined /> : url && !failed
            ? <img src={url} alt={item.name} onError={() => setFailed(true)} /> : <PictureOutlined />}
    </span>;
    return <figure>
        {error || failed ? <span>素材不可用</span> : !url ? <span>读取中…</span> : video
            ? <video src={url} preload="metadata" controls playsInline aria-label={item.name} onError={() => setFailed(true)} />
            : <Image src={url} alt={item.name} height={130} width="100%" preview={{ cover: '查看原图' }} onError={() => setFailed(true)} />}
        <figcaption>{roleLabels[item.role]} · {item.name}</figcaption>
    </figure>;
}

function Color({ value }: { value: string }) {
    return value === 'transparent' ? '透明' : <span className="dh-swatch"><i style={{ background: value }} />{value}</span>;
}

export default function SubmissionCard(props: ConversationSubmissionProps) {
    const { parameters } = props.data;
    if (!parameters.project) return props.children;
    let project: DigitalHumanProject;
    try { project = restoreProject(parameters.project); } catch { return props.children; }
    if (project.customPhoto) return props.children;
    return <ProjectCard {...props} project={project} />;
}

function ProjectCard({ data, input, project }: ConversationSubmissionProps & { project: DigitalHumanProject }) {
    const [open, setOpen] = useState(false);
    const detail = useRef<HTMLDivElement>(null);
    const afterPreview = (visible: boolean) => { if (!visible) detail.current?.focus({ preventScroll: true }); };
    const { fromChat, fullScript, takeIndex, creationMode, mediaInputs } = data.parameters;
    const media = distinct([...references(mediaInputs, 'current'), ...references(data.attachments, 'current')]).slice(0, 3);
    const mode = creationMode === 'fresh' || creationMode === 'literal' ? creationMode : 'auto';
    const literal = !fromChat || mode === 'literal';
    const take = !fromChat && typeof fullScript === 'string' && typeof takeIndex === 'number' && Number.isInteger(takeIndex) && takeIndex >= 0
        ? '第 ' + (takeIndex + 1) + ' 段' : '';
    const captions = literal ? buildCaptions(input) : [];
    const seconds = literal ? generationSeconds({ script: input, speaker: project.speaker }) : 0;
    const { subtitle, background, actorScale, headline, ratio, title, speaker } = project;
    const style = subtitleStyles.find(s => s.color === subtitle.color && s.background === subtitle.background && s.stroke === subtitle.stroke);
    const subtitleName = subtitle.enabled ? style?.label ?? '自定义字幕' : '字幕已关闭';
    const actor = actors.find(item => item.id === project.actorId);
    const actorName = actor?.name ?? (project.portraitName || '我的人物');
    const portrait = useArtifactUrl(!actor && project.portraitId ? portraitSource(project.portraitId) : undefined);
    const photo = actor?.image ?? portrait.url;
    const frame = <ProjectFrame project={project} photo={photo} error={portrait.error} actorName={actorName} caption={captions[0]?.text} />;
    return <>
        <button type="button" className="dh-submission" aria-haspopup="dialog" aria-label={'查看详情 · ' + title} onClick={() => setOpen(true)}>
            <span className="dh-submission-text">{input}</span>
            <span className="dh-submission-bottom">
                {!!media.length && <span className="dh-reference-strip">
                    {media.map(item => <ReferenceMedia key={item.artifactId} item={item} compact />)}
                </span>}
                <span>查看详情<RightOutlined /></span>
            </span>
        </button>
        <Modal open={open} onCancel={() => setOpen(false)} footer={null} width={720} centered destroyOnHidden title="数字人创作详情">
            <div className="dh-submission-detail" tabIndex={-1} ref={detail} onKeyDown={event => {
                // The image preview is a separate portal. Escape closes one layer at a time.
                if (event.key === 'Escape' && event.target === event.currentTarget) {
                    event.stopPropagation();
                    setOpen(false);
                }
            }}>
                <div className="dh-detail-layout">
                    <div className="dh-detail-preview" data-ratio={ratio}>{frame}</div>
                    <div>
                        <h3>{title}</h3>
                        <dl>
                            <dt>{fromChat ? '预设人物' : '人物素材'}</dt><dd className="dh-detail-person">
                                {photo && <Image src={photo} width={36} height={42} alt={actorName} preview={{ cover: '放大', afterOpenChange: afterPreview }} />}
                                <span>{actorName}<small>{actor ? '系统人物' : '自定义人物'}</small></span>
                            </dd>
                            {data.configRevision && data.display?.tags.filter(tag => tag.kind === 'parameter').map((tag, index) =>
                                <dd key={index} className="dh-submission-parameter">{tag.label}：{tag.value}</dd>)}
                            <dt>画面设置</dt><dd>{ratio} · 人物缩放 {actorScale}%</dd>
                            <dt>画布背景</dt><dd>{background === 'original' ? '原始场景' : <Color value={background} />}</dd>
                            <dt>视频配音</dt><dd>{speakerName(speaker)} · {speechPace(speaker)}</dd>
                            <dt>画面标题</dt><dd>{headline || '未添加'}</dd>
                            <dt>字幕样式</dt><dd>{subtitleName}{subtitle.enabled && <> · {subtitle.fontSize}px · 距底部 {subtitle.bottom}%</>}</dd>
                            {subtitle.enabled && <>
                                <dt>文字颜色</dt><dd><Color value={subtitle.color} /> · {subtitle.stroke ? '有描边' : '无描边'}</dd>
                                <dt>字幕底色</dt><dd><Color value={subtitle.background} /></dd>
                            </>}
                        </dl>
                    </div>
                </div>
                <section>
                    <h4>{literal ? '口播文案' : '创作要求'}{take && ' · ' + take}
                        <small>{seconds > 0 ? '预计 ' + seconds + ' 秒' : modeLabels[mode]}</small>
                    </h4>
                    <p>{input}</p>
                    {take && typeof fullScript === 'string' && <details><summary>查看完整原稿</summary><p>{fullScript}</p></details>}
                </section>
                {project.direction && <section><h4>表演提示词</h4><p>{project.direction}</p></section>}
                {!!media.length && <section><h4>本次引用素材</h4>
                    <div className="dh-detail-media"><Image.PreviewGroup preview={{ afterOpenChange: afterPreview }}>
                        {media.map(item => <ReferenceMedia key={item.artifactId} item={item} />)}
                    </Image.PreviewGroup></div>
                </section>}
            </div>
        </Modal>
    </>;
}
