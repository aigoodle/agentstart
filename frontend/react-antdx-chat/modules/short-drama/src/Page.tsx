import { useState } from 'react';
import zhCN from 'antd/locale/zh_CN';
import { Button, Checkbox, ConfigProvider, Form, Input, Modal, Popconfirm, Select, Tabs, Upload, message } from 'antd';
import {
    PlaySquareOutlined,
    PlusOutlined,
    UserOutlined,
    ReadOutlined,
    UndoOutlined,
    RedoOutlined,
    DownloadOutlined,
    UploadOutlined,
    VideoCameraOutlined,
    PlayCircleOutlined,
    AppstoreOutlined,
    UnorderedListOutlined,
    CheckCircleOutlined,
    ArrowUpOutlined,
    ArrowDownOutlined,
} from '@ant-design/icons';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { downloadText } from '@agentstart/sdk/download';
import { Field, SelectField, NumberField } from './Fields';
import Assets from './Assets';
import EpisodeGeneration from './EpisodeGeneration';
import Canvas from './Canvas';
import ShotEditor from './ShotEditor';
import Preview from './Preview';
import Production from './Production';
import MediaThumbnail from './MediaThumbnail';
import { hasMedia } from './production';
import { useStudio } from './useStudio';
import {
    checkProject,
    createProject,
    episodeDuration,
    exportCsv,
    exportMarkdown,
    moveItem,
    newEpisode,
    newShot,
    restoreProject,
    statusLabel,
} from './model';
import type { DramaProject, Episode } from './model';
import nightPreview from './assets/episode-night.svg';
import letterPreview from './assets/episode-letter.svg';
import clockPreview from './assets/episode-clock.svg';
import './style.css';
const episodePlaceholders = [nightPreview, letterPreview, clockPreview];
const shortLabels = ['设定', '人物', '剧集', '分镜', '制片', '交付'];
const tabs = [
    { id: 'overview', label: '项目设定', icon: <VideoCameraOutlined /> },
    { id: 'assets', label: '人物与场景', icon: <UserOutlined /> },
    { id: 'episodes', label: '剧情与剧集', icon: <ReadOutlined /> },
    { id: 'canvas', label: '分镜画布', icon: <AppstoreOutlined /> },
    { id: 'production', label: '制片台', icon: <PlaySquareOutlined /> },
    { id: 'delivery', label: '制作交付', icon: <CheckCircleOutlined /> },
];
export default function Page() {
    const editor = useStudio();
    const p = editor.project;
    const { location, navigate } = useWorkspaceNavigation();
    const requested = location.search.get('tab') ?? 'production';
    const tab = tabs.some((t) => t.id === requested) ? requested : 'production';
    const [episodeId, setEpisodeId] = useState('');
    const e = p.episodes.find((a) => a.id === episodeId) ?? p.episodes[0];
    const [shotId, setShotId] = useState('');
    const s = e?.shots.find((a) => a.id === shotId) ?? e?.shots[0];
    const [list, setList] = useState(false);
    const [modal, setModal] = useState<'new' | 'export' | 'preview' | null>(null);
    const [newProjectForm] = Form.useForm<Pick<DramaProject, 'title' | 'format' | 'ratio'> & { demo: boolean }>();
    const [api, context] = message.useMessage();
    const error = (text: string) => {
        void api.error(text);
    };
    const notice = (text: string) => {
        void api.success(text);
    };
    const go = (target: string) => navigate('short-drama', { tab: target });
    const patchProject = (patch: Partial<DramaProject>) =>
        editor.update({
            ...p,
            ...patch,
            episodes:
                'style' in patch || 'ratio' in patch
                    ? p.episodes.map((ep) => ({ ...ep, shots: ep.shots.map((sh) => ({ ...sh, status: 'draft' })) }))
                    : p.episodes,
        });
    const updateEpisode = (next: Episode) =>
        editor.update({ ...p, episodes: p.episodes.map((a) => (a.id === next.id ? next : a)) });
    const patchEpisode = (patch: Partial<Episode>) => {
        if (!e) return;
        updateEpisode({ ...e, ...patch, shots: e.shots.map((sh) => ({ ...sh, status: 'draft' })) });
    };
    const addEpisode = () => {
        if (p.episodes.length >= 100) {
            error('每个项目最多 100 集');
            return;
        }
        const next = newEpisode();
        editor.update({ ...p, episodes: [...p.episodes, next] });
        setEpisodeId(next.id);
    };
    const addShot = () => {
        if (!e) return;
        if (e.shots.length >= 200) {
            error('每集最多 200 个镜头');
            return;
        }
        const next = newShot(e.shots.length, p.scenes[0]?.id);
        if (e.shots.length) {
            next.x = Math.min(20000, Math.max(...e.shots.map((sh) => sh.x)) + 320);
            next.y = e.shots.at(-1)!.y;
        }
        updateEpisode({ ...e, shots: [...e.shots, next] });
        setShotId(next.id);
    };
    const issues = checkProject(p),
        errors = issues.filter((i) => i.level === 'error');
    const allShots = p.episodes.flatMap((a) => a.shots),
        approved = allShots.filter((sh) => sh.status === 'approved').length;
    const fileName = (p.title.trim() || '短剧方案').replace(/[\\/:*?"<>|]/g, '_');
    const exportFile = (format: 'json' | 'md' | 'csv') => {
        downloadText(
            `${fileName}.${format}`,
            format === 'json' ? JSON.stringify(p, null, 2) : format === 'md' ? exportMarkdown(p) : exportCsv(p),
            format === 'json'
                ? 'application/json'
                : format === 'csv'
                  ? 'text/csv;charset=utf-8'
                  : 'text/markdown;charset=utf-8',
        );
        notice('已准备下载制作方案');
    };
    const importProject = async (file: File) => {
        try {
            if (file.size > 20 * 1024 * 1024) throw Error('方案文件不能超过 20MB');
            const next = restoreProject(JSON.parse(await file.text()));
            editor.add(next);
            setEpisodeId('');
            setShotId('');
            notice('方案已作为新项目导入');
        } catch (err) {
            error(`导入失败：${(err as Error).message}`);
        }
        return false;
    };
    const chooseEpisode = (id: string) => {
        setEpisodeId(id);
        setShotId('');
    };
    const episodeNav = (
        <aside className="sd-list-panel sd-episodes-nav">
            <div className="sd-section-heading">
                <h3>
                    {p.format === 'series' ? '剧集' : '视频章节'} <small>{p.episodes.length}</small>
                </h3>
                <button aria-label="新增剧集" onClick={addEpisode}>
                    <PlusOutlined />
                </button>
            </div>
            {p.episodes.map((a, i) => {
                const shot = a.shots.find(hasMedia);
                return (
                    <button
                        key={a.id}
                        className={`sd-list-item sd-episode-card ${e?.id === a.id ? 'active' : ''}`}
                        aria-pressed={e?.id === a.id}
                        onClick={() => chooseEpisode(a.id)}
                    >
                        <span className="sd-episode-thumbnail">
                            {shot ? (
                                <MediaThumbnail shot={shot} />
                            ) : (
                                <img src={episodePlaceholders[i % episodePlaceholders.length]} alt="故事示意图" />
                            )}
                            <span className="sd-episode-number">{i + 1}</span>
                            <span className="sd-episode-preview-label">{shot ? '镜头素材' : '故事示意'}</span>
                        </span>
                        <span className="sd-episode-copy">
                            <strong>{a.title || '未命名剧集'}</strong>
                            <small>
                                {a.shots.length} 个镜头 · {episodeDuration(a)} / {a.targetSeconds} 秒
                            </small>
                        </span>
                    </button>
                );
            })}
            {!p.episodes.length && <div className="sd-note">新增一集，开始编写剧本。</div>}
        </aside>
    );
    return (
        <ConfigProvider
            locale={zhCN}
            theme={{
                token: { colorPrimary: '#11776e', borderRadius: 8, controlHeight: 38, fontSize: 14 },
                components: {
                    Form: { itemMarginBottom: 20, labelFontSize: 13, verticalLabelPadding: '0 0 8px' },
                    Input: { paddingBlock: 8, paddingInline: 12 },
                    Select: { optionSelectedFontWeight: 600 },
                },
            }}
        >
            <Form component={false} layout="vertical" requiredMark={false}>
                <div className="sd-studio" data-stage={tab}>
                    {context}
                    <header className="sd-project-bar">
                        <div className="sd-project-identity">
                            <span className="sd-brand-icon">
                                <VideoCameraOutlined />
                            </span>
                            <div>
                                <Select
                                    className="sd-project-select"
                                    aria-label="选择项目"
                                    value={p.id}
                                    onChange={(id) => {
                                        editor.select(id);
                                        setEpisodeId('');
                                        setShotId('');
                                    }}
                                    variant="borderless"
                                    popupMatchSelectWidth={false}
                                    options={editor.projects.map((pr) => ({
                                        label: pr.title || '未命名作品',
                                        value: pr.id,
                                    }))}
                                />
                                <span
                                    className={`sd-save ${editor.saveError || editor.recovery !== null ? 'warning' : ''}`}
                                    role="status"
                                >
                                    {editor.recovery !== null
                                        ? '草稿异常，自动保存已暂停'
                                        : editor.saveError
                                          ? '保存失败，请备份'
                                          : editor.saving
                                            ? '正在保存…'
                                            : `已保存至本机 ${editor.savedAt}`}
                                </span>
                            </div>
                        </div>
                        <Tabs
                            className="sd-stage-tabs"
                            aria-label="创作阶段"
                            activeKey={tab}
                            onChange={go}
                            size="small"
                            tabBarGutter={16}
                            animated={false}
                            items={tabs.map((t, i) => ({
                                key: t.id,
                                label: (
                                    <span className="sd-stage-tab-label" data-stage={t.id}>
                                        <span className="sd-stage-tab-icon">{t.icon}</span>
                                        <span className="sd-long-label">{t.label}</span>
                                        <span className="sd-short-label">{shortLabels[i]}</span>
                                        {t.id === 'delivery' && errors.length > 0 && (
                                            <b className="sd-stage-count" title={`${errors.length}项待补齐`}>
                                                {errors.length}
                                            </b>
                                        )}
                                    </span>
                                ),
                            }))}
                        />
                        <div className="sd-project-actions">
                            <Button size="small" aria-label="新建项目" title="新建项目" onClick={() => setModal('new')}>
                                <PlusOutlined />
                                新建项目
                            </Button>
                            <Button
                                size="small"
                                aria-label="撤销"
                                title="撤销"
                                disabled={!editor.canUndo}
                                onClick={editor.undo}
                            >
                                <UndoOutlined />
                            </Button>
                            <Button
                                size="small"
                                aria-label="重做"
                                title="重做"
                                disabled={!editor.canRedo}
                                onClick={editor.redo}
                            >
                                <RedoOutlined />
                            </Button>
                            <Upload accept="application/json,.json" showUploadList={false} beforeUpload={importProject}>
                                <Button size="small" aria-label="导入方案" title="导入方案" icon={<UploadOutlined />}>
                                    导入
                                </Button>
                            </Upload>
                            <Button
                                size="small"
                                type="primary"
                                aria-label="导出方案"
                                title="导出方案"
                                onClick={() => setModal('export')}
                            >
                                <DownloadOutlined />
                                导出方案
                            </Button>
                        </div>
                    </header>
                    {editor.recovery !== null && (
                        <div className="sd-alert" role="alert">
                            <span>原有草稿无法读取。当前打开示例，尚未覆盖原数据。</span>
                            <button onClick={() => downloadText('短剧工坊-原始草稿.txt', editor.recovery ?? '')}>
                                备份原始数据
                            </button>
                            <Popconfirm
                                title="恢复自动保存并替换异常草稿？"
                                description="建议先备份原始数据。"
                                onConfirm={editor.resumeSaving}
                                okText="恢复保存"
                                cancelText="取消"
                            >
                                <button>恢复自动保存</button>
                            </Popconfirm>
                        </div>
                    )}
                    {editor.saveError && (
                        <div className="sd-alert" role="alert">
                            {editor.saveError}
                            <button onClick={() => exportFile('json')}>下载当前项目备份</button>
                        </div>
                    )}
                    <div className="sd-stage-layout">
                        <div className="sd-stage-content">
                            {tab === 'production' &&
                                (e ? (
                                    <Production
                                        key={p.id + ':' + e.id}
                                        project={p}
                                        episode={e}
                                        shot={s}
                                        update={editor.update}
                                        chooseEpisode={chooseEpisode}
                                        select={setShotId}
                                        go={go}
                                        add={addShot}
                                    />
                                ) : (
                                    <div className="sd-empty">
                                        <h2>先创建一集剧情</h2>
                                        <Button type="primary" onClick={addEpisode}>
                                            新增剧集
                                        </Button>
                                    </div>
                                ))}
                            {tab === 'overview' && (
                                <section className="sd-overview">
                                    <div className="sd-intro">
                                        <div>
                                            <h1>项目设定</h1>
                                            <p>这里的风格、人物和场景将用于编剧与分镜创作。</p>
                                        </div>
                                        <div className="sd-project-stats">
                                            <span>
                                                <b>{p.episodes.length}</b>集剧情
                                            </span>
                                            <span>
                                                <b>{p.characters.length}</b>位人物
                                            </span>
                                            <span>
                                                <b>{allShots.length}</b>个镜头
                                            </span>
                                        </div>
                                    </div>
                                    <div className="sd-overview-columns">
                                        <div className="sd-form-panel">
                                            <h2>创作简报</h2>
                                            <div className="sd-form-grid">
                                                <Field
                                                    label="作品名称"
                                                    value={p.title}
                                                    onChange={(title) => patchProject({ title })}
                                                    maxLength={100}
                                                />
                                                <SelectField
                                                    label="作品类型"
                                                    value={p.format}
                                                    onChange={(format) =>
                                                        patchProject({ format: format as DramaProject['format'] })
                                                    }
                                                    options={[
                                                        { value: 'series', label: '连续短剧' },
                                                        { value: 'short', label: '短视频' },
                                                    ]}
                                                />
                                                <Field
                                                    label="题材"
                                                    value={p.genre}
                                                    onChange={(genre) => patchProject({ genre })}
                                                />
                                                <SelectField
                                                    label="画幅"
                                                    value={p.ratio}
                                                    onChange={(ratio) =>
                                                        patchProject({ ratio: ratio as DramaProject['ratio'] })
                                                    }
                                                    options={['9:16', '16:9', '1:1'].map((value) => ({
                                                        value,
                                                        label: value,
                                                    }))}
                                                />
                                            </div>
                                            <Field
                                                label="目标受众"
                                                value={p.audience}
                                                onChange={(audience) => patchProject({ audience })}
                                            />
                                            <Field
                                                label="一句话故事"
                                                value={p.logline}
                                                onChange={(logline) => patchProject({ logline })}
                                                multiline
                                                hint="谁，为了什么，面临什么阻碍，必须付出什么代价？"
                                            />
                                            <Field
                                                label="视觉与声音风格"
                                                value={p.style}
                                                onChange={(style) => patchProject({ style })}
                                                multiline
                                            />
                                        </div>
                                        <div className="sd-form-panel">
                                            <h2>故事圣经</h2>
                                            <Field
                                                label="世界观与规则"
                                                value={p.world}
                                                onChange={(world) => patchProject({ world })}
                                                multiline
                                            />
                                            <Field
                                                label="剧情总纲"
                                                value={p.synopsis}
                                                onChange={(synopsis) => patchProject({ synopsis })}
                                                multiline
                                                hint="记录主线、转折与最终选择，作为各集写作的共同依据。"
                                            />
                                            <div className="sd-callout">
                                                <Button onClick={() => go('assets')}>设定人物与场景</Button>
                                                <Button type="primary" onClick={() => go('episodes')}>
                                                    开始写剧本
                                                </Button>
                                            </div>
                                            <Popconfirm
                                                title={`删除项目「${p.title}」？`}
                                                description="将移除本机项目记录，可立即撤销恢复。建议先导出备份。"
                                                onConfirm={editor.remove}
                                                okText="删除项目"
                                                cancelText="取消"
                                            >
                                                <button className="sd-danger">删除当前项目</button>
                                            </Popconfirm>
                                        </div>
                                    </div>
                                </section>
                            )}
                            {tab === 'assets' && (
                                <Assets key={p.id} project={p} update={editor.update} onError={error} />
                            )}
                            {tab === 'episodes' && (
                                <div className="sd-episodes-workbench">
                                    <EpisodeGeneration key={p.id} project={p} update={editor.update} />
                                    <div className="sd-split">
                                        {episodeNav}
                                        <section className="sd-form-panel">
                                            {e ? (
                                                <>
                                                    <div className="sd-section-heading">
                                                        <div>
                                                            <h2>
                                                                第 {p.episodes.indexOf(e) + 1} 集 · {e.title}
                                                            </h2>
                                                            <p>让每一集有独立冲突，也推动整个故事向前。</p>
                                                        </div>
                                                        <div className="sd-inline-actions">
                                                            <button
                                                                aria-label="前移剧集"
                                                                disabled={p.episodes.indexOf(e) === 0}
                                                                onClick={() =>
                                                                    editor.update({
                                                                        ...p,
                                                                        episodes: moveItem(
                                                                            p.episodes,
                                                                            p.episodes.indexOf(e),
                                                                            -1,
                                                                        ),
                                                                    })
                                                                }
                                                            >
                                                                <ArrowUpOutlined />
                                                            </button>
                                                            <button
                                                                aria-label="后移剧集"
                                                                disabled={
                                                                    p.episodes.indexOf(e) === p.episodes.length - 1
                                                                }
                                                                onClick={() =>
                                                                    editor.update({
                                                                        ...p,
                                                                        episodes: moveItem(
                                                                            p.episodes,
                                                                            p.episodes.indexOf(e),
                                                                            1,
                                                                        ),
                                                                    })
                                                                }
                                                            >
                                                                <ArrowDownOutlined />
                                                            </button>
                                                            <Popconfirm
                                                                title="删除本集和全部分镜？"
                                                                description="可通过撤销恢复。"
                                                                onConfirm={() =>
                                                                    editor.update({
                                                                        ...p,
                                                                        episodes: p.episodes.filter(
                                                                            (a) => a.id !== e.id,
                                                                        ),
                                                                    })
                                                                }
                                                                okText="删除"
                                                                cancelText="取消"
                                                            >
                                                                <button className="sd-danger">删除本集</button>
                                                            </Popconfirm>
                                                        </div>
                                                    </div>
                                                    <div className="sd-form-grid">
                                                        <Field
                                                            label="本集标题"
                                                            value={e.title}
                                                            onChange={(title) => patchEpisode({ title })}
                                                            maxLength={100}
                                                        />
                                                        <NumberField
                                                            label="目标时长（秒）"
                                                            min={1}
                                                            max={7200}
                                                            value={e.targetSeconds}
                                                            onChange={(targetSeconds) =>
                                                                patchEpisode({ targetSeconds })
                                                            }
                                                        />
                                                        <Field
                                                            label="开场钩子"
                                                            value={e.hook}
                                                            onChange={(hook) => patchEpisode({ hook })}
                                                            multiline
                                                        />
                                                        <Field
                                                            label="核心冲突"
                                                            value={e.conflict}
                                                            onChange={(conflict) => patchEpisode({ conflict })}
                                                            multiline
                                                        />
                                                        <Field
                                                            label="情节反转"
                                                            value={e.twist}
                                                            onChange={(twist) => patchEpisode({ twist })}
                                                            multiline
                                                        />
                                                        <Field
                                                            label="结尾悬念 / 行动引导"
                                                            value={e.cliffhanger}
                                                            onChange={(cliffhanger) => patchEpisode({ cliffhanger })}
                                                            multiline
                                                        />
                                                    </div>
                                                    <div className="sd-script">
                                                        <Field
                                                            label="本集剧本"
                                                            value={e.script}
                                                            onChange={(script) => patchEpisode({ script })}
                                                            multiline
                                                            hint="建议按场景写动作、对白与情绪；修改剧本会使本集分镜回到草稿，提醒复核。"
                                                        />
                                                    </div>
                                                    <div className="sd-callout">
                                                        <div>
                                                            <strong>从文字走向镜头</strong>
                                                            <p>
                                                                当前 {e.shots.length} 个镜头，共 {episodeDuration(e)}{' '}
                                                                秒，目标 {e.targetSeconds} 秒。
                                                            </p>
                                                        </div>
                                                        <Button onClick={() => go('canvas')}>分镜画布</Button>
                                                        <Button type="primary" onClick={() => go('production')}>
                                                            拆镜与制片
                                                        </Button>
                                                    </div>
                                                </>
                                            ) : (
                                                <div className="sd-empty">
                                                    <h2>创建第一集</h2>
                                                    <button className="sd-primary" onClick={addEpisode}>
                                                        新增剧集
                                                    </button>
                                                </div>
                                            )}
                                        </section>
                                    </div>
                                </div>
                            )}
                            {tab === 'canvas' && (
                                <div className="sd-workspace">
                                    {episodeNav}
                                    <section className="sd-board-area">
                                        <div className="sd-board-toolbar">
                                            <div>
                                                <h2>
                                                    {e ? `第 ${p.episodes.indexOf(e) + 1} 集 · ${e.title}` : '尚无剧集'}
                                                </h2>
                                                <span>
                                                    {p.ratio} · {e?.shots.length ?? 0} 个镜头 ·{' '}
                                                    {e ? episodeDuration(e) : 0} 秒
                                                </span>
                                            </div>
                                            <div>
                                                <div className="sd-segment">
                                                    <button
                                                        aria-label="画布视图"
                                                        aria-pressed={!list}
                                                        onClick={() => setList(false)}
                                                    >
                                                        <AppstoreOutlined />
                                                    </button>
                                                    <button
                                                        aria-label="镜头表视图"
                                                        aria-pressed={list}
                                                        onClick={() => setList(true)}
                                                    >
                                                        <UnorderedListOutlined />
                                                    </button>
                                                </div>
                                                <button disabled={!e?.shots.length} onClick={() => setModal('preview')}>
                                                    <PlayCircleOutlined />
                                                    分镜预览
                                                </button>
                                                <button className="sd-primary" disabled={!e} onClick={addShot}>
                                                    <PlusOutlined />
                                                    添加镜头
                                                </button>
                                            </div>
                                        </div>
                                        {e ? (
                                            list ? (
                                                <div className="sd-shot-table">
                                                    <table>
                                                        <thead>
                                                            <tr>
                                                                <th>镜号</th>
                                                                <th>镜头 / 动作</th>
                                                                <th>场景</th>
                                                                <th>时长</th>
                                                                <th>状态</th>
                                                            </tr>
                                                        </thead>
                                                        <tbody>
                                                            {e.shots.map((sh, i) => (
                                                                <tr
                                                                    key={sh.id}
                                                                    className={s?.id === sh.id ? 'active' : ''}
                                                                >
                                                                    <td>{String(i + 1).padStart(2, '0')}</td>
                                                                    <td>
                                                                        <button onClick={() => setShotId(sh.id)}>
                                                                            {sh.title || '未命名镜头'}
                                                                        </button>
                                                                        <p>{sh.action}</p>
                                                                    </td>
                                                                    <td>
                                                                        {p.scenes.find((a) => a.id === sh.sceneId)
                                                                            ?.name || '未绑定'}
                                                                    </td>
                                                                    <td>{sh.duration}s</td>
                                                                    <td>
                                                                        <span className={`sd-status ${sh.status}`}>
                                                                            {statusLabel[sh.status]}
                                                                        </span>
                                                                    </td>
                                                                </tr>
                                                            ))}
                                                        </tbody>
                                                    </table>
                                                    {!e.shots.length && (
                                                        <div className="sd-empty">点击「添加镜头」，开始编排。</div>
                                                    )}
                                                </div>
                                            ) : (
                                                <Canvas
                                                    key={`${p.id}:${e.id}`}
                                                    project={p}
                                                    episode={e}
                                                    selectedId={s?.id ?? ''}
                                                    onSelect={setShotId}
                                                    onMove={(id, x, y) =>
                                                        updateEpisode({
                                                            ...e,
                                                            shots: e.shots.map((sh) =>
                                                                sh.id === id ? { ...sh, x, y } : sh,
                                                            ),
                                                        })
                                                    }
                                                />
                                            )
                                        ) : (
                                            <div className="sd-empty">
                                                <h2>先创建一集剧情</h2>
                                                <button className="sd-primary" onClick={addEpisode}>
                                                    新增剧集
                                                </button>
                                            </div>
                                        )}
                                        <div className="sd-board-footer">
                                            <span>连线表示镜头播放顺序；移动位置不改变顺序。</span>
                                            <Button type="primary" onClick={() => go('production')}>
                                                去制片台
                                            </Button>
                                        </div>
                                    </section>
                                    {e && (
                                        <ShotEditor
                                            project={p}
                                            episode={e}
                                            shot={s}
                                            update={updateEpisode}
                                            select={setShotId}
                                            onError={error}
                                            onNotice={notice}
                                        />
                                    )}
                                </div>
                            )}
                            {tab === 'delivery' && (
                                <section className="sd-delivery">
                                    <div className="sd-section-heading">
                                        <div>
                                            <h1>制作交付</h1>
                                            <p>复核创作方案、导出文档，或前往制片台查看各集成片。</p>
                                        </div>
                                        <button className="sd-primary" onClick={() => setModal('export')}>
                                            <DownloadOutlined />
                                            导出交付包
                                        </button>
                                    </div>
                                    <div className="sd-delivery-summary">
                                        <div>
                                            <b>
                                                {approved} / {allShots.length}
                                            </b>
                                            <span>分镜已审定</span>
                                        </div>
                                        <div>
                                            <b>{errors.length}</b>
                                            <span>项待补齐</span>
                                        </div>
                                        <div>
                                            <b>{issues.length - errors.length}</b>
                                            <span>项制作建议</span>
                                        </div>
                                        <div>
                                            <b>{p.episodes.reduce((sum, ep) => sum + episodeDuration(ep), 0)}s</b>
                                            <span>总分镜时长</span>
                                        </div>
                                    </div>
                                    <div
                                        className="sd-progress"
                                        aria-label={`分镜审定进度 ${approved} / ${allShots.length}`}
                                    >
                                        <i
                                            style={{
                                                width: `${allShots.length ? (approved / allShots.length) * 100 : 0}%`,
                                            }}
                                        />
                                    </div>
                                    <div className="sd-callout">
                                        <CheckCircleOutlined />
                                        <div>
                                            <strong>
                                                已合成 {p.episodes.filter((ep) => ep.renders?.length).length} /{' '}
                                                {p.episodes.length} 集
                                            </strong>
                                            <p>方案检查不影响合成。成片保存在成果库，可按集预览与下载。</p>
                                        </div>
                                        <Button type="primary" onClick={() => go('production')}>
                                            进入制片台
                                        </Button>
                                    </div>
                                    <div className="sd-issue-list">
                                        {issues.length ? (
                                            issues.map((issue, i) => (
                                                <button
                                                    key={i}
                                                    onClick={() => {
                                                        if (issue.episodeId) setEpisodeId(issue.episodeId);
                                                        if (issue.shotId) setShotId(issue.shotId);
                                                        go(
                                                            issue.shotId
                                                                ? 'canvas'
                                                                : issue.episodeId || issue.target === '剧情与剧集'
                                                                  ? 'episodes'
                                                                  : issue.target === '人物与场景'
                                                                    ? 'assets'
                                                                    : 'overview',
                                                        );
                                                    }}
                                                >
                                                    <span className={`sd-issue-level ${issue.level}`}>
                                                        {issue.level === 'error' ? '待补齐' : '建议'}
                                                    </span>
                                                    <strong>{issue.target}</strong>
                                                    <span>{issue.message}</span>
                                                    <small>前往修改</small>
                                                </button>
                                            ))
                                        ) : (
                                            <div className="sd-empty">
                                                <CheckCircleOutlined />
                                                <h2>制作方案已通过当前检查</h2>
                                                <p>可以导出，进入后续素材制作与剪辑。</p>
                                            </div>
                                        )}
                                    </div>
                                </section>
                            )}
                        </div>
                    </div>
                    <Modal
                        title="新建创作项目"
                        afterClose={() => newProjectForm.resetFields()}
                        open={modal === 'new'}
                        onCancel={() => setModal(null)}
                        onOk={() => newProjectForm.submit()}
                        okText="创建项目"
                        cancelText="取消"
                    >
                        <Form
                            className="sd-modal-form"
                            form={newProjectForm}
                            layout="vertical"
                            initialValues={{ title: '', format: 'series', ratio: '9:16', demo: false }}
                            onFinish={(values) => {
                                try {
                                    const next = createProject(values.demo);
                                    next.title = values.title.trim();
                                    next.format = values.format;
                                    next.ratio = values.ratio;
                                    editor.add(next);
                                    setModal(null);
                                    setEpisodeId('');
                                    setShotId('');
                                    go('overview');
                                } catch (err) {
                                    error((err as Error).message);
                                }
                            }}
                        >
                            <Form.Item
                                label="项目名称"
                                name="title"
                                rules={[{ required: true, whitespace: true, message: '请填写项目名称' }]}
                            >
                                <Input aria-label="项目名称" maxLength={100} placeholder="为你的故事起一个名字" />
                            </Form.Item>
                            <Form.Item label="作品类型" name="format">
                                <Select
                                    aria-label="作品类型"
                                    options={[
                                        { value: 'series', label: '连续短剧' },
                                        { value: 'short', label: '短视频' },
                                    ]}
                                />
                            </Form.Item>
                            <Form.Item name="ratio" label="画幅">
                                <Select
                                    aria-label="项目画幅"
                                    options={[
                                        { value: '9:16', label: '9:16　竖屏' },
                                        { value: '16:9', label: '16:9　横屏' },
                                        { value: '1:1', label: '1:1　方形' },
                                    ]}
                                />
                            </Form.Item>
                            <Form.Item name="demo" valuePropName="checked">
                                <Checkbox>载入「午夜来信」示例设定与三集剧情</Checkbox>
                            </Form.Item>
                            <p>未勾选时创建空白项目，所有项目分别保存在当前浏览器。</p>
                        </Form>
                    </Modal>
                    <Modal title="导出制作方案" open={modal === 'export'} onCancel={() => setModal(null)} footer={null}>
                        <div className="sd-export">
                            <p>
                                {errors.length
                                    ? `当前有 ${errors.length} 项待补齐，可先导出草稿，后续继续完善。`
                                    : '制作方案可以进入下一步制作。'}
                                导出不包含渲染视频。
                            </p>
                            <button onClick={() => exportFile('json')}>
                                <strong>JSON 完整备份</strong>
                                <span>包含本地参考图、设定和成果编号。云端文件需原账号访问。</span>
                                <DownloadOutlined />
                            </button>
                            <button onClick={() => exportFile('md')}>
                                <strong>Markdown 制作手册</strong>
                                <span>故事圣经、分集剧本、镜头提示词与检查清单。</span>
                                <DownloadOutlined />
                            </button>
                            <button onClick={() => exportFile('csv')}>
                                <strong>CSV 镜头表</strong>
                                <span>逐集镜号、动作、对白、时长和状态，便于制作协作。</span>
                                <DownloadOutlined />
                            </button>
                        </div>
                    </Modal>
                    <Modal
                        title={`${e?.title ?? ''} · 分镜节奏预览`}
                        open={modal === 'preview'}
                        onCancel={() => setModal(null)}
                        footer={null}
                        width={640}
                        destroyOnHidden
                    >
                        {modal === 'preview' && e && <Preview key={`${p.id}:${e.id}`} episode={e} project={p} />}
                    </Modal>
                </div>
            </Form>
        </ConfigProvider>
    );
}
