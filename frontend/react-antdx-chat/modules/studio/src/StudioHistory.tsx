import { useState } from 'react';
import { Empty, Input, Modal } from 'antd';
import { PictureOutlined, SearchOutlined, VideoCameraOutlined } from '@ant-design/icons';
import { useOperationHistory } from '@agentstart/sdk/operation-history';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { ArtifactImage } from '@agentstart/ui/ArtifactMedia';
import { scenarios } from './model';
import { resultMedia } from './editor';

const statuses = { running: '进行中', completed: '已完成', failed: '失败', interrupted: '已中断', cancelled: '已取消' };

export default function StudioHistory({ onClose }: { onClose: () => void }) {
    const { navigate } = useWorkspaceNavigation();
    const { records } = useOperationHistory();
    const [query, setQuery] = useState('');
    const jobs = records.filter(record => record.moduleId === 'studio');
    const matches = jobs.filter(job => {
        const label = scenarios.find(item => item.id === job.pageId)?.label ?? '';
        return [label, job.title, job.snapshot?.prompt].join(' ').toLowerCase().includes(query.trim().toLowerCase());
    });
    return <Modal open onCancel={onClose} title="创作记录" footer={null} width={640}>
        {jobs.length > 0 && <Input allowClear prefix={<SearchOutlined />} aria-label="查找创作记录" placeholder="搜索场景、标题或描述"
            value={query} onChange={event => setQuery(event.target.value)} />}
        {matches.length ? <div className="studio-history-list">
            {matches.map(job => {
                const result = resultMedia(job);
                const scene = scenarios.find(item => item.id === job.pageId);
                return <button key={job.id} onClick={() => navigate('conversation', { record: job.id })}>
                    <span className="studio-history-thumb">
                        {result && !result.video ? <ArtifactImage preview={false} src={result.url} alt="" width="100%" height="100%" />
                            : scene?.mode === 'image' ? <PictureOutlined /> : <VideoCameraOutlined />}
                    </span>
                    <span>
                        <strong>{job.title}</strong>
                        <small>{new Date(job.updatedAt).toLocaleString('zh-CN')}</small>
                    </span>
                    <small>{statuses[job.status]}</small>
                </button>;
            })}
        </div> : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={jobs.length ? '没有匹配的创作记录' : '提交后，图片和视频会话都会保存在这里。'} />}
    </Modal>;
}
