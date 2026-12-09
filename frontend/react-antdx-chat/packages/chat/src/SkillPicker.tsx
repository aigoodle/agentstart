import { useState } from 'react';
import { AppstoreOutlined, CheckOutlined, SearchOutlined } from '@ant-design/icons';
import { Popover } from 'antd';
import { useAgentSkills } from '@agentstart/sdk/agent-skills-context';
import './skill-picker.css';

export default function SkillPicker({ selectedSkillIds, onChange: setSelectedSkillIds, disabled = false }: { selectedSkillIds: string[]; onChange: (ids: string[]) => void; disabled?: boolean }) {
    const skills = useAgentSkills();
    const [query, setQuery] = useState('');
    const [category, setCategory] = useState<string | null>(null);
    const [preview, setPreview] = useState<string | null>(null);
    const categories = [...new Set(skills.map(skill => skill.category))];
    const activeCategory = category && categories.includes(category) ? category : null;
    const filtered = skills.filter(skill => (!activeCategory || skill.category === activeCategory) &&
        `${skill.title} ${skill.description} ${skill.category} ${skill.moduleId}`.toLowerCase().includes(query.trim().toLowerCase()));
    const detail = filtered.find(skill => skill.key === preview) ?? filtered[0];
    const toggle = (key: string) => !disabled && setSelectedSkillIds(selectedSkillIds.includes(key) ? selectedSkillIds.filter(id => id !== key) : [...selectedSkillIds, key]);
    const panel = <div className="agent-skill-picker">
        <div className="agent-skill-search"><SearchOutlined /><input aria-label="搜索模块技能" placeholder="搜索技能，例如排产、报工、质量分析" value={query} onChange={event => setQuery(event.target.value)} /><span>{skills.length} 项技能</span></div>
        <div className="agent-skill-body">
            <nav aria-label="技能分类"><button type="button" aria-pressed={!activeCategory} onClick={() => setCategory(null)}>全部技能</button>{categories.map(item => <button key={item} type="button" aria-pressed={activeCategory === item} onClick={() => setCategory(item)}>{item}</button>)}</nav>
            <div className="agent-skill-list" role="group" aria-label="选择模块技能">
                {filtered.map(skill => <div key={skill.key} className={detail?.key === skill.key ? 'is-preview' : ''}>
                    <button type="button" className="agent-skill-description" aria-label={`查看技能：${skill.title}`} onClick={() => setPreview(skill.key)} onFocus={() => setPreview(skill.key)}><strong>{skill.title}</strong><span>{skill.description}</span><small>{skill.moduleId.toUpperCase()}</small></button>
                    <button type="button" disabled={disabled} className="agent-skill-toggle" aria-label={`选用技能：${skill.title}`} aria-pressed={selectedSkillIds.includes(skill.key)} onClick={() => { setPreview(skill.key); toggle(skill.key); }}>{selectedSkillIds.includes(skill.key) ? <CheckOutlined /> : '+'}</button>
                </div>)}
                {!filtered.length && <p className="agent-skill-empty">{skills.length ? '未找到匹配的技能' : '当前发布版本暂无模块技能'}</p>}
            </div>
            <aside aria-label="技能详情">{detail ? <><span className="agent-skill-source">{detail.moduleId.toUpperCase()} / {detail.category}</span><h3>{detail.title}</h3><p>{detail.description}</p><h4>需要的信息</h4><p>{detail.inputHint}</p><h4>处理方式</h4><p>{detail.instructions}</p></> : <p>选择技能查看功能说明</p>}</aside>
        </div>
        <div className="agent-skill-summary"><span>已选 {selectedSkillIds.length} 项 · 随当前任务发送</span>{selectedSkillIds.length > 0 && <button type="button" disabled={disabled} onClick={() => setSelectedSkillIds([])}>清空选择</button>}</div>
    </div>;
    return <Popover content={panel} trigger="click" placement="bottomLeft"><button type="button" disabled={disabled} className="agent-skill-trigger"><AppstoreOutlined /> 技能{selectedSkillIds.length > 0 && <span>{selectedSkillIds.length}</span>}</button></Popover>;
}
