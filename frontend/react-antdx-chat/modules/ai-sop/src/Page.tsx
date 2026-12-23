import { useEffect, useRef, useState } from 'react';
import { Button, Progress, message } from 'antd';
import {
    ApartmentOutlined,
    ArrowRightOutlined,
    CheckCircleFilled,
    CloudUploadOutlined,
    DeploymentUnitOutlined,
    DesktopOutlined,
    DownloadOutlined,
    EditOutlined,
    PlayCircleOutlined,
    ScanOutlined,
    VideoCameraOutlined,
} from '@ant-design/icons';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { downloadText } from '@agentstart/sdk/download';
import {
    example,
    manifest,
    ready,
    split,
    atTime,
    endAt,
    precise,
    classes,
    type Step,
    type Project,
} from './model';
import { downloadDataset } from './dataset';
import { capture } from './media';
import { Annotator, FrameView } from './FrameView';
import { ImportVideo, EditStep } from './Dialogs';
import Player from './Player';
import Terminal from './Terminal';
import './style.css';

const tabs = [
    { id: 'steps', title: '视频拆解', icon: <VideoCameraOutlined /> },
    { id: 'training', title: '素材与训练', icon: <DeploymentUnitOutlined /> },
    { id: 'terminal', title: '终端检测', icon: <DesktopOutlined /> },
];
export default function Page() {
    const { location, navigate } = useWorkspaceNavigation();
    const view = tabs.find((t) => t.id === location.search.get('view'))?.id ?? 'steps';
    const [project, setProject] = useState<Project>(example);
    const [time, setTime] = useState(14);
    const [playing, setPlaying] = useState(false);
    const [editing, setEditing] = useState<number>();
    const [pendingCut, setPendingCut] = useState<Project>();
    const editingProject = pendingCut ?? project;
    const [uploading, setUploading] = useState(false);
    const [progress, setProgress] = useState(0);
    const [capturing, setCapturing] = useState(false);
    const [exporting, setExporting] = useState(false);
    const [note, context] = message.useMessage();
    const task = useRef<AbortController | null>(null);
    const index = atTime(project, time);
    const current = project.steps[index];
    const labeled = project.steps.filter((s) => s.box).length;
    const complete = ready(project) && labeled === project.steps.length;
    const training = view === 'training';
    const running = progress > 0 && progress < 100;
    const busy = capturing || running;
    useEffect(() => () => task.current?.abort(), []);
    useEffect(() => {
        if (!running) return;
        const timer = setInterval(() => setProgress((v) => Math.min(100, v + 3)), 120);
        return () => clearInterval(timer);
    }, [running]);
    function go(id: string) {
        setPlaying(false);
        navigate('ai-sop', id === 'steps' ? {} : { view: id });
    }
    function replace(p: Project) {
        setProgress(0);
        setProject(p);
        setPlaying(false);
        setEditing(undefined);
        setPendingCut(undefined);
    }
    function update(i: number, step: Step) {
        const steps = [...editingProject.steps];
        steps[i] = step;
        replace({ ...editingProject, steps });
    }
    function edit(i: number) {
        setPlaying(false);
        setTime(project.steps[i].frame.time);
        setEditing(i);
    }
    function remove(i: number) {
        const steps = project.steps.filter((_, pos) => pos !== i);
        if (!i) steps[0] = { ...steps[0], start: 0 };
        replace({ ...project, steps });
        setTime(steps[Math.max(0, i - 1)].frame.time);
    }
    async function extract(cut: boolean) {
        setPlaying(false);
        const controller = (task.current = new AbortController());
        setCapturing(true);
        try {
            const frames = await capture(
                project,
                cut ? [(current.start + time) / 2, (endAt(project, index) + time) / 2] : [time],
                controller.signal,
            );
            if (controller.signal.aborted) return;
            if (cut) {
                const next = split(project, index, time, frames[0], frames[1]);
                if (next !== project) {
                    setPendingCut(next);
                    setEditing(index + 1);
                    setTime(time);
                }
            } else {
                update(index, { ...current, frame: frames[0], box: undefined });
                note.success('已更换关键帧，请重新标注目标。');
            }
        } catch {
            if (!controller.signal.aborted) note.error('关键帧读取失败，请换个时间点重试。');
        } finally {
            setCapturing(false);
        }
    }
    async function exportZip() {
        setExporting(true);
        try {
            await downloadDataset(project);
        } catch {
            note.error('打包未完成，请检查关键帧和标注。');
        } finally {
            setExporting(false);
        }
    }
    function train() {
        const missing = project.steps.findIndex((s) => !s.rule || !s.target);
        if (missing >= 0) {
            edit(missing);
            return;
        }
        const empty = project.steps.find((s) => !s.box);
        if (empty) {
            setTime(empty.frame.time);
            note.info('请在关键帧上拖动框选检测目标。');
            return;
        }
        setProgress(1);
    }
    return (
        <div className="sop-shell">
            {context}
            <div className="sop-page">
                <header className="sop-top">
                    <h1>
                        <ScanOutlined /> AI SOP
                    </h1>
                    <strong title={project.name}>{project.name}</strong>
                    <span className="sop-badge">{project.file ? '本地草稿' : '示例流程'}</span>
                    <div className="sop-actions">
                        <Button
                            icon={<DownloadOutlined />}
                            onClick={() =>
                                downloadText(
                                    project.name + '.json',
                                    JSON.stringify(manifest(project), null, 2),
                                    'application/json',
                                )
                            }
                        >
                            导出 SOP
                        </Button>
                        <Button
                            icon={<CloudUploadOutlined />}
                            type="primary"
                            disabled={busy}
                            onClick={() => {
                                setPlaying(false);
                                setUploading(true);
                            }}
                        >
                            上传视频
                        </Button>
                    </div>
                </header>
                <nav className="sop-tabs" aria-label="AI SOP 流程">
                    {tabs.map((tab) => (
                        <button
                            key={tab.id}
                            aria-current={tab.id === view ? 'page' : undefined}
                            onClick={() => go(tab.id)}
                        >
                            {tab.icon}
                            {tab.title}
                        </button>
                    ))}
                </nav>
                {view === 'terminal' ? (
                    <Terminal project={project} trained={progress === 100} train={() => go('training')} />
                ) : (
                    <div className="sop-grid">
                        {training ? (
                            <section className="sop-panel sop-material">
                                <header className="sop-row">
                                    <h2>关键帧标注</h2>
                                    <span>
                                        {precise(current.frame.time)} {current.target || '待设置目标'}
                                    </span>
                                </header>
                                <div className="sop-view">
                                    <Annotator
                                        key={current.start}
                                        frame={current.frame}
                                        box={current.box}
                                        target={current.target}
                                        change={(box) => {
                                            if (!busy) update(index, { ...current, box });
                                        }}
                                    />
                                </div>
                                <div className="sop-row sop-cut">
                                    <span>
                                        {running
                                            ? '演示训练中，标注已锁定'
                                            : '在图片上拖动框选一个主要目标，重新框选可替换。'}
                                    </span>
                                    <Button
                                        disabled={!current.box || busy}
                                        onClick={() => update(index, { ...current, box: undefined })}
                                    >
                                        清除框
                                    </Button>
                                </div>
                                <div className="sop-row sop-dataset">
                                    <div>
                                        <h2>YOLO 训练素材</h2>
                                        <small>
                                            {labeled} / {project.steps.length} 帧已标注 ·{' '}
                                            {classes(project).length} 个类别
                                        </small>
                                    </div>
                                    <Button
                                        icon={<DownloadOutlined />}
                                        disabled={!complete}
                                        loading={exporting}
                                        onClick={exportZip}
                                    >
                                        导出素材包
                                    </Button>
                                </div>
                            </section>
                        ) : (
                            <Player
                                key={project.file?.name}
                                project={project}
                                time={time}
                                setTime={setTime}
                                playing={playing}
                                setPlaying={setPlaying}
                                onSplit={() => extract(true)}
                                onCapture={() => extract(false)}
                                busy={busy}
                            />
                        )}
                        <section className="sop-panel sop-stack">
                            <header className="sop-row">
                                <h2>
                                    <ApartmentOutlined /> {training ? '标注清单' : '作业步骤'}
                                </h2>
                                <span>
                                    {training
                                        ? labeled + ' / ' + project.steps.length + ' 帧'
                                        : '共 ' + project.steps.length + ' 步'}
                                </span>
                            </header>
                            <div className="sop-list">
                                {project.steps.map((s, i) => (
                                    <div
                                        key={s.start}
                                        className={'sop-step' + (i === index ? ' is-selected' : '')}
                                    >
                                        <button
                                            className="sop-select"
                                            onClick={() => {
                                                setPlaying(false);
                                                setTime(s.frame.time);
                                            }}
                                            aria-pressed={index === i}
                                        >
                                            <span className="sop-thumb">
                                                <FrameView frame={s.frame} />
                                                <span>{String(i + 1).padStart(2, '0')}</span>
                                            </span>
                                            <span className="sop-detail">
                                                <b>{s.name}</b>
                                                {training ? (
                                                    <small>
                                                        {s.box ? (
                                                            <CheckCircleFilled className="sop-pass" />
                                                        ) : (
                                                            '待标注'
                                                        )}{' '}
                                                        {s.target || '请设置目标'}
                                                    </small>
                                                ) : (
                                                    <small>
                                                        {precise(s.start)} – {precise(endAt(project, i))}
                                                    </small>
                                                )}
                                            </span>
                                        </button>
                                        <button
                                            className="sop-edit"
                                            aria-label={'编辑' + s.name}
                                            disabled={busy}
                                            onClick={() => edit(i)}
                                        >
                                            <EditOutlined />
                                        </button>
                                        {!training && <p>{s.rule || '请补充检测目标和判定标准'}</p>}
                                    </div>
                                ))}
                            </div>
                            <footer>
                                {training ? (
                                    <div>
                                        <p role="status">
                                            {progress === 100
                                                ? '模拟训练完成，可演练流程检测。'
                                                : running
                                                  ? '模拟训练中…'
                                                  : '每步一帧，仅用于流程验证。模拟训练不会生成模型权重。'}
                                        </p>
                                        {running && <Progress percent={progress} />}
                                        {progress === 100 ? (
                                            <Button type="primary" block onClick={() => go('terminal')}>
                                                进入终端检测 <ArrowRightOutlined />
                                            </Button>
                                        ) : (
                                            <Button
                                                block
                                                type="primary"
                                                disabled={capturing}
                                                icon={<PlayCircleOutlined />}
                                                onClick={() => (running ? setProgress(0) : train())}
                                            >
                                                {running
                                                    ? '取消训练'
                                                    : complete
                                                      ? '确认标注，模拟训练'
                                                      : '继续标注'}
                                            </Button>
                                        )}
                                    </div>
                                ) : (
                                    <>
                                        <p>
                                            {ready(project)
                                                ? '核对关键帧与判定标准后，准备训练素材。'
                                                : '请逐步复核切点，填写目标和判定标准。'}
                                        </p>
                                        <Button
                                            type="primary"
                                            block
                                            disabled={busy}
                                            onClick={() =>
                                                ready(project)
                                                    ? go('training')
                                                    : edit(
                                                          project.steps.findIndex(
                                                              (s) => !s.target || !s.rule,
                                                          ),
                                                      )
                                            }
                                        >
                                            {ready(project) ? '确认步骤，准备素材' : '复核未完成步骤'}{' '}
                                            <ArrowRightOutlined />
                                        </Button>
                                    </>
                                )}
                            </footer>
                        </section>
                    </div>
                )}
            </div>
            {uploading && (
                <ImportVideo
                    close={() => setUploading(false)}
                    load={(p) => {
                        replace(p);
                        setTime(p.steps[0].frame.time);
                        setUploading(false);
                        go('steps');
                    }}
                />
            )}
            {editing !== undefined && (
                <EditStep
                    step={editingProject.steps[editing]}
                    end={endAt(editingProject, editing)}
                    save={(step) => update(editing, step)}
                    remove={!pendingCut && project.steps.length > 1 ? () => remove(editing) : undefined}
                    close={() => {
                        setEditing(undefined);
                        setPendingCut(undefined);
                    }}
                />
            )}
        </div>
    );
}
