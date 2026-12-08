import { useEffect, useRef, useState } from 'react';
import {
    Alert,
    Button,
    Drawer,
    Empty,
    Form,
    Input,
    InputNumber,
    Modal,
    Progress,
    Radio,
    Steps,
    Table,
    Tag,
    Timeline,
} from 'antd';
import {
    BulbOutlined,
    DownloadOutlined,
    EditOutlined,
    PauseOutlined,
    PlayCircleOutlined,
    ReloadOutlined,
    ThunderboltOutlined,
} from '@ant-design/icons';
import { useTextGenerator } from '@agentstart/sdk/text-generation';
import { downloadText } from '@agentstart/sdk/download';
import {
    adoptDrafts,
    batchPrompt,
    episodesFingerprint,
    generationContext,
    planPrompt,
    readDrafts,
    readJson,
    readPlan,
    restoreJob,
} from './generation';
import type { GenerationBrief, GenerationJob } from './generation';
import type { DramaProject } from './model';
const suggestions = [
    '都市悬疑：每集留一个新线索，每十集回收一个关键伏笔，最终揭晓来信的代价。',
    '古装成长：女主从学徒成长为独当一面的匠人，每阶段解决一个具体困境。',
    '轻喜甜宠：用人物误会制造反差，在中段澄清误会后引入新的共同目标。',
];
export default function EpisodeGeneration({
    project,
    update,
}: {
    project: DramaProject;
    update: (p: DramaProject) => void;
}) {
    const generate = useTextGenerator();
    const key = `agentstart.drama-generation.v1.${project.id}`;
    const [initial] = useState(() => {
        try {
            const raw = localStorage.getItem(key);
            return { job: raw ? restoreJob(JSON.parse(raw)) : null, error: '' };
        } catch {
            return { job: null, error: '上一次生成任务无法读取，创建新任务前可先导出原始记录。' };
        }
    });
    const [job, setJob] = useState<GenerationJob | null>(initial.job);
    const latest = useRef(job);
    const controller = useRef<AbortController | null>(null);
    const [open, setOpen] = useState(false);
    const [saveError, setSaveError] = useState(initial.error);
    const [preview, setPreview] = useState<number | null>(null);
    const [confirm, setConfirm] = useState<'new' | 'adopt' | null>(null);
    const [applied, setApplied] = useState(false);
    const [form] = Form.useForm<GenerationBrief>();
    const busy = job?.status === 'planning' || job?.status === 'running';
    useEffect(
        () => () => {
            controller.current?.abort();
        },
        [],
    );
    const commit = (next: GenerationJob) => {
        latest.current = next;
        setJob(next);
        setApplied(false);
        try {
            localStorage.setItem(key, JSON.stringify(next));
            setSaveError('');
            return true;
        } catch {
            setSaveError('本机任务保存失败，已暂停后续请求。请先导出生成草稿，再清理浏览器存储后继续。');
            return false;
        }
    };
    const stop = () => {
        controller.current?.abort();
        const current = latest.current;
        if (current) commit({ ...current, status: current.plan ? 'paused' : 'idle', error: '' });
    };
    const failure = (err: unknown, signal: AbortSignal) => {
        if (signal.aborted) return;
        const current = latest.current;
        if (current)
            commit({ ...current, status: 'failed', error: err instanceof Error ? err.message : '生成失败，请重试' });
    };
    const createPlan = async (brief: GenerationBrief) => {
        controller.current?.abort();
        const ctrl = new AbortController();
        controller.current = ctrl;
        const next: GenerationJob = {
            version: 1,
            context: generationContext(project),
            brief,
            plan: null,
            drafts: [],
            baseline: episodesFingerprint(project.episodes),
            status: 'planning',
            error: '',
        };
        if (!commit(next)) {
            setJob({ ...next, status: 'idle' });
            return;
        }
        try {
            const plan = readPlan(
                readJson(await generate({ prompt: planPrompt(next.context, brief), signal: ctrl.signal })),
                brief.count,
            );
            if (ctrl.signal.aborted) return;
            commit({ ...next, plan, status: 'planned' });
        } catch (err) {
            failure(err, ctrl.signal);
        }
    };
    const start = async () => {
        const current = latest.current;
        if (!current?.plan || busy || current.drafts.length >= current.brief.count) return;
        controller.current?.abort();
        const ctrl = new AbortController();
        controller.current = ctrl;
        let working = {
            ...current,
            plan: current.plan,
            status: 'running' as GenerationJob['status'],
            error: '',
        };
        try {
            working.plan = readPlan(current.plan, current.brief.count);
        } catch (err) {
            failure(err, ctrl.signal);
            return;
        }
        if (!commit(working)) {
            setJob({ ...working, status: 'paused' });
            return;
        }
        try {
            while (working.drafts.length < working.brief.count) {
                const start = working.drafts.length + 1,
                    count = Math.min(5, working.brief.count - working.drafts.length);
                const result = await generate({
                    prompt: batchPrompt(working.context, working.brief, working.plan!, working.drafts, start, count),
                    signal: ctrl.signal,
                });
                if (ctrl.signal.aborted) return;
                const batch = readDrafts(readJson(result), start, count);
                const drafts = readDrafts(
                    { episodes: [...working.drafts, ...batch] },
                    1,
                    working.drafts.length + batch.length,
                );
                working = { ...working, drafts, status: drafts.length === working.brief.count ? 'done' : 'running' };
                if (!commit(working)) {
                    setJob({ ...working, status: 'paused' });
                    return;
                }
            }
        } catch (err) {
            failure(err, ctrl.signal);
        }
    };
    const exportJob = () => {
        if (job)
            downloadText(
                `${project.title || '短剧'}-全剧生成草稿.json`,
                JSON.stringify(job, null, 2),
                'application/json',
            );
    };
    const requestPlan = async () => {
        try {
            await form.validateFields();
            if (job?.plan || job?.drafts.length || initial.error) setConfirm('new');
            else void createPlan(form.getFieldsValue());
        } catch {
            /* Form shows actionable validation. */
        }
    };
    const selected = job?.drafts.find((d) => d.number === preview);
    return (
        <>
            <section className="sd-generation-entry">
                <span className="sd-generation-emblem">
                    <BulbOutlined />
                </span>
                <div>
                    <h2>
                        全剧创作台 <Tag color="magenta">1–100 集</Tag>
                    </h2>
                    <p>从一句创意到完整连续剧情，先打磨主线，再分批生成每一集。</p>
                </div>
                <Button type="primary" icon={<ThunderboltOutlined />} onClick={() => setOpen(true)}>
                    {job?.drafts.length ? `查看生成草稿 ${job.drafts.length}/${job.brief.count}` : '规划与批量生成'}
                </Button>
            </section>
            <Drawer
                title="全剧创作台"
                open={open}
                onClose={() => setOpen(false)}
                width={920}
                className="sd-generation-drawer"
                extra={<Tag color="purple">{busy ? '智能体正在创作' : '先预览，再采用'}</Tag>}
            >
                <Alert
                    type="info"
                    showIcon
                    title="生成分为两步：先优化全剧总纲，确认后再批量创作剧集。"
                    description="每批生成 5 集并保存草稿，支持停止与继续。离开剧集页或刷新会中止当前请求，返回后可继续未完成部分；关闭此面板会继续当前任务。"
                />
                <Steps
                    size="small"
                    current={!job?.plan ? 0 : job.drafts.length === job.brief.count ? 2 : 1}
                    items={[
                        { title: '创作要求与全剧规划' },
                        { title: '分批创作与前情衔接' },
                        { title: '预览并写入剧集' },
                    ]}
                />
                {saveError && (
                    <Alert
                        type="warning"
                        showIcon
                        title={saveError}
                        action={
                            <Button
                                size="small"
                                onClick={() => {
                                    const raw = localStorage.getItem(key);
                                    if (raw) downloadText('全剧任务原始记录.txt', raw);
                                    else exportJob();
                                }}
                            >
                                导出备份
                            </Button>
                        }
                    />
                )}
                <Form
                    form={form}
                    layout="vertical"
                    initialValues={job?.brief ?? { prompt: '', count: 20, seconds: 90, mode: 'create' }}
                    disabled={busy}
                >
                    <Form.Item
                        label="你想创作怎样的故事？"
                        name="prompt"
                        rules={[{ required: true, whitespace: true, message: '请填写故事创意或优化要求' }]}
                        extra="会结合项目中的人物、世界观与场景。明确主角目标、主要冲突、希望的结局和必须保留的设定。"
                    >
                        <Input.TextArea
                            aria-label="全剧创作提示词"
                            maxLength={6000}
                            showCount
                            autoSize={{ minRows: 4, maxRows: 8 }}
                            placeholder="例如：围绕午夜来信创作100集都市悬疑短剧。女主寻找失踪姐姐，每次拆信都会失去一段记忆。每10集回收一个伏笔，最终由女主主动打破循环。"
                        />
                    </Form.Item>
                    <div className="sd-generation-presets">
                        {suggestions.map((text, i) => (
                            <Button key={i} size="small" onClick={() => form.setFieldValue('prompt', text)}>
                                {['悬疑反转', '成长逆袭', '轻喜甜宠'][i]}
                            </Button>
                        ))}
                    </div>
                    <div className="sd-generation-settings">
                        <Form.Item
                            label="目标集数"
                            name="count"
                            rules={[{ required: true, type: 'integer', min: 1, max: 100, message: '请输入1–100集' }]}
                        >
                            <InputNumber aria-label="目标集数" min={1} max={100} precision={0} />
                        </Form.Item>
                        <Form.Item
                            label="每集时长（秒）"
                            name="seconds"
                            rules={[{ required: true, type: 'integer', min: 1, max: 7200, message: '请输入1–7200秒' }]}
                        >
                            <InputNumber aria-label="每集时长（秒）" min={1} max={7200} precision={0} />
                        </Form.Item>
                        <Form.Item label="创作方式" name="mode">
                            <Radio.Group
                                options={[
                                    { label: '创作新全剧', value: 'create' },
                                    { label: '优化现有剧情', value: 'improve' },
                                ]}
                            />
                        </Form.Item>
                    </div>
                    <Button
                        type="primary"
                        icon={<BulbOutlined />}
                        onClick={requestPlan}
                        loading={job?.status === 'planning'}
                        disabled={busy}
                    >
                        生成 / 优化全剧规划
                    </Button>
                </Form>
                {job?.status === 'planning' && (
                    <Button icon={<PauseOutlined />} onClick={stop}>
                        停止规划
                    </Button>
                )}
                {job?.error && (
                    <Alert
                        type="error"
                        showIcon
                        title={job.status === 'done' ? '草稿尚未写入项目' : '本次生成未完成，已有草稿已保留'}
                        description={job.error}
                        action={
                            job.drafts.length < job.brief.count ? (
                                <Button
                                    onClick={() => (job.plan ? void start() : void createPlan(job.brief))}
                                    disabled={busy}
                                    icon={<ReloadOutlined />}
                                >
                                    重试当前步骤
                                </Button>
                            ) : undefined
                        }
                    />
                )}
                {job?.plan && (
                    <section className="sd-generation-plan">
                        <div className="sd-section-heading">
                            <h3>全剧规划</h3>
                            <Tag>
                                {job.brief.count} 集 / 每集 {job.brief.seconds} 秒
                            </Tag>
                        </div>
                        <p className="sd-plan-logline">{job.plan.logline}</p>
                        <details className="sd-generation-plan-edit">
                            <summary>生成分集前，调整全剧规划</summary>
                            <Form layout="vertical" disabled={busy || job.drafts.length > 0}>
                                {(['logline', 'synopsis', 'ending', 'continuity'] as const).map((field, i) => (
                                    <Form.Item
                                        key={field}
                                        label={['一句话故事', '全剧总纲', '最终结局', '连续性与伏笔'][i]}
                                    >
                                        <Input.TextArea
                                            aria-label={`规划${field}`}
                                            value={job.plan![field]}
                                            maxLength={
                                                field === 'logline'
                                                    ? 3000
                                                    : field === 'ending'
                                                      ? 6000
                                                      : field === 'continuity'
                                                        ? 8000
                                                        : 16000
                                            }
                                            autoSize={{ minRows: 2, maxRows: 8 }}
                                            onChange={(e) =>
                                                commit({ ...job, plan: { ...job.plan!, [field]: e.target.value } })
                                            }
                                        />
                                    </Form.Item>
                                ))}
                            </Form>
                            <small>已有分集草稿后锁定规划；需要调整主线时请重新生成任务。</small>
                        </details>
                        <h4>剧情总纲</h4>
                        <p>{job.plan.synopsis}</p>
                        <h4>最终结局</h4>
                        <p>{job.plan.ending}</p>
                        <h4>连续性与伏笔回收</h4>
                        <p>{job.plan.continuity}</p>
                        <Timeline
                            items={job.plan.arcs.map((a) => ({
                                color: 'purple',
                                content: (
                                    <>
                                        <strong>
                                            第 {a.start}–{a.end} 集 · {a.title}
                                        </strong>
                                        <p>{a.goal}</p>
                                        <small>反转 / 回收：{a.reveal}</small>
                                    </>
                                ),
                            }))}
                        />
                        <Button
                            icon={<EditOutlined />}
                            disabled={busy}
                            onClick={() => {
                                update({ ...project, logline: job.plan!.logline, synopsis: job.plan!.synopsis });
                            }}
                        >
                            将规划写入项目总纲
                        </Button>
                    </section>
                )}
                {job?.plan && (
                    <section className="sd-generation-results">
                        <div className="sd-section-heading">
                            <h3>
                                分集草稿{' '}
                                <Tag>
                                    {job.drafts.length} / {job.brief.count}
                                </Tag>
                            </h3>
                            <Button icon={<DownloadOutlined />} onClick={exportJob}>
                                导出草稿
                            </Button>
                        </div>
                        <Progress
                            percent={Math.round((job.drafts.length / job.brief.count) * 100)}
                            status={job.status === 'failed' ? 'exception' : busy ? 'active' : undefined}
                        />
                        <p className="sd-generation-note">
                            {job.status === 'running'
                                ? `正在创作第 ${job.drafts.length + 1}–${Math.min(job.drafts.length + 5, job.brief.count)} 集…`
                                : job.status === 'done'
                                  ? '全部分集草稿已完成，请预览后采用。'
                                  : '确认上方全剧规划后，开始生成。修改要求需重新生成规划。'}
                            每集包含独立钩子、冲突、反转、悬念和剧本。
                        </p>
                        <div className="sd-generation-actions">
                            {busy ? (
                                <Button icon={<PauseOutlined />} onClick={stop}>
                                    停止并保留草稿
                                </Button>
                            ) : (
                                job.drafts.length < job.brief.count && (
                                    <Button
                                        type="primary"
                                        icon={<PlayCircleOutlined />}
                                        onClick={() => {
                                            void start().catch((err) => {
                                                const j = latest.current;
                                                if (j)
                                                    commit({ ...j, error: (err as Error).message, status: 'failed' });
                                            });
                                        }}
                                    >
                                        {job.drafts.length ? '继续生成未完成剧集' : '按此规划生成各集'}
                                    </Button>
                                )
                            )}
                            <Button
                                type="primary"
                                disabled={busy || job.drafts.length !== job.brief.count || applied}
                                onClick={() => setConfirm('adopt')}
                            >
                                {applied ? '已写入项目' : `采用全部 ${job.drafts.length} 集草稿`}
                            </Button>
                        </div>
                        <Table
                            size="small"
                            rowKey="number"
                            pagination={{ pageSize: 10, showSizeChanger: false }}
                            dataSource={job.drafts}
                            locale={{ emptyText: <Empty description="分集草稿将在生成后显示" /> }}
                            columns={[
                                { title: '集数', dataIndex: 'number', width: 55 },
                                { title: '标题', dataIndex: 'title', width: 130 },
                                { title: '剧情推进 / 反转', dataIndex: 'twist', ellipsis: true },
                                {
                                    title: '查看',
                                    width: 65,
                                    render: (_, d) => (
                                        <Button type="link" size="small" onClick={() => setPreview(d.number)}>
                                            预览
                                        </Button>
                                    ),
                                },
                            ]}
                        />
                    </section>
                )}
            </Drawer>
            <Modal
                title={confirm === 'new' ? '重新规划全剧？' : '采用全部分集草稿？'}
                open={confirm !== null}
                onCancel={() => setConfirm(null)}
                okText={confirm === 'new' ? '开始重新规划' : '采用并替换剧集'}
                cancelText="取消"
                onOk={() => {
                    if (confirm === 'new') {
                        setConfirm(null);
                        void createPlan(form.getFieldsValue());
                        return;
                    }
                    try {
                        if (job) {
                            update(adoptDrafts(project, job.drafts, job.brief, job.baseline));
                            setApplied(true);
                            setConfirm(null);
                            setOpen(false);
                        }
                    } catch (err) {
                        const current = latest.current;
                        if (current) commit({ ...current, error: (err as Error).message });
                        setConfirm(null);
                    }
                }}
            >
                {confirm === 'new' ? (
                    <p>当前生成规划和草稿将被替换，项目中的剧集保持原样。需要保留时请先导出生成草稿。</p>
                ) : (
                    <div>
                        <Button
                            icon={<DownloadOutlined />}
                            onClick={() =>
                                downloadText(
                                    `${project.title || '短剧'}-采用前备份.json`,
                                    JSON.stringify(project, null, 2),
                                    'application/json',
                                )
                            }
                        >
                            下载现有项目备份
                        </Button>
                        <p>
                            将替换项目现有 {project.episodes.length} 集及其分镜，写入 {job?.drafts.length}{' '}
                            集新剧情。建议先导出现有项目备份；采用后可立即撤销，再逐集调整和添加分镜。
                        </p>
                    </div>
                )}
            </Modal>
            <Modal
                title={selected ? `第 ${selected.number} 集 · ${selected.title}` : '分集预览'}
                open={preview !== null}
                onCancel={() => setPreview(null)}
                footer={null}
                width={720}
            >
                {selected && (
                    <div className="sd-generated-preview">
                        {[
                            ['开场钩子', selected.hook],
                            ['核心冲突', selected.conflict],
                            ['情节反转', selected.twist],
                            ['结尾悬念', selected.cliffhanger],
                            ['本集剧本', selected.script],
                        ].map(([label, value]) => (
                            <section key={label}>
                                <h4>{label}</h4>
                                <p>{value}</p>
                            </section>
                        ))}
                    </div>
                )}
            </Modal>
        </>
    );
}
