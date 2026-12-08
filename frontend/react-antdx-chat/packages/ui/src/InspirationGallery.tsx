import { useRef, useState } from 'react';
import { ArrowRightOutlined, AppstoreOutlined, ExpandOutlined, SearchOutlined } from '@ant-design/icons';
import { Modal } from 'antd';
import { useHomeCatalog } from '@agentstart/sdk/home';
import type { HomeCatalog } from '@agentstart/sdk/home';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import './inspiration.css';
type Showcase = HomeCatalog['items'][number];
function Cover({ src, position, eager = false }: { src: string; position?: string; eager?: boolean }) {
    const [failed, setFailed] = useState(false);
    return failed ? <span className="home-cover-fallback"><AppstoreOutlined /><span>封面暂不可用</span></span> : (
        <img src={src} alt="" loading={eager ? 'eager' : 'lazy'} style={{ objectPosition: position }} onError={() => setFailed(true)} />
    );
}

export default function InspirationGallery() {
    const catalog = useHomeCatalog();
    const { navigate } = useWorkspaceNavigation();
    const [selectedTab, setTab] = useState<string | null>(null);
    const tabs = catalog.categories;
    const activeTab = tabs.find(item => item.id === selectedTab) ?? tabs[0];
    const tab = activeTab?.id;
    const [query, setQuery] = useState('');
    const [selected, setSelected] = useState<Showcase | null>(null);
    const tabRefs = useRef<Array<HTMLButtonElement | null>>([]);
    const content = catalog.items.filter(item => (activeTab?.filter === 'recommended' ? item.recommended : item.category === tab)
        && `${item.title} ${item.description} ${item.page.label}`.toLowerCase().includes(query.trim().toLowerCase()));
    return <>
            <section className="home-inspiration" aria-label="灵感与样例">
                <div className="home-gallery-toolbar">
                    <div className="home-tabs" role="tablist" aria-label="内容分类">
                        {tabs.map((item, index) => (
                            <button key={item.id} id={`home-tab-${item.id}`} ref={node => { tabRefs.current[index] = node; }}
                                role="tab" aria-selected={tab === item.id} aria-controls="home-gallery" tabIndex={tab === item.id ? 0 : -1}
                                onClick={() => setTab(item.id)} onKeyDown={event => {
                                    let next: number;
                                    if (event.key === 'ArrowRight') next = (index + 1) % tabs.length;
                                    else if (event.key === 'ArrowLeft') next = (index - 1 + tabs.length) % tabs.length;
                                    else if (event.key === 'Home') next = 0;
                                    else if (event.key === 'End') next = tabs.length - 1;
                                    else return;
                                    event.preventDefault(); setTab(tabs[next].id); tabRefs.current[next]?.focus();
                                }}>{item.label}</button>
                        ))}
                    </div>
                    <label className="home-search"><SearchOutlined /><input aria-label="搜索样例" placeholder="搜索灵感与样例" value={query} onChange={event => setQuery(event.target.value)} /></label>
                </div>
                <div id="home-gallery" role="tabpanel" aria-labelledby={tab ? `home-tab-${tab}` : undefined} aria-label={tab ? undefined : "样例"} className="home-gallery" tabIndex={0}>
                    {content.map(item => (
                        <button key={item.id} className="home-showcase" onClick={() => setSelected(item)} aria-label={`查看样例：${item.title}`}>
                            <Cover key={item.image} src={item.image} position={item.position} />
                            <span className="home-showcase-shade" />
                            <span className="home-showcase-kind">{item.label || tabs.find(tab => tab.id === item.category)?.label}</span>
                            <span className="home-showcase-play"><ExpandOutlined /></span>
                            <span className="home-showcase-caption"><strong>{item.title}</strong><span>{item.description}</span><small>{item.page.label} <ArrowRightOutlined /></small></span>
                        </button>
                    ))}
                    {!content.length && <div className="home-empty"><AppstoreOutlined /><strong>{query ? '没有找到匹配的样例' : '这里还没有样例'}</strong><p>{query ? '试试其他关键词，或清空搜索。' : '切换其他分类，发现更多工作灵感。'}</p>{query && <button onClick={() => setQuery('')}>清空搜索</button>}</div>}
                </div>
                <p className="home-gallery-note">从一个灵感开始，创作属于你的下一件作品。</p>
            </section>
            <Modal open={!!selected} onCancel={() => setSelected(null)} footer={null} width={800} title={selected?.title} destroyOnHidden>
                {selected && <div className="home-preview">
                    <div className="home-preview-image"><Cover key={selected.image} src={selected.image} position={selected.position} eager /></div>
                    <div className="home-preview-copy"><span className="home-preview-label">{selected.label || '创作样例'}</span><h2>{selected.title}</h2><p>{selected.description}</p>
                        <p className="home-preview-note">查看样例后，可打开对应应用继续编辑和探索。</p>
                        <button className="home-preview-open" onClick={() => { navigate(selected.pageId, selected.search); setSelected(null); }}>打开{selected.page.label} <ArrowRightOutlined /></button>
                    </div>
                </div>}
            </Modal>
    </>;
}
