import { useEffect, useRef, useState } from 'react';
import { Alert, Button, Modal, Segmented, Select, Spin, Switch, Upload } from 'antd';
import {
    ArrowLeftOutlined,
    ArrowRightOutlined,
    CloudUploadOutlined,
    FolderOpenOutlined,
    HistoryOutlined,
    PlusOutlined,
    ScissorOutlined,
    ThunderboltOutlined,
    VideoCameraOutlined,
    DeleteOutlined,
    ReadOutlined,
} from '@ant-design/icons';
import { editShot, episodeDuration, shotPrompt } from './model';
import type { DramaProject, Episode, MediaRef, Shot } from './model';
import {
    boardPrompt,
    compositionIssue,
    hasMedia,
    proposeBoard,
    sizeFor,
    splitLines,
    stillPromptLimit,
    stillSizeFor,
    timeline,
} from './production';
import { produce, uploadMedia, writeDrama } from './workflow';
import { readJson } from './generation';
import { localSource } from './media';
import { Library, Renders } from './Library';
import Monitor from './Monitor';
import MediaThumbnail from './MediaThumbnail';
import { Field, NumberField } from './Fields';

type Dialog = 'board' | 'adopt' | 'frame' | 'compose' | 'library' | 'renders' | 'missing';
interface Props {
    project: DramaProject;
    episode: Episode;
    shot?: Shot;
    update: (p: DramaProject) => void;
    chooseEpisode: (id: string) => void;
    select: (id: string) => void;
    add: () => void;
    go: (tab: string) => void;
}

export default function Production({ project: p, episode: e, shot: s, update, chooseEpisode, select, add, go }: Props) {
    const [dialog, setDialog] = useState<Dialog>();
    const [splitMode, setSplitMode] = useState<'lines' | 'ai'>('lines');
    const [board, setBoard] = useState<DramaProject>();
    const [busy, setBusy] = useState('');
    const [failure, setFailure] = useState('');
    const subtitles = e.subtitles ?? true;
    const muted = e.muted ?? false;
    const controller = useRef<AbortController | null>(null);
    const index = s ? e.shots.indexOf(s) : -1;
    const ready = e.shots.filter(hasMedia).length;
    const issue = compositionIssue(e, subtitles);
    const proposed = board?.episodes.find((ep) => ep.id === e.id);
    const seconds = episodeDuration(e);
    const close = () => setDialog(undefined);
    useEffect(() => () => controller.current?.abort(), []);

    const commit = (episode: Episode) =>
        update({ ...p, episodes: p.episodes.map((ep) => (ep.id === e.id ? episode : ep)) });
    const setSubtitles = (subtitles: boolean) => commit({ ...e, subtitles });
    const setMuted = (muted: boolean) => commit({ ...e, muted });
    const patch = (values: Partial<Shot>) =>
        commit({ ...e, shots: e.shots.map((a) => (a.id === s?.id ? editShot(a, values) : a)) });
    const replace = (media?: MediaRef) => {
        patch({ media, image: '', sample: undefined });
        close();
    };
    const move = (from: number, to: number) => {
        const shots = [...e.shots];
        const [shot] = shots.splice(from, 1);
        shots.splice(to, 0, shot);
        commit({ ...e, shots });
    };

    // The progress dialog holds this exact episode snapshot until the operation resolves or the user stops waiting.
    async function run(label: string, work: (signal: AbortSignal) => Promise<void>) {
        if (controller.current) return;
        const ctrl = new AbortController();
        controller.current = ctrl;
        close();
        setFailure('');
        setBusy(label);
        try {
            await work(ctrl.signal);
        } catch (err) {
            if (!ctrl.signal.aborted)
                setFailure(
                    (err instanceof Error ? err.message : '制作失败。') + ' 如已提交，请先核对运行记录和成果库。',
                );
        } finally {
            if (controller.current === ctrl) {
                controller.current = null;
                setBusy('');
            }
        }
    }
    const split = () => {
        if (splitMode === 'lines') {
            try {
                setBoard(splitLines(p, e));
                setFailure('');
                setDialog('adopt');
            } catch (err) {
                close();
                setFailure((err as Error).message);
            }
            return;
        }
        void run('正在拆分剧本', async (signal) => {
            const result = await writeDrama('BOARD', boardPrompt(p, e), signal);
            signal.throwIfAborted();
            setBoard(proposeBoard(p, e, readJson(result)));
            setDialog('adopt');
        });
    };
    const draw = (shots: Shot[]) =>
        run('准备绘制镜头', async (signal) => {
            const next = [...e.shots];
            for (const [i, shot] of shots.entries()) {
                const progress = (stage: string) => setBusy(stage + '（' + (i + 1) + ' / ' + shots.length + '）');
                progress('正在绘制镜头');
                const media = await produce(
                    'FRAME',
                    shotPrompt(p, shot),
                    { size: stillSizeFor[p.ratio] },
                    signal,
                    progress,
                );
                signal.throwIfAborted();
                next[e.shots.indexOf(shot)] = editShot(shot, { media, image: '', sample: undefined });
                commit({ ...e, shots: [...next] });
            }
        });
    const compose = () =>
        run('正在准备时间轴', async (signal) => {
            const shots = [...e.shots];
            for (const [i, shot] of shots.entries()) {
                if (shot.media) continue;
                setBusy('正在保存镜头 ' + (i + 1) + ' / ' + shots.length);
                const source = localSource(shot);
                if (!source) throw Error('素材缺失，请重新选择。');
                const blob = await (await fetch(source, { signal })).blob();
                const media = await uploadMedia(blob, '镜头-' + (i + 1) + '.' + blob.type.split('/')[1], signal);
                signal.throwIfAborted();
                shots[i] = { ...shot, media };
                commit({ ...e, shots: [...shots] });
            }
            const edit = timeline(p, { ...e, shots }, subtitles, muted);
            setBusy('正在剪辑、压制字幕并保存成片');
            const { artifactId } = await produce(
                'COMPOSE',
                '合成短剧《' + edit.title + '》',
                { timeline: edit },
                signal,
                setBusy,
            );
            signal.throwIfAborted();
            const version = { artifactId, createdAt: Date.now(), duration: seconds, ratio: p.ratio };
            commit({ ...e, shots, renders: [version, ...(e.renders ?? [])].slice(0, 20) });
            setDialog('renders');
        });
    const missing = e.shots.filter((shot) => !hasMedia(shot));
    const invalidStill = (shot: Shot) => !shot.action.trim() || shotPrompt(p, shot).length > stillPromptLimit;
    const drawIssue = dialog === 'frame' ? !s || invalidStill(s) : missing.length > 24 || missing.some(invalidStill);
    const moveToMissing = () => {
        const target = missing[0];
        if (target) select(target.id);
    };
    return (
        <div className="sd-production">
            <div className="sd-production-head">
                <div>
                    <Select
                        variant="borderless"
                        className="sd-reel-select"
                        value={e.id}
                        aria-label="当前剧集"
                        onChange={chooseEpisode}
                        options={p.episodes.map((ep, i) => ({
                            value: ep.id,
                            label: '第 ' + (i + 1) + ' 集　' + (ep.title || '未命名'),
                        }))}
                    />
                    <Button type="text" icon={<ReadOutlined />} onClick={() => go('episodes')}>
                        编辑剧本
                    </Button>
                </div>
                <div>
                    <Button aria-label="剧本拆镜" icon={<ScissorOutlined />} onClick={() => setDialog('board')}>
                        剧本拆镜
                    </Button>
                    {!!e.renders?.length && (
                        <Button icon={<HistoryOutlined />} onClick={() => setDialog('renders')}>
                            成片记录
                        </Button>
                    )}
                    <Button
                        type="primary"
                        aria-label="合成成片"
                        icon={<VideoCameraOutlined />}
                        onClick={() => setDialog('compose')}
                    >
                        合成成片
                    </Button>
                </div>
            </div>
            {failure && <Alert type="error" showIcon title={failure} closable onClose={() => setFailure('')} />}
            {s ? (
                <div className="sd-cut">
                    <Monitor
                        episode={e}
                        selected={s}
                        select={select}
                        ratio={p.ratio}
                        add={add}
                        move={move}
                        paused={!!busy || !!dialog}
                        muted={muted}
                        subtitles={subtitles}
                        toggleMute={() => setMuted(!muted)}
                    />
                    <aside className="sd-properties" aria-label="当前镜头">
                        <div className="sd-properties-title">
                            <h3>镜头 {String(index + 1).padStart(2, '0')}</h3>
                            <Button
                                type="text"
                                size="small"
                                title="镜头前移"
                                aria-label="镜头前移"
                                disabled={index === 0}
                                icon={<ArrowLeftOutlined />}
                                onClick={() => move(index, index - 1)}
                            />
                            <Button
                                type="text"
                                size="small"
                                title="镜头后移"
                                aria-label="镜头后移"
                                disabled={index === e.shots.length - 1}
                                icon={<ArrowRightOutlined />}
                                onClick={() => move(index, index + 1)}
                            />
                            <Button type="link" size="small" onClick={() => go('canvas')}>
                                完整属性
                            </Button>
                        </div>
                        <div className="sd-properties-body">
                            <div className="sd-source">
                                <div>
                                    <MediaThumbnail shot={s} />
                                </div>
                                <section>
                                    <strong>
                                        {s.media
                                            ? s.media.kind === 'video'
                                                ? '视频素材'
                                                : '图片素材'
                                            : s.image
                                              ? '本地参考图'
                                              : s.sample
                                                ? '示例画面'
                                                : '添加镜头画面'}
                                    </strong>
                                    <p>{s.media ? '已保存到成果库' : '图片 ≤ 5 MB，视频 ≤ 25 MB'}</p>
                                </section>
                                {hasMedia(s) && (
                                    <Button
                                        type="text"
                                        aria-label="移除画面"
                                        title="移除画面，保留已入库素材"
                                        icon={<DeleteOutlined />}
                                        onClick={() => replace()}
                                    />
                                )}
                            </div>
                            <div className="sd-source-actions">
                                <Upload
                                    showUploadList={false}
                                    accept="image/png,image/jpeg,image/webp,video/mp4,video/webm"
                                    beforeUpload={(file) => {
                                        void run('正在上传素材到成果库', async (signal) => {
                                            const ref = await uploadMedia(file, file.name, signal);
                                            signal.throwIfAborted();
                                            replace(ref);
                                        });
                                        return false;
                                    }}
                                >
                                    <Button title="上传图片或视频到成果库" icon={<CloudUploadOutlined />}>
                                        上传
                                    </Button>
                                </Upload>
                                <Button icon={<FolderOpenOutlined />} onClick={() => setDialog('library')}>
                                    成果库
                                </Button>
                                <Button icon={<ThunderboltOutlined />} onClick={() => setDialog('frame')}>
                                    生成图片
                                </Button>
                            </div>
                            <div className="sd-name-row">
                                <Field
                                    label="镜头名称"
                                    value={s.title}
                                    maxLength={100}
                                    onChange={(title) => patch({ title })}
                                />
                                <NumberField
                                    label="时长（秒）"
                                    value={s.duration}
                                    min={1}
                                    max={600}
                                    onChange={(duration) => patch({ duration })}
                                />
                            </div>
                            <Field
                                label="画面动作"
                                value={s.action}
                                multiline
                                rows={2}
                                onChange={(action) => patch({ action })}
                            />
                            <Field
                                label="对白 / 旁白"
                                value={s.dialogue}
                                multiline
                                rows={2}
                                onChange={(dialogue) => patch({ dialogue })}
                            />
                            <div className="sd-option">
                                <label htmlFor="sd-subtitles">将对白压入字幕</label>
                                <Switch id="sd-subtitles" size="small" checked={subtitles} onChange={setSubtitles} />
                            </div>
                            <div className="sd-option">
                                <label htmlFor="sd-sound">保留视频原声</label>
                                <Switch id="sd-sound" size="small" checked={!muted} onChange={(v) => setMuted(!v)} />
                            </div>
                        </div>
                        <div className="sd-readiness">
                            <span>
                                画面就绪{' '}
                                <b>
                                    {ready} / {e.shots.length}
                                </b>
                            </span>
                            {missing.length ? (
                                <Button size="small" type="link" onClick={() => setDialog('missing')}>
                                    补齐缺少的画面
                                </Button>
                            ) : (
                                <span>{sizeFor[p.ratio].replace('x', ' × ')} px</span>
                            )}
                        </div>
                    </aside>
                </div>
            ) : (
                <div className="sd-empty sd-first-shot">
                    <ScissorOutlined />
                    <h2>{e.script.trim() ? '从这集剧本开始拆镜' : '为这一集添加第一个镜头'}</h2>
                    <p>
                        {e.script.trim()
                            ? e.script.slice(0, 180)
                            : '先写下人物和动作，或上传一张图片、一段视频开始剪辑。'}
                    </p>
                    <div>
                        <Button onClick={add} icon={<PlusOutlined />}>
                            手动添加镜头
                        </Button>
                        <Button type="primary" onClick={() => (e.script.trim() ? setDialog('board') : go('episodes'))}>
                            {e.script.trim() ? '剧本拆镜' : '编写剧本'}
                        </Button>
                    </div>
                </div>
            )}
            {dialog === 'library' && <Library close={close} choose={replace} />}
            {dialog === 'renders' && !!e.renders?.length && <Renders close={close} episode={e} />}
            <Modal
                open={dialog === 'board'}
                title="从本集剧本拆镜"
                onCancel={close}
                okText={e.script.trim() ? '生成分镜草稿' : '去写剧本'}
                onOk={() => (e.script.trim() ? void split() : go('episodes'))}
            >
                {e.script.trim() ? (
                    <>
                        <Segmented
                            block
                            value={splitMode}
                            onChange={setSplitMode}
                            options={[
                                { value: 'lines', label: '按行拆镜' },
                                { value: 'ai', label: '智能拆镜' },
                            ]}
                        />
                        <p style={{ marginTop: 16 }}>
                            {splitMode === 'lines'
                                ? '在本机按非空行拆镜，最多 24 镜，平分目标时长。单独一行的【场景名】会更新后续镜头的场景，“姓名：对白”会自动填入字幕。'
                                : '短剧应用默认使用本地 Qwen3-VL 8B，根据剧本、人物和场景文字规划时长、景别与运镜。'}
                        </p>
                        <p>确认采用后才会替换现有镜头。</p>
                    </>
                ) : (
                    <p>请先填写本集剧本。</p>
                )}
                {e.targetSeconds > 120 && <p>本集目标超过 120 秒，拆镜将压缩到 120 秒以内。</p>}
            </Modal>
            {dialog === 'adopt' && proposed && board && (
                <Modal
                    open
                    title={'分镜草稿 · ' + proposed.shots.length + ' 镜 · ' + episodeDuration(proposed) + ' 秒'}
                    onCancel={close}
                    okText={e.shots.length ? '替换现有分镜' : '采用分镜'}
                    onOk={() => {
                        update(board);
                        select(proposed.shots[0].id);
                        setBoard(undefined);
                        close();
                    }}
                >
                    <p>将按名称匹配或新增人物、场景。替换后可撤销，已归档的素材和成片仍保留。</p>
                    <ol className="sd-board-review">
                        {proposed.shots.map((shot) => (
                            <li key={shot.id}>
                                <b>
                                    {shot.title} · {shot.framing} · {shot.duration}s
                                </b>
                                <p>{shot.action}</p>
                                {shot.dialogue}
                            </li>
                        ))}
                    </ol>
                </Modal>
            )}
            {(dialog === 'frame' || dialog === 'missing') && s && (
                <Modal
                    open
                    title={dialog === 'frame' ? '生成镜头图片' : '补齐 ' + missing.length + ' 个画面'}
                    onCancel={close}
                    okText="确认生成"
                    okButtonProps={{ disabled: drawIssue }}
                    onOk={() => void draw(dialog === 'frame' ? [s] : missing)}
                >
                    <p>
                        默认用本地 Z-Image Turbo 逐镜生成 {stillSizeFor[p.ratio].replace('x', ' × ')} 图片。
                        只提交文字描述，首次加载可能需要几十秒。图片会自动存入成果库。
                    </p>
                    {dialog === 'frame' ? (
                        <>
                            <pre className="sd-prompt-review">{shotPrompt(p, s)}</pre>
                            {hasMedia(s) && <p>生成后会替换当前画面，可撤销。</p>}
                        </>
                    ) : (
                        <p>
                            仅处理缺少素材的镜头。
                            <Button
                                type="link"
                                onClick={() => {
                                    moveToMissing();
                                    close();
                                }}
                            >
                                手动选择素材
                            </Button>
                        </p>
                    )}
                    {drawIssue && (
                        <Alert
                            type="warning"
                            title={`请填写画面动作，每镜完整描述最多 ${stillPromptLimit} 字，每批最多 24 镜。`}
                        />
                    )}
                </Modal>
            )}
            <Modal
                title="合成本集"
                open={dialog === 'compose'}
                onCancel={close}
                okText="开始合成"
                okButtonProps={{ disabled: !!issue }}
                onOk={() => void compose()}
            >
                <h3>
                    {e.title} · {seconds} 秒 · {sizeFor[p.ratio]} · MP4
                </h3>
                <p>服务端用 FFmpeg 按镜头顺序剪辑，不调用生成模型。合成会上传本地画面，成片自动存入成果库。</p>
                <p>
                    画面居中裁切，视频超长截取开头，不足时定格末帧。{subtitles ? '对白会压入字幕。' : '不添加字幕。'}
                    {muted || !e.shots.some((sh) => sh.media?.kind === 'video') ? '本集为静音。' : '仅保留视频原声。'}
                </p>
                {issue && (
                    <Alert
                        type="warning"
                        title={issue}
                        action={
                            missing.length > 0 ? (
                                <Button onClick={() => setDialog('missing')}>补齐画面</Button>
                            ) : undefined
                        }
                    />
                )}
            </Modal>
            <Modal
                open={!!busy}
                title={
                    <>
                        <Spin size="small" /> {busy}
                    </>
                }
                closable={false}
                footer={
                    <Button
                        onClick={() => {
                            controller.current?.abort();
                            setFailure('已停止等待，服务端可能仍在处理。');
                        }}
                    >
                        停止等待
                    </Button>
                }
            >
                <p>请保持当前页面打开。停止等待不会撤回已经提交的任务。</p>
            </Modal>
        </div>
    );
}
