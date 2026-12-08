import { useState } from 'react';
import { SearchOutlined, StarOutlined, AppstoreOutlined } from '@ant-design/icons';
import { useApplications, searchApplications } from '../../platform/applications';
import { useApplicationState } from '../../platform/application-state';
import { useWorkspaceNavigation } from '../../platform/navigation';
import ApplicationCard from '../../platform/ui/ApplicationCard';
import './applications.css';

export default function ApplicationsPage() {
    const applications = useApplications();
    const { favorites, recent } = useApplicationState();
    const { navigate } = useWorkspaceNavigation();
    const [query, setQuery] = useState('');
    const [category, setCategory] = useState('全部');
    const [onlyFavorites, setOnlyFavorites] = useState(false);
    const categories = ['全部', ...new Set(applications.map(item => item.application.category))];
    const activeCategory = categories.includes(category) ? category : '全部';
    const filtered = searchApplications(applications, query, activeCategory).filter(item => !onlyFavorites || favorites.includes(item.id));
    const recentApps = recent.flatMap(id => {
        const item = applications.find(item => item.id === id);
        return item ? [item] : [];
    });
    const reset = () => { setQuery(''); setCategory('全部'); setOnlyFavorites(false); };
    return <div className="applications-page">
        <header className="applications-heading">
            <div><p>我的工作空间 <span>/</span> 应用工具</p><h1>找到适合你的工作工具</h1>
                <span>{applications.length} 个应用，{categories.length - 1} 类工作场景，从一个具体目标开始。</span>
            </div>
            <label className="applications-search"><SearchOutlined /><input aria-label="搜索应用" placeholder="搜索应用、功能或场景" value={query} onChange={event => setQuery(event.target.value)} /></label>
        </header>
        {recentApps.length > 0 && <section className="applications-recent" aria-label="最近使用的应用">
            <span>最近使用</span>{recentApps.map(item => <button key={item.id} onClick={() => navigate(item.id)}>{item.icon}{item.label}</button>)}
        </section>}
        <div className="applications-toolbar">
            <div className="applications-categories" role="group" aria-label="应用分类">
                {categories.map(item => <button key={item} aria-pressed={activeCategory === item} onClick={() => setCategory(item)}>
                    {item}<span>{item === '全部' ? applications.length : applications.filter(app => app.application.category === item).length}</span>
                </button>)}
            </div>
            <button className="applications-favorites" aria-pressed={onlyFavorites} onClick={() => setOnlyFavorites(value => !value)}><StarOutlined />我的收藏</button>
        </div>
        <div className="applications-result-count" aria-live="polite">{onlyFavorites ? '已收藏' : '全部工具'}<span>{filtered.length}</span></div>
        <section className="applications-grid" aria-label="应用列表">
            {filtered.map(item => <ApplicationCard key={item.id} item={item} />)}
        </section>
        {!filtered.length && <div className="applications-empty">
            <AppstoreOutlined /><h2>{onlyFavorites && !favorites.length ? '还没有收藏的应用' : '没有找到匹配的应用'}</h2>
            <p>点击卡片右上角的星标收藏，或试试其他关键词和分类。</p><button onClick={reset}>查看全部应用</button>
        </div>}
    </div>;
}
