import { useState } from 'react';
import { ArrowRightOutlined, AppstoreOutlined, PlusOutlined, SearchOutlined, ThunderboltOutlined } from '@ant-design/icons';
import { Button, Input, Modal } from 'antd';
import { empty } from '@agentstart/ui/empty';
import PageFrame from '@agentstart/ui/PageFrame';
import { useWorkspaceServices } from '@agentstart/sdk/services';
import { useAgentSkillActions, useAgentSkills } from '@agentstart/sdk/agent-skills-context';
import type { RegisteredAgentSkill } from '@agentstart/sdk/agent-skills';
import { useApplications } from '@agentstart/sdk/applications';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';

export default function SkillsPage() {
    const { templates, onTemplate, onNew } = useWorkspaceServices();
    const skills = useAgentSkills();
    const skillActions = useAgentSkillActions();
    const apps = useApplications();
    const { navigate } = useWorkspaceNavigation();
    const [query, setQuery] = useState('');
    const [selectedView, setView] = useState('skills');
    const view = skills.length ? selectedView : 'templates';
    const [category, setCategory] = useState<string | null>(null);
    const [preview, setPreview] = useState<RegisteredAgentSkill | null>(null);
    const source = view === 'skills' ? skills : templates;
    const categories = [...new Set(source.map(item => item.category))];
    const activeCategory = category && categories.includes(category) ? category : null;
    const match = (item: { title: string; description: string; category: string }, extra = '') => (!activeCategory || item.category === activeCategory) && `${item.title} ${item.description} ${extra}`.toLowerCase().includes(query.trim().toLowerCase());
    const filteredSkills = skills.filter(item => match(item, item.moduleId));
    const filteredTemplates = templates.filter(item => match(item));
    const description = skills.length ? '找到适合任务的技能，或从一个常用提示开始。' : '选择提示模板，编辑后即可开始任务。';
    return <PageFrame id="skills" breadcrumb="能力库" title="能力库" description={description} actions={<Button type="primary" icon={<PlusOutlined />} onClick={onNew}>新建任务</Button>}>
        {skills.length > 0 && <div className="workspace-collection-tabs" role="group" aria-label="能力类型">{[{ id: 'skills', label: '模块技能', count: skills.length }, { id: 'templates', label: '提示模板', count: templates.length }].map(item => <button key={item.id} aria-pressed={view === item.id} onClick={() => { setView(item.id); setCategory(null); }}>{item.label}<span>{item.count}</span></button>)}</div>}
        <div className="workspace-toolbar"><Input aria-label="搜索能力" prefix={<SearchOutlined />} placeholder={view === 'skills' ? '搜索技能名称、功能或模块' : '搜索常用提示模板'} value={query} onChange={e => setQuery(e.target.value)} allowClear /><span className="workspace-result-count">{view === 'skills' ? filteredSkills.length : filteredTemplates.length} 项能力</span></div>
        <div className="workspace-filter-tabs" role="group" aria-label="能力分类"><button aria-pressed={!activeCategory} className={!activeCategory ? 'selected' : ''} onClick={() => setCategory(null)}>全部</button>{categories.map(item => <button key={item} aria-pressed={activeCategory === item} className={activeCategory === item ? 'selected' : ''} onClick={() => setCategory(item)}>{item}</button>)}</div>
        <div className="workspace-template-grid">
            {view === 'skills' ? filteredSkills.map(skill => <button className="workspace-template-card skill-library-card" key={skill.key} onClick={() => setPreview(skill)}>
                <div className="skill-library-top"><span className="template-icon">{apps.find(app => app.id === skill.pageId)?.icon ?? <ThunderboltOutlined />}</span><span className="skill-library-source">{skill.category}</span></div><h2>{skill.title}</h2><p>{skill.description}</p><span className="skill-library-link">查看技能 <ArrowRightOutlined /></span>
            </button>) : filteredTemplates.map(template => <button className="workspace-template-card skill-library-card" key={template.key} onClick={() => onTemplate(template.description)}><div className="skill-library-top"><span className="template-icon">{template.icon}</span><span className="skill-library-source">{template.category}</span></div><h2>{template.title}</h2><p>{template.description}</p><span className="skill-library-link">使用模板 <ArrowRightOutlined /></span></button>)}
        </div>
        {(view === 'skills' ? !filteredSkills.length : !filteredTemplates.length) && empty(<SearchOutlined />, '没有找到相关能力', '换个关键词，或选择其他分类。', <Button onClick={() => { setQuery(''); setCategory(null); }}>清空筛选</Button>)}
        <Modal title={preview?.title} open={!!preview} onCancel={() => setPreview(null)} width={620} footer={<><Button icon={<AppstoreOutlined />} onClick={() => { if (preview) navigate(preview.pageId); setPreview(null); }}>打开所属应用</Button><Button type="primary" disabled={!skillActions} onClick={() => { if (preview && skillActions) { skillActions.startWithSkill(preview.key); navigate('chat'); setPreview(null); } }}>使用技能新建任务</Button></>}>
            {preview && <div className="skill-library-detail"><span>{preview.moduleId.toUpperCase()} / {preview.category}</span><p>{preview.description}</p><h3>需要的信息</h3><p>{preview.inputHint}</p><h3>处理方式</h3><p>{preview.instructions}</p></div>}
        </Modal>
    </PageFrame>;
}
